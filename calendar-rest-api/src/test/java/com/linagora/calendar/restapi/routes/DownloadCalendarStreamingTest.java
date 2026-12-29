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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.apache.james.core.Username;
import org.apache.james.mailbox.MailboxSession;
import org.apache.james.metrics.tests.RecordingMetricFactory;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.reactivestreams.Publisher;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.linagora.calendar.dav.CalDavClient;
import com.linagora.calendar.storage.CalendarURL;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.SimpleSessionProvider;
import com.linagora.calendar.storage.secretlink.SecretLinkStore;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.netty.ByteBufFlux;
import reactor.netty.DisposableServer;
import reactor.netty.http.client.HttpClient;
import reactor.netty.http.server.HttpServer;

class DownloadCalendarStreamingTest {
    private static final Username USER = Username.of("user@domain.tld");
    private static final CalendarURL CALENDAR = new CalendarURL(new OpenPaaSId("user"), new OpenPaaSId("cal"));
    private static final int CHUNK_SIZE = 1024 * 1024;

    private static final Duration LONG_DEADLINE = Duration.ofMinutes(5);
    private static final Duration SHORT_DEADLINE = Duration.ofSeconds(1);

    private CalDavClient calDavClient;
    private DisposableServer server;

    @BeforeEach
    void setUp() {
        calDavClient = mock(CalDavClient.class);
        when(calDavClient.fetchCalendarMetadata(USER, CALENDAR)).thenReturn(Mono.just(JsonNodeFactory.instance.objectNode()));
        server = startServer(LONG_DEADLINE);
    }

    private DisposableServer startServer(Duration downloadDeadline) {
        MailboxSession session = mock(MailboxSession.class);
        when(session.getUser()).thenReturn(USER);
        DownloadCalendarRoute route = new DownloadCalendarRoute(new RecordingMetricFactory(), mock(SecretLinkStore.class), calDavClient,
            mock(SimpleSessionProvider.class), new SecretLinkDownloadConfiguration(downloadDeadline));
        return HttpServer.create()
            .host("127.0.0.1")
            .port(0)
            .handle((request, response) -> route.downloadCalendar(session, CALENDAR, response))
            .bindNow();
    }

    @AfterEach
    void tearDown() {
        server.disposeNow();
    }

    @Test
    void shouldAnswerTheExportedContent() {
        exporting(Flux.just("BEGIN:VCALENDAR\r\n", "END:VCALENDAR\r\n").map(DownloadCalendarStreamingTest::buffer));

        assertThat(client().responseContent().aggregate().asString().block(Duration.ofSeconds(10)))
            .isEqualTo("BEGIN:VCALENDAR\r\nEND:VCALENDAR\r\n");
    }

    @Test
    void shouldNotReadTheExportFasterThanTheClientDoes() throws Exception {
        AtomicInteger read = new AtomicInteger();
        exporting(Flux.range(0, 500).map(i -> {
            read.incrementAndGet();
            return Unpooled.wrappedBuffer(new byte[CHUNK_SIZE]);
        }));

        AtomicBoolean answered = new AtomicBoolean();
        client().response((response, content) -> {
            answered.set(true);
            return Mono.delay(Duration.ofSeconds(2));
        }).blockLast(Duration.ofSeconds(20));

        assertThat(answered).isTrue();
        assertThat(read.get()).isLessThan(300);
    }

    @Test
    void shouldNotEndTheResponseWhenTheExportFailsOnceStarted() {
        exporting(Flux.concat(Mono.fromCallable(() -> Unpooled.wrappedBuffer(new byte[CHUNK_SIZE])),
            Mono.delay(Duration.ofMillis(200)).then(Mono.error(new RuntimeException("DAV failure")))));

        assertThatThrownBy(() -> client().responseContent().aggregate().asByteArray().block(Duration.ofSeconds(10)))
            .hasMessageContaining("Connection prematurely closed");
    }

    @Test
    void shouldGiveUpADownloadThatOutlastsTheDeadline() {
        server.disposeNow();
        server = startServer(SHORT_DEADLINE);
        AtomicBoolean exportCancelled = new AtomicBoolean();
        exporting(Flux.range(0, 500)
            .map(i -> Unpooled.wrappedBuffer(new byte[CHUNK_SIZE]))
            .doOnCancel(() -> exportCancelled.set(true)));

        Disposable slowReader = client().responseContent()
            .delayElements(Duration.ofMillis(100))
            .subscribe(any -> { }, error -> { });

        try {
            Awaitility.await().atMost(Duration.ofSeconds(10)).untilTrue(exportCancelled);
        } finally {
            slowReader.dispose();
        }
    }

    private void exporting(Flux<ByteBuf> content) {
        when(calDavClient.export(any(Username.class), any(URI.class), any()))
            .thenAnswer(invocation -> {
                Function<ByteBufFlux, Publisher<Void>> consumer = invocation.getArgument(2);
                return Mono.from(consumer.apply(ByteBufFlux.fromInbound(content)));
            });
    }

    private HttpClient.ResponseReceiver<?> client() {
        return HttpClient.create()
            .baseUrl("http://127.0.0.1:" + server.port())
            .get()
            .uri("/");
    }

    private static ByteBuf buffer(String content) {
        return Unpooled.copiedBuffer(content, StandardCharsets.UTF_8);
    }
}
