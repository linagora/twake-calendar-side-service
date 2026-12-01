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

package com.linagora.calendar.webadmin.service;

import static com.linagora.calendar.dav.SabreDavProvisioningService.DATABASE;
import static com.linagora.calendar.storage.TestFixture.TECHNICAL_TOKEN_SERVICE_TESTING;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.AssertionsForInterfaceTypes.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.anyBoolean;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import javax.net.ssl.SSLException;

import org.apache.commons.configuration2.MapConfiguration;
import org.apache.james.core.Domain;
import org.apache.james.core.MailAddress;
import org.apache.james.core.Username;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.github.fge.lambdas.Throwing;
import com.linagora.calendar.dav.AddressBookContact;
import com.linagora.calendar.dav.CardDavClient;
import com.linagora.calendar.dav.SabreDavExtension;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.DomainSettings;
import com.linagora.calendar.storage.DomainSettingsResolver;
import com.linagora.calendar.storage.OpenPaaSDomain;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.UserSearchMode;
import com.linagora.calendar.storage.ldap.LdapDomainMemberProvider;
import com.linagora.calendar.storage.ldap.LdapFilter;
import com.linagora.calendar.storage.ldap.LdapUser;
import com.linagora.calendar.storage.ldap.LdapUserContactMapper;
import com.linagora.calendar.storage.ldap.LdapVCardPropertiesConfiguration;
import com.linagora.calendar.storage.mongodb.MongoDBDomainSettingsDAO;
import com.linagora.calendar.storage.mongodb.MongoDBOpenPaaSDomainDAO;
import com.linagora.calendar.webadmin.service.DavDomainMemberUpdateApplier.ContactUpdateContext;
import com.linagora.calendar.webadmin.service.DavDomainMemberUpdateApplier.UpdateResult;
import com.mongodb.reactivestreams.client.MongoClients;

import reactor.core.publisher.Flux;

public class LdapToDavDomainMembersSyncServiceTest {

    @RegisterExtension
    static SabreDavExtension sabreDavExtension = SabreDavExtension.shared();


    private LdapToDavDomainMembersSyncService testee;
    private LdapDomainMemberProvider ldapDomainMemberProvider;
    private CardDavClient cardDavClient;
    private MongoDBDomainSettingsDAO domainSettingsDAO;
    private static MongoDBOpenPaaSDomainDAO mongoDBOpenPaaSDomainDAO;
    private OpenPaaSDomain openPaaSDomain;

    @BeforeAll
    static void setUp() {
        mongoDBOpenPaaSDomainDAO = Optional.of(MongoClients.create(sabreDavExtension.dockerSabreDavSetup().getMongoDbIpAddress().toString()))
            .map(mongoClient -> mongoClient.getDatabase(DATABASE))
            .map(MongoDBOpenPaaSDomainDAO::new)
            .get();
    }

    @BeforeEach
    void setup() throws SSLException {
        CardDavClient cardDavClientActual = new CardDavClient(sabreDavExtension.dockerSabreDavSetup().davConfiguration(), TECHNICAL_TOKEN_SERVICE_TESTING);
        cardDavClient = spy(cardDavClientActual);

        ldapDomainMemberProvider = mock(LdapDomainMemberProvider.class);
        domainSettingsDAO = new MongoDBDomainSettingsDAO(sabreDavExtension.dockerSabreDavSetup().getMongoDB());
        testee = new LdapToDavDomainMembersSyncService(ldapDomainMemberProvider, cardDavClient,
            new LdapUserContactMapper(LdapVCardPropertiesConfiguration.EMPTY),
            new DomainSettingsResolver(domainSettingsDAO, Set.of(), Set.of(), new MapConfiguration(Map.of())));
        openPaaSDomain = createNewDomainMemberAddressBook();
    }

    private OpenPaaSDomain createNewDomainMemberAddressBook() {
        OpenPaaSDomain newDomain = mongoDBOpenPaaSDomainDAO.add(Domain.of("new-domain" + UUID.randomUUID() + ".tld")).block();
        cardDavClient.createDomainMembersAddressBook(newDomain.id()).block();
        return newDomain;
    }

    @ParameterizedTest
    @EnumSource(UserSearchMode.class)
    void shouldCreateDavContactWhenItDoesNotExist(UserSearchMode mode) {
        domainSettingsDAO.save(openPaaSDomain.domain(), DomainSettings.builder().userSearchMode(mode).build()).block();
        LdapUser ldap = ldapMember("uid123", "user1@example.com", "Nguyen", "Van A", "Nguyen Van A", "123");
        when(ldapDomainMemberProvider.domainMembers(openPaaSDomain.domain()))
            .thenReturn(Flux.just(ldap));

        UpdateResult updateResult = testee.syncDomainMembers(openPaaSDomain, new ContactUpdateContext()).block();

        assertThat(updateResult.addedCount()).isEqualTo(1);
        assertThat(listContactDomainMembersAsVcard(openPaaSDomain))
            .containsIgnoringNewLines("""
                UID:uid123
                FN:Nguyen Van A
                N:Nguyen;Van A;;;
                EMAIL:user1@example.com
                TEL;TYPE=work:123""".trim());
    }

    @Test
    void shouldSynchronizeExistingCardsWhenUserSearchIsDisabled() {
        LdapUser member = ldapMember("uid123", "user1@example.com", "Nguyen", "Van A", "Nguyen Van A", "123");
        LdapUser removed = ldapMember("uid456", "removed@example.com", "Le", "B", "Le B", "456");
        preloadDavData(member, removed);
        cardDavClient.updateDomainMembersAcl(openPaaSDomain.id(), false).block();
        OpenPaaSUser reader = sabreDavExtension.dockerSabreDavSetup().getOpenPaaSProvisioningService()
            .createUser(Username.of("reader@" + openPaaSDomain.domain().asString())).block();
        domainSettingsDAO.save(openPaaSDomain.domain(), DomainSettings.builder().userSearchMode(UserSearchMode.DISABLED).build()).block();
        LdapUser updated = ldapMember("uid123", "user1@example.com", "Nguyen", "Van A", "Nguyen Van A", "999");
        LdapUser added = ldapMember("uid789", "new@example.com", "Tran", "C", "Tran C", "789");
        when(ldapDomainMemberProvider.domainMembers(openPaaSDomain.domain())).thenReturn(Flux.just(updated, added));

        UpdateResult result = testee.syncDomainMembers(openPaaSDomain, new ContactUpdateContext()).block();

        assertThat(result.addedCount()).isEqualTo(1);
        assertThat(result.updatedCount()).isEqualTo(1);
        assertThat(result.deletedCount()).isEqualTo(1);
        assertThat(result.hasFailures()).isFalse();
        assertThat(listContactDomainMembersAsVcard(openPaaSDomain))
            .contains("UID:uid123", "TEL;TYPE=work:999", "UID:uid789")
            .doesNotContain("UID:uid456");
        AddressBookURL book = new AddressBookURL(openPaaSDomain.id(), CardDavClient.DOMAIN_MEMBERS_ADDRESS_BOOK_ID);
        assertThatThrownBy(() -> cardDavClient.exportContact(reader.username(), book).block()).hasMessageContaining("403");
    }

    @ParameterizedTest
    @CsvSource({"LIMITED,false", "LIMITED,true", "DISABLED,false", "DISABLED,true"})
    void shouldCreateRestrictedBookWhenUserSearchIsRestricted(UserSearchMode mode, boolean configuredFallback) {
        OpenPaaSDomain domain = mongoDBOpenPaaSDomainDAO.add(Domain.of("limited-" + UUID.randomUUID() + ".tld")).block();
        OpenPaaSUser member = sabreDavExtension.dockerSabreDavSetup().getOpenPaaSProvisioningService()
            .createUser(Username.of("member@" + domain.domain().asString())).block();
        if (configuredFallback) {
            testee = new LdapToDavDomainMembersSyncService(ldapDomainMemberProvider, cardDavClient,
                new LdapUserContactMapper(LdapVCardPropertiesConfiguration.EMPTY),
                new DomainSettingsResolver(domainSettingsDAO,
                    mode == UserSearchMode.DISABLED ? Set.of(domain.domain()) : Set.of(),
                    mode == UserSearchMode.LIMITED ? Set.of(domain.domain()) : Set.of(), new MapConfiguration(Map.of())));
        } else {
            domainSettingsDAO.save(domain.domain(), DomainSettings.builder().userSearchMode(mode).build()).block();
        }
        when(ldapDomainMemberProvider.domainMembers(domain.domain()))
            .thenReturn(Flux.just(ldapMember("uid123", "member@" + domain.domain().asString(), "Member", "Name", "Member Name", "123")));

        UpdateResult result = testee.syncDomainMembers(domain, new ContactUpdateContext()).block();

        assertThat(result.addedCount()).isEqualTo(1);
        assertThat(result.hasFailures()).isFalse();
        assertThat(listContactDomainMembersAsVcard(domain)).contains("UID:uid123");
        AddressBookURL book = new AddressBookURL(domain.id(), CardDavClient.DOMAIN_MEMBERS_ADDRESS_BOOK_ID);
        Username memberUsername = member.username();
        assertThatThrownBy(() -> cardDavClient.exportContact(memberUsername, book).block()).hasMessageContaining("403");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "(uid=uid123)"})
    void shouldSyncWithOptionalFilterWhenUserSearchIsDisabled(String filter) {
        OpenPaaSDomain domain = mongoDBOpenPaaSDomainDAO.add(Domain.of("no-book-" + UUID.randomUUID() + ".tld")).block();
        domainSettingsDAO.save(domain.domain(), DomainSettings.builder().userSearchMode(UserSearchMode.DISABLED).build()).block();
        Optional<LdapFilter> ldapFilter = filter.isEmpty() ? Optional.empty() : Optional.of(LdapFilter.of(filter));
        LdapUser member = ldapMember("uid123", "user1@example.com", "Member", "Name", "Member Name", "123");
        if (ldapFilter.isPresent()) {
            when(ldapDomainMemberProvider.domainMembers(domain.domain(), ldapFilter)).thenReturn(Flux.just(member));
        } else {
            when(ldapDomainMemberProvider.domainMembers(domain.domain())).thenReturn(Flux.just(member));
        }

        UpdateResult result = testee.syncDomainMembers(domain, new ContactUpdateContext(), ldapFilter).block();

        assertThat(result.addedCount()).isEqualTo(1);
        assertThat(result.hasFailures()).isFalse();
        assertThat(cardDavClient.listDomainAddressBookUrls(domain.id(), CardDavClient.MirrorAddressBooks.EXCLUDE).collectList().block())
            .contains(new AddressBookURL(domain.id(), CardDavClient.DOMAIN_MEMBERS_ADDRESS_BOOK_ID));
    }

    @Test
    void shouldCreateDavContactWithDecentNamesWhenLdapGivenNameAndDisplayNameAreMissing() {
        // Given an LDAP member without givenName and displayName but with cn and sn
        LdapUser ldap = LdapUser.builder()
            .uid("james-user2")
            .cn("James User2")
            .sn("User2")
            .mail(Throwing.supplier(() -> new MailAddress("james-user2@james.org")).get())
            .telephoneNumber("123")
            .build();
        when(ldapDomainMemberProvider.domainMembers(openPaaSDomain.domain()))
            .thenReturn(Flux.just(ldap));

        // When syncing domain members from LDAP to the CardDAV address book
        UpdateResult updateResult = testee.syncDomainMembers(openPaaSDomain, new ContactUpdateContext()).block();

        // Then the exported vCard has a readable FN from cn and a structured N with givenName extracted from cn
        assertThat(updateResult.addedCount()).isEqualTo(1);
        assertThat(listContactDomainMembersAsVcard(openPaaSDomain))
            .containsIgnoringNewLines("""
                UID:james-user2
                FN:James User2
                N:User2;James;;;
                EMAIL:james-user2@james.org
                TEL;TYPE=work:123""".trim());
    }

    @Test
    void shouldCreateDavContactWithEmailFormattedNameWhenLdapNameFieldsAreMissing() {
        // Given an LDAP member without givenName, displayName, cn and sn but with mail
        LdapUser ldap = LdapUser.builder()
            .uid("no-name-user")
            .mail(Throwing.supplier(() -> new MailAddress("no-name-user@james.org")).get())
            .telephoneNumber("123")
            .build();
        when(ldapDomainMemberProvider.domainMembers(openPaaSDomain.domain()))
            .thenReturn(Flux.just(ldap));

        // When syncing domain members from LDAP to the CardDAV address book
        UpdateResult updateResult = testee.syncDomainMembers(openPaaSDomain, new ContactUpdateContext()).block();

        // Then the exported vCard has a readable FN from email without inventing a structured name
        assertThat(updateResult.addedCount()).isEqualTo(1);
        assertThat(listContactDomainMembersAsVcard(openPaaSDomain))
            .containsIgnoringNewLines("""
                UID:no-name-user
                FN:no-name-user@james.org
                EMAIL:no-name-user@james.org
                TEL;TYPE=work:123""".trim());
    }

    static Stream<Arguments> ldapSample() {
        LdapUser fullFields = LdapUser.builder()
            .uid(UUID.randomUUID().toString())
            .cn("cn1")
            .sn("sn1")
            .givenName("givenName2")
            .mail(Throwing.supplier(() -> new MailAddress("mail@domain.tld")).get())
            .telephoneNumber("123")
            .displayName("full name")
            .build();

        LdapUser absentDisplayName = LdapUser.builder()
            .uid(UUID.randomUUID().toString())
            .cn("cn1")
            .sn("sn1")
            .givenName("givenName2")
            .mail(Throwing.supplier(() -> new MailAddress("mail@domain.tld")).get())
            .telephoneNumber("123")
            .build();

        LdapUser absentGivenName = LdapUser.builder()
            .uid(UUID.randomUUID().toString())
            .cn("cn1")
            .sn("sn1")
            .mail(Throwing.supplier(() -> new MailAddress("mail@domain.tld")).get())
            .telephoneNumber("123")
            .displayName("full name")
            .build();

        LdapUser absentGivenNameAndDisplayName = LdapUser.builder()
            .uid(UUID.randomUUID().toString())
            .cn("cn1")
            .sn("sn1")
            .mail(Throwing.supplier(() -> new MailAddress("mail@domain.tld")).get())
            .telephoneNumber("123")
            .build();

        LdapUser absentTelephone = LdapUser.builder()
            .uid(UUID.randomUUID().toString())
            .cn("cn1")
            .sn("sn1")
            .givenName("givenName2")
            .mail(Throwing.supplier(() -> new MailAddress("mail@domain.tld")).get())
            .displayName("full name")
            .build();

        return Stream.of(
            Arguments.of(fullFields, "full fields"),
            Arguments.of(absentDisplayName, "absent display name"),
            Arguments.of(absentGivenName, "absent given name"),
            Arguments.of(absentGivenNameAndDisplayName, "absent given name and display name"),
            Arguments.of(absentTelephone, "absent telephone number"));
    }

    @ParameterizedTest(name = "{index} => {1}")
    @MethodSource("ldapSample")
    void shouldNotUpdateDavWhenLdapDataIsUnchanged(LdapUser ldap, String ignored) {
        preloadDavData(ldap);

        UpdateResult updateResult = testee.syncDomainMembers(openPaaSDomain, new ContactUpdateContext()).block();

        // Assert no changes in the second sync
        assertSoftly(softly -> {
            softly.assertThat(updateResult.addedCount()).isEqualTo(0);
            softly.assertThat(updateResult.updatedCount()).isEqualTo(0);
            softly.assertThat(updateResult.hasFailures()).isFalse();
        });

        verify(cardDavClient, never()).upsertContactDomainMembers(any(), any(), any(), anyBoolean());
        verify(cardDavClient, never()).deleteContactDomainMembers(any(), any());
    }

    @Test
    void shouldUpdateDavWhenLdapDataIsChanged() {
        LdapUser initial = ldapMember("uid123", "user1@example.com", "Nguyen", "Van A", "Nguyen Van A", "123");
        preloadDavData(initial);

        // Change the telephone number
        LdapUser updated = ldapMember("uid123", "user1@example.com", "Nguyen", "Van A", "Nguyen Van A", "456");
        when(ldapDomainMemberProvider.domainMembers(openPaaSDomain.domain()))
            .thenReturn(Flux.just(updated));
        UpdateResult result = testee.syncDomainMembers(openPaaSDomain, new ContactUpdateContext()).block();

        assertThat(result.updatedCount()).isEqualTo(1);

        assertThat(listContactDomainMembersAsVcard(openPaaSDomain))
            .containsIgnoringNewLines("""
                EMAIL:user1@example.com
                TEL;TYPE=work:456""".trim())
            .doesNotContain("TEL;TYPE=work:123");
    }

    @Test
    void shouldDeleteDavContactWhenLdapNoLongerContainsIt() {
        LdapUser member = ldapMember("uid123", "user1@example.com", "Nguyen", "Van A", "Nguyen Van A", "123");
        preloadDavData(member);

        when(ldapDomainMemberProvider.domainMembers(openPaaSDomain.domain()))
            .thenReturn(Flux.empty());
        UpdateResult result = testee.syncDomainMembers(openPaaSDomain, new ContactUpdateContext()).block();

        assertThat(result.deletedCount()).isEqualTo(1);
        verify(cardDavClient).deleteContactDomainMembers(eq(openPaaSDomain.id()), any());

        assertThat(listContactDomainMembersAsVcard(openPaaSDomain))
            .doesNotContain("user1@example.com");
    }

    @Test
    void shouldHandleAddUpdateDeleteAndNoOpOnSecondSync() {
        // Step 1: Preload existing DAV contacts
        LdapUser existing1 = ldapMember("uid1", "a@example.com", "Nguyen", "Van A", "Nguyen Van A", "111");
        LdapUser existing2 = ldapMember("uid2", "b@example.com", "Le", "Thi B", "Le Thi B", "222");
        LdapUser existing3 = ldapMember("uid99", "toremove@example.com", "Le", "Thi B", "Le Thi B", "999");
        preloadDavData(existing1, existing2, existing3);

        // Step 2: Prepare LDAP state with 2 new, 2 updated, and 1 retained (existing1, existing2 modified)
        LdapUser updated1 = ldapMember("uid1", "a@example.com", "Nguyen", "Van A", "Nguyen Van A", "999");
        LdapUser updated2 = ldapMember("uid2", "b@example.com", "Le", "Thi B", "Le Thi B", "888");
        LdapUser added1 = ldapMember("uid3", "c@example.com", "Tran", "C", "Tran C", "333");
        LdapUser added2 = ldapMember("uid4", "d@example.com", "Pham", "D", "Pham D", "444");

        when(ldapDomainMemberProvider.domainMembers(openPaaSDomain.domain()))
            .thenReturn(Flux.just(updated1, updated2, added1, added2));

        // Step 3: First sync — expect 2 add, 2 update, 1 delete
        UpdateResult firstResult = testee.syncDomainMembers(openPaaSDomain, new ContactUpdateContext()).block();
        assertSoftly(softly -> {
            softly.assertThat(firstResult.addedCount()).isEqualTo(2);
            softly.assertThat(firstResult.updatedCount()).isEqualTo(2);
            softly.assertThat(firstResult.deletedCount()).isEqualTo(1);
            softly.assertThat(firstResult.hasFailures()).isFalse();
        });

        // Step 4: Second sync — no changes expected
        clearInvocations(cardDavClient);
        UpdateResult secondResult = testee.syncDomainMembers(openPaaSDomain, new ContactUpdateContext()).block();

        assertSoftly(softly -> {
            softly.assertThat(secondResult.addedCount()).isEqualTo(0);
            softly.assertThat(secondResult.updatedCount()).isEqualTo(0);
            softly.assertThat(secondResult.deletedCount()).isEqualTo(0);
            softly.assertThat(secondResult.hasFailures()).isFalse();
        });

        verify(cardDavClient, never()).upsertContactDomainMembers(any(), any(), any(), anyBoolean());
        verify(cardDavClient, never()).deleteContactDomainMembers(any(), any());

        List<AddressBookContact> latestDomainMembersContact = cardDavClient.listContactDomainMembers(openPaaSDomain.id())
            .map(AddressBookContact::parse)
            .block();

        assertThat(latestDomainMembersContact)
            .containsExactlyInAnyOrder(
                AddressBookContact.builder()
                    .uid("uid1")
                    .familyName("Nguyen")
                    .givenName("Van A")
                    .displayName("Nguyen Van A")
                    .mail("a@example.com")
                    .telephoneNumber("999")
                    .build(),
                AddressBookContact.builder()
                    .uid("uid2")
                    .familyName("Le")
                    .givenName("Thi B")
                    .displayName("Le Thi B")
                    .mail("b@example.com")
                    .telephoneNumber("888")
                    .build(),
                AddressBookContact.builder()
                    .uid("uid3")
                    .familyName("Tran")
                    .givenName("C")
                    .displayName("Tran C")
                    .mail("c@example.com")
                    .telephoneNumber("333")
                    .build(),
                AddressBookContact.builder()
                    .uid("uid4")
                    .familyName("Pham")
                    .givenName("D")
                    .displayName("Pham D")
                    .mail("d@example.com")
                    .telephoneNumber("444")
                    .build());
    }

    private LdapUser ldapMember(String uid, String mail, String sn, String givenName, String displayName, String tel) {
        return LdapUser.builder()
            .uid(uid)
            .cn(displayName)
            .sn(sn)
            .givenName(givenName)
            .mail(Throwing.supplier(() -> new MailAddress(mail)).get())
            .telephoneNumber(tel)
            .displayName(displayName)
            .build();
    }

    private String listContactDomainMembersAsVcard(OpenPaaSDomain domain) {
        return cardDavClient.listContactDomainMembers(domain.id())
            .blockOptional()
            .map(bytes -> new String(bytes, StandardCharsets.UTF_8))
            .orElse("");
    }

    private void preloadDavData(LdapUser... members) {
        when(ldapDomainMemberProvider.domainMembers(openPaaSDomain.domain()))
            .thenReturn(Flux.fromArray(members));
        testee.syncDomainMembers(openPaaSDomain, new ContactUpdateContext()).block();
        clearInvocations(cardDavClient); // Reset interaction tracking
    }


}
