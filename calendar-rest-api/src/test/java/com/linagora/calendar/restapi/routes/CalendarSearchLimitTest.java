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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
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

import com.linagora.calendar.dav.CalendarSearchSourceResolver;
import com.linagora.calendar.storage.CalendarURL;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.OpenPaaSUserDAO;
import com.linagora.calendar.storage.eventsearch.CalendarSearchService;

import io.netty.buffer.Unpooled;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.netty.DisposableServer;
import reactor.netty.http.client.HttpClient;
import reactor.netty.http.server.HttpServer;

class CalendarSearchLimitTest {
    private static final Username USERNAME = Username.of("user@domain.tld");
    private static final OpenPaaSUser USER = new OpenPaaSUser(USERNAME, new OpenPaaSId("user"), "User", "Name");

    private CalendarSearchService searchService;
    private OpenPaaSUserDAO userDAO;
    private CalendarSearchSourceResolver resolver;
    private MailboxSession session;
    private DisposableServer server;

    @BeforeEach
    void setUp() {
        session = mock(MailboxSession.class);
        when(session.getUser()).thenReturn(USERNAME);
        userDAO = mock(OpenPaaSUserDAO.class);
        when(userDAO.retrieve(USERNAME)).thenReturn(Mono.just(USER));
        resolver = mock(CalendarSearchSourceResolver.class);
        when(resolver.resolveSearchSources(any(), any())).thenReturn(Mono.just(List.of()));
        searchService = mock(CalendarSearchService.class);
        when(searchService.search(any())).thenReturn(Flux.empty());
    }

    @AfterEach
    void tearDown() {
        server.disposeNow();
    }

    @Test
    void shouldCountARepeatedCalendarOnce() {
        start(new CalendarSearchConfiguration(2));

        assertThat(search(List.of("a", "b", "a", "b", "a"))).isEqualTo(200);

        verify(resolver).resolveSearchSources(USER, calendarURLs(List.of("a", "b")));
    }

    @Test
    void shouldNotResolveAnyCalendarBeyondTheLimit() {
        start(new CalendarSearchConfiguration(2));

        assertThat(search(List.of("a", "b", "c"))).isEqualTo(400);

        verifyNoInteractions(userDAO, resolver, searchService);
    }

    @Test
    void shouldFollowAHigherLimit() {
        start(new CalendarSearchConfiguration(500));

        assertThat(search(calendars(300))).isEqualTo(200);

        verify(resolver).resolveSearchSources(USER, calendarURLs(calendars(300)));
    }

    @Test
    void shouldAcceptAnyCountWhenDisabled() {
        start(new CalendarSearchConfiguration(CalendarSearchConfiguration.UNLIMITED));

        assertThat(search(calendars(300))).isEqualTo(200);

        verify(resolver).resolveSearchSources(USER, calendarURLs(calendars(300)));
    }

    private void start(CalendarSearchConfiguration configuration) {
        CalendarSearchRoute route = new CalendarSearchRoute(mock(Authenticator.class), new RecordingMetricFactory(), searchService,
            userDAO, resolver, configuration);
        server = HttpServer.create()
            .host("127.0.0.1")
            .port(0)
            .handle((request, response) -> route.handleRequest(request, response, session)
                .onErrorResume(IllegalArgumentException.class, error -> response.status(400).send()))
            .bindNow();
    }

    private static List<String> calendars(int count) {
        return IntStream.range(0, count).mapToObj(i -> "calendar-" + i).toList();
    }

    private static List<CalendarURL> calendarURLs(List<String> calendarIds) {
        return calendarIds.stream()
            .map(calendarId -> new CalendarURL(USER.id(), new OpenPaaSId(calendarId)))
            .toList();
    }

    private int search(List<String> calendarIds) {
        String calendars = calendarIds.stream()
            .map("{\"userId\": \"user\", \"calendarId\": \"%s\"}"::formatted)
            .collect(Collectors.joining(","));
        return HttpClient.create()
            .baseUrl("http://127.0.0.1:" + server.port())
            .post()
            .uri("/")
            .send(Mono.fromCallable(() -> Unpooled.copiedBuffer("{\"query\": \"alice\", \"calendars\": [%s]}".formatted(calendars),
                StandardCharsets.UTF_8)))
            .response()
            .map(response -> response.status().code())
            .block();
    }
}
