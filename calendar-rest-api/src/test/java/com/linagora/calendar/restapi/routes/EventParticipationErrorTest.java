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
import static org.mockito.Mockito.when;

import java.util.Map;

import org.apache.james.metrics.tests.RecordingMetricFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.linagora.calendar.amqp.EventEmailNotificationPublisher;
import com.linagora.calendar.api.EventParticipationActionLinkFactory;
import com.linagora.calendar.api.ParticipationTokenSigner;
import com.linagora.calendar.dav.CalDavEventRepository;
import com.linagora.calendar.storage.OpenPaaSUserDAO;
import com.linagora.calendar.storage.configuration.resolver.SettingsBasedResolver;

import reactor.core.publisher.Mono;
import reactor.netty.DisposableServer;
import reactor.netty.http.client.HttpClient;
import reactor.netty.http.server.HttpServer;

class EventParticipationErrorTest {
    private static final String INTERNAL_DETAILS = "http://sabre.internal/calendars/secret";

    private ParticipationTokenSigner tokenSigner;
    private DisposableServer server;

    @BeforeEach
    void setUp() {
        tokenSigner = mock(ParticipationTokenSigner.class);
        EventParticipationRoute route = new EventParticipationRoute(new RecordingMetricFactory(), tokenSigner, mock(CalDavEventRepository.class),
            mock(SettingsBasedResolver.class), mock(EventParticipationActionLinkFactory.class), mock(OpenPaaSUserDAO.class),
            mock(EventEmailNotificationPublisher.class));
        server = HttpServer.create()
            .host("127.0.0.1")
            .port(0)
            .handle(route::handleRequest)
            .bindNow();
    }

    @AfterEach
    void tearDown() {
        server.disposeNow();
    }

    @Test
    void shouldNotAnswerTheMessageOfAnInternalError() {
        when(tokenSigner.validateAndExtractParticipation(any())).thenReturn(Mono.error(new RuntimeException(INTERNAL_DETAILS)));

        Map.Entry<Integer, String> answer = HttpClient.create()
            .get()
            .uri("http://127.0.0.1:" + server.port() + "/?jwt=token")
            .responseSingle((response, body) -> body.asString().map(content -> Map.entry(response.status().code(), content)))
            .block();

        assertThat(answer.getKey()).isEqualTo(500);
        assertThat(answer.getValue()).contains("Something went wrong.").doesNotContain("sabre.internal");
    }
}
