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
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.apache.james.core.Username;
import org.apache.james.jmap.http.Authenticator;
import org.apache.james.mailbox.MailboxSession;
import org.apache.james.metrics.tests.RecordingMetricFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.linagora.calendar.dav.CardDavClient;
import com.linagora.calendar.dav.dto.ContactSearchResponse;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSId;

import io.netty.buffer.Unpooled;
import reactor.core.publisher.Mono;
import reactor.netty.DisposableServer;
import reactor.netty.http.client.HttpClient;
import reactor.netty.http.server.HttpServer;

class ContactSearchLimitTest {
    private static final Username USER = Username.of("user@domain.tld");

    private CardDavClient cardDavClient;
    private MailboxSession session;
    private DisposableServer server;

    @BeforeEach
    void setUp() {
        session = mock(MailboxSession.class);
        when(session.getUser()).thenReturn(USER);
        cardDavClient = mock(CardDavClient.class);
        when(cardDavClient.searchContacts(any(), any(), any(), anyInt())).thenReturn(Mono.just(new ContactSearchResponse(List.of())));
    }

    @AfterEach
    void tearDown() {
        server.disposeNow();
    }

    @Test
    void shouldSearchARepeatedAddressBookOnce() {
        start(new ContactSearchConfiguration(2));

        assertThat(search("a", "b", "a", "b", "a")).isEqualTo(200);

        verify(cardDavClient).searchContacts(USER, addressBook("a"), "alice", 30);
        verify(cardDavClient).searchContacts(USER, addressBook("b"), "alice", 30);
        verifyNoMoreInteractions(cardDavClient);
    }

    @Test
    void shouldAcceptAsManyAddressBooksAsTheLimit() {
        start(new ContactSearchConfiguration(3));

        assertThat(search("a", "b", "c")).isEqualTo(200);

        verify(cardDavClient, times(3)).searchContacts(any(), any(), any(), anyInt());
    }

    @Test
    void shouldCountARepeatedAddressBookOnce() {
        start(new ContactSearchConfiguration(3));

        assertThat(search("a", "b", "c", "a", "c")).isEqualTo(200);

        verify(cardDavClient, times(3)).searchContacts(any(), any(), any(), anyInt());
    }

    @Test
    void shouldNotCallDavBeyondTheLimit() {
        start(new ContactSearchConfiguration(2));

        assertThat(search("a", "b", "c")).isEqualTo(400);

        verifyNoInteractions(cardDavClient);
    }

    @Test
    void shouldFollowAHigherLimit() {
        start(new ContactSearchConfiguration(500));

        assertThat(search(addressBooks(300))).isEqualTo(200);

        verify(cardDavClient, times(300)).searchContacts(any(), any(), any(), anyInt());
    }

    @Test
    void shouldAcceptAnyCountWhenDisabled() {
        start(new ContactSearchConfiguration(ContactSearchConfiguration.UNLIMITED));

        assertThat(search(addressBooks(300))).isEqualTo(200);

        verify(cardDavClient, times(300)).searchContacts(any(), any(), any(), anyInt());
    }

    @ParameterizedTest
    @CsvSource({"256, 0", "256, 744", "1, 999"})
    void shouldAcceptAPageWithinTheBounds(int limit, int offset) {
        start(ContactSearchConfiguration.DEFAULT);

        assertThat(searchPage("/?limit=" + limit + "&offset=" + offset, "a")).isEqualTo(200);

        verify(cardDavClient).searchContacts(USER, addressBook("a"), "alice", limit + offset);
    }

    @ParameterizedTest
    @CsvSource({"257, 0", "100000, 0", "256, 745", "1, 1000", "1, 2147483647"})
    void shouldNotCallDavForAPageBeyondTheBounds(int limit, int offset) {
        start(ContactSearchConfiguration.DEFAULT);

        assertThat(searchPage("/?limit=" + limit + "&offset=" + offset, "a")).isEqualTo(400);

        verifyNoInteractions(cardDavClient);
    }

    @Test
    void shouldApplyTheConfiguredPageBound() {
        start(new ContactSearchConfiguration(1, 2000));

        assertThat(searchPage("/?limit=200&offset=1800", "a")).isEqualTo(200);
        assertThat(searchPage("/?limit=200&offset=1801", "a")).isEqualTo(400);
    }

    @Test
    void shouldRefuseAnOverflowingPageWithoutPageBound() {
        start(new ContactSearchConfiguration(1, ContactSearchConfiguration.UNLIMITED));

        assertThat(searchPage("/?limit=1&offset=2147483647", "a")).isEqualTo(400);

        verifyNoInteractions(cardDavClient);
    }

    private void start(ContactSearchConfiguration configuration) {
        ContactSearchRoute route = new ContactSearchRoute(mock(Authenticator.class), new RecordingMetricFactory(), cardDavClient, configuration);
        server = HttpServer.create()
            .host("127.0.0.1")
            .port(0)
            .handle((request, response) -> route.handleRequest(request, response, session)
                .onErrorResume(IllegalArgumentException.class, error -> response.status(400).send()))
            .bindNow();
    }

    private static String[] addressBooks(int count) {
        return IntStream.range(0, count).mapToObj(i -> "book-" + i).toArray(String[]::new);
    }

    private static AddressBookURL addressBook(String addressBookId) {
        return new AddressBookURL(new OpenPaaSId("user"), addressBookId);
    }

    private int search(String... addressBookIds) {
        return searchPage("/", addressBookIds);
    }

    private int searchPage(String uri, String... addressBookIds) {
        String addressBooks = List.of(addressBookIds).stream()
            .map("{\"userId\": \"user\", \"addressBookId\": \"%s\"}"::formatted)
            .collect(Collectors.joining(","));
        return HttpClient.create()
            .baseUrl("http://127.0.0.1:" + server.port())
            .post()
            .uri(uri)
            .send(Mono.fromCallable(() -> Unpooled.copiedBuffer("{\"query\": \"alice\", \"addressBooks\": [%s]}".formatted(addressBooks),
                StandardCharsets.UTF_8)))
            .response()
            .map(response -> response.status().code())
            .block();
    }
}
