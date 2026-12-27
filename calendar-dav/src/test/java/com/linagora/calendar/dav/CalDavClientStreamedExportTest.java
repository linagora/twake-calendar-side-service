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
package com.linagora.calendar.dav;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.net.URI;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import org.apache.http.auth.UsernamePasswordCredentials;
import org.apache.james.core.Username;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.linagora.calendar.storage.CalendarURL;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.TechnicalTokenService;

import io.netty.buffer.Unpooled;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;

class CalDavClientStreamedExportTest {
    private static final Username USER = Username.of("user@domain.tld");
    private static final URI CALENDAR = new CalendarURL(new OpenPaaSId("user"), new OpenPaaSId("cal")).asUri();
    private static final Duration RESPONSE_TIMEOUT = Duration.ofMillis(500);
    private static final int CHUNK_SIZE = 1024 * 1024;
    private static final int CHUNK_COUNT = 30;

    private DisposableServer sabre;
    private CalDavClient testee;

    @BeforeEach
    void setUp() throws Exception {
        sabre = HttpServer.create()
            .host("127.0.0.1")
            .port(0)
            .handle((request, response) -> response.send(Flux.range(0, CHUNK_COUNT)
                .map(i -> Unpooled.wrappedBuffer(new byte[CHUNK_SIZE]))))
            .bindNow();
        testee = new CalDavClient(new DavConfiguration(new UsernamePasswordCredentials("admin", "secret"),
            URI.create("http://127.0.0.1:" + sabre.port()), Optional.of(true), Optional.of(RESPONSE_TIMEOUT), Optional.empty(),
            Optional.of(new DavConnectionPoolConfiguration(1, Optional.empty(), Optional.of(Duration.ofSeconds(2))))),
            mock(TechnicalTokenService.class));
    }

    @AfterEach
    void tearDown() {
        sabre.disposeNow();
    }

    @Test
    void shouldReadTheWholeCalendarWhenTheConsumerPausesLongerThanTheResponseTimeout() {
        AtomicLong read = new AtomicLong();

        testee.export(USER, CALENDAR, content -> content.asByteArray()
                .concatMap(bytes -> read.getAndAdd(bytes.length) == 0
                    ? Mono.delay(RESPONSE_TIMEOUT.multipliedBy(4)).then()
                    : Mono.<Void>empty(), 1)
                .then())
            .block(Duration.ofSeconds(30));

        assertThat(read.get()).isEqualTo((long) CHUNK_COUNT * CHUNK_SIZE);
    }

    @Test
    void shouldNotTakeTheConnectionsOfTheOtherRequests() {
        Sinks.Empty<Void> started = Sinks.empty();
        Disposable stalled = testee.export(USER, CALENDAR, content -> {
            started.tryEmitEmpty();
            return Mono.never();
        }).subscribe();
        started.asMono().block(Duration.ofSeconds(10));

        try {
            assertThat(testee.export(USER, CALENDAR).block(Duration.ofSeconds(10))).hasSize(CHUNK_COUNT * CHUNK_SIZE);
        } finally {
            stalled.dispose();
        }
    }
}
