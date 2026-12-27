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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

import org.apache.james.core.Username;
import org.apache.james.jmap.http.Authenticator;
import org.apache.james.mailbox.MailboxSession;
import org.apache.james.metrics.tests.RecordingMetricFactory;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.linagora.calendar.dav.CalDavClient;
import com.linagora.calendar.dav.CalDavClient.CalendarAccess;
import com.linagora.calendar.storage.CalendarURL;
import com.linagora.calendar.storage.FileUploadConfiguration;
import com.linagora.calendar.storage.MemoryUploadedFileDAO;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.OpenPaaSUserDAO;
import com.linagora.calendar.storage.UploadedFileDAO.UploadedFileSize;
import com.linagora.calendar.storage.model.Upload;
import com.linagora.calendar.storage.model.UploadedMimeType;

import io.netty.buffer.Unpooled;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.netty.DisposableServer;
import reactor.netty.http.client.HttpClient;
import reactor.netty.http.server.HttpServer;

class ImportOnceTest {
    private static final Username USER = Username.of("user@domain.tld");
    private static final byte[] ICS = "BEGIN:VCALENDAR\r\nEND:VCALENDAR\r\n".getBytes(StandardCharsets.UTF_8);

    private MemoryUploadedFileDAO fileDAO;
    private ImportProcessor importProcessor;
    private CalDavClient calDavClient;
    private Sinks.Empty<Void> importsDone;
    private DisposableServer server;

    @BeforeEach
    void setUp() {
        fileDAO = new MemoryUploadedFileDAO(Clock.systemUTC(), FileUploadConfiguration.DEFAULT);
        importsDone = Sinks.empty();
        importProcessor = mock(ImportProcessor.class);
        when(importProcessor.process(any(), any())).thenReturn(importsDone.asMono());
        calDavClient = mock(CalDavClient.class);
        when(calDavClient.resolveCalendarAccess(any(Username.class), any(CalendarURL.class))).thenReturn(Mono.just(CalendarAccess.WRITABLE));
    }

    @AfterEach
    void tearDown() {
        server.disposeNow();
    }

    @Test
    void shouldRunAFileOnceWhenRequestedConcurrently() {
        start();
        OpenPaaSId fileId = upload();

        List<Integer> statuses = Flux.range(0, 10).flatMap(i -> requestImport(fileId)).collectList().block();

        assertThat(statuses).containsOnlyOnce(202).filteredOn(status -> status != 202).containsOnly(400).hasSize(9);
        verify(importProcessor, times(1)).process(any(), any());
    }

    @Test
    void shouldCountTheFileUntilItsImportIsDone() {
        start();
        OpenPaaSId fileId = upload();

        assertThat(requestImport(fileId).block()).isEqualTo(202);
        assertThat(files()).containsExactly(new UploadedFileSize(fileId, ICS.length, true));

        importsDone.tryEmitEmpty();
        Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(files()).isEmpty());
        assertThat(requestImport(fileId).block()).isEqualTo(400);
    }

    @Test
    void shouldDeleteTheFileWhenItsImportFails() {
        start();
        importsDone.tryEmitError(new RuntimeException("DAV is down"));

        assertThat(requestImport(upload()).block()).isEqualTo(202);

        Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(files()).isEmpty());
    }

    @Test
    void shouldKeepTheFileAvailableWhenTheCalendarIsNotWritable() {
        start();
        OpenPaaSId fileId = upload();
        when(calDavClient.resolveCalendarAccess(any(Username.class), any(CalendarURL.class)))
            .thenReturn(Mono.just(CalendarAccess.READ_ONLY))
            .thenReturn(Mono.just(CalendarAccess.WRITABLE));

        requestImport(fileId).block();
        verify(importProcessor, never()).process(any(), any());

        assertThat(requestImport(fileId).block()).isEqualTo(202);
    }

    @Test
    void shouldImportTheFileWhenTheClientLeavesOnceItIsMarked() {
        Sinks.One<CalendarAccess> access = Sinks.one();
        when(calDavClient.resolveCalendarAccess(any(Username.class), any(CalendarURL.class))).thenReturn(access.asMono());
        start();

        requestImport(upload()).timeout(Duration.ofSeconds(1), Mono.just(0)).block();
        access.tryEmitValue(CalendarAccess.WRITABLE);

        verify(importProcessor, timeout(5000)).process(any(), any());
    }

    private List<UploadedFileSize> files() {
        return fileDAO.listFileSizes(USER).collectList().block();
    }

    private OpenPaaSId upload() {
        return fileDAO.saveFile(USER, new Upload("a.ics", UploadedMimeType.TEXT_CALENDAR, Clock.systemUTC().instant(), (long) ICS.length, ICS)).block();
    }

    private void start() {
        MailboxSession session = mock(MailboxSession.class);
        when(session.getUser()).thenReturn(USER);
        ImportRoute route = new ImportRoute(mock(Authenticator.class), new RecordingMetricFactory(), fileDAO, importProcessor, calDavClient,
            mock(OpenPaaSUserDAO.class));
        server = HttpServer.create()
            .host("127.0.0.1")
            .port(0)
            .handle((request, response) -> route.handleRequest(request, response, session)
                .onErrorResume(IllegalArgumentException.class, error -> response.status(400).send()))
            .bindNow();
    }

    private Mono<Integer> requestImport(OpenPaaSId fileId) {
        return HttpClient.create()
            .baseUrl("http://127.0.0.1:" + server.port())
            .post()
            .uri("/")
            .send(Mono.fromCallable(() -> Unpooled.copiedBuffer("{\"fileId\": \"%s\", \"target\": \"/calendars/user/cal.json\"}".formatted(fileId.value()),
                StandardCharsets.UTF_8)))
            .response()
            .map(response -> response.status().code());
    }
}
