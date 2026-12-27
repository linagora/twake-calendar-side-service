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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.List;

import org.apache.james.core.Username;
import org.apache.james.jmap.http.Authenticator;
import org.apache.james.mailbox.MailboxSession;
import org.apache.james.metrics.tests.RecordingMetricFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.linagora.calendar.storage.FileUploadConfiguration;
import com.linagora.calendar.storage.MemoryUploadedFileDAO;
import com.linagora.calendar.storage.UploadedFileDAO.UploadedFileSize;

import io.netty.buffer.Unpooled;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.netty.DisposableServer;
import reactor.netty.http.client.HttpClient;
import reactor.netty.http.server.HttpServer;

class FileUploadLimitTest {
    private static final Username USER = Username.of("user@domain.tld");
    private static final int FILE_SIZE = 1000;

    private MemoryUploadedFileDAO fileDAO;
    private DisposableServer server;

    @BeforeEach
    void setUp() {
        FileUploadConfiguration configuration = new FileUploadConfiguration(FileUploadConfiguration.DEFAULT_EXPIRATION, 3L * FILE_SIZE);
        fileDAO = new MemoryUploadedFileDAO(Clock.systemUTC(), configuration);
        MailboxSession session = mock(MailboxSession.class);
        when(session.getUser()).thenReturn(USER);
        FileUploadRoute route = new FileUploadRoute(mock(Authenticator.class), new RecordingMetricFactory(), fileDAO, Clock.systemUTC(), configuration);
        server = HttpServer.create()
            .host("127.0.0.1")
            .port(0)
            .handle((request, response) -> route.handleRequest(request, response, session))
            .bindNow();
    }

    @AfterEach
    void tearDown() {
        server.disposeNow();
    }

    @Test
    void concurrentUploadsShouldNotExceedTheLimit() {
        List<Integer> statuses = Flux.range(0, 50).flatMap(i -> upload(), 50).collectList().block();

        assertThat(statuses).hasSize(50).contains(201).isSubsetOf(201, 429);
        assertThat(fileDAO.listFileSizes(USER).collectList().block()).hasSize(3);
    }

    @Test
    void uploadsShouldDeleteTheOldestFilesOnly() {
        upload().block();
        upload().block();
        upload().block();
        List<UploadedFileSize> before = fileDAO.listFileSizes(USER).collectList().block();

        upload().block();

        assertThat(fileDAO.listFileSizes(USER).collectList().block())
            .hasSize(3)
            .startsWith(before.get(1), before.get(2));
    }

    private Mono<Integer> upload() {
        return HttpClient.create()
            .baseUrl("http://127.0.0.1:" + server.port())
            .post()
            .uri("/?name=a.ics&mimetype=text/calendar&size=" + FILE_SIZE)
            .send(Mono.fromCallable(() -> Unpooled.wrappedBuffer(new byte[FILE_SIZE])))
            .response()
            .map(response -> response.status().code());
    }
}
