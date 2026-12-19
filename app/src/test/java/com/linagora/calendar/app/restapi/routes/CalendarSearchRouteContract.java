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

package com.linagora.calendar.app.restapi.routes;

import static io.restassured.RestAssured.given;
import static io.restassured.config.EncoderConfig.encoderConfig;
import static io.restassured.config.RestAssuredConfig.newConfig;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.startsWith;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.apache.james.core.Domain;
import org.apache.james.core.MailAddress;
import org.apache.james.core.Username;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.linagora.calendar.app.TwakeCalendarGuiceServer;
import com.linagora.calendar.app.modules.CalendarDataProbe;
import com.linagora.calendar.dav.SabreDavProvisioningService;
import com.linagora.calendar.restapi.RestApiServerProbe;
import com.linagora.calendar.storage.CalendarURL;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.eventsearch.CalendarEvents;
import com.linagora.calendar.storage.event.EventFields;

import io.restassured.RestAssured;
import io.restassured.authentication.PreemptiveBasicAuthScheme;
import io.restassured.builder.RequestSpecBuilder;
import io.restassured.http.ContentType;

public interface CalendarSearchRouteContract {

    String DOMAIN = SabreDavProvisioningService.DOMAIN;
    String PASSWORD = "secret";
    Username USERNAME = Username.fromLocalPartWithDomain("bob", DOMAIN);

    @BeforeEach
    default void setup(TwakeCalendarGuiceServer server) {
        server.getProbe(CalendarDataProbe.class).addDomain(Domain.of(DOMAIN));
        server.getProbe(CalendarDataProbe.class).addUser(USERNAME, PASSWORD);

        PreemptiveBasicAuthScheme auth = new PreemptiveBasicAuthScheme();
        auth.setUserName(USERNAME.asString());
        auth.setPassword(PASSWORD);

        RestAssured.requestSpecification = new RequestSpecBuilder()
            .setPort(server.getProbe(RestApiServerProbe.class).getPort().getValue())
            .setAuth(auth)
            .setBasePath("")
            .setAccept(ContentType.JSON)
            .setContentType(ContentType.JSON)
            .setConfig(newConfig().encoderConfig(encoderConfig().defaultContentCharset(StandardCharsets.UTF_8)))
            .build();
    }

    @Test
    default void shouldSearchCalendarSuccessfully(TwakeCalendarGuiceServer server) throws Exception {
        CalendarURL calendarURL = defaultCalendarURL(server);
        String userId = calendarURL.base().value();
        String calendarId = calendarURL.calendarId().value();
        String organizerEmail = "organizer@linagora.com";
        String attendeeEmail = "attendee@linagora.com";

        // Match all search criteria
        EventFields event = EventFields.builder()
            .uid("event-1")
            .summary("Title 1")
            .location("office")
            .description("note 1")
            .start(Instant.parse("2025-04-19T11:00:00Z"))
            .end(Instant.parse("2025-04-19T11:30:00Z"))
            .clazz("PUBLIC")
            .allDay(true)
            .isRecurrentMaster(true)
            .organizer(EventFields.Person.of("organizer", organizerEmail))
            .addAttendee(EventFields.Person.of("attendee", attendeeEmail))
            .addResource(new EventFields.Person("resource 1", new MailAddress("resource1@linagora.com")))
            .calendarURL(calendarURL)
            .dtStamp(Instant.parse("2025-04-18T07:47:48Z"))
            .build();


        // Not match query criteria
        EventFields event2 = EventFields.builder()
            .uid("event-2")
            .summary("Title 1")
            .description("noty 1")
            .start(Instant.parse("2025-04-19T11:00:00Z"))
            .end(Instant.parse("2025-04-19T11:30:00Z"))
            .clazz("PUBLIC")
            .allDay(true)
            .isRecurrentMaster(true)
            .organizer(EventFields.Person.of("organizer", organizerEmail))
            .addAttendee(EventFields.Person.of("attendee", attendeeEmail))
            .calendarURL(calendarURL)
            .dtStamp(Instant.parse("2025-04-18T07:47:48Z"))
            .build();

        // Not match organizer criteria
        EventFields event3 = EventFields.builder()
            .uid("event-3")
            .summary("Title 1")
            .description("note 1")
            .start(Instant.parse("2025-04-19T11:00:00Z"))
            .end(Instant.parse("2025-04-19T11:30:00Z"))
            .clazz("PUBLIC")
            .allDay(true)
            .isRecurrentMaster(true)
            .organizer(EventFields.Person.of("organizer", "wrong@linagora.com"))
            .addAttendee(EventFields.Person.of("attendee", attendeeEmail))
            .calendarURL(calendarURL)
            .dtStamp(Instant.parse("2025-04-18T07:47:48Z"))
            .build();

        // Not match attendee criteria
        EventFields event4 = EventFields.builder()
            .uid("event-4")
            .summary("Title 1")
            .description("note 1")
            .start(Instant.parse("2025-04-19T11:00:00Z"))
            .end(Instant.parse("2025-04-19T11:30:00Z"))
            .clazz("PUBLIC")
            .allDay(true)
            .isRecurrentMaster(true)
            .organizer(EventFields.Person.of("organizer", organizerEmail))
            .addAttendee(EventFields.Person.of("attendee", "wrong@linagora.com"))
            .calendarURL(calendarURL)
            .dtStamp(Instant.parse("2025-04-18T07:47:48Z"))
            .build();

        // Not match calendar url criteria
        EventFields event5 = EventFields.builder()
            .uid("event-5")
            .summary("Title 1")
            .description("note 1")
            .start(Instant.parse("2025-04-19T11:00:00Z"))
            .end(Instant.parse("2025-04-19T11:30:00Z"))
            .clazz("PUBLIC")
            .allDay(true)
            .isRecurrentMaster(true)
            .organizer(EventFields.Person.of("organizer", organizerEmail))
            .addAttendee(EventFields.Person.of("attendee", attendeeEmail))
            .calendarURL(new CalendarURL(calendarURL.base(), new OpenPaaSId("not-existed")))
            .dtStamp(Instant.parse("2025-04-18T07:47:48Z"))
            .build();

        server.getProbe(CalendarDataProbe.class).indexCalendar(CalendarEvents.of(event));
        server.getProbe(CalendarDataProbe.class).indexCalendar(CalendarEvents.of(event2));
        server.getProbe(CalendarDataProbe.class).indexCalendar(CalendarEvents.of(event3));
        server.getProbe(CalendarDataProbe.class).indexCalendar(CalendarEvents.of(event4));
        server.getProbe(CalendarDataProbe.class).indexCalendar(CalendarEvents.of(event5));

        String requestBody = """
            {
                "calendars": [
                    { "userId": "%s", "calendarId": "%s" }
                ],
                "query": "note",
                "organizers": [ "%s" ],
                "attendees": [ "%s" ]
            }
            """.formatted(userId, calendarId, organizerEmail, attendeeEmail);

        given()
            .body(requestBody)
            .post("/calendar/api/events/search")
            .then()
            .statusCode(200)
            .contentType(ContentType.JSON)
            .body("_total_hits", equalTo(1))
            .body("_embedded.events[0]._links.self.href", equalTo("/calendars/" + userId + "/" + calendarId + "/" + "event-1" + ".ics"))
            .body("_embedded.events[0].data.uid", equalTo("event-1"))
            .body("_embedded.events[0].data.summary", equalTo("Title 1"))
            .body("_embedded.events[0].data.location", equalTo("office"))
            .body("_embedded.events[0].data.description", equalTo("note 1"))
            .body("_embedded.events[0].data.organizer.email", equalTo(organizerEmail))
            .body("_embedded.events[0].data.attendees[0].email", equalTo(attendeeEmail))
            .body("_embedded.events[0].data.resources[0].cn", equalTo("resource 1"))
            .body("_embedded.events[0].data.resources[0].email", equalTo("resource1@linagora.com"))
            .body("_embedded.events[0].data.start", equalTo("2025-04-19T11:00:00Z"))
            .body("_embedded.events[0].data.end", equalTo("2025-04-19T11:30:00Z"))
            .body("_embedded.events[0].data.class", equalTo("PUBLIC"))
            .body("_embedded.events[0].data.allDay", equalTo(true))
            .body("_embedded.events[0].data.isRecurrentMaster", equalTo(true))
            .body("_embedded.events[0].data.userId", equalTo(userId))
            .body("_embedded.events[0].data.calendarId", equalTo(calendarId))
            .body("_embedded.events[0].data.dtstamp", equalTo("2025-04-18T07:47:48Z"));
    }

    @Test
    default void shouldSupportWithoutOrganizer(TwakeCalendarGuiceServer server) throws Exception {
        CalendarURL calendarURL = defaultCalendarURL(server);
        String userId = calendarURL.base().value();
        String calendarId = calendarURL.calendarId().value();
        String attendeeEmail = "attendee@linagora.com";

        // Match all search criteria
        EventFields event = EventFields.builder()
            .uid("event-1")
            .summary("Title 1")
            .location("office")
            .description("note 1")
            .start(Instant.parse("2025-04-19T11:00:00Z"))
            .end(Instant.parse("2025-04-19T11:30:00Z"))
            .clazz("PUBLIC")
            .allDay(true)
            .isRecurrentMaster(true)
            .addAttendee(EventFields.Person.of("attendee", attendeeEmail))
            .addResource(new EventFields.Person("resource 1", new MailAddress("resource1@linagora.com")))
            .calendarURL(calendarURL)
            .dtStamp(Instant.parse("2025-04-18T07:47:48Z"))
            .build();

        server.getProbe(CalendarDataProbe.class).indexCalendar(CalendarEvents.of(event));

        String requestBody = """
            {
                "calendars": [
                    { "userId": "%s", "calendarId": "%s" }
                ],
                "query": "note",
                "attendees": [ "%s" ]
            }
            """.formatted(userId, calendarId, attendeeEmail);

        given()
            .body(requestBody)
            .post("/calendar/api/events/search")
        .then()
            .statusCode(200);
    }

    @Test
    default void shouldReturnResultsBasedOnLimitAndOffset(TwakeCalendarGuiceServer server) throws Exception {
        CalendarURL calendarURL = defaultCalendarURL(server);
        String userId = calendarURL.base().value();
        String calendarId = calendarURL.calendarId().value();
        String organizerEmail = "organizer@linagora.com";
        String attendeeEmail = "attendee@linagora.com";

        for (int i = 1; i <= 5; i++) {
            EventFields event = EventFields.builder()
                .uid("event-" + i)
                .summary("Event" + i)
                .description("note " + i)
                .start(Instant.parse("2025-04-19T1" + i + ":00:00Z"))
                .end(Instant.parse("2025-04-19T1" + i + ":30:00Z"))
                .clazz("PUBLIC")
                .allDay(false)
                .isRecurrentMaster(false)
                .organizer(EventFields.Person.of("organizer", organizerEmail))
                .addAttendee(EventFields.Person.of("attendee", attendeeEmail))
                .calendarURL(calendarURL)
                .dtStamp(Instant.parse("2025-04-18T0" + i + ":47:48Z"))
                .build();
            server.getProbe(CalendarDataProbe.class).indexCalendar(CalendarEvents.of(event));
        }

        String requestBody = """
        {
            "calendars": [
                { "userId": "%s", "calendarId": "%s" }
            ],
            "query": "note",
            "organizers": [ "%s" ],
            "attendees": [ "%s" ]
        }
        """.formatted(userId, calendarId, organizerEmail, attendeeEmail);

        // limit=2, offset=0: should return first 2 events
        given()
            .body(requestBody)
            .post("/calendar/api/events/search?limit=2&offset=0")
            .then()
            .statusCode(200)
            .body("_total_hits", equalTo(2))
            .body("_embedded.events[0].data.uid", equalTo("event-5"))
            .body("_embedded.events[1].data.uid", equalTo("event-4"));

        // limit=2, offset=2: should return next 2 events
        given()
            .body(requestBody)
            .post("/calendar/api/events/search?limit=2&offset=2")
            .then()
            .statusCode(200)
            .body("_total_hits", equalTo(2))
            .body("_embedded.events[0].data.uid", equalTo("event-3"))
            .body("_embedded.events[1].data.uid", equalTo("event-2"));

        // limit=2, offset=4: should return last event
        given()
            .body(requestBody)
            .post("/calendar/api/events/search?limit=2&offset=4")
            .then()
            .statusCode(200)
            .body("_total_hits", equalTo(1))
            .body("_embedded.events[0].data.uid", equalTo("event-1"));
    }

    @Test
    default void shouldNotReturnResultsFromUnauthorizedCalendars(TwakeCalendarGuiceServer server) throws Exception {
        Username alice = Username.fromLocalPartWithDomain("alice", DOMAIN);
        CalendarURL calendarURL = CalendarURL.from(server.getProbe(CalendarDataProbe.class).addUser(alice, PASSWORD));
        String userId = calendarURL.base().value();
        String calendarId = calendarURL.calendarId().value();
        String organizerEmail = "organizer@linagora.com";
        String attendeeEmail = "attendee@linagora.com";

        // Match all search criteria
        EventFields event = EventFields.builder()
            .uid("event-1")
            .summary("Title 1")
            .description("note 1")
            .start(Instant.parse("2025-04-19T11:00:00Z"))
            .end(Instant.parse("2025-04-19T11:30:00Z"))
            .clazz("PUBLIC")
            .allDay(true)
            .isRecurrentMaster(true)
            .organizer(EventFields.Person.of("organizer", organizerEmail))
            .addAttendee(EventFields.Person.of("attendee", attendeeEmail))
            .calendarURL(calendarURL)
            .dtStamp(Instant.parse("2025-04-18T07:47:48Z"))
            .build();

        server.getProbe(CalendarDataProbe.class).indexCalendar(CalendarEvents.of(event));

        String requestBody = """
            {
                "calendars": [
                    { "userId": "%s", "calendarId": "%s" }
                ],
                "query": "note",
                "organizers": [ "%s" ],
                "attendees": [ "%s" ]
            }
            """.formatted(userId, calendarId, organizerEmail, attendeeEmail);

        given()
            .body(requestBody)
            .post("/calendar/api/events/search")
            .then()
            .statusCode(200)
            .contentType(ContentType.JSON)
            .body("_total_hits", equalTo(0));
    }

    @Test
    default void shouldReturn200WhenQueryFieldIsMissing(TwakeCalendarGuiceServer server) {
        CalendarURL calendarURL = defaultCalendarURL(server);
        String userId = calendarURL.base().value();
        String calendarId = calendarURL.calendarId().value();
        String organizerEmail = "organizer@linagora.com";
        String attendeeEmail = "attendee@linagora.com";

        String requestBody = """
            {
                "calendars": [
                    { "userId": "%s", "calendarId": "%s" }
                ],
                "organizers": [ "%s" ],
                "attendees": [ "%s" ]
            }
            """.formatted(userId, calendarId, organizerEmail, attendeeEmail);

        given()
            .body(requestBody)
            .post("/calendar/api/events/search?limit=30&offset=0")
            .then()
            .statusCode(200);
    }

    @Test
    default void shouldReturn200WhenOnlyQueryFieldIsPresent(TwakeCalendarGuiceServer server) {
        String requestBody = """
            {
                "query": "note"
            }
            """;

        given()
            .body(requestBody)
            .post("/calendar/api/events/search?limit=30&offset=0")
            .then()
            .statusCode(200)
            .body("_total_hits", equalTo(0));
    }

    @Test
    default void shouldAcceptEmptyQueryField(TwakeCalendarGuiceServer server) {
        String requestBody = """
            {
                "query": ""
            }
            """;

        given()
            .body(requestBody)
            .post("/calendar/api/events/search?limit=30&offset=0")
            .then()
            .statusCode(200)
            .body("_total_hits", equalTo(0));
    }

    @Test
    default void shouldReturn400WhenOrganizerEmailIsInvalid(TwakeCalendarGuiceServer server) {
        CalendarURL calendarURL = defaultCalendarURL(server);
        String userId = calendarURL.base().value();
        String calendarId = calendarURL.calendarId().value();

        String requestBody = """
            {
                "calendars": [
                    { "userId": "%s", "calendarId": "%s" }
                ],
                "query": "Organizer",
                "organizers": [ "invalid-email" ]
            }
            """.formatted(userId, calendarId);

        given()
            .body(requestBody)
            .post("/calendar/api/events/search?limit=30&offset=0")
            .then()
            .statusCode(400)
            .body("error.code", equalTo(400))
            .body("error.message", equalTo("Bad request"))
            .body("error.details", equalTo("Invalid organizer email address"));
    }

    @Test
    default void shouldReturn400WhenAttendeeEmailIsInvalid(TwakeCalendarGuiceServer server) {
        CalendarURL calendarURL = defaultCalendarURL(server);
        String userId = calendarURL.base().value();
        String calendarId = calendarURL.calendarId().value();

        String requestBody = """
            {
                "calendars": [
                    { "userId": "%s", "calendarId": "%s" }
                ],
                "query": "Attendee",
                "attendees": [ "invalid-email" ]
            }
            """.formatted(userId, calendarId);

        given()
            .body(requestBody)
            .post("/calendar/api/events/search?limit=30&offset=0")
            .then()
            .statusCode(400)
            .body("error.code", equalTo(400))
            .body("error.message", equalTo("Bad request"))
            .body("error.details", equalTo("Invalid attendee email address"));
    }

    @Test
    default void shouldReturn400WhenUserIdIsMissing(TwakeCalendarGuiceServer server) {
        String calendarId = "6053022c9da5ef001f430b43";

        String requestBody = """
        {
            "calendars": [
                { "calendarId": "%s" }
            ],
            "query": "test"
        }
        """.formatted(calendarId);

        given()
            .body(requestBody)
            .post("/calendar/api/events/search?limit=10&offset=0")
            .then()
            .statusCode(400)
            .body("error.code", equalTo(400))
            .body("error.message", equalTo("Bad request"))
            .body("error.details", equalTo("userId field is missing"));
    }

    @Test
    default void shouldReturn400WhenCalendarIdIsMissing(TwakeCalendarGuiceServer server) {
        String userId = "6053022c9da5ef001f430b43";

        String requestBody = """
        {
            "calendars": [
                { "userId": "%s" }
            ],
            "query": "test"
        }
        """.formatted(userId);

        given()
            .body(requestBody)
            .post("/calendar/api/events/search?limit=10&offset=0")
            .then()
            .statusCode(400)
            .body("error.code", equalTo(400))
            .body("error.message", equalTo("Bad request"))
            .body("error.details", equalTo("calendarId field is missing"));
    }

    @Test
    default void shouldAcceptAsManyCalendarsAsTheLimit(TwakeCalendarGuiceServer server) {
        given()
            .body(requestWithCalendars(calendarRefs(256)))
            .post("/calendar/api/events/search")
        .then()
            .statusCode(200);
    }

    @Test
    default void shouldCountARepeatedCalendarOnce(TwakeCalendarGuiceServer server) {
        given()
            .body(requestWithCalendars(Stream.concat(calendarRefs(256), calendarRefs(1))))
            .post("/calendar/api/events/search")
        .then()
            .statusCode(200);
    }

    @Test
    default void shouldReturn400WhenMoreCalendarsThanTheLimit(TwakeCalendarGuiceServer server) {
        given()
            .body(requestWithCalendars(calendarRefs(257)))
            .post("/calendar/api/events/search")
        .then()
            .statusCode(400)
            .body("error.code", equalTo(400))
            .body("error.message", equalTo("Bad request"))
            .body("error.details", equalTo("Must not request more than 256 calendars"));
    }

    private static Stream<String> calendarRefs(int count) {
        return IntStream.range(0, count)
            .mapToObj(i -> "{\"userId\": \"6053022c9da5ef001f430b43\", \"calendarId\": \"calendar-%d\"}".formatted(i));
    }

    private static String requestWithCalendars(Stream<String> calendarRefs) {
        return "{\"query\": \"test\", \"calendars\": [%s]}".formatted(calendarRefs.collect(Collectors.joining(",")));
    }

    @Test
    default void shouldReturn400WhenLimitIsInvalid(TwakeCalendarGuiceServer server) {
        String userId = "6053022c9da5ef001f430b43";
        String calendarId = "6053022c9da5ef001f430b43";

        String requestBody = """
        {
            "calendars": [
                { "userId": "%s", "calendarId": "%s" }
            ],
            "query": "test"
        }
        """.formatted(userId, calendarId);

        given()
            .body(requestBody)
            .post("/calendar/api/events/search?limit=invalid&offset=0")
            .then()
            .statusCode(400)
            .body("error.code", equalTo(400))
            .body("error.message", equalTo("Bad request"))
            .body("error.details", equalTo("Invalid limit param: invalid"));
    }

    @Test
    default void shouldReturn400WhenLimitIsNegative(TwakeCalendarGuiceServer server) {
        String userId = "6053022c9da5ef001f430b43";
        String calendarId = "6053022c9da5ef001f430b43";

        String requestBody = """
        {
            "calendars": [
                { "userId": "%s", "calendarId": "%s" }
            ],
            "query": "test"
        }
        """.formatted(userId, calendarId);

        given()
            .body(requestBody)
            .post("/calendar/api/events/search?limit=-1&offset=0")
            .then()
            .statusCode(400)
            .body("error.code", equalTo(400))
            .body("error.message", equalTo("Bad request"))
            .body("error.details", equalTo("limit param must be positive"));
    }

    @Test
    default void shouldReturn400WhenBodyIsMalformedJson(TwakeCalendarGuiceServer server) {
        given()
            .body("{bad")
            .post("/calendar/api/events/search?limit=30&offset=0")
            .then()
            .statusCode(400)
            .body("error.code", equalTo(400))
            .body("error.message", equalTo("Bad request"))
            .body("error.details", startsWith("Invalid request body"));
    }

    @Test
    default void shouldReturn400WhenCalendarsIsNotAnArray(TwakeCalendarGuiceServer server) {
        given()
            .body("""
                { "query": "test", "calendars": "x" }
                """)
            .post("/calendar/api/events/search?limit=30&offset=0")
            .then()
            .statusCode(400)
            .body("error.code", equalTo(400))
            .body("error.message", equalTo("Bad request"))
            .body("error.details", equalTo("Invalid request body: 'calendars' must be an array"));
    }

    @Test
    default void shouldReturn400WhenCalendarsHoldsANullElement(TwakeCalendarGuiceServer server) {
        given()
            .body("""
                { "query": "test", "calendars": [null] }
                """)
            .post("/calendar/api/events/search?limit=30&offset=0")
            .then()
            .statusCode(400)
            .body("error.code", equalTo(400))
            .body("error.message", equalTo("Bad request"))
            .body("error.details", equalTo("Invalid request body: 'calendars[0]' must be a JSON object"));
    }

    @Test
    default void shouldReturn400WhenOrganizersHoldsANullElement(TwakeCalendarGuiceServer server) {
        given()
            .body("""
                { "query": "test", "organizers": [null] }
                """)
            .post("/calendar/api/events/search?limit=30&offset=0")
            .then()
            .statusCode(400)
            .body("error.code", equalTo(400))
            .body("error.message", equalTo("Bad request"))
            .body("error.details", equalTo("Invalid request body: 'organizers[0]' must be a string"));
    }

    @Test
    default void shouldReturn400WhenAttendeesHoldsANullElement(TwakeCalendarGuiceServer server) {
        given()
            .body("""
                { "query": "test", "attendees": [null] }
                """)
            .post("/calendar/api/events/search?limit=30&offset=0")
            .then()
            .statusCode(400)
            .body("error.code", equalTo(400))
            .body("error.message", equalTo("Bad request"))
            .body("error.details", equalTo("Invalid request body: 'attendees[0]' must be a string"));
    }

    @Test
    default void shouldReturn400WhenQueryIsNotAString(TwakeCalendarGuiceServer server) {
        given()
            .body("""
                { "query": 123, "calendars": [] }
                """)
            .post("/calendar/api/events/search?limit=30&offset=0")
            .then()
            .statusCode(400)
            .body("error.code", equalTo(400))
            .body("error.message", equalTo("Bad request"))
            .body("error.details", equalTo("Invalid request body: 'query' must be a string"));
    }

    @Test
    default void shouldReturn400WhenBodyIsMissing(TwakeCalendarGuiceServer server) {
        given()
            .post("/calendar/api/events/search?limit=30&offset=0")
            .then()
            .statusCode(400)
            .body("error.code", equalTo(400))
            .body("error.message", equalTo("Bad request"))
            .body("error.details", equalTo("Invalid request body: a JSON body is required"));
    }

    @Test
    default void shouldReturn400WhenBodyIsJsonNull(TwakeCalendarGuiceServer server) {
        given()
            .body("null")
            .post("/calendar/api/events/search?limit=30&offset=0")
            .then()
            .statusCode(400)
            .body("error.code", equalTo(400))
            .body("error.details", equalTo("Invalid request body: a JSON body is required"));
    }

    @Test
    default void shouldReturn400WhenBodyIsNotAnObject(TwakeCalendarGuiceServer server) {
        given()
            .body("[]")
            .post("/calendar/api/events/search?limit=30&offset=0")
            .then()
            .statusCode(400)
            .body("error.code", equalTo(400))
            .body("error.details", equalTo("Invalid request body: the body must be a JSON object"));
    }

    @Test
    default void shouldReturn400WhenCalendarRefIsNotAnObject(TwakeCalendarGuiceServer server) {
        given()
            .body("""
                { "calendars": ["x"] }
                """)
            .post("/calendar/api/events/search?limit=30&offset=0")
            .then()
            .statusCode(400)
            .body("error.code", equalTo(400))
            .body("error.details", equalTo("Invalid request body: 'calendars[0]' must be a JSON object"));
    }

    @Test
    default void shouldReturn400WithoutInternalsWhenFieldIsUnknown(TwakeCalendarGuiceServer server) {
        given()
            .body("""
                { "unknown": "x" }
                """)
            .post("/calendar/api/events/search?limit=30&offset=0")
            .then()
            .statusCode(400)
            .body("error.code", equalTo(400))
            .body("error.details", equalTo("Invalid request body: unknown field 'unknown'"));
    }

    @Test
    default void selfLinkShouldNotDuplicateQueryString(TwakeCalendarGuiceServer server) {
        CalendarURL calendarURL = defaultCalendarURL(server);

        given()
            .body("""
                {
                    "calendars": [
                        { "userId": "%s", "calendarId": "%s" }
                    ],
                    "query": "test"
                }
                """.formatted(calendarURL.base().value(), calendarURL.calendarId().value()))
            .post("/calendar/api/events/search?limit=30&offset=0")
            .then()
            .statusCode(200)
            .body("_links.self.href", equalTo("/calendar/api/events/search?limit=30&offset=0"));
    }

    @Test
    default void shouldReturn400WhenOffsetIsInvalid(TwakeCalendarGuiceServer server) {
        String userId = "6053022c9da5ef001f430b43";
        String calendarId = "6053022c9da5ef001f430b43";

        String requestBody = """
        {
            "calendars": [
                { "userId": "%s", "calendarId": "%s" }
            ],
            "query": "test"
        }
        """.formatted(userId, calendarId);

        given()
            .body(requestBody)
            .post("/calendar/api/events/search?limit=10&offset=invalid")
            .then()
            .statusCode(400)
            .body("error.code", equalTo(400))
            .body("error.message", equalTo("Bad request"))
            .body("error.details", equalTo("Invalid offset param: invalid"));
    }

    @Test
    default void shouldReturn400WhenOffsetIsNegative(TwakeCalendarGuiceServer server) {
        String userId = "6053022c9da5ef001f430b43";
        String calendarId = "6053022c9da5ef001f430b43";

        String requestBody = """
        {
            "calendars": [
                { "userId": "%s", "calendarId": "%s" }
            ],
            "query": "test"
        }
        """.formatted(userId, calendarId);

        given()
            .body(requestBody)
            .post("/calendar/api/events/search?limit=10&offset=-1")
            .then()
            .statusCode(400)
            .body("error.code", equalTo(400))
            .body("error.message", equalTo("Bad request"))
            .body("error.details", equalTo("offset param must be non-negative"));
    }

    @Test
    default void shouldReturnVideoconferenceUrlInSearchResults(TwakeCalendarGuiceServer server) {
        CalendarURL calendarURL = defaultCalendarURL(server);
        String userId = calendarURL.base().value();
        String calendarId = calendarURL.calendarId().value();
        String videoconferenceUrl = "https://meet.linagora.com/sje-ntan-voo";

        EventFields event = EventFields.builder()
            .uid("event-with-video")
            .summary("Meeting with video")
            .description("Video conference meeting")
            .start(Instant.parse("2025-04-19T11:00:00Z"))
            .end(Instant.parse("2025-04-19T11:30:00Z"))
            .clazz("PUBLIC")
            .allDay(false)
            .isRecurrentMaster(false)
            .videoconferenceUrl(videoconferenceUrl)
            .calendarURL(calendarURL)
            .dtStamp(Instant.parse("2025-04-18T07:47:48Z"))
            .build();

        server.getProbe(CalendarDataProbe.class).indexCalendar(CalendarEvents.of(event));

        String requestBody = """
            {
                "calendars": [
                    { "userId": "%s", "calendarId": "%s" }
                ],
                "query": "video"
            }
            """.formatted(userId, calendarId);

        given()
            .body(requestBody)
            .post("/calendar/api/events/search")
            .then()
            .statusCode(200)
            .contentType(ContentType.JSON)
            .body("_total_hits", equalTo(1))
            .body("_embedded.events[0].data.uid", equalTo("event-with-video"))
            .body("_embedded.events[0].data.x-openpaas-videoconference", equalTo(videoconferenceUrl));
    }

    @Test
    default void shouldFilterByBookingLinkWhenProvided(TwakeCalendarGuiceServer server) {
        CalendarURL calendarURL = defaultCalendarURL(server);
        String userId = calendarURL.base().value();
        String calendarId = calendarURL.calendarId().value();
        String bookingLink = "a1b2c3d4-e5f6-4a5b-8c7d-0e1f2a3b4c5d";

        EventFields bookedEvent = EventFields.builder()
            .uid("booked-event")
            .summary("Booked slot")
            .start(Instant.parse("2025-04-19T11:00:00Z"))
            .end(Instant.parse("2025-04-19T11:30:00Z"))
            .clazz("PUBLIC")
            .allDay(false)
            .isRecurrentMaster(false)
            .bookingLinkId(bookingLink)
            .calendarURL(calendarURL)
            .dtStamp(Instant.parse("2025-04-18T07:47:48Z"))
            .build();

        EventFields otherEvent = EventFields.builder()
            .uid("other-event")
            .summary("Booked slot")
            .start(Instant.parse("2025-04-20T11:00:00Z"))
            .end(Instant.parse("2025-04-20T11:30:00Z"))
            .clazz("PUBLIC")
            .allDay(false)
            .isRecurrentMaster(false)
            .calendarURL(calendarURL)
            .dtStamp(Instant.parse("2025-04-18T07:47:48Z"))
            .build();

        server.getProbe(CalendarDataProbe.class).indexCalendar(CalendarEvents.of(bookedEvent));
        server.getProbe(CalendarDataProbe.class).indexCalendar(CalendarEvents.of(otherEvent));

        String requestBody = """
            {
                "calendars": [
                    { "userId": "%s", "calendarId": "%s" }
                ],
                "query": "Booked",
                "bookingLink": "%s"
            }
            """.formatted(userId, calendarId, bookingLink);

        given()
            .body(requestBody)
            .post("/calendar/api/events/search")
            .then()
            .statusCode(200)
            .contentType(ContentType.JSON)
            .body("_total_hits", equalTo(1))
            .body("_embedded.events[0].data.uid", equalTo("booked-event"))
            .body("_embedded.events[0].data.x-openpaas-booking-link", equalTo(bookingLink));
    }

    private CalendarURL defaultCalendarURL(TwakeCalendarGuiceServer server) {
        return CalendarURL.from(server.getProbe(CalendarDataProbe.class).userId(USERNAME));
    }
}

