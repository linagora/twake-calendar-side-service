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

package com.linagora.calendar.restapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import org.apache.james.jmap.Endpoint;
import org.apache.james.jmap.JMAPRoute;
import org.apache.james.jmap.exceptions.UnauthorizedException;
import org.apache.james.util.Port;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.netty.handler.codec.http.HttpMethod;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;

class CalendarRestApiServerLogTest {
    private static final String FORGED = "input\r\nforged line";

    private CalendarRestApiServer server;
    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(CalendarRestApiServer.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.INFO);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
        logger.setLevel(null);
        server.stop();
    }

    static Stream<RuntimeException> clientErrors() {
        return Stream.of(new IllegalArgumentException(FORGED, new RuntimeException(FORGED)),
            new UnauthorizedException(FORGED),
            new ForbiddenException(FORGED));
    }

    @ParameterizedTest
    @MethodSource("clientErrors")
    void anErrorQuotingTheRequestShouldBeLoggedOnASingleLine(RuntimeException error) {
        server = new CalendarRestApiServer(Set.of(() -> Stream.of(JMAPRoute.builder()
                .endpoint(new Endpoint(HttpMethod.GET, "/fail"))
                .action((request, response) -> Mono.error(error))
                .corsHeaders())),
            RestApiConfigurationFixture.builderWithRequiredUrls().port(Optional.empty()).adminUsername(Optional.of("admin")).adminPassword(Optional.of("secret")).build(), mock(DavProxy.class));
        server.start();

        HttpClient.create().get().uri("http://127.0.0.1:" + server.getPort().getValue() + "/fail").response().block();

        List<ILoggingEvent> events = List.copyOf(appender.list);
        assertThat(events).hasSize(1).allSatisfy(event -> {
            assertThat(event.getFormattedMessage()).contains("input??forged line").doesNotContain("\n", "\r");
            assertThat(event.getThrowableProxy()).isNull();
        });
    }
}
