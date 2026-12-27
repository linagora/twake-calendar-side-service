/********************************************************************
 *  As a subpart of Twake Mail, this file is edited by Linagora.    *
 *                                                                  *
 *  https://twake-mail.com/                                         *
 *  https://linagora.com                                            *
 *                                                                  *
 *  This file is subject to The Affero Gnu Public License           *
 *  version 3.                                                      *
 *                                                                  *
 *  https://www.gnu.org/licenses/agpl-3.0.en.html                   *
 *                                                                  *
 *  This program is distributed in the hope that it will be         *
 *  useful, but WITHOUT ANY WARRANTY; without even the implied      *
 *  warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR         *
 *  PURPOSE. See the GNU Affero General Public License for          *
 *  more details.                                                   *
 ********************************************************************/

package com.linagora.calendar.saas;

import static com.linagora.calendar.saas.CalendarSettingUpdater.THEME_IDENTIFIER;
import static com.linagora.calendar.storage.TestFixture.TECHNICAL_TOKEN_SERVICE_TESTING;
import static com.linagora.calendar.storage.configuration.EntryIdentifier.TWP_SETTINGS_VERSION_IDENTIFIER;
import static com.linagora.calendar.storage.configuration.resolver.SettingsBasedResolver.TimeZoneSettingReader.TIMEZONE_IDENTIFIER;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.AssertionsForInterfaceTypes.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.apache.commons.configuration2.MapConfiguration;
import org.apache.james.core.MailAddress;
import org.apache.james.core.Username;
import org.apache.james.mailbox.store.RandomMailboxSessionIdGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.fasterxml.jackson.databind.node.LongNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.linagora.calendar.dav.CardDavClient;
import com.linagora.calendar.dav.DavConfiguration;
import com.linagora.calendar.storage.DomainSettingsResolver;
import com.linagora.calendar.storage.MemoryDomainSettingsDAO;
import com.linagora.calendar.storage.MemoryOpenPaaSDomainDAO;
import com.linagora.calendar.storage.MemoryOpenPaaSUserDAO;
import com.linagora.calendar.storage.MemoryUserConfigurationDAO;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.OpenPaaSUserDAO;
import com.linagora.calendar.storage.SimpleSessionProvider;
import com.linagora.calendar.storage.UserContactResolver;
import com.linagora.calendar.storage.UserContactResolver.UserContact;
import com.linagora.calendar.storage.UserNameResolver.UserNames;
import com.linagora.calendar.storage.configuration.ConfigurationEntry;
import com.linagora.calendar.storage.configuration.EntryIdentifier;
import com.linagora.calendar.storage.configuration.UserConfigurationDAO;
import com.linagora.tmail.saas.rabbitmq.settings.TWPCommonSettingsMessage;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public class CalendarSettingUpdaterTest {

    private CalendarSettingUpdater testee;
    private OpenPaaSUserDAO openPaaSUserDAO;
    private UserConfigurationDAO userConfigurationDAO;
    private MutableUserContactResolver userContactResolver;
    private final SimpleSessionProvider sessionProvider = new SimpleSessionProvider(new RandomMailboxSessionIdGenerator());
    private final Username USER = Username.of("tung@domain.tld");

    /**
     * Test double letting each test control the names the directory (LDAP in production) returns for a user, or make it fail.
     */
    private static class MutableUserContactResolver implements UserContactResolver {
        private final Map<Username, UserNames> names = new ConcurrentHashMap<>();
        private Optional<RuntimeException> failure = Optional.empty();

        void register(Username username, UserNames userNames) {
            names.put(username, userNames);
        }

        void fail(RuntimeException exception) {
            failure = Optional.of(exception);
        }

        @Override
        public Mono<Optional<UserContact>> resolve(Username username) {
            return Mono.defer(() -> failure.<Mono<Optional<UserContact>>>map(Mono::error)
                .orElseGet(() -> Mono.just(Optional.ofNullable(names.get(username))
                    .map(userNames -> UserContact.builder().names(Optional.of(userNames)).build()))));
        }
    }

    @BeforeEach
    void setup() throws Exception {
        openPaaSUserDAO = new MemoryOpenPaaSUserDAO();
        userConfigurationDAO = new MemoryUserConfigurationDAO(openPaaSUserDAO);
        userContactResolver = new MutableUserContactResolver();
        // Keep DAV calls in memory while exercising provisioning for a disabled domain.
        DomainSettingsResolver domainSettingsResolver = new DomainSettingsResolver(
            new MemoryDomainSettingsDAO(), Set.of(USER.getDomainPart().get()), Set.of(), new MapConfiguration(Map.of()));
        MemoryOpenPaaSDomainDAO domainDAO = new MemoryOpenPaaSDomainDAO();
        domainDAO.add(USER.getDomainPart().get()).block();
        CardDavClient cardDavClient = new CardDavClient(DavConfiguration.from(new MapConfiguration(Map.of(
            "dav.url", "http://localhost:8080", "dav.admin.user", "dummy", "dav.admin.password", "dummy"))), TECHNICAL_TOKEN_SERVICE_TESTING) {
            @Override
            public Flux<DomainMemberCard> findContactsDomainMembersByEmail(OpenPaaSId domainId, MailAddress mail) {
                return Flux.empty();
            }

            @Override
            public Mono<Void> upsertContactDomainMembers(OpenPaaSId domainId, String vcardUid, byte[] vcardPayload, boolean readable) {
                return Mono.empty();
            }
        };
        SaaSUserProvisioner userProvisioner = new SaaSUserProvisioner(openPaaSUserDAO,
            domainDAO, cardDavClient, domainSettingsResolver, userContactResolver);
        testee = new CalendarSettingUpdater(userConfigurationDAO, openPaaSUserDAO, domainDAO, userProvisioner, sessionProvider);
        openPaaSUserDAO.add(USER).block();
    }

    @Test
    void shouldUpdateWhenStoredVersionIsEmpty() {
        // Given
        ConfigurationEntry existingLanguage = ConfigurationEntry.of(EntryIdentifier.LANGUAGE_IDENTIFIER, TextNode.valueOf("fr"));
        userConfigurationDAO.persistConfiguration(Set.of(existingLanguage), sessionProvider.createSession(USER)).block();

        // When
        testee.updateSettings(newMessage(5, "en")).block();

        List<ConfigurationEntry> entries = userConfigurationDAO
            .retrieveConfiguration(sessionProvider.createSession(USER))
            .collectList()
            .block();

        assertThat(entries)
            .isNotNull()
            .hasSize(2)
            .containsExactlyInAnyOrder(ConfigurationEntry.of(EntryIdentifier.LANGUAGE_IDENTIFIER, TextNode.valueOf("en")),
                ConfigurationEntry.of(TWP_SETTINGS_VERSION_IDENTIFIER, LongNode.valueOf(5)));
    }

    @Test
    void shouldUpdateWhenIncomingVersionIsHigher() {
        // Given: existing language + version=1
        ConfigurationEntry existingLanguage = ConfigurationEntry.of(EntryIdentifier.LANGUAGE_IDENTIFIER, TextNode.valueOf("fr"));
        ConfigurationEntry existingVersion = ConfigurationEntry.of(TWP_SETTINGS_VERSION_IDENTIFIER, LongNode.valueOf(1));

        userConfigurationDAO.persistConfiguration(Set.of(existingLanguage, existingVersion), sessionProvider.createSession(USER)).block();

        // When
        testee.updateSettings(newMessage(2, "en")).block();

        // Then
        List<ConfigurationEntry> entries = userConfigurationDAO
            .retrieveConfiguration(sessionProvider.createSession(USER))
            .collectList()
            .block();

        assertThat(entries)
            .isNotNull()
            .hasSize(2)
            .containsExactlyInAnyOrder(ConfigurationEntry.of(EntryIdentifier.LANGUAGE_IDENTIFIER, TextNode.valueOf("en")),
                ConfigurationEntry.of(TWP_SETTINGS_VERSION_IDENTIFIER, LongNode.valueOf(2)));
    }

    @Test
    void shouldUpdateWhenTheStoredVersionIsNotANumber() {
        ConfigurationEntry invalidVersion = ConfigurationEntry.of(TWP_SETTINGS_VERSION_IDENTIFIER, TextNode.valueOf("latest"));
        userConfigurationDAO.persistConfiguration(Set.of(invalidVersion), sessionProvider.createSession(USER)).block();

        testee.updateSettings(newMessage(2, "en")).block();

        assertThat(userConfigurationDAO.retrieveConfiguration(sessionProvider.createSession(USER)).collectList().block())
            .containsExactlyInAnyOrder(ConfigurationEntry.of(EntryIdentifier.LANGUAGE_IDENTIFIER, TextNode.valueOf("en")),
                ConfigurationEntry.of(TWP_SETTINGS_VERSION_IDENTIFIER, LongNode.valueOf(2)));
    }

    @Test
    void shouldUpdateWhenStoredSettingIsEmptyOptionalCase() {
        // Given: No existing config stored → Optional.empty()

        // When
        testee.updateSettings(newMessage(2, "en")).block();

        // Then
        List<ConfigurationEntry> entries = userConfigurationDAO
            .retrieveConfiguration(sessionProvider.createSession(USER))
            .collectList()
            .block();

        assertThat(entries)
            .isNotNull()
            .hasSize(2)
            .containsExactlyInAnyOrder(ConfigurationEntry.of(EntryIdentifier.LANGUAGE_IDENTIFIER, TextNode.valueOf("en")),
                ConfigurationEntry.of(TWP_SETTINGS_VERSION_IDENTIFIER, LongNode.valueOf(2)));
    }

    @ParameterizedTest
    @ValueSource(longs = {2, 1})
    void shouldSkipUpdateWhenIncomingVersionIsNotHigher(long version) {
        // Given
        ConfigurationEntry existingLanguage = ConfigurationEntry.of(EntryIdentifier.LANGUAGE_IDENTIFIER, TextNode.valueOf("fr"));
        ConfigurationEntry existingVersion = ConfigurationEntry.of(TWP_SETTINGS_VERSION_IDENTIFIER, LongNode.valueOf(2));
        userConfigurationDAO.persistConfiguration(Set.of(existingLanguage, existingVersion), sessionProvider.createSession(USER)).block();

        // When
        testee.updateSettings(newMessage(version, "en")).block();

        List<ConfigurationEntry> entriesEqual = userConfigurationDAO
            .retrieveConfiguration(sessionProvider.createSession(USER))
            .collectList()
            .block();

        assertThat(entriesEqual)
            .isNotNull()
            .hasSize(2)
            .containsExactlyInAnyOrder(existingLanguage, existingVersion);
    }

    @Test
    void shouldNotPersistWhenPayloadHasNoLanguage() {
        TWPCommonSettingsMessage message = new TWPCommonSettingsMessage("source", "nick", "req-1",
            System.currentTimeMillis(), 10L, new TWPCommonSettingsMessage.Payload(USER.asString(), Optional.empty(), Optional.empty()));

        testee.updateSettings(message).block();

        List<ConfigurationEntry> entries = userConfigurationDAO
            .retrieveConfiguration(sessionProvider.createSession(USER))
            .collectList()
            .block();

        assertThat(entries)
            .isNotNull()
            .isEmpty();
    }

    @Test
    void shouldAutoProvisionUserWhenUserNotFound() {
        Username unknownUser = Username.of(UUID.randomUUID() + "@domain.tld");
        TWPCommonSettingsMessage message = new TWPCommonSettingsMessage("source", "nick", "req-404",
            System.currentTimeMillis(), 3L,
            new TWPCommonSettingsMessage.Payload(unknownUser.asString(), Optional.of("en"), Optional.empty()));

        testee.updateSettings(message).block();

        assertThat(openPaaSUserDAO.retrieve(unknownUser).block()).isNotNull();

        List<ConfigurationEntry> entries = userConfigurationDAO
            .retrieveConfiguration(sessionProvider.createSession(unknownUser))
            .collectList()
            .block();

        assertThat(entries)
            .containsExactlyInAnyOrder(ConfigurationEntry.of(EntryIdentifier.LANGUAGE_IDENTIFIER, TextNode.valueOf("en")),
                ConfigurationEntry.of(TWP_SETTINGS_VERSION_IDENTIFIER, LongNode.valueOf(3)));
    }

    @Test
    void shouldSkipSettingsOfUnknownUserWhenDomainIsNotProvisioned() {
        Username userOfUnprovisionedDomain = Username.of(UUID.randomUUID() + "@gmail.com");
        TWPCommonSettingsMessage message = new TWPCommonSettingsMessage("source", "nick", "req-1579",
            System.currentTimeMillis(), 3L,
            new TWPCommonSettingsMessage.Payload(userOfUnprovisionedDomain.asString(), Optional.of("en"), Optional.empty()));

        testee.updateSettings(message).block();

        assertThat(openPaaSUserDAO.retrieve(userOfUnprovisionedDomain).blockOptional()).isEmpty();
    }

    @Test
    void shouldHandleSequentialUpdatesCorrectly() {
        // v1
        testee.updateSettings(newMessage(1, "en")).block();

        // v2 → update
        testee.updateSettings(newMessage(2, "fr")).block();

        // v1 → skip
        testee.updateSettings(newMessage(1, "vi")).block();

        List<ConfigurationEntry> entries = userConfigurationDAO
            .retrieveConfiguration(sessionProvider.createSession(USER))
            .collectList()
            .block();

        assertThat(entries)
            .hasSize(2)
            .containsExactlyInAnyOrder(ConfigurationEntry.of(EntryIdentifier.LANGUAGE_IDENTIFIER, TextNode.valueOf("fr")),
                ConfigurationEntry.of(TWP_SETTINGS_VERSION_IDENTIFIER, LongNode.valueOf(2)));
    }

    @Test
    void shouldThrowWhenIncorrectLanguage() {
        TWPCommonSettingsMessage message = new TWPCommonSettingsMessage("source", "nick", "req-invalid-lang",
            System.currentTimeMillis(), 1L,
            new TWPCommonSettingsMessage.Payload(USER.asString(), Optional.of("??invalid??"), Optional.empty()));

        assertThatThrownBy(() -> testee.updateSettings(message).block())
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldSupportLocaleFormatVariants() {
        // Given: persist update with language "en-US" and version 7
        long version = 7L;
        String localeVariant = "en-US";
        testee.updateSettings(newMessage(version, localeVariant)).block();

        // When: retrieve configuration
        List<ConfigurationEntry> entries = userConfigurationDAO
            .retrieveConfiguration(sessionProvider.createSession(USER))
            .collectList()
            .block();

        // Then: language should be stored as "en-US" and version as 7
        assertThat(entries)
            .isNotNull()
            .hasSize(2)
            .containsExactlyInAnyOrder(ConfigurationEntry.of(EntryIdentifier.LANGUAGE_IDENTIFIER, TextNode.valueOf("en")),
                ConfigurationEntry.of(TWP_SETTINGS_VERSION_IDENTIFIER, LongNode.valueOf(version)));
    }

    @Test
    void updatingAliceShouldNotAffectBob() {
        // Given
        Username alice = Username.of("alice@domain.tld");
        Username bob = Username.of("bob@domain.tld");

        openPaaSUserDAO.add(alice).block();
        openPaaSUserDAO.add(bob).block();

        // Update Alice only
        testee.updateSettings(new TWPCommonSettingsMessage("src", "nick", "req1", System.currentTimeMillis(), 1L,
            new TWPCommonSettingsMessage.Payload(alice.asString(), Optional.of("en"), Optional.empty()))).block();

        // Verify Alice updated
        List<ConfigurationEntry> aliceEntries = userConfigurationDAO
            .retrieveConfiguration(sessionProvider.createSession(alice))
            .collectList()
            .block();

        assertThat(aliceEntries)
            .hasSize(2);

        // Verify Bob remains empty
        List<ConfigurationEntry> bobEntries = userConfigurationDAO
            .retrieveConfiguration(sessionProvider.createSession(bob))
            .collectList()
            .block();

        assertThat(bobEntries).isEmpty();
    }

    @Test
    void shouldUpdateLanguageWithoutAffectingExistingSettings() {
        // Given: existing timezone + existing language + version
        ConfigurationEntry timezone = ConfigurationEntry.of(TIMEZONE_IDENTIFIER, TextNode.valueOf("Asia/Ho_Chi_Minh"));
        ConfigurationEntry language = ConfigurationEntry.of(EntryIdentifier.LANGUAGE_IDENTIFIER, TextNode.valueOf("fr"));
        ConfigurationEntry version = ConfigurationEntry.of(TWP_SETTINGS_VERSION_IDENTIFIER, LongNode.valueOf(1));

        userConfigurationDAO.persistConfiguration(Set.of(timezone, language, version), sessionProvider.createSession(USER)).block();

        // When: update language to "en"
        testee.updateSettings(newMessage(2, "en")).block();

        // Then: timezone MUST remain unchanged
        List<ConfigurationEntry> entries = userConfigurationDAO
            .retrieveConfiguration(sessionProvider.createSession(USER))
            .collectList()
            .block();

        assertThat(entries)
            .hasSize(3)
            .containsExactlyInAnyOrder(timezone,
                ConfigurationEntry.of(EntryIdentifier.LANGUAGE_IDENTIFIER, TextNode.valueOf("en")),
                ConfigurationEntry.of(TWP_SETTINGS_VERSION_IDENTIFIER, LongNode.valueOf(2)));
    }

    @Test
    void shouldAddLanguageWithoutAffectingExistingSettings() {
        // Given: user has unrelated setting (timezone), but NO language setting yet
        ConfigurationEntry timezone = ConfigurationEntry.of(TIMEZONE_IDENTIFIER, TextNode.valueOf("Asia/Ho_Chi_Minh"));

        userConfigurationDAO.persistConfiguration(Set.of(timezone), sessionProvider.createSession(USER)).block();

        // When: update language to "en" with version 2
        testee.updateSettings(newMessage(2, "en")).block();

        // Then: timezone MUST remain unchanged, and language + version added
        List<ConfigurationEntry> entries = userConfigurationDAO
            .retrieveConfiguration(sessionProvider.createSession(USER))
            .collectList()
            .block();

        assertThat(entries)
            .hasSize(3)
            .containsExactlyInAnyOrder(timezone,
                ConfigurationEntry.of(EntryIdentifier.LANGUAGE_IDENTIFIER, TextNode.valueOf("en")),
                ConfigurationEntry.of(TWP_SETTINGS_VERSION_IDENTIFIER, LongNode.valueOf(2)));
    }

    @Test
    void shouldReimportDisplayNameFromResolverUponSettingsMessage() {
        // Given: the resolver (LDAP in production) now reports a renamed handle
        userContactResolver.register(USER, new UserNames("Tung", "Tran"));

        // When: a settings message is received
        testee.updateSettings(newMessage(2, "en")).block();

        // Then: the registered user display name is updated
        OpenPaaSUser user = openPaaSUserDAO.retrieve(USER).block();
        assertThat(user.firstname()).isEqualTo("Tung");
        assertThat(user.lastname()).isEqualTo("Tran");
    }

    @Test
    void shouldReimportDisplayNameEvenWhenPayloadHasNoLanguage() {
        // Given
        userContactResolver.register(USER, new UserNames("Tung", "Tran"));
        TWPCommonSettingsMessage message = new TWPCommonSettingsMessage("source", "nick", "req-1",
            System.currentTimeMillis(), 10L, new TWPCommonSettingsMessage.Payload(USER.asString(), Optional.empty(), Optional.empty()));

        // When
        testee.updateSettings(message).block();

        // Then
        OpenPaaSUser user = openPaaSUserDAO.retrieve(USER).block();
        assertThat(user.firstname()).isEqualTo("Tung");
        assertThat(user.lastname()).isEqualTo("Tran");
    }

    @Test
    void shouldNotChangeDisplayNameWhenResolverHasNoName() {
        // Given: user already has a display name and the resolver returns nothing
        openPaaSUserDAO.update(openPaaSUserDAO.retrieve(USER).block().id(), USER, "Tung", "Tran").block();

        // When
        testee.updateSettings(newMessage(2, "en")).block();

        // Then: display name is left untouched
        OpenPaaSUser user = openPaaSUserDAO.retrieve(USER).block();
        assertThat(user.firstname()).isEqualTo("Tung");
        assertThat(user.lastname()).isEqualTo("Tran");
    }

    @Test
    void shouldPersistSettingsAndKeepDisplayNameWhenDirectoryFails() {
        // Given a user with a display name, and a directory failing to resolve that user
        openPaaSUserDAO.update(openPaaSUserDAO.retrieve(USER).block().id(), USER, "Tung", "Tran").block();
        userContactResolver.fail(new RuntimeException("LDAP is down"));

        // When a settings message of that user is received
        testee.updateSettings(newMessage(2, "en")).block();

        // Then the settings are persisted
        assertThat(userConfigurationDAO.retrieveConfiguration(sessionProvider.createSession(USER)).collectList().block())
            .containsExactlyInAnyOrder(ConfigurationEntry.of(EntryIdentifier.LANGUAGE_IDENTIFIER, TextNode.valueOf("en")),
                ConfigurationEntry.of(TWP_SETTINGS_VERSION_IDENTIFIER, LongNode.valueOf(2)));

        // And the display name is left untouched
        OpenPaaSUser user = openPaaSUserDAO.retrieve(USER).block();
        assertThat(user.firstname()).isEqualTo("Tung");
        assertThat(user.lastname()).isEqualTo("Tran");
    }

    @ParameterizedTest
    @ValueSource(strings = {"dark", "light", "auto", "unknown-theme"})
    void shouldStoreThemeAsIs(String theme) {
        testee.updateSettings(newMessage(2, "en", theme)).block();

        List<ConfigurationEntry> entries = userConfigurationDAO
            .retrieveConfiguration(sessionProvider.createSession(USER))
            .collectList()
            .block();

        assertThat(entries)
            .containsExactlyInAnyOrder(ConfigurationEntry.of(EntryIdentifier.LANGUAGE_IDENTIFIER, TextNode.valueOf("en")),
                ConfigurationEntry.of(THEME_IDENTIFIER, TextNode.valueOf(theme)),
                ConfigurationEntry.of(TWP_SETTINGS_VERSION_IDENTIFIER, LongNode.valueOf(2)));
    }

    @Test
    void shouldUpdateThemeWhenPayloadHasNoLanguage() {
        ConfigurationEntry existingLanguage = ConfigurationEntry.of(EntryIdentifier.LANGUAGE_IDENTIFIER, TextNode.valueOf("fr"));
        ConfigurationEntry existingVersion = ConfigurationEntry.of(TWP_SETTINGS_VERSION_IDENTIFIER, LongNode.valueOf(1));
        userConfigurationDAO.persistConfiguration(Set.of(existingLanguage, existingVersion), sessionProvider.createSession(USER)).block();

        testee.updateSettings(newMessage(2, null, "dark")).block();

        List<ConfigurationEntry> entries = userConfigurationDAO
            .retrieveConfiguration(sessionProvider.createSession(USER))
            .collectList()
            .block();

        assertThat(entries)
            .containsExactlyInAnyOrder(existingLanguage,
                ConfigurationEntry.of(THEME_IDENTIFIER, TextNode.valueOf("dark")),
                ConfigurationEntry.of(TWP_SETTINGS_VERSION_IDENTIFIER, LongNode.valueOf(2)));
    }

    @Test
    void shouldLeaveStoredThemeUntouchedWhenPayloadHasNoTheme() {
        ConfigurationEntry existingTheme = ConfigurationEntry.of(THEME_IDENTIFIER, TextNode.valueOf("dark"));
        ConfigurationEntry existingVersion = ConfigurationEntry.of(TWP_SETTINGS_VERSION_IDENTIFIER, LongNode.valueOf(1));
        userConfigurationDAO.persistConfiguration(Set.of(existingTheme, existingVersion), sessionProvider.createSession(USER)).block();

        testee.updateSettings(newMessage(2, "en")).block();

        List<ConfigurationEntry> entries = userConfigurationDAO
            .retrieveConfiguration(sessionProvider.createSession(USER))
            .collectList()
            .block();

        assertThat(entries)
            .containsExactlyInAnyOrder(existingTheme,
                ConfigurationEntry.of(EntryIdentifier.LANGUAGE_IDENTIFIER, TextNode.valueOf("en")),
                ConfigurationEntry.of(TWP_SETTINGS_VERSION_IDENTIFIER, LongNode.valueOf(2)));
    }

    @ParameterizedTest
    @ValueSource(longs = {2, 1})
    void shouldSkipThemeUpdateWhenIncomingVersionIsNotHigher(long version) {
        ConfigurationEntry existingTheme = ConfigurationEntry.of(THEME_IDENTIFIER, TextNode.valueOf("light"));
        ConfigurationEntry existingVersion = ConfigurationEntry.of(TWP_SETTINGS_VERSION_IDENTIFIER, LongNode.valueOf(2));
        userConfigurationDAO.persistConfiguration(Set.of(existingTheme, existingVersion), sessionProvider.createSession(USER)).block();

        testee.updateSettings(newMessage(version, null, "dark")).block();

        List<ConfigurationEntry> entries = userConfigurationDAO
            .retrieveConfiguration(sessionProvider.createSession(USER))
            .collectList()
            .block();

        assertThat(entries)
            .containsExactlyInAnyOrder(existingTheme, existingVersion);
    }

    private TWPCommonSettingsMessage newMessage(long version, String language) {
        return newMessage(version, language, null);
    }

    private TWPCommonSettingsMessage newMessage(long version, String language, String theme) {
        return new TWPCommonSettingsMessage("source", "nick", "req-1",
            System.currentTimeMillis(), version,
            new TWPCommonSettingsMessage.Payload(USER.asString(), Optional.ofNullable(language), Optional.ofNullable(theme)));
    }
}