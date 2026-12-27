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

package com.linagora.calendar.restapi.routes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.apache.james.core.Username;
import org.apache.james.jmap.http.Authenticator;
import org.apache.james.mailbox.MailboxSession;
import org.apache.james.metrics.tests.RecordingMetricFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.node.TextNode;
import com.google.common.collect.ImmutableTable;
import com.linagora.calendar.storage.configuration.ConfigurationEntry;
import com.linagora.calendar.storage.configuration.EntryIdentifier;
import com.linagora.calendar.storage.configuration.UserConfigurationDAO;
import com.linagora.calendar.storage.configuration.resolver.ConfigurationDocument;
import com.linagora.calendar.storage.configuration.resolver.ConfigurationResolver;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.http.HttpMethod;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.netty.DisposableServer;
import reactor.netty.http.client.HttpClient;
import reactor.netty.http.server.HttpServer;

class UserSettingsLimitTest {
    private static final UserSettingsConfiguration LIMIT_OF_3 = new UserSettingsConfiguration(3);

    private static class StoredSettings implements UserConfigurationDAO {
        private Set<ConfigurationEntry> entries = Set.of();

        @Override
        public Mono<Void> persistConfiguration(Set<ConfigurationEntry> configurationEntries, MailboxSession userSession) {
            return Mono.fromRunnable(() -> entries = configurationEntries);
        }

        @Override
        public Flux<ConfigurationEntry> retrieveConfiguration(MailboxSession mailboxSession) {
            return Flux.defer(() -> Flux.fromIterable(entries));
        }

        @Override
        public Mono<Void> delete(Username username) {
            return Mono.fromRunnable(() -> entries = Set.of());
        }

        void store(String... assignments) {
            entries = Arrays.stream(assignments)
                .map(assignment -> assignment.split("="))
                .map(pair -> ConfigurationEntry.of("core", pair[0], TextNode.valueOf(pair[1])))
                .collect(Collectors.toSet());
        }

        Stream<String> stored() {
            return entries.stream()
                .map(entry -> entry.configurationKey().value() + "=" + entry.node().textValue());
        }
    }

    private Set<EntryIdentifier> readOnly = Set.of();
    private StoredSettings settings;
    private MailboxSession session;
    private DisposableServer server;

    @BeforeEach
    void setUp() {
        settings = new StoredSettings();
        session = mock(MailboxSession.class);
        when(session.getUser()).thenReturn(Username.of("user@domain.tld"));
    }

    @AfterEach
    void tearDown() {
        server.disposeNow();
    }

    @Test
    void patchShouldAcceptAsManyStoredSettingsAsTheLimit() {
        settings.store("a=1", "b=1");
        start(patchRoute(LIMIT_OF_3));

        assertThat(save("b=2", "c=2")).isEqualTo(204);

        assertThat(settings.stored()).containsExactlyInAnyOrder("a=1", "b=2", "c=2");
    }

    @Test
    void patchShouldStoreNothingWhenTheMergedSettingsExceedTheLimit() {
        settings.store("a=1", "b=1");
        start(patchRoute(LIMIT_OF_3));

        assertThat(save("a=2", "c=2", "d=2")).isEqualTo(400);

        assertThat(settings.stored()).containsExactlyInAnyOrder("a=1", "b=1");
    }

    @Test
    void patchShouldOnlyUpdateTheSettingsOfAUserBeyondTheLimit() {
        settings.store("a=1", "b=1", "c=1", "d=1");
        start(patchRoute(LIMIT_OF_3));

        assertThat(save("a=2")).isEqualTo(204);
        assertThat(save("a=3", "e=3")).isEqualTo(400);

        assertThat(settings.stored()).containsExactlyInAnyOrder("a=2", "b=1", "c=1", "d=1");
    }

    @Test
    void patchShouldAcceptAnyCountWhenDisabled() {
        start(patchRoute(new UserSettingsConfiguration(UserSettingsConfiguration.UNLIMITED)));

        assertThat(save(assignments(600))).isEqualTo(204);

        assertThat(settings.stored()).hasSize(600);
    }

    @Test
    void putShouldAcceptAsManySettingsAsTheLimit() {
        start(putRoute(LIMIT_OF_3));

        assertThat(save("a=1", "b=1", "c=1", "c=2")).isEqualTo(204);

        assertThat(settings.stored()).containsExactlyInAnyOrder("a=1", "b=1", "c=2");
    }

    @Test
    void putShouldStoreNothingBeyondTheLimit() {
        settings.store("a=1");
        start(putRoute(LIMIT_OF_3));

        assertThat(save("a=2", "b=2", "c=2", "d=2")).isEqualTo(400);

        assertThat(settings.stored()).containsExactly("a=1");
    }

    @Test
    void putShouldLetAUserBeyondTheLimitReduceItsSettings() {
        settings.store("a=1", "b=1", "c=1", "d=1", "e=1");
        start(putRoute(LIMIT_OF_3));

        assertThat(save("a=2", "b=2", "c=2", "d=2")).isEqualTo(204);

        assertThat(settings.stored()).containsExactlyInAnyOrder("a=2", "b=2", "c=2", "d=2");
    }

    @Test
    void putShouldRefuseToWriteReadOnlySettings() {
        readOnly = Set.of(EntryIdentifier.LANGUAGE_IDENTIFIER);
        settings.store("a=1", "language=fr", "language_version=7");
        start(putRoute(new UserSettingsConfiguration(UserSettingsConfiguration.UNLIMITED)));

        assertThat(save("a=2", "language=en")).isEqualTo(400);
        assertThat(save("a=2", "language_version=8")).isEqualTo(400);

        assertThat(settings.stored()).containsExactlyInAnyOrder("a=1", "language=fr", "language_version=7");
    }

    @Test
    void putShouldKeepReadOnlySettingsLeftOutOrSentBack() {
        readOnly = Set.of(EntryIdentifier.LANGUAGE_IDENTIFIER);
        settings.store("a=1", "b=1", "language=fr", "language_version=7");
        start(putRoute(new UserSettingsConfiguration(UserSettingsConfiguration.UNLIMITED)));

        assertThat(save("a=2", "language=fr")).isEqualTo(204);

        assertThat(settings.stored()).containsExactlyInAnyOrder("a=2", "language=fr", "language_version=7");
    }

    @Test
    void putShouldIgnoreReadOnlySettingsThatAreNotStored() {
        readOnly = Set.of(EntryIdentifier.LANGUAGE_IDENTIFIER);
        settings.store("a=1");
        start(putRoute(new UserSettingsConfiguration(UserSettingsConfiguration.UNLIMITED)));

        assertThat(save("a=2", "language=en", "language_version=8")).isEqualTo(204);

        assertThat(settings.stored()).containsExactly("a=2");
    }

    @Test
    void patchShouldRefuseToWriteTheVersionOfTheSettings() {
        settings.store("language_version=7");
        start(patchRoute(LIMIT_OF_3));

        assertThat(save("language_version=8")).isEqualTo(400);

        assertThat(settings.stored()).containsExactly("language_version=7");
    }

    @Test
    void lookupShouldCountARepeatedKeyOnce() {
        ConfigurationResolver resolver = mock(ConfigurationResolver.class);
        when(resolver.resolve(any(), any())).thenReturn(Mono.just(new ConfigurationDocument(ImmutableTable.of())));
        start(new ConfigurationRoute(mock(Authenticator.class), new RecordingMetricFactory(), resolver, LIMIT_OF_3));

        assertThat(post("[{\"name\":\"core\",\"keys\":[\"a\",\"b\",\"c\",\"a\"]}]")).isEqualTo(200);
    }

    @Test
    void lookupShouldResolveNothingBeyondTheLimit() {
        ConfigurationResolver resolver = mock(ConfigurationResolver.class);
        start(new ConfigurationRoute(mock(Authenticator.class), new RecordingMetricFactory(), resolver, LIMIT_OF_3));

        assertThat(post("[{\"name\":\"core\",\"keys\":[\"a\",\"b\"]},{\"name\":\"calendar\",\"keys\":[\"a\",\"b\"]}]")).isEqualTo(400);

        verifyNoInteractions(resolver);
    }

    private UserConfigurationPatchRoute patchRoute(UserSettingsConfiguration configuration) {
        return new UserConfigurationPatchRoute(mock(Authenticator.class), new RecordingMetricFactory(), settings, new ReadOnlySettings(Set::of), configuration);
    }

    private UserConfigurationsRoute putRoute(UserSettingsConfiguration configuration) {
        return new UserConfigurationsRoute(mock(Authenticator.class), new RecordingMetricFactory(), settings, configuration, new ReadOnlySettings(() -> readOnly));
    }

    private void start(CalendarRoute route) {
        server = HttpServer.create()
            .host("127.0.0.1")
            .port(0)
            .handle((request, response) -> route.handleRequest(request, response, session)
                .onErrorResume(IllegalArgumentException.class, error -> response.status(400).send()))
            .bindNow();
    }

    private static String[] assignments(int count) {
        return IntStream.range(0, count).mapToObj(i -> "key-" + i + "=1").toArray(String[]::new);
    }

    private int save(String... assignments) {
        return post("[{\"name\":\"core\",\"configurations\":[%s]}]".formatted(Arrays.stream(assignments)
            .map(assignment -> assignment.split("="))
            .map(pair -> "{\"name\":\"%s\",\"value\":\"%s\"}".formatted(pair[0], pair[1]))
            .collect(Collectors.joining(","))));
    }

    private int post(String body) {
        return HttpClient.create()
            .baseUrl("http://127.0.0.1:" + server.port())
            .request(HttpMethod.POST)
            .uri("/?scope=user")
            .send(Mono.fromCallable(() -> Unpooled.copiedBuffer(body, StandardCharsets.UTF_8)))
            .response()
            .map(response -> response.status().code())
            .block();
    }
}
