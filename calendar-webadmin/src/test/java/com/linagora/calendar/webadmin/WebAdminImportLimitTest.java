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

package com.linagora.calendar.webadmin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.apache.commons.configuration2.PropertiesConfiguration;
import org.apache.james.core.Domain;
import org.apache.james.core.Username;
import org.apache.james.metrics.tests.RecordingMetricFactory;
import org.apache.james.task.Hostname;
import org.apache.james.task.MemoryTaskManager;
import org.apache.james.task.TaskId;
import org.apache.james.task.TaskManager;
import org.apache.james.webadmin.WebAdminConfiguration;
import org.apache.james.webadmin.WebAdminServer;
import org.apache.james.webadmin.authentication.NoAuthenticationFilter;
import org.apache.james.webadmin.mdc.LoggingRequestFilter;
import org.apache.james.webadmin.utils.JsonTransformer;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.linagora.calendar.dav.CalDavClient;
import com.linagora.calendar.dav.CardDavClient;
import com.linagora.calendar.dav.TeamAddressBookService;
import com.linagora.calendar.dav.TeamCalendarService;
import com.linagora.calendar.storage.CalendarURL;
import com.linagora.calendar.storage.OpenPaaSDomain;
import com.linagora.calendar.storage.OpenPaaSDomainDAO;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.OpenPaaSUserDAO;
import com.linagora.calendar.storage.model.TeamAddressBook;
import com.linagora.calendar.storage.model.TeamCalendar;
import com.linagora.calendar.storage.model.TeamCalendarId;
import com.linagora.calendar.webadmin.service.AddressBookImportService;
import com.linagora.calendar.webadmin.service.CalendarImportService;
import com.linagora.calendar.webadmin.service.DomainAddressBookClearService;

import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

class WebAdminImportLimitTest {
    private static final String USER_CALENDAR = "/users/bob@domain.tld/calendars/cal";
    private static final String USER_ADDRESS_BOOK = "/users/bob@domain.tld/addressbooks/book";
    private static final String DOMAIN_ADDRESS_BOOK = "/domains/domain.tld/addressbooks/dab";
    private static final String TEAM_ADDRESS_BOOK = "/domains/domain.tld/team-addressbooks/book";
    private static final String TEAM_CALENDAR = "/domains/domain.tld/team-calendars/cal";
    private static final int MAX_SIZE = 4096;
    private static final int MAX_ITEMS = 3;
    private static final int MAX_PENDING = 2;
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(2);

    private CalDavClient calDavClient;
    private Sinks.Empty<Void> importsDone;
    private TaskManager taskManager;
    private WebAdminServer server;

    @BeforeEach
    void setUp() {
        Domain domainName = Domain.of("domain.tld");
        OpenPaaSDomain domain = new OpenPaaSDomain(domainName, new OpenPaaSId("domain"));
        Username username = Username.of("bob@domain.tld");
        OpenPaaSUserDAO userDAO = mock(OpenPaaSUserDAO.class);
        when(userDAO.retrieve(username)).thenReturn(Mono.just(new OpenPaaSUser(username, new OpenPaaSId("bob"), "Bob", "Bob")));
        OpenPaaSDomainDAO domainDAO = mock(OpenPaaSDomainDAO.class);
        when(domainDAO.retrieve(domainName)).thenReturn(Mono.just(domain));
        TeamCalendarService teamCalendarService = mock(TeamCalendarService.class);
        when(teamCalendarService.retrieve(any(), any()))
            .thenReturn(Mono.just(new TeamCalendar(new TeamCalendarId("cal"), domain, "team", "Team", Instant.EPOCH, Instant.EPOCH)));
        TeamAddressBookService teamAddressBookService = mock(TeamAddressBookService.class);
        when(teamAddressBookService.retrieve(any(), any()))
            .thenReturn(Mono.just(new TeamAddressBook(new OpenPaaSId("book"), domain.id(), "Team")));

        importsDone = Sinks.empty();
        calDavClient = mock(CalDavClient.class);
        when(calDavClient.calendarExists(any(), any())).thenReturn(Mono.just(true));
        when(calDavClient.importCalendar(any(CalendarURL.class), anyString(), any(Username.class), any())).thenReturn(importsDone.asMono());
        when(calDavClient.importCalendar(any(OpenPaaSId.class), any(CalendarURL.class), anyString(), any())).thenReturn(importsDone.asMono());
        CardDavClient cardDavClient = mock(CardDavClient.class);
        when(cardDavClient.addressBookExists(any(), any(), anyString())).thenReturn(Mono.just(true));
        when(cardDavClient.domainAddressBookExists(any(), anyString())).thenReturn(Mono.just(true));
        when(cardDavClient.upsertContact(any(Username.class), any(), anyString(), any())).thenReturn(importsDone.asMono());
        when(cardDavClient.upsertDomainContact(any(), any(), anyString(), any())).thenReturn(importsDone.asMono());

        taskManager = new MemoryTaskManager(new Hostname("foo"));
        PendingImports pendingImports = new PendingImports(taskManager, new WebAdminImportConfiguration(MAX_SIZE, MAX_ITEMS, MAX_PENDING), READ_TIMEOUT);
        CalendarImportService calendarImportService = new CalendarImportService(calDavClient);
        AddressBookImportService addressBookImportService = new AddressBookImportService(cardDavClient);
        // The filter of the application: the default one reads the whole body to log it
        LoggingRequestFilter loggingFilter = new LoggingRequestFilter(Set.of(new SensitiveRequestLogger()));
        server = new WebAdminServer(WebAdminConfiguration.TEST_CONFIGURATION, List.of(
                new UserCalendarRoutes(userDAO, calDavClient, calendarImportService, pendingImports),
                new UserAddressBookRoutes(userDAO, cardDavClient, addressBookImportService, pendingImports),
                new DomainAddressBookRoutes(domainDAO, cardDavClient, addressBookImportService, mock(DomainAddressBookClearService.class),
                    Optional.empty(), taskManager, pendingImports, new JsonTransformer()),
                new TeamAddressBookRoutes(teamAddressBookService, cardDavClient, userDAO, addressBookImportService, pendingImports),
                new TeamCalendarRoutes(teamCalendarService, new DomainCalendarContentHandler(calDavClient, calendarImportService, pendingImports),
                    new JsonTransformer())),
            new NoAuthenticationFilter(), new RecordingMetricFactory(), loggingFilter) {
        };
        server.start();
    }

    @AfterEach
    void tearDown() throws Exception {
        importsDone.tryEmitEmpty();
        server.destroy();
        ((MemoryTaskManager) taskManager).stop();
    }

    @ParameterizedTest
    @CsvSource({USER_CALENDAR + ",ics", TEAM_CALENDAR + ",ics", USER_ADDRESS_BOOK + ",vcf", DOMAIN_ADDRESS_BOOK + ",vcf", TEAM_ADDRESS_BOOK + ",vcf"})
    void shouldBoundTheImports(String path, String format) throws Exception {
        byte[] tooLarge = document(format, 1, MAX_SIZE);

        assertThat(post(path, BodyPublishers.ofByteArray(tooLarge)).statusCode()).isEqualTo(413);
        assertThat(post(path, chunked(tooLarge)).statusCode()).isEqualTo(413);
        assertThat(post(path, BodyPublishers.ofByteArray(document(format, MAX_ITEMS + 1, 0))))
            .satisfies(response -> assertThat(response.statusCode()).isEqualTo(400))
            .satisfies(response -> assertThat(response.body()).contains("4 ").contains("beyond the maximum of 3"));
        assertThat(post(path, BodyPublishers.ofString("BEGIN:VCALENDAR")).statusCode()).isEqualTo(400);

        // None of the refused ones takes a place
        assertThat(post(path, BodyPublishers.ofByteArray(document(format, MAX_ITEMS, 0))).statusCode()).isEqualTo(201);
        assertThat(post(path, chunked(document(format, 1, 0))).statusCode()).isEqualTo(201);
        assertThat(post(path, BodyPublishers.ofByteArray(document(format, 1, 0))).statusCode()).isEqualTo(429);
    }

    @Test
    void shouldAnswerTheClientsSendingALargeFile() throws Exception {
        byte[] large = document("ics", 1, 40 * 1024 * 1024);

        // Refused on its declared length, before any read: only a client waiting for 100 Continue is sure to get the answer
        for (int i = 0; i < 5; i++) {
            assertThat(postExpectingContinue(USER_CALENDAR, BodyPublishers.ofByteArray(large)).statusCode()).isEqualTo(413);
            assertThat(post(USER_CALENDAR, chunked(large)).statusCode()).isEqualTo(413);
        }
        fillPlaces();
        for (int i = 0; i < 5; i++) {
            assertThat(postExpectingContinue(USER_CALENDAR, BodyPublishers.ofByteArray(large)).statusCode()).isEqualTo(429);
        }
    }

    @Test
    void shouldCountTheOccurrencesOfASeries() throws Exception {
        String series = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//test\r\n"
            + repeat(MAX_ITEMS + 1, "BEGIN:VEVENT\r\nUID:uid\r\nDTSTAMP:20260601T080000Z\r\nRECURRENCE-ID:2026061%dT100000Z\r\nDTSTART:20260601T100000Z\r\nEND:VEVENT\r\n")
            + "END:VCALENDAR\r\n";

        assertThat(post(USER_CALENDAR, BodyPublishers.ofString(series)).statusCode()).isEqualTo(400);
    }

    @Test
    void shouldGiveUpABodySentTooSlowly() throws Exception {
        try (Socket socket = new Socket("127.0.0.1", server.getPort().getValue())) {
            OutputStream out = socket.getOutputStream();
            out.write(("POST " + USER_CALENDAR + "?action=import HTTP/1.1\r\nHost: localhost\r\nContent-Length: 1000\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
            for (int i = 0; i < 100 && !in.ready(); i++) {
                out.write('a');
                out.flush();
                Thread.sleep(100);
            }

            assertThat(in.readLine()).contains("408");
        }
        fillPlaces();
    }

    @Test
    void shouldGiveThePlacesBackOnceTheImportsAreDone() throws Exception {
        fillPlaces();

        importsDone.tryEmitEmpty();

        awaitAccepted();
    }

    @Test
    void shouldGiveThePlacesBackWhenTheImportsFail() throws Exception {
        fillPlaces();

        importsDone.tryEmitError(new RuntimeException("DAV failure"));

        awaitAccepted();
    }

    @Test
    void shouldGiveThePlacesBackWhenTheImportsAreCancelled() throws Exception {
        TaskId running = importOne();
        TaskId waiting = importOne();
        assertThat(importStatus()).isEqualTo(429);

        // The cancelled task leaves the queue once the running one is over
        taskManager.cancel(waiting);
        taskManager.cancel(running);

        awaitAccepted();
    }

    @Test
    void shouldImportTheDocumentOnceTheTaskRuns() throws Exception {
        importsDone.tryEmitEmpty();

        TaskId taskId = taskId(post(USER_CALENDAR, BodyPublishers.ofByteArray(document("ics", MAX_ITEMS, 0))));

        assertThat(taskManager.await(taskId, Duration.ofSeconds(10)).getAdditionalInformation().orElseThrow())
            .hasFieldOrPropertyWithValue("totalEventCount", 3L)
            .hasFieldOrPropertyWithValue("importedEventCount", 3L);
    }

    @Test
    void configurationShouldBeParsed() {
        PropertiesConfiguration configuration = new PropertiesConfiguration();
        assertThat(WebAdminImportConfiguration.parse(configuration)).isEqualTo(WebAdminImportConfiguration.DEFAULT);

        configuration.addProperty("webadmin.import.max.size", "2MiB");
        configuration.addProperty("webadmin.import.max.items", "7");
        configuration.addProperty("webadmin.import.max.pending", "1");
        assertThat(WebAdminImportConfiguration.parse(configuration)).isEqualTo(new WebAdminImportConfiguration(2 * 1024 * 1024, 7, 1));

        configuration.setProperty("webadmin.import.max.size", "3GiB");
        assertThatThrownBy(() -> WebAdminImportConfiguration.parse(configuration)).isInstanceOf(IllegalArgumentException.class);
    }

    private void fillPlaces() throws Exception {
        for (int i = 0; i < MAX_PENDING; i++) {
            importOne();
        }
        assertThat(importStatus()).isEqualTo(429);
    }

    private void awaitAccepted() {
        Awaitility.await().atMost(Duration.ofSeconds(10))
            .untilAsserted(() -> assertThat(importStatus()).isEqualTo(201));
    }

    private int importStatus() throws Exception {
        return post(USER_CALENDAR, BodyPublishers.ofByteArray(document("ics", 1, 0))).statusCode();
    }

    private TaskId importOne() throws Exception {
        return taskId(post(USER_CALENDAR, BodyPublishers.ofByteArray(document("ics", 1, 0))));
    }

    private static TaskId taskId(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return TaskId.fromString(response.body().replaceAll(".*\"taskId\"\\s*:\\s*\"([^\"]+)\".*", "$1"));
    }

    private HttpResponse<String> post(String path, BodyPublisher body) throws Exception {
        return post(path, body, false);
    }

    private HttpResponse<String> postExpectingContinue(String path, BodyPublisher body) throws Exception {
        return post(path, body, true);
    }

    private HttpResponse<String> post(String path, BodyPublisher body, boolean expectContinue) throws Exception {
        try (HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getPort().getValue() + path + "?action=import"))
                .expectContinue(expectContinue)
                .POST(body)
                .build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private static BodyPublisher chunked(byte[] body) {
        return BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body));
    }

    private static byte[] document(String format, int count, int padding) {
        String note = "a".repeat(padding);
        String document = format.equals("ics")
            ? "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//test\r\n" + repeat(count,
                "BEGIN:VEVENT\r\nUID:uid-%d\r\nDTSTAMP:20260601T080000Z\r\nDTSTART:20260601T100000Z\r\nSUMMARY:" + note + "\r\nEND:VEVENT\r\n")
                + "END:VCALENDAR\r\n"
            : repeat(count, "BEGIN:VCARD\r\nVERSION:4.0\r\nUID:uid-%d\r\nFN:Bob\r\nNOTE:" + note + "\r\nEND:VCARD\r\n");
        return document.getBytes(StandardCharsets.UTF_8);
    }

    private static String repeat(int count, String item) {
        return IntStream.range(0, count).mapToObj(item::formatted).collect(Collectors.joining());
    }
}
