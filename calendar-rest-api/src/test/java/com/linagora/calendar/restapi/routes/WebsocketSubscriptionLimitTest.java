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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.apache.commons.configuration2.PropertiesConfiguration;
import org.apache.james.core.Username;
import org.apache.james.events.Event;
import org.apache.james.events.EventBus;
import org.apache.james.events.EventListener;
import org.apache.james.events.Registration;
import org.apache.james.events.RegistrationKey;
import org.apache.james.mailbox.MailboxSession;
import org.apache.james.metrics.tests.RecordingMetricFactory;
import org.apache.james.utils.PropertiesProvider;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.linagora.calendar.dav.CalDavClient;
import com.linagora.calendar.dav.CalendarNotFoundException;
import com.linagora.calendar.dav.CardDavClient;
import com.linagora.calendar.dav.SyncToken;
import com.linagora.calendar.storage.CalendarChangeEvent;
import com.linagora.calendar.storage.CalendarURL;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.tmail.james.jmap.ticket.TicketAuthenticationStrategy;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.netty.Connection;
import reactor.netty.DisposableServer;
import reactor.netty.http.client.HttpClient;
import reactor.netty.http.server.HttpServer;

class WebsocketSubscriptionLimitTest {
    private static final Username USER = Username.of("user@domain.tld");

    private CalDavClient calDavClient;
    private MailboxSession session;
    private final List<EventListener.ReactiveEventListener> listeners = new CopyOnWriteArrayList<>();
    private DisposableServer server;

    @BeforeEach
    void setUp() {
        session = mock(MailboxSession.class);
        when(session.getUser()).thenReturn(USER);
        calDavClient = mock(CalDavClient.class);
        when(calDavClient.retrieveSyncToken(any(Username.class), any(CalendarURL.class))).thenReturn(Mono.just(new SyncToken("token")));
    }

    @AfterEach
    void tearDown() {
        server.disposeNow();
    }

    @Test
    void shouldAcceptAsManyEntriesAsTheLimit() throws Exception {
        start("3");

        assertThat(exchange(message(List.of("a", "b"), List.of("c")))).containsExactly(
            "{\"registered\":[\"/calendars/user/a\",\"/calendars/user/b\"],\"unregistered\":[\"/calendars/user/c\"]}");
    }

    @Test
    void shouldNotCallDavWhenAMessageHoldsMoreEntriesThanTheLimit() throws Exception {
        start("3");

        assertThat(exchange(message(List.of("a", "b"), List.of("c", "d")))).containsExactly(
            "{\"error\":\"register and unregister cannot contain more than 3 entries\"}");

        verifyNoInteractions(calDavClient);
    }

    @Test
    void shouldLimitTheSubscriptionsOfAConnection() throws Exception {
        start("3");

        assertThat(exchange(
            message(List.of("a", "b"), List.of()),
            message(List.of("c", "d"), List.of()),
            message(List.of("a", "c"), List.of()),
            message(List.of("d"), List.of("b"))))
            .containsExactly(
                "{\"registered\":[\"/calendars/user/a\",\"/calendars/user/b\"]}",
                "{\"error\":\"A connection cannot be registered to more than 3 calendars and address books\"}",
                "{\"registered\":[\"/calendars/user/a\",\"/calendars/user/c\"]}",
                "{\"registered\":[\"/calendars/user/d\"],\"unregistered\":[\"/calendars/user/b\"]}");
    }

    @Test
    void shouldReportEachEntryOfAMessage() throws Exception {
        when(calDavClient.retrieveSyncToken(eq(USER), eq(calendar("missing-1")))).thenReturn(Mono.error(new CalendarNotFoundException(calendar("missing-1"))));
        when(calDavClient.retrieveSyncToken(eq(USER), eq(calendar("missing-2")))).thenReturn(Mono.empty());
        start("512");

        assertThat(exchange(message(List.of("a", "missing-1"), List.of("b")), message(List.of("missing-2"), List.of()))).containsExactly(
            "{\"registered\":[\"/calendars/user/a\"],\"unregistered\":[\"/calendars/user/b\"],\"notRegistered\":{\"/calendars/user/missing-1\":\"NotFound\"}}",
            "{\"notRegistered\":{\"/calendars/user/missing-2\":\"Forbidden\"}}");
    }

    @Test
    void shouldBoundTheConcurrencyOfTheDavCalls() throws Exception {
        AtomicInteger running = new AtomicInteger();
        AtomicInteger maxRunning = new AtomicInteger();
        when(calDavClient.retrieveSyncToken(any(Username.class), any(CalendarURL.class))).thenReturn(Mono.defer(() -> {
            maxRunning.accumulateAndGet(running.incrementAndGet(), Math::max);
            return Mono.delay(Duration.ofMillis(5)).map(any -> new SyncToken("token")).doOnNext(any -> running.decrementAndGet());
        }));
        start("512");

        exchange(message(calendars("a", 60), List.of()), message(calendars("b", 60), List.of()));

        assertThat(maxRunning.get()).isLessThanOrEqualTo(16);
        verify(calDavClient, times(120)).retrieveSyncToken(any(Username.class), any(CalendarURL.class));
    }

    @Test
    void shouldAcceptAnyCountWhenDisabled() throws Exception {
        start("-1");

        assertThat(exchange(message(calendars("a", 600), List.of())).getFirst()).startsWith("{\"registered\":[");

        verify(calDavClient, times(600)).retrieveSyncToken(any(Username.class), any(CalendarURL.class));
    }

    @Test
    void shouldCloseTheConnectionsOfAUserBeyondTheLimitUntilOneIsClosed() throws Exception {
        start("512", "2", "5s");
        Connection first = connect();
        Connection second = connect();

        assertThat(closeStatus()).isEqualTo(1008);

        first.disposeNow();
        Awaitility.await().atMost(Duration.ofSeconds(10))
            .untilAsserted(() -> assertThat(exchange(message(List.of("a"), List.of()))).hasSize(1));
        second.disposeNow();
    }

    @Test
    void shouldCloseTheConnectionOfAClientThatDoesNotReadItsMessages() throws Exception {
        when(calDavClient.retrieveSyncToken(any(Username.class), any(CalendarURL.class))).thenReturn(Mono.just(new SyncToken("a".repeat(100_000))));
        start("512", "1", "50ms");
        Connection stalled = connect();
        stalled.outbound().sendString(Mono.just(message(List.of("a"), List.of()))).then().block(Duration.ofSeconds(10));
        Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> listeners.size() == 2);
        stalled.channel().config().setAutoRead(false);

        CalendarChangeEvent event = new CalendarChangeEvent(Event.EventId.random(), calendar("a"));
        for (int i = 0; i < 3 * WebsocketRoute.MAX_PENDING_MESSAGES; i++) {
            Mono.from(listeners.getLast().reactiveEvent(event)).block();
        }

        // The user has a single connection: another one is only served once the stalled one is given up
        Awaitility.await().atMost(Duration.ofSeconds(20))
            .untilAsserted(() -> assertThat(exchange(message(List.of("b"), List.of()))).hasSize(1));
        stalled.disposeNow();
    }

    private Connection connect() {
        Sinks.One<Boolean> registered = Sinks.one();
        Connection connection = HttpClient.create()
            .websocket()
            .uri("ws://127.0.0.1:" + server.port() + "/ws")
            .connect()
            .block(Duration.ofSeconds(10));
        connection.inbound().receive().asString()
            .subscribe(any -> registered.tryEmitValue(true));
        registered.asMono().block(Duration.ofSeconds(10));
        return connection;
    }

    private int closeStatus() {
        return HttpClient.create()
            .websocket()
            .uri("ws://127.0.0.1:" + server.port() + "/ws")
            .handle((in, out) -> in.receive().then().then(in.receiveCloseStatus()))
            .blockLast(Duration.ofSeconds(10))
            .code();
    }

    private void start(String limit) throws Exception {
        start(limit, "50", "5s");
    }

    private void start(String limit, String maxConnections, String pingInterval) throws Exception {
        PropertiesConfiguration configuration = new PropertiesConfiguration();
        configuration.addProperty("websocket.max.subscriptions", limit);
        configuration.addProperty("websocket.user.max.connections.per.node", maxConnections);
        configuration.addProperty("websocket.ping.interval", pingInterval);
        PropertiesProvider propertiesProvider = mock(PropertiesProvider.class);
        when(propertiesProvider.getConfiguration("configuration")).thenReturn(configuration);
        Registration registration = mock(Registration.class);
        when(registration.unregister()).thenReturn(Mono.empty());
        EventBus eventBus = mock(EventBus.class);
        when(eventBus.register(any(EventListener.ReactiveEventListener.class), any(RegistrationKey.class))).thenAnswer(invocation -> {
            listeners.add(invocation.getArgument(0));
            return Mono.just(registration);
        });
        WebsocketRoute route = new WebsocketRoute(mock(TicketAuthenticationStrategy.class), new RecordingMetricFactory(), eventBus,
            calDavClient, mock(CardDavClient.class), propertiesProvider);
        server = HttpServer.create()
            .host("127.0.0.1")
            .port(0)
            .handle((request, response) -> route.handleRequest(request, response, session))
            .bindNow();
    }

    private static CalendarURL calendar(String id) {
        return new CalendarURL(new OpenPaaSId("user"), new OpenPaaSId(id));
    }

    private static List<String> calendars(String prefix, int count) {
        return IntStream.range(0, count).mapToObj(i -> prefix + i).toList();
    }

    private static String message(List<String> register, List<String> unregister) {
        return "{\"register\":[%s],\"unregister\":[%s]}".formatted(paths(register), paths(unregister));
    }

    private static String paths(List<String> calendars) {
        return calendars.stream()
            .map(calendar -> "\"" + calendar(calendar).asUri() + "\"")
            .collect(Collectors.joining(","));
    }

    /**
     * The answers to messages sent at once, the one acknowledging the connection left aside.
     */
    private List<String> exchange(String... messages) {
        return HttpClient.create()
            .websocket()
            .uri("ws://127.0.0.1:" + server.port() + "/ws")
            .handle((in, out) -> out.sendString(Flux.fromArray(messages))
                .then()
                .thenMany(in.aggregateFrames().receive().asString()
                    .filter(answer -> !answer.contains("calendarListRegistered"))
                    .take(messages.length)))
            .collectList()
            .block(Duration.ofSeconds(20));
    }
}
