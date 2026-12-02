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

import static com.linagora.calendar.dav.CalDavClient.CalDavExportException;
import static com.linagora.calendar.storage.TestFixture.TECHNICAL_TOKEN_SERVICE_TESTING;
import static net.javacrumbs.jsonunit.assertj.JsonAssertions.assertThatJson;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

import javax.net.ssl.SSLException;

import org.apache.commons.lang3.StringUtils;
import org.apache.james.core.Username;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.testcontainers.shaded.com.google.common.collect.ImmutableList;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.linagora.calendar.api.CalendarUtil;
import com.linagora.calendar.dav.CalDavClient.CalendarAccess;
import com.linagora.calendar.dav.CalDavClient.CalendarPropertiesUpdate;
import com.linagora.calendar.dav.CalDavClient.NewCalendar;
import com.linagora.calendar.dav.CalDavClient.PublicRight;
import com.linagora.calendar.dav.dto.CalendarDetailsResponse;
import com.linagora.calendar.dav.dto.CalendarReportJsonResponse;
import com.linagora.calendar.dav.dto.CalendarReportXmlResponse;
import com.linagora.calendar.dav.dto.CalendarReportXmlResponse.CalendarObject;
import com.linagora.calendar.dav.dto.FreeBusyBulkResponse.BusyInterval;
import com.linagora.calendar.dav.dto.SubscribedCalendarRequest;
import com.linagora.calendar.dav.dto.VCalendarDto;
import com.linagora.calendar.dav.model.CalendarQuery;
import com.linagora.calendar.dav.model.CalendarQuery.TimeRangePropFilter;
import com.linagora.calendar.storage.CalendarURL;
import com.linagora.calendar.storage.MailboxSessionUtil;
import com.linagora.calendar.storage.OpenPaaSDomain;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.ResourceInsertRequest;
import com.linagora.calendar.storage.TeamCalendarInsertRequest;
import com.linagora.calendar.storage.model.ResourceId;
import com.linagora.calendar.storage.model.TeamCalendar;
import com.linagora.calendar.storage.mongodb.MongoDBOpenPaaSDomainDAO;
import com.linagora.calendar.storage.mongodb.MongoDBResourceDAO;
import com.linagora.calendar.storage.mongodb.MongoDBTeamCalendarRepository;
import com.mongodb.reactivestreams.client.MongoClient;
import com.mongodb.reactivestreams.client.MongoClients;
import com.mongodb.reactivestreams.client.MongoDatabase;

import net.fortuna.ical4j.model.Calendar;
import net.fortuna.ical4j.model.Component;
import net.fortuna.ical4j.model.Property;
import net.fortuna.ical4j.model.PropertyList;
import net.fortuna.ical4j.model.component.VEvent;
import reactor.core.publisher.Mono;

public class CalDavClientTest {
    private static final String SABRE_DATABASE = "sabre";

    @RegisterExtension
    static SabreDavExtension sabreDavExtension = SabreDavExtension.shared();
    private static DavTestHelper davTestHelper;

    private CalDavClient testee;
    private MongoClient sabreMongoClient;

    @BeforeAll
    static void setUp() throws SSLException {
        davTestHelper = new DavTestHelper(sabreDavExtension.dockerSabreDavSetup().davConfiguration(), TECHNICAL_TOKEN_SERVICE_TESTING);
    }

    @BeforeEach
    void setupEach() throws Exception {
        testee = new CalDavClient(sabreDavExtension.dockerSabreDavSetup().davConfiguration(), TECHNICAL_TOKEN_SERVICE_TESTING);
    }

    @AfterEach
    void tearDownEach() {
        if (sabreMongoClient != null) {
            sabreMongoClient.close();
            sabreMongoClient = null;
        }
    }

    private OpenPaaSUser createOpenPaaSUser() {
        return sabreDavExtension.newTestUser();
    }

    private OpenPaaSId retrieveDefaultDomainId() {
        return sabreDavExtension.dockerSabreDavSetup()
            .getOpenPaaSProvisioningService()
            .getDomain()
            .map(OpenPaaSDomain::id)
            .block();
    }

    private long countCalendarInstances(String principalUri) {
        return Mono.from(sabreMongoDB()
                .getCollection("calendarinstances")
                .countDocuments(new Document("principaluri", principalUri)))
            .block();
    }

    private MongoDatabase sabreMongoDB() {
        if (sabreMongoClient == null) {
            sabreMongoClient = MongoClients.create(sabreDavExtension.dockerSabreDavSetup().getMongoDbIpAddress().toString());
        }
        return sabreMongoClient.getDatabase(SABRE_DATABASE);
    }

    @Test
    void exportShouldSucceed() {
        OpenPaaSUser openPaaSUser = createOpenPaaSUser();
        String exportPayloadAsString = testee.export(CalendarURL.from(openPaaSUser.id()), MailboxSessionUtil.create(openPaaSUser.username()))
            .map(bytes -> StringUtils.trim(new String(bytes, StandardCharsets.UTF_8)))
            .block();

        assertThat(exportPayloadAsString).startsWith("BEGIN:VCALENDAR");
        assertThat(exportPayloadAsString).endsWith("END:VCALENDAR");
    }

    @Test
    void exportShouldThrowWhenInvalidPath() {
        OpenPaaSUser openPaaSUser = createOpenPaaSUser();

        CalendarURL invalidUrlPath = new CalendarURL(openPaaSUser.id(), new OpenPaaSId("invalid"));

        assertThatThrownBy(() -> testee.export(invalidUrlPath, MailboxSessionUtil.create(openPaaSUser.username())).block())
            .isInstanceOf(CalDavExportException.class)
            .hasMessageContaining("Failed to export calendar");
    }

    @Test
    void exportShouldThrowWhenNotFound() {
        OpenPaaSUser openPaaSUser = createOpenPaaSUser();

        CalendarURL notFoundCalendarURL = CalendarURL.from(new OpenPaaSId(UUID.randomUUID().toString()));

        assertThatThrownBy(() -> testee.export(notFoundCalendarURL, MailboxSessionUtil.create(openPaaSUser.username())).block())
            .isInstanceOf(CalDavExportException.class)
            .hasMessageContaining("Failed to export calendar");
    }

    @Test
    void exportShouldThrowWhenPathNotBelongingToUser() {
        OpenPaaSUser openPaaSUser1 = createOpenPaaSUser();
        OpenPaaSUser openPaaSUser2 = createOpenPaaSUser();

        CalendarURL notBelongingCalendarURL = CalendarURL.from(openPaaSUser1.id());

        assertThatThrownBy(() -> testee.export(notBelongingCalendarURL, MailboxSessionUtil.create(openPaaSUser2.username())).block())
            .isInstanceOf(CalDavExportException.class)
            .hasMessageContaining("Failed to export calendar");
    }

    @Test
    void importCalendarShouldSucceed() {
        OpenPaaSUser user = createOpenPaaSUser();
        CalendarURL calendarURL = CalendarURL.from(user.id());

        String uid = UUID.randomUUID().toString();
        String ics = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            TRANSP:OPAQUE
            DTSTAMP:20250101T100000Z
            DTSTART:20250102T120000Z
            DTEND:20250102T130000Z
            SUMMARY:Test Event
            RRULE:FREQ=DAILY;COUNT=3
            CLASS:PUBLIC
            ORGANIZER;CN=john doe:mailto:%s
            ATTENDEE;PARTSTAT=accepted;RSVP=false;ROLE=chair;CUTYPE=individual:mailto:%s
            DESCRIPTION:This is a test event
            LOCATION:office
            BEGIN:VALARM
            TRIGGER:-PT5M
            ACTION:EMAIL
            ATTENDEE:mailto:%s
            SUMMARY:test
            DESCRIPTION:This is an automatic alarm
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """.formatted(uid, user.username().asString(), user.username().asString(), user.username().asString());

        // To trigger calendar directory activation
        testee.export(calendarURL, MailboxSessionUtil.create(user.username())).block();

        testee.importCalendar(calendarURL, uid, user.username(), ics.getBytes(StandardCharsets.UTF_8)).block();

        String exportedCalendarString = testee.export(calendarURL, MailboxSessionUtil.create(user.username()))
            .map(bytes -> StringUtils.trim(new String(bytes, StandardCharsets.UTF_8)))
            .block();
        Calendar exportedCalendar = CalendarUtil.parseIcs(exportedCalendarString.getBytes(StandardCharsets.UTF_8));

        Calendar calendar = CalendarUtil.parseIcs(ics.getBytes(StandardCharsets.UTF_8));
        VEvent expected = (VEvent) calendar.getComponent(Component.VEVENT).get();

        Function<VEvent, VEvent> withoutAlarmUid = vEvent -> {
            VEvent copy = vEvent.copy();
            copy.getComponentList()
                .getComponents(Component.VALARM)
                .forEach(alarm -> alarm.setPropertyList(new PropertyList(alarm.getProperties()
                    .stream()
                    .filter(property -> !property.getName().equals(Property.UID))
                    .toList())));
            return copy;
        };

        assertThat(withoutAlarmUid.apply((VEvent) exportedCalendar.getComponent(Component.VEVENT).get()))
            .isEqualTo(withoutAlarmUid.apply(expected));
    }

    @Test
    void importCalendarShouldUpdateExistingEvent() {
        OpenPaaSUser user = createOpenPaaSUser();
        CalendarURL calendarURL = CalendarURL.from(user.id());

        String uid = UUID.randomUUID().toString();
        String icsTemplate = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250101T100000Z
            DTSTART:20250102T120000Z
            DTEND:20250102T130000Z
            SUMMARY:%s
            END:VEVENT
            END:VCALENDAR
            """;

        // To trigger calendar directory activation
        testee.export(calendarURL, MailboxSessionUtil.create(user.username())).block();

        testee.importCalendar(calendarURL, uid, user.username(), icsTemplate.formatted(uid, "Initial summary").getBytes(StandardCharsets.UTF_8)).block();

        assertThatCode(() -> testee.importCalendar(calendarURL, uid, user.username(), icsTemplate.formatted(uid, "Updated summary").getBytes(StandardCharsets.UTF_8)).block())
            .doesNotThrowAnyException();

        DavCalendarObject calendarObject = testee.fetchCalendarEvent(user.username(), URI.create(calendarURL.asUri() + "/" + uid + ".ics")).block();
        VEvent vEvent = (VEvent) calendarObject.calendarData().getComponent(Component.VEVENT).get();
        assertThat(vEvent.getSummary().getValue()).isEqualTo("Updated summary");
    }

    @Test
    void importCalendarShouldThrowWhenDataContainMultipleEventsWithDifferentUid() {
        OpenPaaSUser user = createOpenPaaSUser();
        CalendarURL calendarURL = CalendarURL.from(user.id());

        String uid = UUID.randomUUID().toString();
        String uid2 = UUID.randomUUID().toString();
        String ics = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250101T100000Z
            DTSTART:20250102T120000Z
            DTEND:20250102T130000Z
            SUMMARY:First Event
            END:VEVENT
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250101T100000Z
            DTSTART:20250103T120000Z
            DTEND:20250103T130000Z
            SUMMARY:Second Event
            END:VEVENT
            END:VCALENDAR
            """.formatted(uid, uid2);

        // To trigger calendar directory activation
        testee.export(calendarURL, MailboxSessionUtil.create(user.username())).block();

        assertThatThrownBy(() -> testee.importCalendar(calendarURL, uid, user.username(), ics.getBytes(StandardCharsets.UTF_8)).block())
            .isInstanceOf(DavClientException.class);
    }

    @Test
    void importCalendarShouldThrowWhenInvalidData() {
        OpenPaaSUser user = createOpenPaaSUser();
        CalendarURL calendarURL = CalendarURL.from(user.id());

        String uid = UUID.randomUUID().toString();
        String ics = """
            BEGIN:VCALENDAR
            END:VCALENDAR
            """;

        // To trigger calendar directory activation
        testee.export(calendarURL, MailboxSessionUtil.create(user.username())).block();

        assertThatThrownBy(() -> testee.importCalendar(calendarURL, uid, user.username(), ics.getBytes(StandardCharsets.UTF_8)).block())
            .isInstanceOf(DavClientException.class);
    }

    @Test
    void createCalendarEventShouldWriteTheEvent() {
        OpenPaaSUser user = createOpenPaaSUser();
        CalendarURL calendarURL = CalendarURL.from(user.id());
        String uid = UUID.randomUUID().toString();
        testee.export(calendarURL, MailboxSessionUtil.create(user.username())).block();

        assertThat(testee.createCalendarEvent(user.username(), calendarURL, uid, simpleEvent(uid, "Created").getBytes(StandardCharsets.UTF_8)).block())
            .isTrue();

        DavCalendarObject calendarObject = testee.fetchCalendarEvent(user.username(), URI.create(calendarURL.asUri() + "/" + uid + ".ics")).block();
        VEvent vEvent = (VEvent) calendarObject.calendarData().getComponent(Component.VEVENT).get();
        assertThat(vEvent.getSummary().getValue()).isEqualTo("Created");
    }

    @Test
    void createCalendarEventShouldKeepAnExistingEvent() {
        OpenPaaSUser user = createOpenPaaSUser();
        CalendarURL calendarURL = CalendarURL.from(user.id());
        String uid = UUID.randomUUID().toString();
        testee.export(calendarURL, MailboxSessionUtil.create(user.username())).block();
        testee.createCalendarEvent(user.username(), calendarURL, uid, simpleEvent(uid, "First").getBytes(StandardCharsets.UTF_8)).block();

        assertThat(testee.createCalendarEvent(user.username(), calendarURL, uid, simpleEvent(uid, "Second").getBytes(StandardCharsets.UTF_8)).block())
            .isFalse();

        DavCalendarObject calendarObject = testee.fetchCalendarEvent(user.username(), URI.create(calendarURL.asUri() + "/" + uid + ".ics")).block();
        VEvent vEvent = (VEvent) calendarObject.calendarData().getComponent(Component.VEVENT).get();
        assertThat(vEvent.getSummary().getValue()).isEqualTo("First");
    }

    @Test
    void createCalendarEventShouldThrowInACalendarOfAnotherUser() {
        OpenPaaSUser owner = createOpenPaaSUser();
        OpenPaaSUser other = createOpenPaaSUser();
        CalendarURL calendarURL = CalendarURL.from(owner.id());
        String uid = UUID.randomUUID().toString();
        testee.export(calendarURL, MailboxSessionUtil.create(owner.username())).block();

        assertThatThrownBy(() -> testee.createCalendarEvent(other.username(), calendarURL, uid, simpleEvent(uid, "Created").getBytes(StandardCharsets.UTF_8)).block())
            .isInstanceOf(DavClientException.class);
    }

    private static String simpleEvent(String uid, String summary) {
        return """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//CalDavClientTest
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250101T100000Z
            DTSTART:20250102T120000Z
            DTEND:20250102T130000Z
            SUMMARY:%s
            END:VEVENT
            END:VCALENDAR
            """.formatted(uid, summary);
    }

    @Test
    void findUserCalendarsShouldSucceed() {
        OpenPaaSUser user = createOpenPaaSUser();
        CalDavClient.NewCalendar newCalendar = new CalDavClient.NewCalendar(
            "fe71d5c5-7fd3-49be-8895-c79213605154",
            "Test Calendar",
            "#97c3c1",
            "A test calendar"
        );

        testee.createNewCalendar(user.username(), user.id(), newCalendar).block();

        List<CalendarURL> uris = testee.findUserCalendars(user.username(), user.id()).collectList().block();

        assertThat(uris).containsExactlyInAnyOrder(new CalendarURL(user.id(), user.id()), new CalendarURL(user.id(), new OpenPaaSId(newCalendar.id())));
    }

    @Test
    void findUserCalendarsShouldThrowWhenInvalidUserId() {
        OpenPaaSUser user = createOpenPaaSUser();

        assertThatThrownBy(() -> testee.findUserCalendars(user.username(), new OpenPaaSId("invalid")).collectList().block())
            .isInstanceOf(DavClientException.class);
    }

    @Test
    void fetchCalendarDetailsShouldReturnCalendarDetails() {
        OpenPaaSUser owner = createOpenPaaSUser();
        OpenPaaSUser delegate = createOpenPaaSUser();
        String calendarId = UUID.randomUUID().toString();
        CalendarURL calendarURL = new CalendarURL(owner.id(), new OpenPaaSId(calendarId));
        String delegateMailto = "mailto:" + delegate.username().asString();
        CalendarSharingUpdate sharingUpdate = CalendarSharingUpdate.grant(
            CalendarSharingUpdate.AddSharee.of(delegateMailto, DavRight.READ_WRITE));

        testee.createNewCalendar(owner.username(), owner.id(), new NewCalendar(calendarId, "Shared calendar", "#0000FF", "")).block();
        testee.updateCalendarShares(owner.username(), calendarURL, sharingUpdate).block();

        CalendarDetailsResponse response = testee.fetchCalendarDetails(retrieveDefaultDomainId(), calendarURL, Map.of("withRights", "true")).block();

        assertThat(response.invites())
            .anySatisfy(invite -> {
                assertThat(invite.href()).isEqualTo(delegateMailto);
                assertThat(invite.access()).contains(3);
            });
    }

    @Test
    void findUserCalendarEventIdsShouldReturnEmptyWhenNoEvents() {
        OpenPaaSUser user = createOpenPaaSUser();
        CalendarURL calendarURL = CalendarURL.from(user.id());

        // Trigger calendar directory activation
        testee.export(calendarURL, MailboxSessionUtil.create(user.username())).block();

        List<String> eventIds = testee.findUserCalendarEventIds(user.username(), calendarURL).collectList().block();

        assertThat(eventIds).isEmpty();
    }

    @Test
    void findUserCalendarEventIdsShouldReturnEventIds() {
        OpenPaaSUser user = createOpenPaaSUser();
        CalendarURL calendarURL = CalendarURL.from(user.id());
        String uid = UUID.randomUUID().toString();
        String ics = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250101T100000Z
            DTSTART:20250102T120000Z
            DTEND:20250102T130000Z
            SUMMARY:Test Event
            END:VEVENT
            END:VCALENDAR
            """.formatted(uid);

        String uid2 = UUID.randomUUID().toString();
        String ics2 = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250102T100000Z
            DTSTART:20250103T120000Z
            DTEND:20250103T130000Z
            SUMMARY:Test Event 2
            END:VEVENT
            END:VCALENDAR
            """.formatted(uid2);

        // Trigger calendar directory activation
        testee.export(calendarURL, MailboxSessionUtil.create(user.username())).block();

        testee.importCalendar(calendarURL, uid, user.username(), ics.getBytes(StandardCharsets.UTF_8)).block();
        testee.importCalendar(calendarURL, uid2, user.username(), ics2.getBytes(StandardCharsets.UTF_8)).block();
        List<String> eventIds = testee.findUserCalendarEventIds(user.username(), calendarURL).collectList().block();

        assertThat(eventIds).containsExactlyInAnyOrder(uid, uid2);
    }

    @Test
    void findUserCalendarEventIdsShouldThrowOnInvalidCalendar() {
        OpenPaaSUser user = createOpenPaaSUser();
        CalendarURL invalidCalendarURL = new CalendarURL(user.id(), new OpenPaaSId("invalid"));

        assertThatThrownBy(() -> testee.findUserCalendarEventIds(user.username(), invalidCalendarURL).collectList().block())
            .isInstanceOf(DavClientException.class);
    }

    @Test
    void deleteCalendarEventShouldSucceed() {
        OpenPaaSUser user = createOpenPaaSUser();
        CalendarURL calendarURL = CalendarURL.from(user.id());

        String uid = UUID.randomUUID().toString();
        String ics = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            TRANSP:OPAQUE
            DTSTAMP:20250101T100000Z
            DTSTART:20250102T120000Z
            DTEND:20250102T130000Z
            SUMMARY:Test Event
            RRULE:FREQ=DAILY;COUNT=3
            CLASS:PUBLIC
            ORGANIZER;CN=john doe:mailto:%s
            ATTENDEE;PARTSTAT=accepted;RSVP=false;ROLE=chair;CUTYPE=individual:mailto:%s
            DESCRIPTION:This is a test event
            LOCATION:office
            END:VEVENT
            END:VCALENDAR
            """.formatted(uid, user.username().asString(), user.username().asString(), user.username().asString());

        // To trigger calendar directory activation
        testee.export(calendarURL, MailboxSessionUtil.create(user.username())).block();

        testee.importCalendar(calendarURL, uid, user.username(), ics.getBytes(StandardCharsets.UTF_8)).block();

        testee.deleteCalendarEvent(user.username(), calendarURL, uid).block();

        String exportedCalendarString = testee.export(calendarURL, MailboxSessionUtil.create(user.username()))
            .map(bytes -> StringUtils.trim(new String(bytes, StandardCharsets.UTF_8)))
            .block();
        Calendar exportedCalendar = CalendarUtil.parseIcs(exportedCalendarString.getBytes(StandardCharsets.UTF_8));

        assertThat(exportedCalendar.getComponent(Component.VEVENT)).isEmpty();
    }

    @Test
    void deleteCalendarEventShouldNotThrowWhenCalendarEventNotFound() {
        OpenPaaSUser user = createOpenPaaSUser();
        CalendarURL calendarURL = CalendarURL.from(user.id());

        // To trigger calendar directory activation
        testee.export(calendarURL, MailboxSessionUtil.create(user.username())).block();

        // Should not throw an exception even if the calendar does not exist
        testee.deleteCalendarEvent(user.username(), calendarURL, UUID.randomUUID().toString()).block();
    }

    @Test
    void deleteCalendarEventShouldNotDeleteWrongCalendarsEvent() {
        OpenPaaSUser user = createOpenPaaSUser();
        CalendarURL calendarURL = CalendarURL.from(user.id());

        String uid = UUID.randomUUID().toString();
        String ics = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            TRANSP:OPAQUE
            DTSTAMP:20250101T100000Z
            DTSTART:20250102T120000Z
            DTEND:20250102T130000Z
            SUMMARY:Test Event
            RRULE:FREQ=DAILY;COUNT=3
            CLASS:PUBLIC
            ORGANIZER;CN=john doe:mailto:%s
            ATTENDEE;PARTSTAT=accepted;RSVP=false;ROLE=chair;CUTYPE=individual:mailto:%s
            DESCRIPTION:This is a test event
            LOCATION:office
            END:VEVENT
            END:VCALENDAR
            """.formatted(uid, user.username().asString(), user.username().asString(), user.username().asString());

        // To trigger calendar directory activation
        testee.export(calendarURL, MailboxSessionUtil.create(user.username())).block();

        testee.importCalendar(calendarURL, uid, user.username(), ics.getBytes(StandardCharsets.UTF_8)).block();

        testee.deleteCalendarEvent(user.username(), calendarURL, "other-uid").block();

        String exportedCalendarString = testee.export(calendarURL, MailboxSessionUtil.create(user.username()))
            .map(bytes -> StringUtils.trim(new String(bytes, StandardCharsets.UTF_8)))
            .block();
        Calendar exportedCalendar = CalendarUtil.parseIcs(exportedCalendarString.getBytes(StandardCharsets.UTF_8));

        Calendar calendar = CalendarUtil.parseIcs(ics.getBytes(StandardCharsets.UTF_8));
        VEvent expected = (VEvent) calendar.getComponent(Component.VEVENT).get();

        assertThat((VEvent) exportedCalendar.getComponent(Component.VEVENT).get()).isEqualTo(expected);
    }

    @Test
    void deleteCalendarShouldSucceed() {
        OpenPaaSUser user = createOpenPaaSUser();

        String newCalendarId = UUID.randomUUID().toString();
        CalendarURL newCalendarURL = new CalendarURL(user.id(), new OpenPaaSId(newCalendarId));
        CalDavClient.NewCalendar newCalendar = new CalDavClient.NewCalendar(
            newCalendarId,
            "Test Calendar",
            "#97c3c1",
            "A test calendar"
        );

        testee.createNewCalendar(user.username(), user.id(), newCalendar).block();

        testee.deleteCalendar(user.username(), newCalendarURL).block();

        List<CalendarURL> uris = testee.findUserCalendars(user.username(), user.id()).collectList().block();

        assertThat(uris).doesNotContain(newCalendarURL);
    }

    @Test
    void deleteCalendarShouldThrowWhenCalendarNotFound() {
        OpenPaaSUser user = createOpenPaaSUser();

        String newCalendarId = UUID.randomUUID().toString();
        CalendarURL newCalendarURL = new CalendarURL(user.id(), new OpenPaaSId(newCalendarId));

        // To trigger calendar directory activation
        testee.export(CalendarURL.from(user.id()), MailboxSessionUtil.create(user.username())).block();

        assertThatThrownBy(() -> testee.deleteCalendar(user.username(), newCalendarURL).block())
            .isInstanceOf(DavClientException.class);
    }

    @Test
    void deleteCalendarShouldNotDeleteWrongCalendar() {
        OpenPaaSUser user = createOpenPaaSUser();

        String newCalendarId = UUID.randomUUID().toString();
        CalendarURL newCalendarURL = new CalendarURL(user.id(), new OpenPaaSId(newCalendarId));
        CalDavClient.NewCalendar newCalendar = new CalDavClient.NewCalendar(
            newCalendarId,
            "Test Calendar",
            "#97c3c1",
            "A test calendar"
        );

        String anotherCalendarId = UUID.randomUUID().toString();
        CalendarURL anotherCalendarURL = new CalendarURL(user.id(), new OpenPaaSId(anotherCalendarId));
        CalDavClient.NewCalendar anotherCalendar = new CalDavClient.NewCalendar(
            anotherCalendarId,
            "Another Calendar",
            "#ff0000",
            "Another test calendar"
        );

        testee.createNewCalendar(user.username(), user.id(), newCalendar).block();
        testee.createNewCalendar(user.username(), user.id(), anotherCalendar).block();

        testee.deleteCalendar(user.username(), newCalendarURL).block();

        List<CalendarURL> uris = testee.findUserCalendars(user.username(), user.id()).collectList().block();

        assertThat(uris).containsExactlyInAnyOrder(CalendarURL.from(user.id()), anotherCalendarURL);
    }

    @Test
    void deleteCalendarHomeShouldDeleteTeamCalendarHome() {
        OpenPaaSUser member = createOpenPaaSUser();
        OpenPaaSDomain domain = sabreDavExtension.dockerSabreDavSetup()
            .getOpenPaaSProvisioningService()
            .getDomain()
            .block();
        TeamCalendar teamCalendar = new MongoDBTeamCalendarRepository(sabreDavExtension.dockerSabreDavSetup().getMongoDB(), Clock.systemUTC())
            .create(new TeamCalendarInsertRequest(domain, "team-" + UUID.randomUUID(), "Team Calendar"))
            .block();
        OpenPaaSId calendarId = teamCalendar.id().asOpenPaaSId();
        CalendarURL teamCalendarURL = CalendarURL.from(calendarId);
        String teamCalendarPrincipalUri = "principals/team-calendars/" + teamCalendar.id().value();
        CalendarSharingUpdate sharingUpdate = CalendarSharingUpdate.grant(member.username(), DavRight.READ_WRITE);

        testee.updateCalendarShares(domain.id(), teamCalendarURL, sharingUpdate).block();

        assertThat(countCalendarInstances(teamCalendarPrincipalUri))
            .isPositive();

        testee.deleteCalendarHome(domain.id(), calendarId).block();

        assertThat(countCalendarInstances(teamCalendarPrincipalUri))
            .isZero();
    }

    @Test
    void deleteCalendarHomeShouldNotThrowWhenCalendarHomeDoesNotExist() {
        createOpenPaaSUser();
        OpenPaaSId domainId = retrieveDefaultDomainId();

        testee.deleteCalendarHome(domainId, new OpenPaaSId(UUID.randomUUID().toString().replace("-", "").substring(0, 24))).block();
    }

    @Test
    void queryTeamCalendarEventsByUidShouldReturnOnlyAccessibleTeamEvents() {
        OpenPaaSUser member = createOpenPaaSUser();
        OpenPaaSDomain domain = sabreDavExtension.dockerSabreDavSetup()
            .getOpenPaaSProvisioningService()
            .getDomain()
            .block();
        MongoDBTeamCalendarRepository teamCalendarRepository = new MongoDBTeamCalendarRepository(
            sabreDavExtension.dockerSabreDavSetup().getMongoDB(), Clock.systemUTC());
        TeamCalendar teamCalendar = teamCalendarRepository
            .create(new TeamCalendarInsertRequest(domain, "report-" + UUID.randomUUID(), "Report team"))
            .block();
        CalendarURL teamCalendarURL = CalendarURL.from(teamCalendar.id().asOpenPaaSId());

        // Given a member who can read the team calendar
        testee.updateCalendarShares(
            domain.id(),
            teamCalendarURL,
            CalendarSharingUpdate.grant(member.username(), DavRight.READ))
            .block();

        // And matching events in the team calendar and the member's personal calendar
        String eventUid = "report-" + UUID.randomUUID() + "\"quoted";
        String eventIcs = """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//Twake//Calendar//EN
            BEGIN:VEVENT
            UID:${eventUid}
            DTSTAMP:20300101T080000Z
            DTSTART:20300110T090000Z
            DTEND:20300110T100000Z
            SUMMARY:Report source event
            END:VEVENT
            END:VCALENDAR
            """.replace("${eventUid}", eventUid);
        URI teamEventHref = URI.create(teamCalendarURL.asUri() + "/" + UUID.randomUUID() + ".ics");
        String personalEventId = UUID.randomUUID().toString();
        String personalEventHref = "/calendars/" + member.id().value() + "/" + member.id().value()
            + "/" + personalEventId + ".ics";

        davTestHelper.upsertCalendar(domain.id(), teamEventHref, eventIcs).block();
        davTestHelper.upsertCalendar(member, eventIcs, personalEventId);

        // When selecting only team calendars
        CalendarReportJsonResponse report = testee
            .queryTeamCalendarEventsByUid(member.username(), member.id(), eventUid)
            .block();

        // Then the canonical team event is returned and the personal event is excluded
        assertThatJson(report.value())
            .inPath("_embedded['dav:item']")
            .isArray()
            .hasSize(1);
        assertThat(report.calendarHref())
            .isEqualTo(teamEventHref)
            .isNotEqualTo(URI.create(personalEventHref));
        assertThatJson(VCalendarDto.from(report).value())
            .inPath("[2][0][1]")
            .isArray()
            .contains(List.of("summary", Map.of(), "text", "Report source event"));

        // When an outsider queries the same sources, the private team event is inaccessible
        OpenPaaSUser outsider = createOpenPaaSUser();
        CalendarReportJsonResponse outsiderReport = testee
            .queryTeamCalendarEventsByUid(outsider.username(), member.id(), eventUid)
            .block();

        assertThatJson(outsiderReport.value())
            .inPath("_embedded['dav:item']")
            .isArray()
            .isEmpty();
    }

    @Test
    void queryCalendarEventsShouldQueryOwnCalendarWhenSelected() {
        OpenPaaSUser user = createOpenPaaSUser();
        String eventUid = UUID.randomUUID().toString();
        String eventIcs = """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//Twake//Calendar//EN
            BEGIN:VEVENT
            UID:${eventUid}
            DTSTAMP:20300101T080000Z
            DTSTART:20300110T090000Z
            DTEND:20300110T100000Z
            SUMMARY:Personal event
            END:VEVENT
            END:VCALENDAR
            """.replace("${eventUid}", eventUid);
        davTestHelper.upsertCalendar(user, eventIcs, eventUid);
        String personalEventHref = "/calendars/" + user.id().value() + "/" + user.id().value()
            + "/" + eventUid + ".ics";

        CalendarReportJsonResponse report = testee
            .queryCalendarEvents(user.username(), user.id(),
                Map.of("ownCalendar", true, "teamCalendars", false),
                Map.of("uid", eventUid))
            .block();

        assertThatJson(report.value())
            .inPath("_embedded['dav:item']")
            .isArray()
            .hasSize(1);
        assertThat(report.calendarHref())
            .isEqualTo(URI.create(personalEventHref));
    }

    @Test
    void queryCalendarEventsShouldReturnEmptyItemsWhenUidDoesNotExist() {
        OpenPaaSUser user = createOpenPaaSUser();
        String missingUid = UUID.randomUUID().toString();

        CalendarReportJsonResponse report = testee
            .queryCalendarEvents(user.username(), user.id(),
                Map.of("teamCalendars", true),
                Map.of("uid", missingUid))
            .block();

        assertThatJson(report.value())
            .inPath("_embedded['dav:item']")
            .isArray()
            .isEmpty();
    }

    @Test
    void calendarReportByUidShouldReturnExpectedJsonNode() throws JsonProcessingException {
        OpenPaaSUser user = createOpenPaaSUser();
        String uid = UUID.randomUUID().toString();
        String ics = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            TRANSP:OPAQUE
            DTSTAMP:20250101T100000Z
            DTSTART:20250102T120000Z
            DTEND:20250102T130000Z
            SUMMARY:Test Event
            RRULE:FREQ=DAILY;COUNT=3
            CLASS:PUBLIC
            ORGANIZER;CN=john doe:mailto:%s
            ATTENDEE;PARTSTAT=accepted;RSVP=false;ROLE=chair;CUTYPE=individual:mailto:%s
            DESCRIPTION:This is a test event
            LOCATION:office
            END:VEVENT
            END:VCALENDAR
            """.formatted(uid, user.username().asString(), user.username().asString());

        davTestHelper.upsertCalendar(user, ics, uid);

        CalendarReportJsonResponse reportResponse = testee.calendarReportByUid(user.username(), user.id(), uid).block();

        assertThat(reportResponse).isNotNull();
        VCalendarDto vCalendarDto = VCalendarDto.from(reportResponse);

        assertThatJson(new ObjectMapper().writeValueAsString(vCalendarDto.value()))
            .isEqualTo("""
                [
                  "vcalendar",
                  [
                    ["version", {}, "text", "2.0"],
                    ["prodid", {}, "text", "-//Sabre//Sabre VObject 5.0.0//EN"]
                  ],
                  [
                    [
                      "vevent",
                      [
                        ["uid", {}, "text", "%s"],
                        ["transp", {}, "text", "OPAQUE"],
                        ["dtstamp", {}, "date-time", "2025-01-01T10:00:00Z"],
                        ["dtstart", {}, "date-time", "2025-01-02T12:00:00Z"],
                        ["dtend", {}, "date-time", "2025-01-02T13:00:00Z"],
                        ["summary", {}, "text", "Test Event"],
                        ["rrule", {}, "recur", {"freq": "DAILY", "count": 3}],
                        ["class", {}, "text", "PUBLIC"],
                        ["organizer", {"cn": "john doe"}, "cal-address", "mailto:%s"],
                        ["attendee", {
                          "partstat": "accepted",
                          "rsvp": "false",
                          "role": "chair",
                          "cutype": "individual"
                        }, "cal-address", "mailto:%s"],
                        ["description", {}, "text", "This is a test event"],
                        ["location", {}, "text", "office"]
                      ],
                      []
                    ]
                  ]
                ]
                """.formatted(uid, user.username().asString(), user.username().asString()));
    }

    @Test
    void calendarReportByUidShouldReturnEmptyWhenEventUidNotFound() {
        OpenPaaSUser user = createOpenPaaSUser();
        String nonExistentUid = UUID.randomUUID().toString();

        assertThat(testee.calendarReportByUid(user.username(), user.id(), nonExistentUid).blockOptional())
            .isEmpty();
    }

    @Test
    void calendarReportByUidShouldReturnEmptyWhenCalendarIdNotFound() {
        OpenPaaSUser user = createOpenPaaSUser();

        String uid = UUID.randomUUID().toString();
        String ics = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            TRANSP:OPAQUE
            DTSTAMP:20250101T100000Z
            DTSTART:20250102T120000Z
            DTEND:20250102T130000Z
            SUMMARY:Test Event
            RRULE:FREQ=DAILY;COUNT=3
            CLASS:PUBLIC
            ORGANIZER;CN=john doe:mailto:%s
            ATTENDEE;PARTSTAT=accepted;RSVP=false;ROLE=chair;CUTYPE=individual:mailto:%s
            DESCRIPTION:This is a test event
            LOCATION:office
            END:VEVENT
            END:VCALENDAR
            """.formatted(uid, user.username().asString(), user.username().asString());

        davTestHelper.upsertCalendar(user, ics, uid);

        assertThat(testee.calendarReportByUid(user.username(), createOpenPaaSUser().id(), uid).blockOptional())
            .isEmpty();
    }

    @Test
    void calendarQueryReportXmlShouldReturnCalendarObjectsFilteredByDtStart() {
        OpenPaaSUser user = createOpenPaaSUser();
        CalendarURL calendarURL = CalendarURL.from(user.id());

        String uid = UUID.randomUUID().toString();
        String ics = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250101T100000Z
            DTSTART:20250110T120000Z
            DTEND:20250110T130000Z
            SUMMARY:Filtered Event
            END:VEVENT
            END:VCALENDAR
            """.formatted(uid);

        String uid2 = UUID.randomUUID().toString();
        String ics2 = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250101T100000Z
            DTSTART:20250201T120000Z
            DTEND:20250201T130000Z
            SUMMARY:Non Filtered Event
            END:VEVENT
            END:VCALENDAR
            """.formatted(uid2);

        davTestHelper.upsertCalendar(user, ics, uid);
        davTestHelper.upsertCalendar(user, ics2, uid2);

        CalendarQuery query = CalendarQuery.ofFilters(TimeRangePropFilter.dtStartBefore(Instant.parse("2025-01-15T00:00:00Z")));
        CalendarReportXmlResponse response = testee.calendarQueryReportXml(user.username(), calendarURL, query).block();

        assertThat(response).isNotNull();

        List<CalendarObject> objects = response.extractCalendarObjects();

        // Assert that at least one CalendarObject matches the expected href and calendarData
        // Assert that no CalendarObject contains data from the second ICS (uid2)
        assertThat(objects)
            .anySatisfy(obj -> {
                assertThat(obj.href().toString())
                    .endsWith("/calendars/" + user.id().value() + "/" + user.id().value() + "/" + uid + ".ics");
                assertThat(obj.calendarData())
                    .startsWith("BEGIN:VCALENDAR")
                    .contains(uid);
            })
            .allSatisfy(obj -> assertThat(obj.calendarData()).doesNotContain(uid2));
    }

    @Test
    void calendarQueryReportXmlShouldReturnCalendarObjectsFilteredByAttendeeDeclined() {
        OpenPaaSUser user = createOpenPaaSUser();
        CalendarURL calendarURL = CalendarURL.from(user.id());

        String uidAccepted = UUID.randomUUID().toString();
        String icsAccepted = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250101T100000Z
            DTSTART:20250110T120000Z
            DTEND:20250110T130000Z
            SUMMARY:Accepted Event
            ATTENDEE;PARTSTAT=ACCEPTED:mailto:%s
            END:VEVENT
            END:VCALENDAR
            """.formatted(uidAccepted, user.username().asString());

        String uidDeclined = UUID.randomUUID().toString();
        String icsDeclined = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250101T100000Z
            DTSTART:20250111T120000Z
            DTEND:20250111T130000Z
            SUMMARY:Declined Event
            ATTENDEE;PARTSTAT=DECLINED:mailto:%s
            ATTENDEE;PARTSTAT=ACCEPTED:mailto:someone-else@example.com
            END:VEVENT
            END:VCALENDAR
            """.formatted(uidDeclined, user.username().asString());

        davTestHelper.upsertCalendar(user, icsAccepted, uidAccepted);
        davTestHelper.upsertCalendar(user, icsDeclined, uidDeclined);

        CalendarQuery query = CalendarQuery.ofFilters(CalendarQuery.AttendeePropFilter.declined(user.username()));

        CalendarReportXmlResponse response = testee.calendarQueryReportXml(user.username(), calendarURL, query).block();

        assertThat(response).isNotNull();

        List<CalendarObject> objects = response.extractCalendarObjects();

        // Must contain declined event
        // Must not contain accepted event
        assertThat(objects)
            .anySatisfy(obj -> {
                assertThat(obj.href().toString())
                    .endsWith("/calendars/" + user.id().value() + "/" + user.id().value() + "/" + uidDeclined + ".ics");
                assertThat(obj.calendarData())
                    .startsWith("BEGIN:VCALENDAR")
                    .contains(uidDeclined);
            })
            .allSatisfy(obj -> assertThat(obj.calendarData()).doesNotContain(uidAccepted));
    }

    @Test
    void calendarQueryReportXmlShouldReturnCalendarObjectsFilteredByDtStamp() {
        OpenPaaSUser user = createOpenPaaSUser();
        CalendarURL calendarURL = CalendarURL.from(user.id());

        String uid1 = UUID.randomUUID().toString();
        String ics1 = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250101T100000Z
            DTSTART:20250110T120000Z
            DTEND:20250110T130000Z
            SUMMARY:Filtered Event 1
            END:VEVENT
            END:VCALENDAR
            """.formatted(uid1);

        String uid2 = UUID.randomUUID().toString();
        String ics2 = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250105T100000Z
            DTSTART:20250111T120000Z
            DTEND:20250111T130000Z
            SUMMARY:Filtered Event 2
            END:VEVENT
            END:VCALENDAR
            """.formatted(uid2);

        String uid3 = UUID.randomUUID().toString();
        String ics3 = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250201T100000Z
            DTSTART:20250202T120000Z
            DTEND:20250202T130000Z
            SUMMARY:Non Filtered Event
            END:VEVENT
            END:VCALENDAR
            """.formatted(uid3);

        davTestHelper.upsertCalendar(user, ics1, uid1);
        davTestHelper.upsertCalendar(user, ics2, uid2);
        davTestHelper.upsertCalendar(user, ics3, uid3);

        CalendarQuery query = CalendarQuery.ofFilters(TimeRangePropFilter.dtStampBefore(Instant.parse("2025-01-10T00:00:00Z")));

        CalendarReportXmlResponse response = testee.calendarQueryReportXml(user.username(), calendarURL, query).block();
        assertThat(response).isNotNull();

        List<CalendarObject> objects = response.extractCalendarObjects();

        // Must contain the two filtered events
        assertThat(objects)
            .anySatisfy(obj -> assertThat(obj.calendarData()).contains(uid1))
            .anySatisfy(obj -> assertThat(obj.calendarData()).contains(uid2))
            .allSatisfy(obj -> assertThat(obj.calendarData()).doesNotContain(uid3));
    }

    @Test
    void calendarQueryReportXmlShouldReturnOnlySingleEventsWhenFilteredByNonRecurring() {
        OpenPaaSUser user = createOpenPaaSUser();
        CalendarURL calendarURL = CalendarURL.from(user.id());

        // Recurring event A
        String uidRecurringA = UUID.randomUUID().toString();
        String recurringA = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250101T100000Z
            DTSTART:20250105T090000Z
            DTEND:20250105T100000Z
            RRULE:FREQ=DAILY;COUNT=3
            SUMMARY:Recurring Event A
            END:VEVENT
            END:VCALENDAR
            """.formatted(uidRecurringA);

        // Recurring event B with one overridden occurrence
        String uidRecurringB = UUID.randomUUID().toString();
        String recurringB = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250101T100000Z
            DTSTART:20250106T090000Z
            DTEND:20250106T100000Z
            RRULE:FREQ=DAILY;COUNT=3
            SUMMARY:Recurring Event B
            END:VEVENT
            BEGIN:VEVENT
            UID:%s
            RECURRENCE-ID:20250107T090000Z
            DTSTART:20250107T110000Z
            DTEND:20250107T120000Z
            SUMMARY:Recurring Event B - Override
            END:VEVENT
            END:VCALENDAR
            """.formatted(uidRecurringB, uidRecurringB);

        // Single non-recurring event C
        String uidSingle = UUID.randomUUID().toString();
        String singleEvent = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250101T100000Z
            DTSTART:20250108T090000Z
            DTEND:20250108T100000Z
            SUMMARY:Single Event C
            END:VEVENT
            END:VCALENDAR
            """.formatted(uidSingle);

        davTestHelper.upsertCalendar(user, recurringA, uidRecurringA);
        davTestHelper.upsertCalendar(user, recurringB, uidRecurringB);
        davTestHelper.upsertCalendar(user, singleEvent, uidSingle);

        CalendarQuery query = CalendarQuery.ofFilters(CalendarQuery.IsNotDefinedPropFilter.isNotRecurring());

        CalendarReportXmlResponse response = testee.calendarQueryReportXml(user.username(), calendarURL, query).block();

        assertThat(response).isNotNull();

        List<CalendarObject> objects = response.extractCalendarObjects();

        // Only the single, non-recurring event should be returned
        assertThat(objects)
            .hasSize(1)
            .allSatisfy(obj -> {
                assertThat(obj.href().toString())
                    .endsWith("/calendars/" + user.id().value() + "/" + user.id().value() + "/" + uidSingle + ".ics");
                assertThat(obj.calendarData())
                    .contains(uidSingle)
                    .doesNotContain(uidRecurringA)
                    .doesNotContain(uidRecurringB);
            });
    }

    @Test
    void calendarQueryReportXmlShouldReturnOnlySingleEventsWhenFilteredByNonRecurringAndDtStartBefore() {
        OpenPaaSUser user = createOpenPaaSUser();
        CalendarURL calendarURL = CalendarURL.from(user.id());

        // Recurring event A (must be excluded by nonRecurring)
        String uidRecurring = UUID.randomUUID().toString();
        String recurringEvent = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250101T100000Z
            DTSTART:20250105T090000Z
            DTEND:20250105T100000Z
            RRULE:FREQ=DAILY;COUNT=3
            SUMMARY:Recurring Event
            END:VEVENT
            END:VCALENDAR
            """.formatted(uidRecurring);

        // Single event B - DTSTART AFTER threshold (must be excluded by dtStartBefore)
        String uidSingleLate = UUID.randomUUID().toString();
        String singleLate = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250101T100000Z
            DTSTART:20250120T090000Z
            DTEND:20250120T100000Z
            SUMMARY:Single Event After Threshold
            END:VEVENT
            END:VCALENDAR
            """.formatted(uidSingleLate);

        // Single event C - DTSTART BEFORE threshold (must be returned)
        String uidSingleEarly = UUID.randomUUID().toString();
        String singleEarly = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250101T100000Z
            DTSTART:20250108T090000Z
            DTEND:20250108T100000Z
            SUMMARY:Single Event Before Threshold
            END:VEVENT
            END:VCALENDAR
            """.formatted(uidSingleEarly);

        davTestHelper.upsertCalendar(user, recurringEvent, uidRecurring);
        davTestHelper.upsertCalendar(user, singleLate, uidSingleLate);
        davTestHelper.upsertCalendar(user, singleEarly, uidSingleEarly);

        CalendarQuery query = CalendarQuery.ofFilters(ImmutableList.<CalendarQuery.PropFilter>builder()
                .addAll(CalendarQuery.IsNotDefinedPropFilter.isNotRecurring())
                .add(TimeRangePropFilter.dtStartBefore(Instant.parse("2025-01-10T00:00:00Z")))
                .build());

        CalendarReportXmlResponse response = testee.calendarQueryReportXml(user.username(), calendarURL, query).block();

        assertThat(response).isNotNull();

        List<CalendarObject> objects = response.extractCalendarObjects();

        // Only the single, non-recurring event before the DTSTART threshold should be returned
        assertThat(objects)
            .hasSize(1)
            .allSatisfy(obj -> {
                assertThat(obj.href().toString())
                    .endsWith("/calendars/" + user.id().value() + "/" + user.id().value() + "/" + uidSingleEarly + ".ics");
                assertThat(obj.calendarData())
                    .contains(uidSingleEarly)
                    .doesNotContain(uidRecurring)
                    .doesNotContain(uidSingleLate);
            });
    }

    @Test
    void calendarQueryReportXmlShouldReturnCalendarObjectsFilteredByLastModified() {
        OpenPaaSUser user = createOpenPaaSUser();
        CalendarURL calendarURL = CalendarURL.from(user.id());

        String uidOld = UUID.randomUUID().toString();
        String icsOld = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250101T100000Z
            LAST-MODIFIED:20250101T100000Z
            DTSTART:20250110T120000Z
            DTEND:20250110T130000Z
            SUMMARY:Old Event
            END:VEVENT
            END:VCALENDAR
            """.formatted(uidOld);

        // Add a second ICS that does NOT match the last-modified filter
        String uidNew = UUID.randomUUID().toString();
        String icsNew = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250201T100000Z
            LAST-MODIFIED:20250201T100000Z
            DTSTART:20250202T120000Z
            DTEND:20250202T130000Z
            SUMMARY:New Event
            END:VEVENT
            END:VCALENDAR
            """.formatted(uidNew);

        davTestHelper.upsertCalendar(user, icsOld, uidOld);
        davTestHelper.upsertCalendar(user, icsNew, uidNew);

        Instant beforeInstant = Instant.parse("2025-01-10T00:00:00Z");
        CalendarQuery query = CalendarQuery.ofFilters(TimeRangePropFilter.lastModifiedBefore(beforeInstant));

        CalendarReportXmlResponse response = testee.calendarQueryReportXml(user.username(), calendarURL, query).block();

        assertThat(response).isNotNull();

        List<CalendarObject> objects = response.extractCalendarObjects();

        assertThat(objects)
            .anySatisfy(obj -> {
                assertThat(obj.href().toString())
                    .endsWith("/calendars/" + user.id().value() + "/" + user.id().value() + "/" + uidOld + ".ics");

                assertThat(obj.calendarData().trim())
                    .isEqualToNormalizingNewlines("""
                        BEGIN:VCALENDAR
                        VERSION:2.0
                        PRODID:-//Sabre//Sabre VObject 5.0.0//EN
                        BEGIN:VEVENT
                        UID:%s
                        DTSTAMP:20250101T100000Z
                        LAST-MODIFIED:20250101T100000Z
                        DTSTART:20250110T120000Z
                        DTEND:20250110T130000Z
                        SUMMARY:Old Event
                        END:VEVENT
                        END:VCALENDAR
                        """.formatted(uidOld).trim());
            })
            .allSatisfy(obj -> assertThat(obj.calendarData()).doesNotContain(uidNew));
    }

    @Test
    void calendarQueryReportXmlShouldReturnEmptyWhenNoEvents() throws Exception {
        OpenPaaSUser user = createOpenPaaSUser();
        CalendarURL calendarURL = CalendarURL.from(user.id());

        // Trigger calendar directory activation
        testee.export(calendarURL, MailboxSessionUtil.create(user.username())).block();

        List<CalendarObject> items = testee.calendarQueryReportXml(user.username(), calendarURL, CalendarQuery.ofFilters()).block().extractCalendarObjects();

        assertThat(items).isEmpty();
        CalendarReportXmlResponse hrefReport = testee.calendarQueryReportXml(user.username(), calendarURL, CalendarQuery.hrefs()).block();
        assertThat(hrefReport.extractCalendarObjectHrefs()).isEmpty();
    }

    @Test
    void shouldListHrefsThenMultiGetSelectedObjects() throws Exception {
        OpenPaaSUser user = createOpenPaaSUser();
        CalendarURL calendarURL = CalendarURL.from(user.id());
        URI encodedHref = URI.create(calendarURL.asUri() + "/event%20%25&one.ics");
        URI reportedHref = URI.create(calendarURL.asUri() + "/event%20%25%26one.ics");
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:first
            DTSTAMP:20250101T100000Z
            DTSTART:20250102T120000Z
            DTEND:20250102T130000Z
            SUMMARY:First event
            END:VEVENT
            END:VCALENDAR
            """;
        davTestHelper.upsertCalendar(user.username(), encodedHref, ics).block();
        davTestHelper.upsertCalendar(user, ics.replace("first", "second"), "second");

        CalendarReportXmlResponse hrefReport = testee.calendarQueryReportXml(user.username(), calendarURL, CalendarQuery.hrefs()).block();
        List<URI> hrefs = hrefReport.extractCalendarObjectHrefs();
        assertThat(hrefs).containsExactlyInAnyOrder(reportedHref, URI.create(calendarURL.asUri() + "/second.ics"));
        assertThat(testee.calendarMultiGet(user.username(), calendarURL, List.of(encodedHref)).block())
            .singleElement().satisfies(entry -> {
                assertThat(entry.href()).isEqualTo(reportedHref);
                assertThat(entry.status()).isEqualTo(200);
                assertThat(entry.calendarData()).contains("UID:first");
            });
    }

    @Test
    void calendarQueryReportXmlShouldReturnAllWhenNoFilter() {
        OpenPaaSUser user = createOpenPaaSUser();
        CalendarURL calendarURL = CalendarURL.from(user.id());

        String uid1 = UUID.randomUUID().toString();
        String ics1 = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250101T100000Z
            DTSTART:20250102T120000Z
            DTEND:20250102T130000Z
            SUMMARY:Test Event 1
            END:VEVENT
            END:VCALENDAR
            """.formatted(uid1);

        String uid2 = UUID.randomUUID().toString();
        String ics2 = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250102T100000Z
            DTSTART:20250103T120000Z
            DTEND:20250103T130000Z
            SUMMARY:Test Event 2
            END:VEVENT
            END:VCALENDAR
            """.formatted(uid2);

        davTestHelper.upsertCalendar(user, ics1, uid1);
        davTestHelper.upsertCalendar(user, ics2, uid2);

        List<CalendarObject> items = testee.calendarQueryReportXml(user.username(), calendarURL, CalendarQuery.ofFilters()).block().extractCalendarObjects();

        assertThat(items).hasSize(2);
        assertThat(items).extracting(calendarObject -> calendarObject.href().toString())
            .anyMatch(path -> path.equals("/calendars/" + user.id() + "/" + user.id() + "/" + uid1 + ".ics"))
            .anyMatch(path -> path.equals("/calendars/" + user.id() + "/" + user.id() + "/" + uid2 + ".ics"));
    }

    @Test
    void calendarQueryReportXmlShouldQueryResourceCalendar() throws Exception {
        // Given a resource calendar already contains an event.
        OpenPaaSUser admin = createOpenPaaSUser();
        OpenPaaSDomain domain = new MongoDBOpenPaaSDomainDAO(sabreDavExtension.dockerSabreDavSetup().getMongoDB())
            .retrieve(admin.username().getDomainPart().get())
            .block();
        ResourceId resourceId = new MongoDBResourceDAO(sabreDavExtension.dockerSabreDavSetup().getMongoDB(), Clock.systemUTC())
            .insert(new ResourceInsertRequest(
                admin.id(),
                "Resource calendar used by CalDAV REPORT tests",
                domain.id(),
                "projector",
                "Projector"))
            .block();
        String uid = UUID.randomUUID().toString();
        String resourceEmail = Username.fromLocalPartWithDomain(resourceId.value(), domain.domain()).asString();
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            CALSCALE:GREGORIAN
            PRODID:-//SabreDAV//SabreDAV 3.2.2//EN
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250101T100000Z
            DTSTART:20250102T120000Z
            DTEND:20250102T130000Z
            SUMMARY:Test Event
            ORGANIZER:mailto:%s
            ATTENDEE;PARTSTAT=TENTATIVE;RSVP=TRUE;ROLE=REQ-PARTICIPANT;CUTYPE=RESOURCE;CN=Projector:mailto:%s
            END:VEVENT
            END:VCALENDAR
            """.formatted(uid, admin.username().asString(), resourceEmail);

        CalendarURL resourceCalendarURL = CalendarURL.from(resourceId.asOpenPaaSId());
        URI resourceEventUri = URI.create("/calendars/" + resourceId.value() + "/" + resourceId.value() + "/" + uid + ".ics");
        davTestHelper.upsertCalendar(domain.id(), resourceEventUri, ics).block();
        String resourceEventId = uid;

        // When querying the resource calendar through the domain technical token.
        List<CalendarObject> items = testee.calendarQueryReportXml(domain.id(), resourceCalendarURL, CalendarQuery.ofFilters())
            .block()
            .extractCalendarObjects();

        // Then the REPORT returns the resource calendar object created by SabreDAV.
        assertThat(items).hasSize(1);
        assertThat(items).extracting(calendarObject -> calendarObject.href().toString())
            .containsExactly("/calendars/" + resourceId.value() + "/" + resourceId.value() + "/" + resourceEventId + ".ics");
        assertThat(items).extracting(CalendarObject::calendarData)
            .anySatisfy(calendarData -> assertThat(calendarData).contains("UID:" + uid));

        CalendarReportXmlResponse hrefReport = testee.calendarQueryReportXml(domain.id(), resourceCalendarURL, CalendarQuery.hrefs()).block();
        List<URI> hrefs = hrefReport.extractCalendarObjectHrefs();
        assertThat(hrefs).containsExactly(resourceEventUri);
        assertThat(testee.calendarMultiGet(domain.id(), resourceCalendarURL, hrefs).block())
            .singleElement().satisfies(entry -> {
                assertThat(entry.href()).isEqualTo(resourceEventUri);
                assertThat(entry.status()).isEqualTo(200);
                assertThat(entry.calendarData()).contains("UID:" + uid);
            });
    }

    @Test
    void findBusyIntervalsShouldReturnOpaqueEventOverlappingRange() {
        // GIVEN: A calendar containing one OPAQUE event
        OpenPaaSUser user = createOpenPaaSUser();

        String uid = UUID.randomUUID().toString();
        davTestHelper.upsertCalendar(user, """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250101T100000Z
            DTSTART:20250110T100000Z
            DTEND:20250110T103000Z
            TRANSP:OPAQUE
            SUMMARY:Opaque busy event
            END:VEVENT
            END:VCALENDAR
            """.formatted(uid), uid);

        // WHEN: Querying busy intervals on a range overlapping it
        List<BusyInterval> busyIntervals = testee.findBusyIntervals(user.username(), user.id(),
                Instant.parse("2025-01-10T09:00:00Z"), Instant.parse("2025-01-10T11:00:00Z"))
            .collectList()
            .block();

        // THEN: The event is reported as busy
        assertThat(busyIntervals)
            .containsExactly(new BusyInterval(Instant.parse("2025-01-10T10:00:00Z"), Instant.parse("2025-01-10T10:30:00Z")));
    }

    @ParameterizedTest
    @CsvSource({
        "UTC, 2025-01-10, 2025-01-11, 2025-01-10T00:00:00Z, 2025-01-11T00:00:00Z",
        "Asia/Ho_Chi_Minh, 2025-01-10, 2025-01-11, 2025-01-09T17:00:00Z, 2025-01-10T17:00:00Z",
        "America/New_York, 2025-01-10, 2025-01-11, 2025-01-10T05:00:00Z, 2025-01-11T05:00:00Z",
        "America/New_York, 2025-03-09, 2025-03-10, 2025-03-09T05:00:00Z, 2025-03-10T04:00:00Z",
        "Europe/Paris, 2025-10-26, 2025-10-27, 2025-10-25T22:00:00Z, 2025-10-26T23:00:00Z"
    })
    void findBusyIntervalsShouldInterpretAllDayEventsInRequestedTimezone(String timezone, String startDate, String endDate,
                                                                         String expectedStart, String expectedEnd) {
        OpenPaaSUser user = createOpenPaaSUser();
        String uid = UUID.randomUUID().toString();
        davTestHelper.upsertCalendar(user, """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:$UID
            DTSTAMP:20250101T100000Z
            DTSTART;VALUE=DATE:$START
            DTEND;VALUE=DATE:$END
            TRANSP:OPAQUE
            SUMMARY:All-day busy event
            END:VEVENT
            END:VCALENDAR
            """.replace("$UID", uid)
                .replace("$START", startDate.replace("-", ""))
                .replace("$END", endDate.replace("-", "")), uid);

        List<BusyInterval> busyIntervals = testee.findBusyIntervals(user.username(), user.id(),
                Instant.parse(startDate + "T00:00:00Z").minusSeconds(86400),
                Instant.parse(endDate + "T00:00:00Z").plusSeconds(86400), ZoneId.of(timezone))
            .collectList()
            .block();

        assertThat(busyIntervals).containsExactly(new BusyInterval(Instant.parse(expectedStart), Instant.parse(expectedEnd)));
    }

    @Test
    void findBusyIntervalsShouldInterpretAllDayEventsInUtcByDefault() {
        OpenPaaSUser user = createOpenPaaSUser();
        String uid = UUID.randomUUID().toString();
        davTestHelper.upsertCalendar(user, """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:$UID
            DTSTAMP:20250101T100000Z
            DTSTART;VALUE=DATE:20250110
            DTEND;VALUE=DATE:20250111
            TRANSP:OPAQUE
            SUMMARY:All-day busy event
            END:VEVENT
            END:VCALENDAR
            """.replace("$UID", uid), uid);

        List<BusyInterval> busyIntervals = testee.findBusyIntervals(user.username(), user.id(),
                Instant.parse("2025-01-09T00:00:00Z"), Instant.parse("2025-01-12T00:00:00Z"))
            .collectList()
            .block();

        assertThat(busyIntervals).containsExactly(new BusyInterval(
            Instant.parse("2025-01-10T00:00:00Z"), Instant.parse("2025-01-11T00:00:00Z")));
    }

    @Test
    void findBusyIntervalsShouldInterpretFloatingTimesInRequestedTimezone() {
        OpenPaaSUser user = createOpenPaaSUser();
        String uid = UUID.randomUUID().toString();
        davTestHelper.upsertCalendar(user, """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:$UID
            DTSTAMP:20250101T100000Z
            DTSTART:20250110T100000
            DTEND:20250110T103000
            TRANSP:OPAQUE
            SUMMARY:Floating busy event
            END:VEVENT
            END:VCALENDAR
            """.replace("$UID", uid), uid);

        List<BusyInterval> busyIntervals = testee.findBusyIntervals(user.username(), user.id(),
                Instant.parse("2025-01-10T00:00:00Z"), Instant.parse("2025-01-11T00:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh"))
            .collectList()
            .block();

        assertThat(busyIntervals).containsExactly(new BusyInterval(
            Instant.parse("2025-01-10T03:00:00Z"), Instant.parse("2025-01-10T03:30:00Z")));
    }

    @Test
    void findBusyIntervalsShouldPreserveUtcEventTimesWhenTimezoneIsRequested() {
        OpenPaaSUser user = createOpenPaaSUser();
        String uid = UUID.randomUUID().toString();
        davTestHelper.upsertCalendar(user, """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:$UID
            DTSTAMP:20250101T100000Z
            DTSTART:20250110T100000Z
            DTEND:20250110T103000Z
            TRANSP:OPAQUE
            SUMMARY:UTC busy event
            END:VEVENT
            END:VCALENDAR
            """.replace("$UID", uid), uid);

        List<BusyInterval> busyIntervals = testee.findBusyIntervals(user.username(), user.id(),
                Instant.parse("2025-01-10T00:00:00Z"), Instant.parse("2025-01-11T00:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh"))
            .collectList()
            .block();

        assertThat(busyIntervals).containsExactly(new BusyInterval(
            Instant.parse("2025-01-10T10:00:00Z"), Instant.parse("2025-01-10T10:30:00Z")));
    }

    @Test
    void findBusyIntervalsShouldRejectNullTimezone() {
        OpenPaaSUser user = createOpenPaaSUser();

        assertThatThrownBy(() -> testee.findBusyIntervals(user.username(), user.id(),
                Instant.parse("2025-01-10T00:00:00Z"), Instant.parse("2025-01-11T00:00:00Z"), null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("timezone must not be null");
    }

    @Test
    void findBusyIntervalsShouldIgnoreTransparentEvents() {
        // GIVEN: A calendar whose only event is TRANSPARENT, hence not occupying its author
        OpenPaaSUser user = createOpenPaaSUser();

        String uid = UUID.randomUUID().toString();
        davTestHelper.upsertCalendar(user, """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250101T100000Z
            DTSTART:20250110T104500Z
            DTEND:20250110T111500Z
            TRANSP:TRANSPARENT
            SUMMARY:Transparent free event
            END:VEVENT
            END:VCALENDAR
            """.formatted(uid), uid);

        // WHEN: Querying busy intervals on a range overlapping it
        List<BusyInterval> busyIntervals = testee.findBusyIntervals(user.username(), user.id(),
                Instant.parse("2025-01-10T09:00:00Z"), Instant.parse("2025-01-10T12:00:00Z"))
            .collectList()
            .block();

        // THEN: Nothing is reported as busy
        assertThat(busyIntervals).isEmpty();
    }

    @Test
    void findBusyIntervalsShouldCoverEveryCalendarOfTheUser() {
        // GIVEN: A busy event living in a secondary calendar of the user, not in their default one
        OpenPaaSUser user = createOpenPaaSUser();

        String secondaryCalendarId = "secondary-" + UUID.randomUUID();
        testee.createNewCalendar(user.username(), user.id(),
            new CalDavClient.NewCalendar(secondaryCalendarId, "Perso", "#00AACC", "Personal calendar")).block();

        String uid = UUID.randomUUID().toString();
        davTestHelper.upsertCalendar(user.username(),
            URI.create("/calendars/" + user.id().value() + "/" + secondaryCalendarId + "/" + uid + ".ics"),
            """
                BEGIN:VCALENDAR
                BEGIN:VEVENT
                UID:%s
                DTSTAMP:20250101T100000Z
                DTSTART:20250110T100000Z
                DTEND:20250110T103000Z
                TRANSP:OPAQUE
                SUMMARY:Busy event in a secondary calendar
                END:VEVENT
                END:VCALENDAR
                """.formatted(uid)).block();

        // WHEN: Querying the busy intervals of that user
        List<BusyInterval> busyIntervals = testee.findBusyIntervals(user.username(), user.id(),
                Instant.parse("2025-01-10T09:00:00Z"), Instant.parse("2025-01-10T11:00:00Z"))
            .collectList()
            .block();

        // THEN: A single request covered every calendar of theirs
        assertThat(busyIntervals)
            .containsExactly(new BusyInterval(Instant.parse("2025-01-10T10:00:00Z"), Instant.parse("2025-01-10T10:30:00Z")));
    }

    @Test
    void findBusyIntervalsShouldReturnWholeEventPartiallyOverlappingRange() {
        // GIVEN: A busy event partially overlapping the requested range
        OpenPaaSUser user = createOpenPaaSUser();

        String uid = UUID.randomUUID().toString();
        davTestHelper.upsertCalendar(user, """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250101T100000Z
            DTSTART:20250110T093000Z
            DTEND:20250110T103000Z
            TRANSP:OPAQUE
            SUMMARY:Partially overlapping busy event
            END:VEVENT
            END:VCALENDAR
            """.formatted(uid), uid);

        // WHEN: Querying busy intervals inside a narrower time window
        List<BusyInterval> busyIntervals = testee.findBusyIntervals(user.username(), user.id(),
                Instant.parse("2025-01-10T10:00:00Z"), Instant.parse("2025-01-10T11:00:00Z"))
            .collectList()
            .block();

        // THEN: The whole event is returned, the requested range selecting events rather than clipping them
        assertThat(busyIntervals)
            .containsExactly(new BusyInterval(Instant.parse("2025-01-10T09:30:00Z"), Instant.parse("2025-01-10T10:30:00Z")));
    }

    @Test
    void findBusyIntervalsShouldRejectInvalidRange() {
        // GIVEN: A range where start is after end
        OpenPaaSUser user = createOpenPaaSUser();

        // WHEN / THEN: The query fails fast with IllegalArgumentException
        assertThatThrownBy(() -> testee.findBusyIntervals(
                user.username(), user.id(),
                Instant.parse("2025-01-10T11:00:00Z"), Instant.parse("2025-01-10T10:00:00Z"))
            .collectList()
            .block())
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("from must be before to");
    }

    @Test
    void findBusyIntervalsShouldReturnEmptyWhenOpaqueEventOutsideRequestedRange() {
        // GIVEN: An OPAQUE event fully outside the requested time range
        OpenPaaSUser user = createOpenPaaSUser();

        String uid = UUID.randomUUID().toString();
        davTestHelper.upsertCalendar(user, """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250101T100000Z
            DTSTART:20250110T120000Z
            DTEND:20250110T123000Z
            TRANSP:OPAQUE
            SUMMARY:Opaque event outside range
            END:VEVENT
            END:VCALENDAR
            """.formatted(uid), uid);

        // WHEN: Querying a non-overlapping time window
        List<BusyInterval> busyIntervals = testee.findBusyIntervals(user.username(), user.id(),
                Instant.parse("2025-01-10T09:00:00Z"), Instant.parse("2025-01-10T11:00:00Z"))
            .collectList()
            .block();

        // THEN: No busy interval is returned
        assertThat(busyIntervals).isEmpty();
    }

    @Test
    void findBusyIntervalsShouldReturnOneIntervalPerEvent() {
        OpenPaaSUser user = createOpenPaaSUser();

        String uid1 = UUID.randomUUID().toString();
        String uid2 = UUID.randomUUID().toString();
        String uid3 = UUID.randomUUID().toString();
        String eventTemplate = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250101T100000Z
            DTSTART:%s
            DTEND:%s
            TRANSP:OPAQUE
            SUMMARY:Busy event
            END:VEVENT
            END:VCALENDAR
            """;

        // GIVEN: overlapping dataset with:
        // - one early slot [10:00, 10:30]
        // - two duplicate slots [10:30, 11:00]
        davTestHelper.upsertCalendar(user, eventTemplate.formatted(uid1, "20250110T103000Z", "20250110T110000Z"), uid1);
        davTestHelper.upsertCalendar(user, eventTemplate.formatted(uid2, "20250110T103000Z", "20250110T110000Z"), uid2);
        davTestHelper.upsertCalendar(user, eventTemplate.formatted(uid3, "20250110T100000Z", "20250110T103000Z"), uid3);

        List<BusyInterval> busyIntervals = testee.findBusyIntervals(user.username(), user.id(),
                Instant.parse("2025-01-10T09:00:00Z"), Instant.parse("2025-01-10T12:00:00Z"))
            .collectList()
            .block();

        // THEN: Each event is reported on its own, duplicate and adjacent periods being left to the caller to
        // compact. Slot computation only cares about which ranges are taken, not about how few they are.
        assertThat(busyIntervals).containsExactlyInAnyOrder(
            new BusyInterval(Instant.parse("2025-01-10T10:00:00Z"), Instant.parse("2025-01-10T10:30:00Z")),
            new BusyInterval(Instant.parse("2025-01-10T10:30:00Z"), Instant.parse("2025-01-10T11:00:00Z")),
            new BusyInterval(Instant.parse("2025-01-10T10:30:00Z"), Instant.parse("2025-01-10T11:00:00Z")));
    }

    @Test
    void findBusyIntervalsShouldReturnMultipleIntervalsForRecurringEvent() {
        OpenPaaSUser user = createOpenPaaSUser();

        String uid = UUID.randomUUID().toString();
        davTestHelper.upsertCalendar(user, """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250101T100000Z
            DTSTART:20250110T100000Z
            DTEND:20250110T103000Z
            RRULE:FREQ=DAILY;COUNT=3
            TRANSP:OPAQUE
            SUMMARY:Recurring busy event
            END:VEVENT
            END:VCALENDAR
            """.formatted(uid), uid);

        List<BusyInterval> busyIntervals = testee.findBusyIntervals(user.username(), user.id(),
                Instant.parse("2025-01-10T00:00:00Z"), Instant.parse("2025-01-14T00:00:00Z"))
            .collectList()
            .block();

        assertThat(busyIntervals).containsExactly(
            new BusyInterval(Instant.parse("2025-01-10T10:00:00Z"), Instant.parse("2025-01-10T10:30:00Z")),
            new BusyInterval(Instant.parse("2025-01-11T10:00:00Z"), Instant.parse("2025-01-11T10:30:00Z")),
            new BusyInterval(Instant.parse("2025-01-12T10:00:00Z"), Instant.parse("2025-01-12T10:30:00Z")));
    }

    @Test
    void updateCalendarAclShouldSucceed() {
        OpenPaaSUser user = createOpenPaaSUser();
        CalendarURL calendarURL = CalendarURL.from(user.id());

        testee.updateCalendarAcl(user.username(), calendarURL, CalDavClient.PublicRight.READ).block();

        String response = davTestHelper.getCalendarMetadata(user).block();

        assertThatJson(response)
            .inPath("$.acl")
            .isArray()
            .contains("""
                {
                  "privilege": "{DAV:}read",
                  "principal": "{DAV:}authenticated",
                  "protected": true
                }
                """);
    }

    @Test
    void shouldRetrieveSyncTokenWhenOwnerAccessesCalendar() {
        OpenPaaSUser user = createOpenPaaSUser();
        CalendarURL calendarURL = CalendarURL.from(user.id());

        SyncToken syncToken = testee.retrieveSyncToken(user.username(), calendarURL).block();
        assertThat(syncToken).isEqualTo(new SyncToken("http://sabre.io/ns/sync/1"));
    }

    @Test
    void shouldRetrieveSyncTokenWhenPublicCalendarIsShared() {
        OpenPaaSUser owner = createOpenPaaSUser();
        OpenPaaSUser otherUser = createOpenPaaSUser();

        CalDavClient.NewCalendar publicCalendar = new CalDavClient.NewCalendar(UUID.randomUUID().toString(),
            "Public Calendar", "#123456", "Public calendar for testing");

        testee.createNewCalendar(owner.username(), owner.id(), publicCalendar).block();

        // Owner sets public ACL (READ)
        CalendarURL calendarURL = new CalendarURL(owner.id(), new OpenPaaSId(publicCalendar.id()));
        testee.updateCalendarAcl(owner.username(), calendarURL, CalDavClient.PublicRight.READ).block();

        // Other user should be allowed to retrieve sync token due to public rights
        SyncToken syncToken = testee.retrieveSyncToken(otherUser.username(), calendarURL).block();

        assertThat(syncToken).isNotNull();
    }


    @Test
    void shouldRetrieveSyncTokenWhenDelegateHasRights() {
        // Owner & delegate
        OpenPaaSUser owner = createOpenPaaSUser();
        OpenPaaSUser delegate = createOpenPaaSUser();

        NewCalendar newCalendar = new NewCalendar(UUID.randomUUID().toString(),
            "Delegated Calendar", "#00AA00", "A calendar shared via delegation");

        testee.createNewCalendar(owner.username(), owner.id(), newCalendar).block();

        OpenPaaSId domainId = new MongoDBOpenPaaSDomainDAO(sabreDavExtension.dockerSabreDavSetup().getMongoDB())
            .retrieve(owner.username().getDomainPart().get())
            .map(OpenPaaSDomain::id).block();

        CalendarURL calendarURL = new CalendarURL(owner.id(), new OpenPaaSId(newCalendar.id()));
        testee.patchReadWriteDelegations(domainId, calendarURL, List.of(delegate.username()), List.of()).block();

        List<CalendarURL> delegateCalendars = testee.findUserCalendars(delegate.username(), delegate.id()).collectList().block();

        // Find the delegated calendar (not equal to ownerCalendarUrl)
        CalendarURL delegatedCalendar = delegateCalendars.stream()
            .filter(url -> !url.equals(CalendarURL.from(delegate.id()))) // exclude personal calendar
            .findFirst()
            .orElseThrow();

        SyncToken token = testee.retrieveSyncToken(delegate.username(), delegatedCalendar).block();
        assertThat(token).isNotNull();
    }

    @Test
    void retrieveSyncTokenShouldReturnEmptyWhenUserHasNoRights() {
        OpenPaaSUser owner = createOpenPaaSUser();
        OpenPaaSUser other = createOpenPaaSUser();
        NewCalendar newCalendar = new NewCalendar(UUID.randomUUID().toString(),
            "My Calendar", "#00ff00", "Test");

        testee.createNewCalendar(owner.username(), owner.id(), newCalendar).block();

        CalendarURL calendarURL = new CalendarURL(owner.id(), new OpenPaaSId(newCalendar.id()));

        assertThat(testee.retrieveSyncToken(other.username(), calendarURL).blockOptional()).isEmpty();
    }

    @Test
    void retrieveSyncTokenShouldThrowWhenCalendarNotFound() {
        OpenPaaSUser user = createOpenPaaSUser();
        CalendarURL notFoundCalendarURL = new CalendarURL(user.id(), new OpenPaaSId(UUID.randomUUID().toString()));

        assertThatThrownBy(() -> testee.retrieveSyncToken(user.username(), notFoundCalendarURL).block())
            .isInstanceOf(CalendarNotFoundException.class);

    }

    @Test
    void calendarExistsShouldReturnTrueWhenCalendarExists() {
        OpenPaaSUser user = createOpenPaaSUser();
        CalendarURL calendarURL = CalendarURL.from(user.id());

        assertThat(testee.calendarExists(user.username(), calendarURL).block()).isTrue();
    }

    @Test
    void calendarExistsShouldReturnTrueWhenCreatedCalendarExists() {
        OpenPaaSUser user = createOpenPaaSUser();
        String newCalendarId = UUID.randomUUID().toString();
        CalendarURL newCalendarURL = new CalendarURL(user.id(), new OpenPaaSId(newCalendarId));
        CalDavClient.NewCalendar newCalendar = new CalDavClient.NewCalendar(
            newCalendarId,
            "Test Calendar",
            "#97c3c1",
            "A test calendar"
        );

        testee.createNewCalendar(user.username(), user.id(), newCalendar).block();

        assertThat(testee.calendarExists(user.username(), newCalendarURL).block()).isTrue();
    }

    @Test
    void calendarExistsShouldReturnFalseWhenCalendarNotFound() {
        OpenPaaSUser user = createOpenPaaSUser();
        CalendarURL notFoundCalendarURL = new CalendarURL(user.id(), new OpenPaaSId(UUID.randomUUID().toString()));

        assertThat(testee.calendarExists(user.username(), notFoundCalendarURL).block()).isFalse();
    }

    @Test
    void calendarExistsShouldReturnFalseWhenUserIsUnauthorized() {
        OpenPaaSUser user = createOpenPaaSUser();
        OpenPaaSUser otherUser = createOpenPaaSUser();

        assertThat(testee.calendarExists(otherUser.username(), CalendarURL.from(user.id())).block()).isFalse();
    }

    @Test
    void updateCalendarPropertiesShouldUpdateProvidedProperties() {
        OpenPaaSUser user = createOpenPaaSUser();
        String calendarId = UUID.randomUUID().toString();
        testee.createNewCalendar(user.username(), user.id(), new NewCalendar(calendarId, "Original name", "#000000", "Original description")).block();
        CalendarURL calendarURL = new CalendarURL(user.id(), new OpenPaaSId(calendarId));

        testee.updateCalendarProperties(user.username(), calendarURL,
            new CalendarPropertiesUpdate(Optional.of("Updated name"), Optional.of("#FF0000"), Optional.of("Updated description"))).block();

        String metadata = davTestHelper.getCalendarMetadata(user, new OpenPaaSId(calendarId)).block();
        assertThatJson(metadata).node("dav:name").isEqualTo("Updated name");
        assertThatJson(metadata).node("apple:color").isEqualTo("#FF0000");
        assertThatJson(metadata).node("caldav:description").isEqualTo("Updated description");
    }

    @Test
    void updateCalendarPropertiesShouldNotAlterAbsentProperties() {
        OpenPaaSUser user = createOpenPaaSUser();
        String calendarId = UUID.randomUUID().toString();
        testee.createNewCalendar(user.username(), user.id(), new NewCalendar(calendarId, "Original name", "#000000", "Original description")).block();
        CalendarURL calendarURL = new CalendarURL(user.id(), new OpenPaaSId(calendarId));

        testee.updateCalendarProperties(user.username(), calendarURL,
            CalendarPropertiesUpdate.withName("Updated name")).block();

        String metadata = davTestHelper.getCalendarMetadata(user, new OpenPaaSId(calendarId)).block();
        assertThatJson(metadata).node("dav:name").isEqualTo("Updated name");
        assertThatJson(metadata).node("apple:color").isEqualTo("#000000");
        assertThatJson(metadata).node("caldav:description").isEqualTo("Original description");
    }

    @Test
    void updateCalendarPropertiesShouldThrowWhenCalendarDoesNotExist() {
        OpenPaaSUser user = createOpenPaaSUser();
        CalendarURL calendarURL = new CalendarURL(user.id(), new OpenPaaSId(UUID.randomUUID().toString()));

        assertThatThrownBy(() -> testee.updateCalendarProperties(user.username(), calendarURL,
            CalendarPropertiesUpdate.withName("Updated name")).block())
            .isInstanceOf(CalendarNotFoundException.class);
    }

    @Test
    void updateCalendarSharesShouldGrantDelegation() {
        OpenPaaSUser owner = createOpenPaaSUser();
        OpenPaaSUser delegate = createOpenPaaSUser();
        String calendarId = UUID.randomUUID().toString();
        testee.createNewCalendar(owner.username(), owner.id(), new NewCalendar(calendarId, "Shared calendar", "#0000FF", "")).block();
        CalendarURL calendarURL = new CalendarURL(owner.id(), new OpenPaaSId(calendarId));

        testee.updateCalendarShares(owner.username(), calendarURL,
            CalendarSharingUpdate.grant(delegate.username(), DavRight.READ_WRITE)).block();

        assertThat(testee.findUserCalendars(delegate.username(), delegate.id()).collectList().block())
            .anyMatch(url -> !url.calendarId().equals(delegate.id()));
    }

    @Test
    void updateCalendarSharesShouldRevokeDelegation() {
        OpenPaaSUser owner = createOpenPaaSUser();
        OpenPaaSUser delegate = createOpenPaaSUser();
        String calendarId = UUID.randomUUID().toString();
        testee.createNewCalendar(owner.username(), owner.id(), new NewCalendar(calendarId, "Shared calendar", "#0000FF", "")).block();
        CalendarURL calendarURL = new CalendarURL(owner.id(), new OpenPaaSId(calendarId));
        testee.updateCalendarShares(owner.username(), calendarURL,
            CalendarSharingUpdate.grant(delegate.username(), DavRight.READ_WRITE)).block();

        testee.updateCalendarShares(owner.username(), calendarURL,
            CalendarSharingUpdate.revoke(delegate.username())).block();

        assertThat(testee.findUserCalendars(delegate.username(), delegate.id()).collectList().block())
            .allMatch(url -> url.calendarId().equals(delegate.id()));
    }

    @Test
    void resolveCalendarAccessShouldReturnWritableForOwnCalendar() {
        OpenPaaSUser user = createOpenPaaSUser();
        CalendarURL calendarURL = CalendarURL.from(user.id());

        assertThat(testee.resolveCalendarAccess(user.username(), calendarURL).block()).isEqualTo(CalendarAccess.WRITABLE);
    }

    @Test
    void resolveCalendarAccessShouldReturnNotFoundForNonExistingCalendar() {
        OpenPaaSUser user = createOpenPaaSUser();
        CalendarURL calendarURL = new CalendarURL(user.id(), new OpenPaaSId(UUID.randomUUID().toString()));

        assertThat(testee.resolveCalendarAccess(user.username(), calendarURL).block()).isEqualTo(CalendarAccess.NOT_FOUND);
    }

    @Test
    void resolveCalendarAccessShouldReturnWritableForReadWriteDelegatedCalendar() {
        OpenPaaSUser owner = createOpenPaaSUser();
        OpenPaaSUser delegate = createOpenPaaSUser();
        CalendarURL delegatedCalendar = shareCalendar(owner, delegate,
            CalendarSharingUpdate.AddSharee.of(delegate.username(), DavRight.READ_WRITE));

        assertThat(testee.resolveCalendarAccess(delegate.username(), delegatedCalendar).block()).isEqualTo(CalendarAccess.WRITABLE);
    }

    @Test
    void resolveCalendarAccessShouldReturnReadOnlyForReadOnlyDelegatedCalendar() {
        OpenPaaSUser owner = createOpenPaaSUser();
        OpenPaaSUser delegate = createOpenPaaSUser();
        CalendarURL delegatedCalendar = shareCalendar(owner, delegate,
            CalendarSharingUpdate.AddSharee.of(delegate.username(), DavRight.READ));

        assertThat(testee.resolveCalendarAccess(delegate.username(), delegatedCalendar).block()).isEqualTo(CalendarAccess.READ_ONLY);
    }

    @Test
    void resolveCalendarAccessShouldReturnWritableForAdministrationDelegatedCalendar() {
        OpenPaaSUser owner = createOpenPaaSUser();
        OpenPaaSUser delegate = createOpenPaaSUser();
        CalendarURL delegatedCalendar = shareCalendar(owner, delegate,
            CalendarSharingUpdate.AddSharee.of(delegate.username(), DavRight.ADMINISTRATION));

        assertThat(testee.resolveCalendarAccess(delegate.username(), delegatedCalendar).block()).isEqualTo(CalendarAccess.WRITABLE);
    }

    private CalendarURL shareCalendar(OpenPaaSUser owner, OpenPaaSUser delegate, CalendarSharingUpdate.AddSharee sharee) {
        String calendarId = UUID.randomUUID().toString();
        testee.createNewCalendar(owner.username(), owner.id(), new NewCalendar(calendarId, "Shared calendar", "#0000FF", "")).block();
        CalendarURL calendarURL = new CalendarURL(owner.id(), new OpenPaaSId(calendarId));

        testee.updateCalendarShares(owner.username(), calendarURL,
            CalendarSharingUpdate.grant(sharee)).block();

        return testee.findUserCalendars(delegate.username(), delegate.id()).collectList().block().stream()
            .filter(url -> !url.calendarId().equals(delegate.id()))
            .findFirst()
            .orElseThrow();
    }

    @Test
    void updateCalendarSharesShouldThrowWhenCalendarDoesNotExist() {
        OpenPaaSUser owner = createOpenPaaSUser();
        OpenPaaSUser delegate = createOpenPaaSUser();
        CalendarURL calendarURL = new CalendarURL(owner.id(), new OpenPaaSId(UUID.randomUUID().toString()));

        assertThatThrownBy(() -> testee.updateCalendarShares(owner.username(), calendarURL,
            CalendarSharingUpdate.grant(delegate.username(), DavRight.READ)).block())
            .isInstanceOf(CalendarNotFoundException.class);
    }

    @Test
    void fetchCalendarEventAsJCalShouldReturnEventInJCalForm() throws Exception {
        // Given an event stored in the default calendar of the user
        OpenPaaSUser user = createOpenPaaSUser();
        String eventId = UUID.randomUUID().toString();
        davTestHelper.upsertCalendar(user, simpleEventIcs(eventId, user), eventId);

        // When it is fetched as jCal
        JsonNode jCal = testee.fetchCalendarEventAsJCal(user.username(), defaultCalendarEventHref(user, eventId)).block();

        // Then the whole event is returned in jCal form
        assertThatJson(new ObjectMapper().writeValueAsString(jCal))
            .isEqualTo("""
                [
                  "vcalendar",
                  [
                    ["version", {}, "text", "2.0"],
                    ["prodid", {}, "text", "${json-unit.any-string}"]
                  ],
                  [
                    [
                      "vevent",
                      [
                        ["uid", {}, "text", "%s"],
                        ["dtstamp", {}, "date-time", "2025-01-01T10:00:00Z"],
                        ["dtstart", {}, "date-time", "2025-01-02T12:00:00Z"],
                        ["dtend", {}, "date-time", "2025-01-02T13:00:00Z"],
                        ["summary", {}, "text", "Test Event"],
                        ["organizer", {"cn": "john doe"}, "cal-address", "mailto:%s"]
                      ],
                      []
                    ]
                  ]
                ]
                """.formatted(eventId, user.username().asString()));
    }

    @Test
    void fetchCalendarEventAsJCalShouldReturnEmptyWhenEventDoesNotExist() {
        // Given a user without any event
        OpenPaaSUser user = createOpenPaaSUser();

        // When an event of the default calendar is fetched as jCal
        // Then nothing is returned
        assertThat(testee.fetchCalendarEventAsJCal(user.username(), defaultCalendarEventHref(user, UUID.randomUUID().toString())).blockOptional())
            .isEmpty();
    }

    @Test
    void resolveCalendarObjectAccessShouldReturnWritableForOwnEvent() {
        // Given an event stored in the default calendar of the user
        OpenPaaSUser user = createOpenPaaSUser();
        String eventId = UUID.randomUUID().toString();
        davTestHelper.upsertCalendar(user, simpleEventIcs(eventId, user), eventId);

        // When the user resolves its access to the event
        // Then it may write it
        assertThat(testee.resolveCalendarObjectAccess(user.username(), defaultCalendarEventHref(user, eventId)).block())
            .isEqualTo(CalendarAccess.WRITABLE);
    }

    @Test
    void resolveCalendarObjectAccessShouldReturnReadOnlyThroughReadOnlyDelegatedCalendar() {
        // Given an event of a calendar the owner delegated read only
        OpenPaaSUser owner = createOpenPaaSUser();
        OpenPaaSUser delegate = createOpenPaaSUser();
        CalendarURL delegatedCalendar = shareCalendar(owner, delegate,
            CalendarSharingUpdate.AddSharee.of(delegate.username(), DavRight.READ));
        String eventId = UUID.randomUUID().toString();
        davTestHelper.upsertCalendar(owner.username(), eventHref(sharedCalendarOf(owner), eventId),
            simpleEventIcs(eventId, owner)).block();

        // When the delegate resolves its access to the event through its instance of the calendar
        // Then it may only read it
        assertThat(testee.resolveCalendarObjectAccess(delegate.username(), eventHref(delegatedCalendar, eventId)).block())
            .isEqualTo(CalendarAccess.READ_ONLY);
    }

    @Test
    void resolveCalendarObjectAccessShouldReturnWritableThroughReadWriteDelegatedCalendar() {
        // Given an event of a calendar the owner delegated with the right to write
        OpenPaaSUser owner = createOpenPaaSUser();
        OpenPaaSUser delegate = createOpenPaaSUser();
        CalendarURL delegatedCalendar = shareCalendar(owner, delegate,
            CalendarSharingUpdate.AddSharee.of(delegate.username(), DavRight.READ_WRITE));
        String eventId = UUID.randomUUID().toString();
        davTestHelper.upsertCalendar(owner.username(), eventHref(sharedCalendarOf(owner), eventId),
            simpleEventIcs(eventId, owner)).block();

        // When the delegate resolves its access to the event through its instance of the calendar
        // Then it may write it
        assertThat(testee.resolveCalendarObjectAccess(delegate.username(), eventHref(delegatedCalendar, eventId)).block())
            .isEqualTo(CalendarAccess.WRITABLE);
    }

    @Test
    void resolveCalendarObjectAccessShouldReturnReadOnlyThroughTheOriginalCalendarForReadWriteDelegate() {
        // Given an event of a calendar the owner delegated with the right to write
        OpenPaaSUser owner = createOpenPaaSUser();
        OpenPaaSUser delegate = createOpenPaaSUser();
        shareCalendar(owner, delegate, CalendarSharingUpdate.AddSharee.of(delegate.username(), DavRight.READ_WRITE));
        CalendarURL originalCalendar = sharedCalendarOf(owner);
        String eventId = UUID.randomUUID().toString();
        davTestHelper.upsertCalendar(owner.username(), eventHref(originalCalendar, eventId),
            simpleEventIcs(eventId, owner)).block();

        // When the delegate resolves its access to the event through the original calendar of the owner
        // Then it may only read it, the right to write applying to its own instance of the calendar
        assertThat(testee.resolveCalendarObjectAccess(delegate.username(), eventHref(originalCalendar, eventId)).block())
            .isEqualTo(CalendarAccess.READ_ONLY);
    }

    @Test
    void resolveCalendarObjectAccessShouldReturnReadOnlyThroughSubscriptionToReadOnlyPublicCalendar() {
        // Given an event of a calendar the owner made public read only, which another user subscribed to
        OpenPaaSUser owner = createOpenPaaSUser();
        OpenPaaSUser subscriber = createOpenPaaSUser();
        String eventId = UUID.randomUUID().toString();
        davTestHelper.upsertCalendar(owner, simpleEventIcs(eventId, owner), eventId);
        testee.updateCalendarAcl(owner.username(), CalendarURL.from(owner.id()), PublicRight.READ).block();
        CalendarURL subscription = davTestHelper.subscribeToSharedCalendar(subscriber, SubscribedCalendarRequest.builder()
            .id(UUID.randomUUID().toString())
            .sourceUserId(owner.id().value())
            .sourceCalendarId(owner.id().value())
            .name("Subscribed calendar")
            .color("#123456")
            .readOnly(true)
            .build());

        // When the subscriber resolves its access to the event through its subscription
        // Then it may only read it
        assertThat(testee.resolveCalendarObjectAccess(subscriber.username(), eventHref(subscription, eventId)).block())
            .isEqualTo(CalendarAccess.READ_ONLY);
    }

    @Test
    void resolveCalendarObjectAccessShouldReturnNotFoundForNonExistingEvent() {
        // Given a user without any event
        OpenPaaSUser user = createOpenPaaSUser();

        // When the user resolves its access to an event of its default calendar
        // Then the event is reported as not found
        assertThat(testee.resolveCalendarObjectAccess(user.username(), defaultCalendarEventHref(user, UUID.randomUUID().toString())).block())
            .isEqualTo(CalendarAccess.NOT_FOUND);
    }

    private CalendarURL sharedCalendarOf(OpenPaaSUser owner) {
        return testee.findUserCalendars(owner.username(), owner.id()).collectList().block().stream()
            .filter(url -> !url.calendarId().equals(owner.id()))
            .findFirst()
            .orElseThrow();
    }

    private URI eventHref(CalendarURL calendarURL, String eventId) {
        return URI.create(calendarURL.asUri() + "/" + eventId + ".ics");
    }

    private URI defaultCalendarEventHref(OpenPaaSUser user, String eventId) {
        return URI.create(CalendarURL.from(user.id()).asUri() + "/" + eventId + ".ics");
    }

    private String simpleEventIcs(String uid, OpenPaaSUser organizer) {
        return """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//Sabre//Sabre VObject 4.1.3//EN
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20250101T100000Z
            DTSTART:20250102T120000Z
            DTEND:20250102T130000Z
            SUMMARY:Test Event
            ORGANIZER;CN=john doe:mailto:%s
            END:VEVENT
            END:VCALENDAR
            """.formatted(uid, organizer.username().asString());
    }
}
