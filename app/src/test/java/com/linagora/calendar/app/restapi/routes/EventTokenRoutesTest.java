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

import static com.linagora.calendar.app.restapi.routes.ImportRouteTest.mailSenderConfigurationFunction;
import static com.linagora.calendar.storage.TestFixture.TECHNICAL_TOKEN_SERVICE_TESTING;
import static io.restassured.RestAssured.given;
import static io.restassured.config.EncoderConfig.encoderConfig;
import static io.restassured.config.RestAssuredConfig.newConfig;
import static io.restassured.http.ContentType.JSON;
import static net.javacrumbs.jsonunit.assertj.JsonAssertions.assertThatJson;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;

import org.apache.http.HttpStatus;
import org.apache.james.utils.WebAdminGuiceProbe;
import org.awaitility.Awaitility;
import org.awaitility.core.ConditionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.linagora.calendar.app.AppTestHelper;
import com.linagora.calendar.app.TwakeCalendarConfiguration;
import com.linagora.calendar.app.TwakeCalendarExtension;
import com.linagora.calendar.app.TwakeCalendarGuiceServer;
import com.linagora.calendar.app.modules.CalendarDataProbe;
import com.linagora.calendar.dav.CalDavClient;
import com.linagora.calendar.dav.DavModuleTestHelper;
import com.linagora.calendar.dav.DavTestHelper;
import com.linagora.calendar.dav.SabreDavExtension;
import com.linagora.calendar.dav.SabreDavProvisioningService;
import com.linagora.calendar.dav.dto.SubscribedCalendarRequest;
import com.linagora.calendar.restapi.RestApiServerProbe;
import com.linagora.calendar.smtp.MailSenderConfiguration;
import com.linagora.calendar.smtp.MockSmtpServerExtension;
import com.linagora.calendar.storage.CalendarURL;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.model.TeamCalendarId;

import io.restassured.RestAssured;
import io.restassured.authentication.PreemptiveBasicAuthScheme;
import io.restassured.builder.RequestSpecBuilder;
import io.restassured.path.json.JsonPath;
import io.restassured.specification.RequestSpecification;
import net.javacrumbs.jsonunit.core.Option;

class EventTokenRoutesTest {

    private static final String PASSWORD = "secret";

    @RegisterExtension
    @Order(1)
    static SabreDavExtension sabreDavExtension = SabreDavExtension.shared();

    @RegisterExtension
    @Order(2)
    static final MockSmtpServerExtension mockSmtpExtension = new MockSmtpServerExtension();

    @RegisterExtension
    @Order(3)
    static TwakeCalendarExtension twakeCalendarExtension = new TwakeCalendarExtension(
        TwakeCalendarConfiguration.builder()
            .configurationFromClasspath()
            .userChoice(TwakeCalendarConfiguration.UserChoice.MEMORY)
            .dbChoice(TwakeCalendarConfiguration.DbChoice.MONGODB),
        AppTestHelper.OIDC_BY_PASS_MODULE,
        DavModuleTestHelper.FROM_SABRE_EXTENSION.apply(sabreDavExtension),
        binder -> binder.bind(MailSenderConfiguration.class)
            .toInstance(mailSenderConfigurationFunction.apply(mockSmtpExtension)));

    private static final ConditionFactory CALMLY_AWAIT = Awaitility.with()
        .pollInterval(Duration.ofMillis(200))
        .await()
        .atMost(Duration.ofSeconds(10));

    @AfterAll
    static void afterAll() {
        RestAssured.reset();
    }

    private OpenPaaSUser owner;
    private OpenPaaSUser otherUser;
    private DavTestHelper davTestHelper;
    private CalDavClient calDavClient;
    private RequestSpecification ownerSpecification;
    private RequestSpecification otherUserSpecification;
    private RequestSpecification anonymousSpecification;
    private RequestSpecification webAdminSpecification;
    private String eventId;

    @BeforeEach
    void setUp(TwakeCalendarGuiceServer server) throws Exception {
        owner = sabreDavExtension.newTestUser();
        otherUser = sabreDavExtension.newTestUser();
        CalendarDataProbe calendarDataProbe = server.getProbe(CalendarDataProbe.class);
        calendarDataProbe.addUserToRepository(owner.username(), PASSWORD);
        calendarDataProbe.addUserToRepository(otherUser.username(), PASSWORD);
        davTestHelper = new DavTestHelper(sabreDavExtension.dockerSabreDavSetup().davConfiguration(), TECHNICAL_TOKEN_SERVICE_TESTING);
        calDavClient = new CalDavClient(sabreDavExtension.dockerSabreDavSetup().davConfiguration(), TECHNICAL_TOKEN_SERVICE_TESTING);

        int port = server.getProbe(RestApiServerProbe.class).getPort().getValue();
        ownerSpecification = requestSpecification(port, owner);
        otherUserSpecification = requestSpecification(port, otherUser);
        anonymousSpecification = baseSpecification(port).build();
        webAdminSpecification = baseSpecification(server.getProbe(WebAdminGuiceProbe.class).getWebAdminPort().getValue()).build();

        eventId = "sabredav-" + UUID.randomUUID();
        davTestHelper.upsertCalendar(owner, eventIcs(eventId, "CONFIRMED"), eventId);

        clearSmtpMails();
    }

    private static RequestSpecification mockSmtpSpecification() {
        return new RequestSpecBuilder()
            .setPort(mockSmtpExtension.getMockSmtp().getRestApiPort())
            .setBasePath("")
            .build();
    }

    private static void clearSmtpMails() {
        given(mockSmtpSpecification()).delete("/smtpMails").then();
    }

    private static List<String> smtpMailRecipients() {
        JsonPath mails = given(mockSmtpSpecification()).get("/smtpMails").jsonPath();
        return IntStream.range(0, mails.getList("").size())
            .mapToObj(i -> mails.getString("[" + i + "].recipients[0].address"))
            .toList();
    }

    private String eventJCal(String token) {
        return given(anonymousSpecification)
            .queryParam("eventToken", token)
        .when()
            .get("/api/events")
        .then()
            .statusCode(HttpStatus.SC_OK)
            .extract()
            .body()
            .asString();
    }

    /**
     * The test event once attendees were added through a token: adding them bumps its SEQUENCE and DTSTAMP.
     */
    private String expectedEventJCal(String attendees) {
        return """
            {
              "eventJSON": [
                "vcalendar",
                [
                  ["version", {}, "text", "2.0"],
                  ["prodid", {}, "text", "${json-unit.any-string}"],
                  ["calscale", {}, "text", "GREGORIAN"]
                ],
                [
                  [
                    "vevent",
                    [
                      ["uid", {}, "text", "%s"],
                      ["dtstamp", {}, "date-time", "${json-unit.any-string}"],
                      ["dtstart", {}, "date-time", "2036-12-01T10:00:00Z"],
                      ["dtend", {}, "date-time", "2036-12-01T11:00:00Z"],
                      ["summary", {}, "text", "Team sync"],
                      ["status", {}, "text", "CONFIRMED"],
                      ["organizer", {"cn": "Owner"}, "cal-address", "mailto:%s"],
                      ["sequence", {}, "integer", 1],
                      %s
                    ],
                    []
                  ]
                ]
              ]
            }
            """.formatted(eventId, owner.username().asString(), attendees);
    }

    private String createAddAttendeeToken() {
        return createToken("""
            { "right": "ADD_ATTENDEE" }
            """);
    }

    /**
     * The event as stored by the owner, in the form an event token returns it.
     */
    private String storedEventJCal() {
        return storedEventJCal(eventId);
    }

    private String storedEventJCal(String uid) {
        return """
            {
              "eventJSON": [
                "vcalendar",
                [
                  ["version", {}, "text", "2.0"],
                  ["prodid", {}, "text", "${json-unit.any-string}"],
                  ["calscale", {}, "text", "GREGORIAN"]
                ],
                [
                  [
                    "vevent",
                    [
                      ["uid", {}, "text", "%s"],
                      ["dtstamp", {}, "date-time", "2026-01-01T00:00:00Z"],
                      ["dtstart", {}, "date-time", "2036-12-01T10:00:00Z"],
                      ["dtend", {}, "date-time", "2036-12-01T11:00:00Z"],
                      ["summary", {}, "text", "Team sync"],
                      ["status", {}, "text", "CONFIRMED"],
                      ["organizer", {"cn": "Owner"}, "cal-address", "mailto:%s"]
                    ],
                    []
                  ]
                ]
              ]
            }
            """.formatted(uid, owner.username().asString());
    }

    private String createToken(RequestSpecification specification, CalendarURL calendarURL, String right) {
        return createToken(specification, calendarURL, eventId, right);
    }

    private String createToken(RequestSpecification specification, CalendarURL calendarURL, String uid, String right) {
        return given(specification)
            .body("""
                { "right": "%s" }
                """.formatted(right))
        .when()
            .post("/api/events/" + calendarURL.base().value() + "/" + calendarURL.calendarId().value() + "/" + uid + "/eventTokens")
        .then()
            .statusCode(HttpStatus.SC_CREATED)
            .extract()
            .jsonPath()
            .getString("eventToken");
    }

    private CalendarURL delegateOwnerCalendar(OpenPaaSUser delegate, String rightKey) {
        davTestHelper.grantDelegation(owner, CalendarURL.from(owner.id()), delegate, rightKey);
        return CALMLY_AWAIT.until(() -> calDavClient.findUserCalendarList(delegate)
            .map(response -> response.calendars()
                .keySet()
                .stream()
                .filter(calendarURL -> !calendarURL.equals(CalendarURL.from(delegate.id())))
                .findFirst())
            .block(), Optional::isPresent).get();
    }

    private CalendarURL subscribeToOwnerCalendar(OpenPaaSUser subscriber) {
        return davTestHelper.subscribeToSharedCalendar(subscriber, SubscribedCalendarRequest.builder()
            .id(UUID.randomUUID().toString())
            .sourceUserId(owner.id().value())
            .sourceCalendarId(owner.id().value())
            .name("Owner calendar")
            .color("#123456")
            .readOnly(true)
            .build());
    }

    private static RequestSpecification requestSpecification(int port, OpenPaaSUser user) {
        PreemptiveBasicAuthScheme auth = new PreemptiveBasicAuthScheme();
        auth.setUserName(user.username().asString());
        auth.setPassword(PASSWORD);
        return baseSpecification(port).setAuth(auth).build();
    }

    private static RequestSpecBuilder baseSpecification(int port) {
        return new RequestSpecBuilder()
            .setPort(port)
            .setBasePath("")
            .setAccept(JSON)
            .setContentType(JSON)
            .setConfig(newConfig().encoderConfig(encoderConfig().defaultContentCharset(StandardCharsets.UTF_8)));
    }

    private String eventIcs(String uid, String status) {
        return eventIcs(uid, status, "ORGANIZER;CN=Owner:mailto:" + owner.username().asString() + "\n");
    }

    private String eventIcs(String uid, String status, String organizerAndAttendees) {
        return """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//Sabre//Sabre VObject 4.1.3//EN
            CALSCALE:GREGORIAN
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20260101T000000Z
            DTSTART:20361201T100000Z
            DTEND:20361201T110000Z
            SUMMARY:Team sync
            STATUS:%s
            %sEND:VEVENT
            END:VCALENDAR
            """.formatted(uid, status, organizerAndAttendees);
    }

    private String createToken(String body) {
        return given(ownerSpecification)
            .body(body)
        .when()
            .post("/api/events/" + owner.id().value() + "/" + owner.id().value() + "/" + eventId + "/eventTokens")
        .then()
            .statusCode(HttpStatus.SC_CREATED)
            .extract()
            .jsonPath()
            .getString("eventToken");
    }

    private String createViewToken() {
        return createToken("""
            { "right": "VIEW" }
            """);
    }

    @Nested
    class CreateToken {

        @Test
        void shouldReturnAPermanentTokenWhenExpirationIsNotSpecified() {
            // Given the owner asks for a token without specifying its expiration

            // When the token is created
            String response = given(ownerSpecification)
                .body("""
                    { "right": "VIEW" }
                    """)
            .when()
                .post("/api/events/" + owner.id().value() + "/" + owner.id().value() + "/" + eventId + "/eventTokens")
            .then()
                .statusCode(HttpStatus.SC_CREATED)
                .contentType(JSON)
                .extract()
                .body()
                .asString();

            // Then a token is returned with its right and without any expiration
            assertThatJson(response).isEqualTo("""
                {
                  "eventToken": "${json-unit.any-string}",
                  "right": "VIEW"
                }
                """);
        }

        @Test
        void shouldApplyRequestedExpiration() {
            // Given the owner asks for a token expiring at a given instant

            // When the token is created
            String response = given(ownerSpecification)
                .body("""
                    { "right": "ADD_ATTENDEE", "expiration": "2036-12-03T10:30:00Z" }
                    """)
            .when()
                .post("/api/events/" + owner.id().value() + "/" + owner.id().value() + "/" + eventId + "/eventTokens")
            .then()
                .statusCode(HttpStatus.SC_CREATED)
                .extract()
                .body()
                .asString();

            // Then it is returned with its right, expiring at that instant
            assertThatJson(response).isEqualTo("""
                {
                  "eventToken": "${json-unit.any-string}",
                  "right": "ADD_ATTENDEE",
                  "expiration": "2036-12-03T10:30:00Z"
                }
                """);
        }

        @Test
        void shouldReturn404WhenUserHasNoRightOnTheEvent() {
            // Given another user, granted no right on the owner's calendar, knows the path of the owner's event

            // When that user asks for a token of the event
            // Then the event is reported as not found
            given(otherUserSpecification)
                .body("""
                    { "right": "VIEW" }
                    """)
            .when()
                .post("/api/events/" + owner.id().value() + "/" + owner.id().value() + "/" + eventId + "/eventTokens")
            .then()
                .statusCode(HttpStatus.SC_NOT_FOUND);
        }

        @Test
        void shouldReturn404WhenEventDoesNotExist() {
            // Given no event is stored under the requested event id

            // When the owner asks for a token of it
            // Then the event is reported as not found
            given(ownerSpecification)
                .body("""
                    { "right": "VIEW" }
                    """)
            .when()
                .post("/api/events/" + owner.id().value() + "/" + owner.id().value() + "/unknown-event/eventTokens")
            .then()
                .statusCode(HttpStatus.SC_NOT_FOUND);
        }

        @Test
        void shouldReturn403WhenAddingAttendeesToAMeetingOrganizedBySomeoneElse() {
            // Given the owner invites another user to its meeting, which the DAV server delivers to the calendar of
            // that user
            davTestHelper.updateCalendar(owner, eventIcs(eventId, "CONFIRMED", """
                ORGANIZER;CN=Owner:mailto:%s
                ATTENDEE;PARTSTAT=NEEDS-ACTION:mailto:%s
                """.formatted(owner.username().asString(), otherUser.username().asString())), eventId);
            String attendeeCopyId = CALMLY_AWAIT.until(() -> davTestHelper.findFirstEventId(otherUser), Optional::isPresent).get();

            // When the attendee asks for a token of its copy allowing to add attendees
            // Then the request is forbidden: the DAV server would not invite them on behalf of the organizer
            given(otherUserSpecification)
                .body("""
                    { "right": "ADD_ATTENDEE" }
                    """)
            .when()
                .post("/api/events/" + otherUser.id().value() + "/" + otherUser.id().value() + "/" + attendeeCopyId + "/eventTokens")
            .then()
                .statusCode(HttpStatus.SC_FORBIDDEN);
        }

        @Test
        void shouldReturnTheMeetingToTheHolderOfAViewTokenCreatedByAnAttendee() {
            // Given the owner invites another user to its meeting, which the DAV server delivers to the calendar of
            // that user
            davTestHelper.updateCalendar(owner, eventIcs(eventId, "CONFIRMED", """
                ORGANIZER;CN=Owner:mailto:%s
                ATTENDEE;PARTSTAT=NEEDS-ACTION:mailto:%s
                """.formatted(owner.username().asString(), otherUser.username().asString())), eventId);
            String attendeeCopyId = CALMLY_AWAIT.until(() -> davTestHelper.findFirstEventId(otherUser), Optional::isPresent).get();

            // When the attendee creates a token of its copy allowing to view it
            String token = given(otherUserSpecification)
                .body("""
                    { "right": "VIEW" }
                    """)
            .when()
                .post("/api/events/" + otherUser.id().value() + "/" + otherUser.id().value() + "/" + attendeeCopyId + "/eventTokens")
            .then()
                .statusCode(HttpStatus.SC_CREATED)
                .extract()
                .jsonPath()
                .getString("eventToken");

            // Then whoever holds the token reads the meeting
            assertThatJson(eventJCal(token))
                .withOptions(Option.IGNORING_ARRAY_ORDER, Option.IGNORING_EXTRA_ARRAY_ITEMS, Option.IGNORING_EXTRA_FIELDS)
                .inPath("$.eventJSON[2][0][1]")
                .isEqualTo("""
                    [
                      ["uid", {}, "text", "%s"],
                      ["dtstart", {}, "date-time", "2036-12-01T10:00:00Z"],
                      ["dtend", {}, "date-time", "2036-12-01T11:00:00Z"],
                      ["summary", {}, "text", "Team sync"],
                      ["organizer", {"cn": "Owner"}, "cal-address", "mailto:%s"],
                      ["attendee", {"partstat": "NEEDS-ACTION"}, "cal-address", "mailto:%s"]
                    ]
                    """.formatted(eventId, owner.username().asString(), otherUser.username().asString()));
        }

        @Test
        void shouldReturn403WhenAddingAttendeesToAnEventWithoutOrganizer() {
            // Given a personal event without organizer
            String personalEventId = "sabredav-" + UUID.randomUUID();
            davTestHelper.upsertCalendar(owner, eventIcs(personalEventId, "CONFIRMED", ""), personalEventId);

            // When the owner asks for a token of it allowing to add attendees
            // Then the request is forbidden
            given(ownerSpecification)
                .body("""
                    { "right": "ADD_ATTENDEE" }
                    """)
            .when()
                .post("/api/events/" + owner.id().value() + "/" + owner.id().value() + "/" + personalEventId + "/eventTokens")
            .then()
                .statusCode(HttpStatus.SC_FORBIDDEN);
        }

        @Test
        void shouldCreateAViewTokenOfAnEventWithoutOrganizer() {
            // Given a personal event without organizer
            String personalEventId = "sabredav-" + UUID.randomUUID();
            davTestHelper.upsertCalendar(owner, eventIcs(personalEventId, "CONFIRMED", ""), personalEventId);

            // When the owner asks for a token of it allowing to view it
            // Then the token is created
            given(ownerSpecification)
                .body("""
                    { "right": "VIEW" }
                    """)
            .when()
                .post("/api/events/" + owner.id().value() + "/" + owner.id().value() + "/" + personalEventId + "/eventTokens")
            .then()
                .statusCode(HttpStatus.SC_CREATED);
        }

        @ParameterizedTest
        @CsvSource({"PRIVATE, VIEW", "PRIVATE, ADD_ATTENDEE", "CONFIDENTIAL, VIEW", "CONFIDENTIAL, ADD_ATTENDEE"})
        void shouldCreateATokenWhenTheOwnerAsksForATokenOfAPrivateEvent(String classification, String right) {
            // Given a meeting of the owner that is private or confidential
            String privateEventId = "sabredav-" + UUID.randomUUID();
            davTestHelper.upsertCalendar(owner, eventIcs(privateEventId, "CONFIRMED",
                "CLASS:" + classification + "\nORGANIZER;CN=Owner:mailto:" + owner.username().asString() + "\n"), privateEventId);

            // When the owner asks for a token of it
            // Then the token is created
            given(ownerSpecification)
                .body("""
                    { "right": "%s" }
                    """.formatted(right))
            .when()
                .post("/api/events/" + owner.id().value() + "/" + owner.id().value() + "/" + privateEventId + "/eventTokens")
            .then()
                .statusCode(HttpStatus.SC_CREATED);
        }

        @ParameterizedTest
        @ValueSource(strings = {"PRIVATE", "X-PERSONAL"})
        void shouldReturn403WhenADelegateAsksForATokenOfAPrivateEventItCanOnlySeeReduced(String classification) {
            // Given a private meeting of the owner (any CLASS but PUBLIC), which a delegate only reads reduced to its time slot
            String privateEventId = "sabredav-" + UUID.randomUUID();
            davTestHelper.upsertCalendar(owner, eventIcs(privateEventId, "CONFIRMED",
                "CLASS:" + classification + "\nDESCRIPTION:Secret agenda\nORGANIZER;CN=Owner:mailto:" + owner.username().asString() + "\n"), privateEventId);
            CalendarURL delegatedCalendar = delegateOwnerCalendar(otherUser, "dav:read");

            // When the delegate asks for a token of it through its instance of the calendar
            // Then the request is forbidden
            given(otherUserSpecification)
                .body("""
                    { "right": "VIEW" }
                    """)
            .when()
                .post("/api/events/" + delegatedCalendar.base().value() + "/" + delegatedCalendar.calendarId().value() + "/" + privateEventId + "/eventTokens")
            .then()
                .statusCode(HttpStatus.SC_FORBIDDEN);
        }

        @ParameterizedTest
        @ValueSource(strings = {
            "{}",
            "{ \"right\": \"UNKNOWN\" }",
            "{ \"right\": \"VIEW\", \"expiration\": \"2020-01-01T00:00:00Z\" }",
            "{ \"right\": \"VIEW\", \"expiration\": \"2036-12-03\" }",
            "{ \"right\": \"VIEW\", \"expiration\": \"2036-12-03T10:30:00\" }",
            "{ \"right\": \"VIEW\", \"expiration\": 7 }",
            "not json"
        })
        void shouldReturn400WhenBodyIsInvalid(String body) {
            // Given a body with a missing or invalid field

            // When the owner asks for a token with it
            // Then the request is rejected
            given(ownerSpecification)
                .body(body)
            .when()
                .post("/api/events/" + owner.id().value() + "/" + owner.id().value() + "/" + eventId + "/eventTokens")
            .then()
                .statusCode(HttpStatus.SC_BAD_REQUEST);
        }

        @Test
        void shouldReturn401WhenUnauthenticated() {
            // Given an anonymous client

            // When it asks for a token
            // Then authentication is required
            given(anonymousSpecification)
                .body("""
                    { "right": "VIEW" }
                    """)
            .when()
                .post("/api/events/" + owner.id().value() + "/" + owner.id().value() + "/" + eventId + "/eventTokens")
            .then()
                .statusCode(HttpStatus.SC_UNAUTHORIZED);
        }

        @Test
        void shouldShareTheEventThroughTheInstanceOfAReadOnlyDelegate() {
            // Given the owner delegated its calendar read only to another user
            CalendarURL delegatedCalendar = delegateOwnerCalendar(otherUser, "dav:read");

            // When the delegate creates a token of the event through its instance of the calendar
            String token = createToken(otherUserSpecification, delegatedCalendar, "VIEW");

            // Then the token gives access to the event
            assertThatJson(eventJCal(token))
                .withOptions(Option.IGNORING_ARRAY_ORDER)
                .isEqualTo(storedEventJCal());
        }

        @Test
        void shouldReturn403WhenReadOnlyDelegateAsksToAddAttendees() {
            // Given the owner delegated its calendar read only to another user
            CalendarURL delegatedCalendar = delegateOwnerCalendar(otherUser, "dav:read");

            // When the delegate asks for a token allowing to add attendees
            // Then the request is forbidden
            given(otherUserSpecification)
                .body("""
                    { "right": "ADD_ATTENDEE" }
                    """)
            .when()
                .post("/api/events/" + delegatedCalendar.base().value() + "/" + delegatedCalendar.calendarId().value() + "/" + eventId + "/eventTokens")
            .then()
                .statusCode(HttpStatus.SC_FORBIDDEN);
        }

        @Test
        void shouldShareTheEventThroughASubscriptionToAPublicCalendar() {
            // Given the owner made its calendar public read only, and another user subscribed to it
            calDavClient.updateCalendarAcl(owner.username(), CalendarURL.from(owner.id()), CalDavClient.PublicRight.READ).block();
            CalendarURL subscription = subscribeToOwnerCalendar(otherUser);

            // When the subscriber creates a token of the event through its subscription
            String token = createToken(otherUserSpecification, subscription, "VIEW");

            // Then the token gives access to the event
            assertThatJson(eventJCal(token))
                .withOptions(Option.IGNORING_ARRAY_ORDER)
                .isEqualTo(storedEventJCal());
        }

        @Test
        void shouldReturn403WhenSubscriberToReadOnlyPublicCalendarAsksToAddAttendees() {
            // Given the owner made its calendar public read only, and another user subscribed to it
            calDavClient.updateCalendarAcl(owner.username(), CalendarURL.from(owner.id()), CalDavClient.PublicRight.READ).block();
            CalendarURL subscription = subscribeToOwnerCalendar(otherUser);

            // When the subscriber asks for a token allowing to add attendees
            // Then the request is forbidden
            given(otherUserSpecification)
                .body("""
                    { "right": "ADD_ATTENDEE" }
                    """)
            .when()
                .post("/api/events/" + subscription.base().value() + "/" + subscription.calendarId().value() + "/" + eventId + "/eventTokens")
            .then()
                .statusCode(HttpStatus.SC_FORBIDDEN);
        }
    }

    @Nested
    class ListTokens {

        @Test
        void shouldReturnTokensOfTheEvent() {
            // Given two tokens of the event and one of another event of the owner
            String viewToken = createViewToken();
            String addAttendeeToken = createToken("""
                { "right": "ADD_ATTENDEE", "expiration": "2036-12-03T10:30:00Z" }
                """);
            String otherEventId = "sabredav-" + UUID.randomUUID();
            davTestHelper.upsertCalendar(owner, eventIcs(otherEventId, "CONFIRMED"), otherEventId);
            given(ownerSpecification)
                .body("""
                    { "right": "VIEW" }
                    """)
                .post("/api/events/" + owner.id().value() + "/" + owner.id().value() + "/" + otherEventId + "/eventTokens")
            .then()
                .statusCode(HttpStatus.SC_CREATED);

            // When the owner lists the tokens of the event
            String response = given(ownerSpecification)
            .when()
                .get("/api/events/" + owner.id().value() + "/" + owner.id().value() + "/" + eventId + "/eventTokens")
            .then()
                .statusCode(HttpStatus.SC_OK)
                .contentType(JSON)
                .extract()
                .body()
                .asString();

            // Then only the two tokens of that event are returned with their right, and their expiration when they have one
            assertThatJson(response)
                .withOptions(Option.IGNORING_ARRAY_ORDER)
                .isEqualTo("""
                    [
                      { "eventToken": "%s", "right": "VIEW" },
                      { "eventToken": "%s", "right": "ADD_ATTENDEE", "expiration": "2036-12-03T10:30:00Z" }
                    ]
                    """.formatted(viewToken, addAttendeeToken));
        }

        @Test
        void shouldReturnEmptyListWhenEventHasNoToken() {
            // Given the event has no token

            // When the owner lists its tokens
            String response = given(ownerSpecification)
            .when()
                .get("/api/events/" + owner.id().value() + "/" + owner.id().value() + "/" + eventId + "/eventTokens")
            .then()
                .statusCode(HttpStatus.SC_OK)
                .extract()
                .body()
                .asString();

            // Then an empty list is returned
            assertThatJson(response).isEqualTo("[]");
        }

        @Test
        void shouldNotReturnTokensCreatedByOtherUsers() {
            // Given the owner created a token of the event
            createViewToken();

            // When another user lists the tokens of the event
            String response = given(otherUserSpecification)
            .when()
                .get("/api/events/" + owner.id().value() + "/" + owner.id().value() + "/" + eventId + "/eventTokens")
            .then()
                .statusCode(HttpStatus.SC_OK)
                .extract()
                .body()
                .asString();

            // Then the token of the owner is not disclosed
            assertThatJson(response).isEqualTo("[]");
        }

        @Test
        void shouldReturnOnlyTheTokensOfTheCallerWhenSeveralUsersSharedTheEventThroughTheSamePath() {
            // Given a delegate allowed to read the calendar of the owner
            delegateOwnerCalendar(otherUser, "dav:read");
            CalendarURL ownerCalendar = CalendarURL.from(owner.id());

            // And the owner and the delegate each created a token through the calendar of the owner
            String ownerToken = createToken(ownerSpecification, ownerCalendar, "VIEW");
            String delegateToken = createToken(otherUserSpecification, ownerCalendar, "VIEW");

            // When each of them lists the tokens of the event through that path
            String ownerResponse = given(ownerSpecification)
            .when()
                .get("/api/events/" + owner.id().value() + "/" + owner.id().value() + "/" + eventId + "/eventTokens")
            .then()
                .statusCode(HttpStatus.SC_OK)
                .extract()
                .body()
                .asString();
            String delegateResponse = given(otherUserSpecification)
            .when()
                .get("/api/events/" + owner.id().value() + "/" + owner.id().value() + "/" + eventId + "/eventTokens")
            .then()
                .statusCode(HttpStatus.SC_OK)
                .extract()
                .body()
                .asString();

            // Then each of them only gets the token it created
            assertThatJson(ownerResponse).isEqualTo("""
                [ { "eventToken": "%s", "right": "VIEW" } ]
                """.formatted(ownerToken));
            assertThatJson(delegateResponse).isEqualTo("""
                [ { "eventToken": "%s", "right": "VIEW" } ]
                """.formatted(delegateToken));
        }
    }

    @Nested
    class GetTokenRight {

        @Test
        void shouldReturnOnlyTheRightOfTheToken() {
            // Given a token granting to add attendees to the event
            String token = createToken("""
                { "right": "ADD_ATTENDEE" }
                """);

            // When an anonymous client looks the token up
            String response = given(anonymousSpecification)
            .when()
                .get("/api/eventTokens/" + token)
            .then()
                .statusCode(HttpStatus.SC_OK)
                .contentType(JSON)
                .extract()
                .body()
                .asString();

            // Then only the right is disclosed
            assertThatJson(response).isEqualTo("""
                { "right": "ADD_ATTENDEE" }
                """);
        }

        @Test
        void shouldReturn404WhenTokenIsUnknown() {
            // Given no token was issued with that value

            // When an anonymous client looks it up
            // Then it is reported as not found
            given(anonymousSpecification)
            .when()
                .get("/api/eventTokens/" + UUID.randomUUID())
            .then()
                .statusCode(HttpStatus.SC_NOT_FOUND);
        }

        @Test
        void shouldReturn400WhenTokenIsMalformed() {
            // Given a value which cannot be a token

            // When an anonymous client looks it up
            // Then the request is rejected
            given(anonymousSpecification)
            .when()
                .get("/api/eventTokens/not-a-token")
            .then()
                .statusCode(HttpStatus.SC_BAD_REQUEST);
        }
    }

    @Nested
    class DeleteToken {

        @Test
        void shouldRevokeTheToken() {
            // Given a token of the event
            String token = createViewToken();

            // When the owner deletes it
            given(ownerSpecification)
            .when()
                .delete("/api/eventTokens/" + token)
            .then()
                .statusCode(HttpStatus.SC_NO_CONTENT);

            // Then the token no longer gives access to the event
            given(anonymousSpecification)
                .queryParam("eventToken", token)
            .when()
                .get("/api/events")
            .then()
                .statusCode(HttpStatus.SC_NOT_FOUND);
        }

        @Test
        void shouldReturn404AndKeepTheTokenWhenUserIsNotItsCreator() {
            // Given a token the owner created
            String token = createViewToken();

            // When another user tries to delete it
            given(otherUserSpecification)
            .when()
                .delete("/api/eventTokens/" + token)
            .then()
                .statusCode(HttpStatus.SC_NOT_FOUND);

            // Then the token still exists
            given(anonymousSpecification)
            .when()
                .get("/api/eventTokens/" + token)
            .then()
                .statusCode(HttpStatus.SC_OK);
        }

        @Test
        void shouldReturn404AndKeepTheTokenWhenTheOwnerOfTheCalendarIsNotItsCreator() {
            // Given a token a delegate created through its instance of the calendar of the owner
            CalendarURL delegatedCalendar = delegateOwnerCalendar(otherUser, "dav:read");
            String token = createToken(otherUserSpecification, delegatedCalendar, "VIEW");

            // When the owner of the calendar tries to delete it
            given(ownerSpecification)
            .when()
                .delete("/api/eventTokens/" + token)
            .then()
                .statusCode(HttpStatus.SC_NOT_FOUND);

            // Then the token still exists
            given(anonymousSpecification)
            .when()
                .get("/api/eventTokens/" + token)
            .then()
                .statusCode(HttpStatus.SC_OK);
        }

        @Test
        void shouldReturn404AndKeepTheTokenWhenTheOwnerOfTheCalendarIsNotItsCreatorThroughTheOriginalCalendar() {
            // Given a token a delegate created through the original calendar of the owner
            delegateOwnerCalendar(otherUser, "dav:read");
            String token = createToken(otherUserSpecification, CalendarURL.from(owner.id()), "VIEW");

            // When the owner of the calendar tries to delete it
            given(ownerSpecification)
            .when()
                .delete("/api/eventTokens/" + token)
            .then()
                .statusCode(HttpStatus.SC_NOT_FOUND);

            // Then the token still exists
            given(anonymousSpecification)
            .when()
                .get("/api/eventTokens/" + token)
            .then()
                .statusCode(HttpStatus.SC_OK);
        }

        @Test
        void shouldReturn404WhenTokenIsUnknown() {
            // Given no token was issued with that value

            // When the owner deletes it
            // Then it is reported as not found
            given(ownerSpecification)
            .when()
                .delete("/api/eventTokens/" + UUID.randomUUID())
            .then()
                .statusCode(HttpStatus.SC_NOT_FOUND);
        }
    }

    @Nested
    class GetEvent {

        @ParameterizedTest
        @ValueSource(strings = {"VIEW", "ADD_ATTENDEE"})
        void shouldReturnTheEventAsJCal(String right) {
            // Given a token of the event, whatever its right
            String token = createToken("""
                { "right": "%s" }
                """.formatted(right));

            // When an anonymous client fetches the event with it
            String response = given(anonymousSpecification)
                .queryParam("eventToken", token)
            .when()
                .get("/api/events")
            .then()
                .statusCode(HttpStatus.SC_OK)
                .contentType(JSON)
                .extract()
                .body()
                .asString();

            // Then the whole event is returned in jCal form
            assertThatJson(response)
                .withOptions(Option.IGNORING_ARRAY_ORDER)
                .isEqualTo(storedEventJCal());
        }

        @Test
        void shouldReturn400WhenTokenIsMissing() {
            // Given no token

            // When an anonymous client fetches an event
            // Then the request is rejected
            given(anonymousSpecification)
            .when()
                .get("/api/events")
            .then()
                .statusCode(HttpStatus.SC_BAD_REQUEST);
        }

        @Test
        void shouldReturn404WhenTokenIsUnknown() {
            // Given no token was issued with that value

            // When an anonymous client fetches an event with it
            // Then it is reported as not found
            given(anonymousSpecification)
                .queryParam("eventToken", UUID.randomUUID().toString())
            .when()
                .get("/api/events")
            .then()
                .statusCode(HttpStatus.SC_NOT_FOUND);
        }

        @Test
        void shouldReturn404WhenEventWasDeleted() {
            // Given a token of an event the owner deleted afterwards
            String token = createViewToken();
            davTestHelper.deleteCalendar(owner, eventId);

            // When an anonymous client fetches the event with it
            // Then the event is reported as not found
            given(anonymousSpecification)
                .queryParam("eventToken", token)
            .when()
                .get("/api/events")
            .then()
                .statusCode(HttpStatus.SC_NOT_FOUND);
        }

        @Test
        void shouldReturn404WhenEventWasCancelled() {
            // Given a token of an event the owner cancelled afterwards
            String token = createViewToken();
            davTestHelper.updateCalendar(owner, eventIcs(eventId, "CANCELLED"), eventId);

            // When an anonymous client fetches the event with it
            // Then the event is reported as not found
            given(anonymousSpecification)
                .queryParam("eventToken", token)
            .when()
                .get("/api/events")
            .then()
                .statusCode(HttpStatus.SC_NOT_FOUND);
        }

        @Test
        void shouldStopGivingAccessOnceTheDelegationIsRevoked() {
            // Given a token the delegate created through its instance of the calendar
            CalendarURL delegatedCalendar = delegateOwnerCalendar(otherUser, "dav:read");
            String token = createToken(otherUserSpecification, delegatedCalendar, "VIEW");

            // When the owner revokes the delegation
            davTestHelper.revokeDelegation(owner, CalendarURL.from(owner.id()), otherUser);

            // Then the token no longer gives access to the event
            given(anonymousSpecification)
                .queryParam("eventToken", token)
            .when()
                .get("/api/events")
            .then()
                .statusCode(HttpStatus.SC_NOT_FOUND);
        }
    }

    @Nested
    class AddAttendee {

        @Test
        void shouldReturn403OnceSixteenAttendeesWereAddedThroughTheToken() {
            // Given a token through which sixteen attendees were added
            String token = createAddAttendeeToken();
            IntStream.range(0, 16).forEach(i ->
                given(anonymousSpecification)
                    .queryParam("eventToken", token)
                    .body("""
                        { "mailAddress": "attendee%d@external.org" }
                        """.formatted(i))
                .when()
                    .post("/api/events/addAttendee")
                .then()
                    .statusCode(HttpStatus.SC_NO_CONTENT));

            // When a seventeenth attendee is added through it
            // Then the request is forbidden
            given(anonymousSpecification)
                .queryParam("eventToken", token)
                .body("""
                    { "mailAddress": "attendee16@external.org" }
                    """)
            .when()
                .post("/api/events/addAttendee")
            .then()
                .statusCode(HttpStatus.SC_FORBIDDEN);

            // And the attendee is not added
            assertThat(eventJCal(token)).doesNotContain("attendee16@external.org");
        }

        @Test
        void shouldNotCountAnAddressThatAlreadyAttends() {
            // Given a token through which fifteen attendees were added
            String token = createAddAttendeeToken();
            IntStream.range(0, 15).forEach(i ->
                given(anonymousSpecification)
                    .queryParam("eventToken", token)
                    .body("""
                        { "mailAddress": "attendee%d@external.org" }
                        """.formatted(i))
                .when()
                    .post("/api/events/addAttendee")
                .then()
                    .statusCode(HttpStatus.SC_NO_CONTENT));

            // When one of them is added again
            // Then the request succeeds
            given(anonymousSpecification)
                .queryParam("eventToken", token)
                .body("""
                    { "mailAddress": "attendee0@external.org" }
                    """)
            .when()
                .post("/api/events/addAttendee")
            .then()
                .statusCode(HttpStatus.SC_NO_CONTENT);

            // When a new one is added afterwards
            // Then it succeeds too, the address already attending not having been counted
            given(anonymousSpecification)
                .queryParam("eventToken", token)
                .body("""
                    { "mailAddress": "attendee15@external.org" }
                    """)
            .when()
                .post("/api/events/addAttendee")
            .then()
                .statusCode(HttpStatus.SC_NO_CONTENT);

            assertThat(eventJCal(token)).contains("attendee15@external.org");
        }

        @Test
        void shouldAddAttendeeNeedingAction() {
            // Given a token allowing to add attendees to the owner's meeting
            String token = createAddAttendeeToken();

            // When an anonymous client adds an external attendee through it
            given(anonymousSpecification)
                .queryParam("eventToken", token)
                .body("""
                    { "mailAddress": "cedric@external.org", "displayName": "Cedric" }
                    """)
            .when()
                .post("/api/events/addAttendee")
            .then()
                .statusCode(HttpStatus.SC_NO_CONTENT);

            // Then the attendee is invited, still having to answer
            assertThatJson(eventJCal(token))
                .withOptions(Option.IGNORING_ARRAY_ORDER, Option.IGNORING_EXTRA_FIELDS)
                .isEqualTo(expectedEventJCal("""
                    ["attendee", {"cn": "Cedric", "partstat": "NEEDS-ACTION", "role": "REQ-PARTICIPANT", "rsvp": "TRUE", "cutype": "INDIVIDUAL"}, "cal-address", "mailto:cedric@external.org"]
                    """));
        }

        @ParameterizedTest
        @ValueSource(strings = {"NEEDS-ACTION", "ACCEPTED", "TENTATIVE", "DECLINED"})
        void shouldAddAttendeeWithTheGivenParticipationStatusAndMailTheInvitation(String participationStatus) {
            // Given a token allowing to add attendees to the owner's meeting
            String token = createAddAttendeeToken();

            // When an anonymous client adds an external attendee through it, giving the participation status the attendee registers with
            given(anonymousSpecification)
                .queryParam("eventToken", token)
                .body("""
                    { "mailAddress": "cedric@external.org", "displayName": "Cedric", "participationStatus": "%s" }
                    """.formatted(participationStatus))
            .when()
                .post("/api/events/addAttendee")
            .then()
                .statusCode(HttpStatus.SC_NO_CONTENT);

            // Then the attendee is added with that participation status, and is still mailed the invitation
            assertThatJson(eventJCal(token))
                .withOptions(Option.IGNORING_ARRAY_ORDER, Option.IGNORING_EXTRA_FIELDS)
                .isEqualTo(expectedEventJCal("""
                    ["attendee", {"cn": "Cedric", "partstat": "%s", "role": "REQ-PARTICIPANT", "rsvp": "TRUE", "cutype": "INDIVIDUAL"}, "cal-address", "mailto:cedric@external.org"]
                    """.formatted(participationStatus)));
            CALMLY_AWAIT.untilAsserted(() -> assertThat(smtpMailRecipients()).containsExactly("cedric@external.org"));
        }

        @Test
        void shouldNotDuplicateTheAttendeeWhenAddedTwice() {
            // Given an external attendee added through a token
            String token = createAddAttendeeToken();
            given(anonymousSpecification)
                .queryParam("eventToken", token)
                .body("""
                    { "mailAddress": "cedric@external.org", "displayName": "Cedric" }
                    """)
            .when()
                .post("/api/events/addAttendee")
            .then()
                .statusCode(HttpStatus.SC_NO_CONTENT);

            // When the same address is added again, written in another case
            given(anonymousSpecification)
                .queryParam("eventToken", token)
                .body("""
                    { "mailAddress": "CEDRIC@external.org" }
                    """)
            .when()
                .post("/api/events/addAttendee")
            .then()
                .statusCode(HttpStatus.SC_NO_CONTENT);

            // Then the attendee is listed only once, as first added
            assertThatJson(eventJCal(token))
                .withOptions(Option.IGNORING_ARRAY_ORDER, Option.IGNORING_EXTRA_FIELDS)
                .isEqualTo(expectedEventJCal("""
                    ["attendee", {"cn": "Cedric", "partstat": "NEEDS-ACTION", "role": "REQ-PARTICIPANT", "rsvp": "TRUE", "cutype": "INDIVIDUAL"}, "cal-address", "mailto:cedric@external.org"]
                    """));
        }

        @Test
        void shouldMailTheInvitationOnlyToTheNewAttendee() {
            // Given a meeting already attended by an external attendee, and a token allowing to add attendees to it
            davTestHelper.updateCalendar(owner, eventIcs(eventId, "CONFIRMED", """
                ORGANIZER;CN=Owner:mailto:%s
                ATTENDEE;PARTSTAT=ACCEPTED:mailto:existing@external.org
                """.formatted(owner.username().asString())), eventId);
            CALMLY_AWAIT.untilAsserted(() -> assertThat(smtpMailRecipients()).contains("existing@external.org"));
            clearSmtpMails();
            String token = createAddAttendeeToken();

            // When an anonymous client adds another external attendee through it
            given(anonymousSpecification)
                .queryParam("eventToken", token)
                .body("""
                    { "mailAddress": "cedric@external.org" }
                    """)
            .when()
                .post("/api/events/addAttendee")
            .then()
                .statusCode(HttpStatus.SC_NO_CONTENT);

            // Then only the new attendee is mailed an invitation
            CALMLY_AWAIT.untilAsserted(() -> assertThat(smtpMailRecipients()).isNotEmpty());
            assertThat(smtpMailRecipients()).containsExactly("cedric@external.org");
        }

        @Test
        void shouldReturn403WhenTokenOnlyAllowsViewing() {
            // Given a token only allowing to view the meeting
            String token = createViewToken();

            // When an anonymous client tries to add an attendee through it
            // Then the request is forbidden
            given(anonymousSpecification)
                .queryParam("eventToken", token)
                .body("""
                    { "mailAddress": "cedric@external.org" }
                    """)
            .when()
                .post("/api/events/addAttendee")
            .then()
                .statusCode(HttpStatus.SC_FORBIDDEN);
        }

        @Test
        void shouldDeliverTheMeetingToTheCalendarOfAnAttendeeOfTheDomain() {
            // Given a token allowing to add attendees to the owner's meeting
            String token = createAddAttendeeToken();

            // When a user of the domain is added through it
            given(anonymousSpecification)
                .queryParam("eventToken", token)
                .body("""
                    { "mailAddress": "%s" }
                    """.formatted(otherUser.username().asString()))
            .when()
                .post("/api/events/addAttendee")
            .then()
                .statusCode(HttpStatus.SC_NO_CONTENT);

            // Then the meeting is scheduled in the calendar of that user
            CALMLY_AWAIT.untilAsserted(() -> assertThat(davTestHelper.findFirstEventId(otherUser)).isPresent());
        }

        @ParameterizedTest
        @ValueSource(strings = {"ACCEPTED", "TENTATIVE", "DECLINED"})
        void shouldAddAnAttendeeOfTheDomainAsNeedingActionWhateverTheRequestedParticipationStatus(String participationStatus) {
            // Given a token allowing to add attendees to the owner's meeting
            String token = createAddAttendeeToken();

            // When an anonymous client adds a user of the domain through it, claiming they answered the meeting
            given(anonymousSpecification)
                .queryParam("eventToken", token)
                .body("""
                    { "mailAddress": "%s", "participationStatus": "%s" }
                    """.formatted(otherUser.username().asString(), participationStatus))
            .when()
                .post("/api/events/addAttendee")
            .then()
                .statusCode(HttpStatus.SC_NO_CONTENT);

            // Then that user is added as needing action: only they can answer for their address
            assertThatJson(eventJCal(token))
                .withOptions(Option.IGNORING_ARRAY_ORDER, Option.IGNORING_EXTRA_FIELDS)
                .isEqualTo(expectedEventJCal("""
                    ["attendee", {"partstat": "NEEDS-ACTION"}, "cal-address", "mailto:%s"]
                    """.formatted(otherUser.username().asString())));
        }

        @Test
        void shouldReturn404WhenEventWasCancelled() {
            // Given a token of a meeting the owner cancelled afterwards
            String token = createAddAttendeeToken();
            davTestHelper.updateCalendar(owner, eventIcs(eventId, "CANCELLED"), eventId);

            // When an anonymous client tries to add an attendee through it
            // Then the meeting is reported as not found
            given(anonymousSpecification)
                .queryParam("eventToken", token)
                .body("""
                    { "mailAddress": "cedric@external.org" }
                    """)
            .when()
                .post("/api/events/addAttendee")
            .then()
                .statusCode(HttpStatus.SC_NOT_FOUND);
        }

        @Test
        void shouldReturn404WhenTokenIsUnknown() {
            // Given no token was issued with that value

            // When an anonymous client tries to add an attendee through it
            // Then it is reported as not found
            given(anonymousSpecification)
                .queryParam("eventToken", UUID.randomUUID().toString())
                .body("""
                    { "mailAddress": "cedric@external.org" }
                    """)
            .when()
                .post("/api/events/addAttendee")
            .then()
                .statusCode(HttpStatus.SC_NOT_FOUND);
        }

        @Test
        void shouldReturn404WhenTokenWasRevoked() {
            // Given a token allowing to add attendees to the owner's meeting, which the owner revoked
            String token = createAddAttendeeToken();
            given(ownerSpecification)
            .when()
                .delete("/api/eventTokens/" + token)
            .then()
                .statusCode(HttpStatus.SC_NO_CONTENT);

            // When an anonymous client tries to add an attendee through it
            // Then it is reported as not found
            given(anonymousSpecification)
                .queryParam("eventToken", token)
                .body("""
                    { "mailAddress": "cedric@external.org" }
                    """)
            .when()
                .post("/api/events/addAttendee")
            .then()
                .statusCode(HttpStatus.SC_NOT_FOUND);
        }

        @Test
        void shouldReturn400WhenTokenIsMissing() {
            // Given no token

            // When an anonymous client tries to add an attendee
            // Then the request is rejected
            given(anonymousSpecification)
                .body("""
                    { "mailAddress": "cedric@external.org" }
                    """)
            .when()
                .post("/api/events/addAttendee")
            .then()
                .statusCode(HttpStatus.SC_BAD_REQUEST);
        }

        @ParameterizedTest
        @ValueSource(strings = {
            "{}",
            "{ \"mailAddress\": \"not an address\" }",
            "{ \"mailAddress\": \"cedric@external.org\", \"participationStatus\": \"DELEGATED\" }",
            "{ \"mailAddress\": \"cedric@external.org\", \"participationStatus\": \"accepted\" }",
            "not json"
        })
        void shouldReturn400WhenBodyIsInvalid(String body) {
            // Given a token allowing to add attendees to the owner's meeting
            String token = createAddAttendeeToken();

            // When an anonymous client adds an attendee with a missing or invalid address, or an unsupported participation status
            // Then the request is rejected
            given(anonymousSpecification)
                .queryParam("eventToken", token)
                .body(body)
            .when()
                .post("/api/events/addAttendee")
            .then()
                .statusCode(HttpStatus.SC_BAD_REQUEST);
        }

        @Test
        void shouldInviteAttendeeAddedThroughTheTokenOfAReadWriteDelegate() {
            // Given the owner delegated its calendar read write to another user, who was notified of it and created a
            // token allowing to add attendees through its instance of the calendar
            CalendarURL delegatedCalendar = delegateOwnerCalendar(otherUser, "dav:read-write");
            CALMLY_AWAIT.untilAsserted(() -> assertThat(smtpMailRecipients()).isNotEmpty());
            clearSmtpMails();
            String token = createToken(otherUserSpecification, delegatedCalendar, "ADD_ATTENDEE");

            // When an anonymous client adds an external attendee through it
            given(anonymousSpecification)
                .queryParam("eventToken", token)
                .body("""
                    { "mailAddress": "cedric@external.org" }
                    """)
            .when()
                .post("/api/events/addAttendee")
            .then()
                .statusCode(HttpStatus.SC_NO_CONTENT);

            // Then the attendee is mailed an invitation on behalf of the organizer
            CALMLY_AWAIT.untilAsserted(() -> assertThat(smtpMailRecipients()).containsExactly("cedric@external.org"));
        }

        @Test
        void shouldReturn403WhenTheDelegateLostTheRightToWrite() {
            // Given a token allowing to add attendees the delegate created while allowed to write the calendar
            CalendarURL delegatedCalendar = delegateOwnerCalendar(otherUser, "dav:read-write");
            String token = createToken(otherUserSpecification, delegatedCalendar, "ADD_ATTENDEE");

            // When the owner restricts the delegation to reading
            davTestHelper.grantDelegation(owner, CalendarURL.from(owner.id()), otherUser, "dav:read");

            // Then the token no longer allows to add attendees
            given(anonymousSpecification)
                .queryParam("eventToken", token)
                .body("""
                    { "mailAddress": "cedric@external.org" }
                    """)
            .when()
                .post("/api/events/addAttendee")
            .then()
                .statusCode(HttpStatus.SC_FORBIDDEN);
        }
    }

    @Nested
    class TeamCalendar {

        private TeamCalendarId teamCalendarId;
        private String teamEventId;

        @BeforeEach
        void setUp() {
            teamEventId = "sabredav-" + UUID.randomUUID();
            teamCalendarId = new TeamCalendarId(given(webAdminSpecification)
                .body("""
                    { "name": "team-%s", "displayName": "Team" }
                    """.formatted(UUID.randomUUID()))
            .when()
                .post("/domains/" + SabreDavProvisioningService.DOMAIN + "/team-calendars")
            .then()
                .statusCode(HttpStatus.SC_CREATED)
                .extract()
                .path("id"));
        }

        private void grantTeamCalendar(OpenPaaSUser member, String davRight) {
            given(webAdminSpecification)
                .body("""
                    { "share": { "set": [ { "dav:href": "mailto:%s", "%s": true } ], "remove": [] } }
                    """.formatted(member.username().asString(), davRight))
            .when()
                .post("/domains/" + SabreDavProvisioningService.DOMAIN + "/team-calendars/" + teamCalendarId.value() + "/members/invitee")
            .then()
                .statusCode(HttpStatus.SC_NO_CONTENT);
        }

        /**
         * The instance of the team calendar the DAV server creates in the calendar home of a member.
         */
        private CalendarURL teamCalendarInstanceOf(OpenPaaSUser member) {
            return CALMLY_AWAIT.until(() -> calDavClient.findUserCalendarList(member)
                .map(response -> response.calendars()
                    .entrySet()
                    .stream()
                    .filter(entry -> entry.getValue().path("calendarserver:delegatedsource").asText("").contains(teamCalendarId.value()))
                    .map(Map.Entry::getKey)
                    .findFirst())
                .block(), Optional::isPresent).get();
        }

        private CalendarURL subscribeToTeamCalendar(OpenPaaSUser subscriber) {
            return davTestHelper.subscribeToSharedCalendar(subscriber, SubscribedCalendarRequest.builder()
                .id(UUID.randomUUID().toString())
                .sourceUserId(teamCalendarId.value())
                .sourceCalendarId(teamCalendarId.value())
                .name("Team calendar")
                .color("#123456")
                .readOnly(true)
                .build());
        }

        /**
         * The owner, a member allowed to write the team calendar, organizes a meeting in it.
         */
        private void ownerOrganizesATeamMeeting(String organizerAndAttendees) {
            grantTeamCalendar(owner, "dav:read-write");
            davTestHelper.upsertCalendar(owner.username(),
                URI.create(teamCalendarInstanceOf(owner).asUri() + "/" + teamEventId + ".ics"),
                eventIcs(teamEventId, "CONFIRMED", organizerAndAttendees)).block();
        }

        private void ownerOrganizesATeamMeeting() {
            ownerOrganizesATeamMeeting("ORGANIZER;CN=Owner:mailto:" + owner.username().asString() + "\n");
        }

        @Test
        void shouldReturnTheEventToTheHolderOfATokenCreatedByAViewerThroughItsInstanceOfTheTeamCalendar() {
            // Given a meeting of a team calendar, which another user reads as a viewer of it
            ownerOrganizesATeamMeeting();
            grantTeamCalendar(otherUser, "dav:read");
            CalendarURL instance = teamCalendarInstanceOf(otherUser);

            // When the viewer creates a token through its instance of the team calendar
            String token = given(otherUserSpecification)
                .body("""
                    { "right": "VIEW" }
                    """)
            .when()
                .post("/api/events/" + instance.base().value() + "/" + instance.calendarId().value() + "/" + teamEventId + "/eventTokens")
            .then()
                .statusCode(HttpStatus.SC_CREATED)
                .extract()
                .jsonPath()
                .getString("eventToken");

            // Then whoever holds the token reads the meeting
            assertThatJson(eventJCal(token))
                .withOptions(Option.IGNORING_ARRAY_ORDER)
                .isEqualTo(storedEventJCal(teamEventId));
        }

        @Test
        void shouldCreateATokenThroughTheTeamCalendarItself() {
            // Given a meeting of a team calendar, which another user reads as a viewer of it
            ownerOrganizesATeamMeeting();
            grantTeamCalendar(otherUser, "dav:read");

            // When the viewer creates a token through the team calendar itself
            // Then the token is created
            given(otherUserSpecification)
                .body("""
                    { "right": "VIEW" }
                    """)
            .when()
                .post("/api/events/" + teamCalendarId.value() + "/" + teamCalendarId.value() + "/" + teamEventId + "/eventTokens")
            .then()
                .statusCode(HttpStatus.SC_CREATED);
        }

        @Test
        void shouldInviteTheAttendeeAddedThroughTheTokenOfAMemberAllowedToWrite() {
            // Given a meeting of a team calendar organized by the owner, and a token another member allowed to write
            // it created to add attendees
            ownerOrganizesATeamMeeting();
            grantTeamCalendar(otherUser, "dav:read-write");
            CalendarURL instance = teamCalendarInstanceOf(otherUser);
            String token = createToken(otherUserSpecification, instance, teamEventId, "ADD_ATTENDEE");
            clearSmtpMails();

            // When an anonymous client adds an external attendee through it
            given(anonymousSpecification)
                .queryParam("eventToken", token)
                .body("""
                    { "mailAddress": "cedric@external.org" }
                    """)
            .when()
                .post("/api/events/addAttendee")
            .then()
                .statusCode(HttpStatus.SC_NO_CONTENT);

            // Then the attendee is invited, on behalf of the organizer
            CALMLY_AWAIT.untilAsserted(() -> assertThat(smtpMailRecipients()).contains("cedric@external.org"));
        }

        @Test
        void shouldReturn403WhenAViewerAsksForATokenAllowingToAddAttendees() {
            // Given a meeting of a team calendar, which another user reads as a viewer of it
            ownerOrganizesATeamMeeting();
            grantTeamCalendar(otherUser, "dav:read");
            CalendarURL instance = teamCalendarInstanceOf(otherUser);

            // When the viewer asks for a token allowing to add attendees
            // Then the request is forbidden
            given(otherUserSpecification)
                .body("""
                    { "right": "ADD_ATTENDEE" }
                    """)
            .when()
                .post("/api/events/" + instance.base().value() + "/" + instance.calendarId().value() + "/" + teamEventId + "/eventTokens")
            .then()
                .statusCode(HttpStatus.SC_FORBIDDEN);
        }

        @Test
        void shouldReturn404WhenANonMemberAsksForAToken() {
            // Given a meeting of a team calendar another user is not a member of
            ownerOrganizesATeamMeeting();

            // When that user asks for a token through the team calendar
            // Then the meeting is reported as not found
            given(otherUserSpecification)
                .body("""
                    { "right": "VIEW" }
                    """)
            .when()
                .post("/api/events/" + teamCalendarId.value() + "/" + teamCalendarId.value() + "/" + teamEventId + "/eventTokens")
            .then()
                .statusCode(HttpStatus.SC_NOT_FOUND);
        }

        @Test
        void shouldReturn403WhenTheOrganizerIsNoLongerAllowedToWriteTheTeamCalendar() {
            // Given a meeting of a team calendar whose organizer was then made a viewer of it
            ownerOrganizesATeamMeeting();
            grantTeamCalendar(owner, "dav:read");
            grantTeamCalendar(otherUser, "dav:read-write");
            CalendarURL instance = teamCalendarInstanceOf(otherUser);

            // When another member allowed to write it asks for a token of it allowing to add attendees
            // Then the request is forbidden
            given(otherUserSpecification)
                .body("""
                    { "right": "ADD_ATTENDEE" }
                    """)
            .when()
                .post("/api/events/" + instance.base().value() + "/" + instance.calendarId().value() + "/" + teamEventId + "/eventTokens")
            .then()
                .statusCode(HttpStatus.SC_FORBIDDEN);
        }

        @Test
        void shouldCreateATokenWhenAViewerAsksForATokenOfAPrivateMeeting() {
            // Given a private meeting of a team calendar, which another user reads as a viewer of it
            ownerOrganizesATeamMeeting("ORGANIZER;CN=Owner:mailto:" + owner.username().asString() + "\nCLASS:PRIVATE\n");
            grantTeamCalendar(otherUser, "dav:read");
            CalendarURL instance = teamCalendarInstanceOf(otherUser);

            // When the viewer asks for a token of it
            // Then the token is created: the members of a team calendar read its private events in full
            given(otherUserSpecification)
                .body("""
                    { "right": "VIEW" }
                    """)
            .when()
                .post("/api/events/" + instance.base().value() + "/" + instance.calendarId().value() + "/" + teamEventId + "/eventTokens")
            .then()
                .statusCode(HttpStatus.SC_CREATED);
        }

        @Test
        void shouldCreateATokenThroughASubscriptionToTheTeamCalendar() {
            // Given a meeting of a team calendar, which a member subscribed to
            ownerOrganizesATeamMeeting();
            grantTeamCalendar(otherUser, "dav:read");
            CalendarURL subscription = subscribeToTeamCalendar(otherUser);

            // When the member creates a token through its subscription
            // Then the token is created
            given(otherUserSpecification)
                .body("""
                    { "right": "VIEW" }
                    """)
            .when()
                .post("/api/events/" + subscription.base().value() + "/" + subscription.calendarId().value() + "/" + teamEventId + "/eventTokens")
            .then()
                .statusCode(HttpStatus.SC_CREATED);
        }

        @Test
        void shouldReturn403WhenAMemberAsksForATokenOfAPrivateMeetingThroughASubscription() {
            // Given a private meeting of a team calendar, which a member subscribed to
            ownerOrganizesATeamMeeting("ORGANIZER;CN=Owner:mailto:" + owner.username().asString() + "\nCLASS:PRIVATE\n");
            grantTeamCalendar(otherUser, "dav:read");
            CalendarURL subscription = subscribeToTeamCalendar(otherUser);

            // When the member asks for a token of it through its subscription, which only shows its time slot
            // Then the request is forbidden
            given(otherUserSpecification)
                .body("""
                    { "right": "VIEW" }
                    """)
            .when()
                .post("/api/events/" + subscription.base().value() + "/" + subscription.calendarId().value() + "/" + teamEventId + "/eventTokens")
            .then()
                .statusCode(HttpStatus.SC_FORBIDDEN);
        }
    }
}
