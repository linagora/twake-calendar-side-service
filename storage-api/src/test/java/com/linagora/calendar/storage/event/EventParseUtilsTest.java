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
 
package com.linagora.calendar.storage.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.Temporal;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import jakarta.mail.internet.AddressException;

import org.apache.james.core.MailAddress;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.linagora.calendar.api.CalendarUtil;
import com.linagora.calendar.storage.CalendarURL;
import com.linagora.calendar.storage.OpenPaaSId;

import net.fortuna.ical4j.model.Calendar;
import net.fortuna.ical4j.model.Component;
import net.fortuna.ical4j.model.Parameter;
import net.fortuna.ical4j.model.Property;
import net.fortuna.ical4j.model.PropertyList;
import net.fortuna.ical4j.model.component.VEvent;
import net.fortuna.ical4j.model.parameter.PartStat;
import net.fortuna.ical4j.model.property.Description;
import net.fortuna.ical4j.model.property.DtStart;
import net.fortuna.ical4j.model.property.RecurrenceId;
import net.fortuna.ical4j.model.property.XProperty;


class EventParseUtilsTest {
    @ParameterizedTest
    @ValueSource(strings = {
        "RRULE:FREQ=SECONDLY",
        "RRULE:FREQ=DAILY\nEXRULE:FREQ=SECONDLY"
    })
    void createInstanceVEventShouldRefuseARuleItCannotSkipAlong(String rule) {
        VEvent master = (VEvent) CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:recurring-uid@test
            DTSTART:19800101T000000Z
            %s
            END:VEVENT
            END:VCALENDAR
            """.formatted(rule)).getComponents().getFirst();

        assertTimeoutPreemptively(Duration.ofSeconds(5),
            () -> assertThatThrownBy(() -> EventParseUtils.createInstanceVEvent(master, Instant.parse("2026-04-08T10:00:00Z")))
                .isInstanceOf(IllegalArgumentException.class));
    }


    static Stream<Arguments> rulesTooCostlyToExpand() {
        String fullLists = "BYMONTH=" + range(1, 12) + ";BYMONTHDAY=" + range(1, 31) + ";BYHOUR=" + range(0, 23)
            + ";BYMINUTE=" + range(0, 59) + ";BYSECOND=" + range(0, 59);
        String repeated = "BYHOUR=" + "0,".repeat(1000) + "0;BYMINUTE=" + "0,".repeat(1000) + "0;BYSECOND=" + "0,".repeat(1000) + "0";
        return Stream.of(
            Arguments.of("COUNT walked from DTSTART", "DTSTART:19900101T000000Z\nRRULE:FREQ=SECONDLY;COUNT=2000000000"),
            Arguments.of("DURATION widening the walk", "DTSTART:20000101T000000Z\nRRULE:FREQ=SECONDLY\nDURATION:P1400W"),
            Arguments.of("DTEND widening the walk", "DTSTART:20000101T000000Z\nRRULE:FREQ=SECONDLY\nDTEND:20260101T000000Z"),
            Arguments.of("BY* lists product", "DTSTART:20260101T000000Z\nRRULE:FREQ=YEARLY;" + fullLists),
            Arguments.of("repeated BY* values", "DTSTART:20260101T000000Z\nRRULE:FREQ=YEARLY;" + repeated),
            Arguments.of("BY* lists product of an EXRULE", "DTSTART:20260101T000000Z\nRRULE:FREQ=DAILY\nEXRULE:FREQ=YEARLY;" + fullLists),
            Arguments.of("BYDAY of a YEARLY rule", "DTSTART:20260101T000000Z\nRRULE:FREQ=YEARLY;BYDAY=MO,TU,WE,TH,FR,SA,SU;BYHOUR="
                + range(0, 23) + ";BYMINUTE=" + range(0, 59) + ";BYSECOND=" + range(0, 59)),
            Arguments.of("BYMONTHDAY of a YEARLY rule without BYMONTH", "DTSTART:20260101T000000Z\nRRULE:FREQ=YEARLY;BYMONTHDAY="
                + range(1, 31) + ";BYHOUR=" + range(0, 23) + ";BYMINUTE=" + range(0, 59) + ";BYSECOND=" + range(0, 19)),
            Arguments.of("BYWEEKNO of an HOURLY rule", "DTSTART:20250601T000000Z\nRRULE:FREQ=HOURLY;BYWEEKNO=1;BYMINUTE="
                + range(0, 59) + ";BYSECOND=" + range(0, 31)));
    }

    private static String range(int from, int to) {
        return IntStream.rangeClosed(from, to).mapToObj(String::valueOf).collect(Collectors.joining(","));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rulesTooCostlyToExpand")
    void createInstanceVEventShouldRefuseARuleTooCostlyToExpand(String description, String rule) {
        VEvent master = (VEvent) CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:recurring-uid@test
            %s
            END:VEVENT
            END:VCALENDAR
            """.formatted(rule)).getComponents().getFirst();

        assertTimeoutPreemptively(Duration.ofSeconds(5),
            () -> assertThatThrownBy(() -> EventParseUtils.createInstanceVEvent(master, Instant.parse("2026-04-08T10:00:00Z")))
                .isInstanceOf(IllegalArgumentException.class));
    }

    @Test
    void createInstanceVEventShouldStillExpandALongCountedSeries() {
        VEvent master = (VEvent) CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:recurring-uid@test
            DTSTART:20200101T100000Z
            DURATION:P2D
            RRULE:FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR;COUNT=5000
            END:VEVENT
            END:VCALENDAR
            """).getComponents().getFirst();

        VEvent instance = assertTimeoutPreemptively(Duration.ofSeconds(5),
            () -> EventParseUtils.createInstanceVEvent(master, Instant.parse("2026-04-08T10:00:00Z")));

        assertThat(instance.getDateTimeStart().getValue()).isEqualTo("20260408T100000Z");
    }

    @Test
    void getZoneIdFromStartDateShouldRejectMissingDtStart() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:no-start
            RRULE:FREQ=DAILY
            END:VEVENT
            END:VCALENDAR
            """;

        VEvent event = EventParseUtils.getFirstEvent(CalendarUtil.parseIcs(ics));

        assertThatThrownBy(() -> EventParseUtils.getZoneIdFromStartDate(event))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("DTSTART property is required for event with UID no-start");
    }

    @ParameterizedTest
    @ValueSource(strings = {"DTSTART:20250911T100000Z", "DTSTART:20250911T100000", "DTSTART;VALUE=DATE:20250911"})
    void getZoneIdFromStartDateShouldReturnEmptyWhenDtStartHasNoTzid(String dtStart) {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:without-tzid
            {dtStart}
            END:VEVENT
            END:VCALENDAR
            """.replace("{dtStart}", dtStart);

        VEvent event = EventParseUtils.getFirstEvent(CalendarUtil.parseIcs(ics));

        assertThat(EventParseUtils.getZoneIdFromStartDate(event)).isEmpty();
    }

    @Test
    void getZoneIdFromStartDateShouldReturnTzidOfDtStart() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:with-tzid
            DTSTART;TZID=Europe/Paris:20250911T100000
            END:VEVENT
            END:VCALENDAR
            """;

        VEvent event = EventParseUtils.getFirstEvent(CalendarUtil.parseIcs(ics));

        assertThat(EventParseUtils.getZoneIdFromStartDate(event)).contains(ZoneId.of("Europe/Paris"));
    }

    @ParameterizedTest
    @CsvSource({
        "Romance Standard Time, 20261111, 2026-11-11T10:30:00Z",
        "Romance Standard Time, 20260715, 2026-07-15T09:30:00Z",
        "Custom/Office, 20261111, 2026-11-11T10:30:00Z"
    })
    void getStartAndEndTimeShouldHonorEmbeddedTimezone(String tzid, String date, Instant expectedStart) {
        // Given embedded timezone rules, including a Windows ID and an ID with no IANA equivalent
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VTIMEZONE
            TZID:%1$s
            BEGIN:DAYLIGHT
            DTSTART:19700329T020000
            TZOFFSETFROM:+0100
            TZOFFSETTO:+0200
            RRULE:FREQ=YEARLY;BYMONTH=3;BYDAY=-1SU
            END:DAYLIGHT
            BEGIN:STANDARD
            DTSTART:19701025T030000
            TZOFFSETFROM:+0200
            TZOFFSETTO:+0100
            RRULE:FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU
            END:STANDARD
            END:VTIMEZONE
            BEGIN:VEVENT
            UID:embedded-timezone@test
            DTSTART;TZID=%1$s:%2$sT113000
            DTEND;TZID=%1$s:%2$sT120000
            END:VEVENT
            END:VCALENDAR
            """.formatted(tzid, date);
        VEvent event = EventParseUtils.getFirstEvent(CalendarUtil.parseIcs(ics));

        // When reading DTSTART and DTEND, then both use the resolved offset, including daylight saving time
        assertThat(EventParseUtils.getStartTime(event).toInstant()).isEqualTo(expectedStart);
        assertThat(EventParseUtils.getEndTime(event).map(ZonedDateTime::toInstant))
            .contains(expectedStart.plusSeconds(30 * 60));

        // When DTEND is replaced by DURATION, then the computed end uses the same start time
        VEvent eventWithDuration = EventParseUtils.getFirstEvent(CalendarUtil.parseIcs(
            ics.replace("DTEND;TZID=" + tzid + ":" + date + "T120000", "DURATION:PT30M")));
        assertThat(EventParseUtils.getEndTime(eventWithDuration).map(ZonedDateTime::toInstant))
            .contains(expectedStart.plusSeconds(30 * 60));
    }

    @Test
    void getStartAndEndTimeShouldKeepRegistryResolutionOfKnownTimezone() {
        // Given a known TZID, CalendarUtil resolves it to the global zone rather than registering an embedded override
        VEvent event = EventParseUtils.getFirstEvent(CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VTIMEZONE
            TZID:Europe/Paris
            BEGIN:STANDARD
            DTSTART:19700101T000000
            TZOFFSETFROM:+0300
            TZOFFSETTO:+0300
            END:STANDARD
            END:VTIMEZONE
            BEGIN:VEVENT
            UID:custom-paris@test
            DTSTART;TZID=Europe/Paris:20261111T113000
            DTEND;TZID=Europe/Paris:20261111T120000
            END:VEVENT
            END:VCALENDAR
            """));

        // When reading the event times, then keep the registry's Europe/Paris offset of UTC+1 in November
        assertThat(EventParseUtils.getStartTime(event).toInstant()).isEqualTo(Instant.parse("2026-11-11T10:30:00Z"));
        assertThat(EventParseUtils.getEndTime(event).map(ZonedDateTime::toInstant))
            .contains(Instant.parse("2026-11-11T11:00:00Z"));
    }

    @ParameterizedTest
    @CsvSource({
        "DTSTART:20261111T113000Z, DTEND:20261111T120000Z, 2026-11-11T11:30:00Z, 2026-11-11T12:00:00Z",
        "DTSTART:20261111T113000, DTEND:20261111T120000, 2026-11-11T11:30:00Z, 2026-11-11T12:00:00Z",
        "DTSTART;VALUE=DATE:20261111, DTEND;VALUE=DATE:20261112, 2026-11-11T00:00:00Z, 2026-11-12T00:00:00Z"
    })
    void getStartAndEndTimeShouldKeepUtcFloatingAndAllDayBehavior(String start, String end, Instant expectedStart, Instant expectedEnd) {
        VEvent event = EventParseUtils.getFirstEvent(CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:date-types@test
            %s
            %s
            END:VEVENT
            END:VCALENDAR
            """.formatted(start, end)));

        assertThat(EventParseUtils.getStartTime(event).toInstant()).isEqualTo(expectedStart);
        assertThat(EventParseUtils.getEndTime(event).map(ZonedDateTime::toInstant)).contains(expectedEnd);
    }

    @Test
    void parseTimeShouldFallBackToTextWhenTypedDateCannotBeRead() {
        DtStart<?> start = mock(DtStart.class);
        when(start.getDate()).thenThrow(new DateTimeException("Unreadable typed date"));
        when(start.getValue()).thenReturn("20261111T113000Z");

        assertThat(EventParseUtils.parseTime(start).map(ZonedDateTime::toInstant))
            .contains(Instant.parse("2026-11-11T11:30:00Z"));
    }

    @Test
    void parseTimeShouldKeepSupportingPropertiesWithoutTypedDates() {
        XProperty property = new XProperty("X-LEGACY-DATE", "20261111T113000Z");

        assertThat(EventParseUtils.parseTime(property).map(ZonedDateTime::toInstant))
            .contains(Instant.parse("2026-11-11T11:30:00Z"));
    }

    @Test
    void getEndTimeShouldReturnDtEndWhenPresent() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:event-1
            DTSTART:20250911T100000Z
            DTEND:20250911T120000Z
            SUMMARY:Meeting with DTEND
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        VEvent event = (VEvent) calendar.getComponent(Component.VEVENT).get();

        Optional<ZonedDateTime> result = EventParseUtils.getEndTime(event);

        assertThat(result.get())
            .isEqualTo(ZonedDateTime.of(2025, 9, 11, 12, 0, 0, 0, ZoneId.of("UTC")));
    }

    @Test
    void getEndTimeShouldUseDurationWhenNoDtEnd() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:event-2
            DTSTART:20250911T100000Z
            DURATION:PT3H
            SUMMARY:Meeting with DURATION
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        VEvent event = (VEvent) calendar.getComponent(Component.VEVENT).get();

        Optional<ZonedDateTime> result = EventParseUtils.getEndTime(event);

        assertThat(result.get())
            .isEqualTo(ZonedDateTime.of(2025, 9, 11, 13, 0, 0, 0, ZoneId.of("UTC")));
    }

    @Test
    void getEndTimeShouldRespectTZID() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:event-5
            DTSTART;TZID=Europe/Paris:20250911T100000
            DTEND;TZID=Europe/Paris:20250911T120000
            SUMMARY:Meeting with TZID
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        VEvent event = (VEvent) calendar.getComponent(Component.VEVENT).get();

        Optional<ZonedDateTime> result = EventParseUtils.getEndTime(event);

        assertThat(result).isPresent();
        assertThat(result.get())
            .isEqualTo(ZonedDateTime.of(2025, 9, 11, 12, 0, 0, 0, ZoneId.of("Europe/Paris")));
    }

    @Test
    void getEndTimeShouldUseDurationWithTZID() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:event-6
            DTSTART;TZID=Europe/Paris:20250911T100000
            DURATION:PT2H30M
            SUMMARY:Meeting with TZID and DURATION
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        VEvent event = (VEvent) calendar.getComponent(Component.VEVENT).get();

        Optional<ZonedDateTime> result = EventParseUtils.getEndTime(event);

        assertThat(result).isPresent();
        assertThat(result.get())
            .isEqualTo(ZonedDateTime.of(2025, 9, 11, 12, 30, 0, 0, ZoneId.of("Europe/Paris")));
    }

    @Test
    void getEndTimeShouldHandleAllDayEvent() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:event-4
            DTSTART;VALUE=DATE:20250911
            DTEND;VALUE=DATE:20250912
            SUMMARY:All day event
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        VEvent event = (VEvent) calendar.getComponent(Component.VEVENT).get();

        Optional<ZonedDateTime> result = EventParseUtils.getEndTime(event);

        assertThat(result).isPresent();
        assertThat(result.get())
            .isEqualTo(ZonedDateTime.of(2025, 9, 12, 0, 0, 0, 0, ZoneId.of("UTC")));
    }

    @Test
    void getEndTimeShouldHandleAllDayEventWithDuration() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:event-7
            DTSTART;VALUE=DATE:20250911
            DURATION:P2D
            SUMMARY:All-day event with duration
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        VEvent event = (VEvent) calendar.getComponent(Component.VEVENT).get();

        Optional<ZonedDateTime> result = EventParseUtils.getEndTime(event);

        assertThat(result).isPresent();
        assertThat(result.get())
            .isEqualTo(ZonedDateTime.of(2025, 9, 13, 0, 0, 0, 0, ZoneId.of("UTC")));
    }

    @Test
    void getOrganizerShouldReturnPerson() throws AddressException {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:event-1
            DTSTART:20250911T100000Z
            DTEND:20250911T120000Z
            SUMMARY:Meeting with DTEND
            ORGANIZER;CN=Test Organizer:mailto:organizer@abc.com
            ATTENDEE;CN=Test Attendee:mailto:attendee@abc.com
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        VEvent event = (VEvent) calendar.getComponent(Component.VEVENT).get();

        assertThat(EventParseUtils.getOrganizer(event)).contains(new EventFields.Person("Test Organizer", new MailAddress("organizer@abc.com")));
    }

    @Test
    void getOrganizerShouldReturnPersonWhenMailToStringContainsPlusSign() throws AddressException {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:event-1
            DTSTART:20250911T100000Z
            DTEND:20250911T120000Z
            SUMMARY:Meeting with DTEND
            ORGANIZER;CN=Test Organizer:mailto:organizer+calendar@abc.com
            ATTENDEE;CN=Test Attendee:mailto:attendee@abc.com
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        VEvent event = (VEvent) calendar.getComponent(Component.VEVENT).get();

        assertThat(EventParseUtils.getOrganizer(event)).contains(new EventFields.Person("Test Organizer", new MailAddress("organizer+calendar@abc.com")));
    }

    @Test
    void getOrganizerShouldReturnCorrectPersonWhenMailToStringHasComplexFormat() throws AddressException {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:event-1
            DTSTART:20250911T100000Z
            DTEND:20250911T120000Z
            SUMMARY:Meeting with DTEND
            ORGANIZER;CN=Test Organizer:mailto:Test%20Organizer%20%3Corganizer@abc.com%3E
            ATTENDEE;CN=Test Attendee:mailto:attendee@abc.com
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        VEvent event = (VEvent) calendar.getComponent(Component.VEVENT).get();

        assertThat(EventParseUtils.getOrganizer(event)).contains(new EventFields.Person("Test Organizer", new MailAddress("organizer@abc.com")));
    }

    @Test
    void getOrganizerShouldReturnCorrectPersonWhenMailToStringHasEncodedPlusAddress() throws AddressException {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:event-1
            DTSTART:20250911T100000Z
            DTEND:20250911T120000Z
            SUMMARY:Meeting with encoded organizer
            ORGANIZER;CN=Test Organizer:mailto:Test%20Organizer%20%3Corganizer%2Bcalendar@abc.com%3E
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        VEvent event = (VEvent) calendar.getComponent(Component.VEVENT).get();

        assertThat(EventParseUtils.getOrganizer(event)).contains(new EventFields.Person("Test Organizer", new MailAddress("organizer+calendar@abc.com")));
    }

    @Test
    void getOrganizerShouldNotTruncateAnEncodedNonAsciiAddress() throws AddressException {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:event-1
            DTSTART:20250911T100000Z
            DTEND:20250911T120000Z
            SUMMARY:Meeting with encoded organizer
            ORGANIZER;CN=Test Organizer:mailto:%C3%A9mile%40sub.domain.example.com
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        VEvent event = (VEvent) calendar.getComponent(Component.VEVENT).get();

        assertThat(EventParseUtils.getOrganizer(event)).contains(new EventFields.Person("Test Organizer", new MailAddress("émile@sub.domain.example.com")));
    }

    @Test
    void getOrganizerShouldIgnoreInvalidRelativePersonValue() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:event-1
            DTSTART:20250911T100000Z
            DTEND:20250911T120000Z
            SUMMARY:Meeting with malformed organizer
            ORGANIZER;CN=Test Organizer:not-an-email
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        VEvent event = (VEvent) calendar.getComponent(Component.VEVENT).get();

        assertThat(EventParseUtils.getOrganizer(event)).isEmpty();
    }

    @Test
    void fromVEventShouldLeaveOrganizerUnsetWhenOrganizerIsAbsent() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:event-1
            DTSTART:20250911T100000Z
            DTEND:20250911T120000Z
            SUMMARY:Meeting without organizer
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        VEvent event = (VEvent) calendar.getComponent(Component.VEVENT).get();

        CalendarURL calendarURL = new CalendarURL(new OpenPaaSId("base-id"), new OpenPaaSId("calendar-id"));
        EventFields eventFields = EventFields.fromVEvent(event, calendarURL, "resource");

        assertThat(eventFields.organizer()).isNull();
    }

    @Test
    void findAttendeePartStatShouldMatchAttendeeCaseInsensitive() throws AddressException {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:event-1
            DTSTART:20250911T100000Z
            DTEND:20250911T120000Z
            ATTENDEE;CN=Test Attendee;PARTSTAT=ACCEPTED:mailto:attendee@abc.com
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        VEvent event = (VEvent) calendar.getComponent(Component.VEVENT).get();

        assertThat(EventParseUtils.findAttendeePartStat(event, new MailAddress("ATTENDEE@ABC.COM")))
            .contains(PartStat.ACCEPTED);
    }

    @Test
    void findInstanceByRecurrenceIdShouldFindMatchingInstance() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:event-1
            DTSTART:20250411T090000Z
            DTEND:20250411T100000Z
            RRULE:FREQ=WEEKLY;BYDAY=FR
            END:VEVENT
            BEGIN:VEVENT
            UID:event-1
            RECURRENCE-ID:20250418T090000Z
            DTSTART:20250418T090000Z
            DTEND:20250418T110000Z
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        Optional<VEvent> instance = EventParseUtils.findInstanceByRecurrenceId(calendar, "20250418T090000Z");

        assertThat(instance).isPresent();
        assertThat(instance.flatMap(EventParseUtils::getRecurrenceId))
            .contains("20250418T090000Z");
    }

    @Test
    void findInstanceByRecurrenceIdShouldReturnEmptyWhenNoMatch() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:event-1
            DTSTART:20250411T090000Z
            DTEND:20250411T100000Z
            RRULE:FREQ=WEEKLY;BYDAY=FR
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);

        assertThat(EventParseUtils.findInstanceByRecurrenceId(calendar, "20250418T090000Z"))
            .isEmpty();
    }

    @Test
    void findMasterRecurrenceEventShouldReturnMasterListedAfterAnOverride() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:event-1
            RECURRENCE-ID:20250418T090000Z
            DTSTART:20250418T100000Z
            DTEND:20250418T110000Z
            END:VEVENT
            BEGIN:VEVENT
            UID:event-1
            DTSTART:20250411T090000Z
            DTEND:20250411T100000Z
            RRULE:FREQ=WEEKLY;BYDAY=FR
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);

        assertThat(EventParseUtils.findMasterRecurrenceEvent(calendar))
            .hasValueSatisfying(master -> assertThat(master.getProperty(Property.RRULE)).isPresent());
    }

    @Test
    void findMasterRecurrenceEventShouldReturnEmptyForASingleEvent() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:event-1
            DTSTART:20250411T090000Z
            DTEND:20250411T100000Z
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);

        assertThat(EventParseUtils.findMasterRecurrenceEvent(calendar)).isEmpty();
    }

    @Nested
    class GetDescription {
        private static final String FOOTER = EventParseUtils.EVENT_FOOTER_SEPARATOR;
        private static final String LEGACY_FOOTER = EventParseUtils.LEGACY_EVENT_FOOTER_SEPARATOR;

        private VEvent parse(String description) {
            String ics = """
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:event-1
                DTSTART:20250901T140000Z
                DTEND:20250901T150000Z
                SUMMARY:OpenBao Training
                DESCRIPTION:%s
                END:VEVENT
                END:VCALENDAR
                """.formatted(description);
            return (VEvent) CalendarUtil.parseIcs(ics).getComponent(Component.VEVENT).get();
        }

        @Test
        void shouldReturnDescriptionWhenNoFooter() {
            assertThat(EventParseUtils.getDescription(parse("Team sync")))
                .contains("Team sync");
        }

        @Test
        void shouldStripVisioFooterBlockFromDescription() {
            String description = "Project notes\\n\\n" + FOOTER + "\\nParticiper via Visio : https://meet.linagora.com/apw-gxwg-naw\\n\\nVeuillez ne pas modifier cette section.\\n" + FOOTER;
            assertThat(EventParseUtils.getDescription(parse(description)).get())
                .contains("Project notes")
                .doesNotContain(FOOTER)
                .doesNotContain("Participer via Visio")
                .doesNotContain("Veuillez ne pas modifier");
        }

        @Test
        void shouldStripLegacyVisioFooterBlockFromDescription() {
            String description = "Project notes\\n\\n" + LEGACY_FOOTER + "\\nVisio: https://meet.linagora.com/legacy-room\\n\\nPlease do not edit this section.\\n" + LEGACY_FOOTER;

            assertThat(EventParseUtils.getDescription(parse(description)).get())
                .isEqualTo("Project notes");
        }

        @Test
        void shouldReturnEmptyWhenDescriptionIsOnlyFooter() {
            String description = FOOTER + "\\nJoin Visio : https://meet.linagora.com/apw-gxwg-naw\\n\\nPlease do not edit this section.\\n" + FOOTER;
            assertThat(EventParseUtils.getDescription(parse(description)))
                .isEmpty();
        }

        @Test
        void shouldStripBlockBuiltByWrapInEventFooter() {
            String description = "Project notes\n\n"
                + EventParseUtils.wrapInEventFooter("Visio: https://meet.example.com/abc\n\nPlease do not edit this section.");

            assertThat(EventParseUtils.getDescription(parse(description.replace("\n", "\\n"))))
                .contains("Project notes");
        }

        @Test
        void shouldKeepUnclosedFooterSeparator() {
            VEvent vEvent = new VEvent(new PropertyList(List.of(
                new Description("Notes\n\n" + FOOTER + "\nVisio: https://meet.example.com/abc"))));

            assertThat(EventParseUtils.getDescription(vEvent))
                .contains("Notes\n\n" + FOOTER + "\nVisio: https://meet.example.com/abc");
        }

        @Test
        void shouldStripEachFooterBlockAndCollapseSurroundingNewlines() {
            VEvent vEvent = new VEvent(new PropertyList(List.of(
                new Description("Before\n\n" + FOOTER + "\nVisio\n" + FOOTER + "\n\nMiddle\n"
                    + LEGACY_FOOTER + "\nAttachments\n" + LEGACY_FOOTER + "\n\nAfter"))));

            assertThat(EventParseUtils.getDescription(vEvent))
                .contains("Before\nMiddle\nAfter");
        }

        @Test
        void getDescriptionShouldBeLinearOnUnclosedFooterBetweenNewlineRuns() {
            String newlines = "\n".repeat(20_000);
            VEvent vEvent = new VEvent(new PropertyList(List.of(
                new Description(newlines + FOOTER + "A" + newlines))));

            assertTimeoutPreemptively(Duration.ofMillis(500), () -> EventParseUtils.getDescription(vEvent));
        }

        @Test
        void getDescriptionShouldBeLinearOnFooterWrappingNewlines() {
            VEvent vEvent = new VEvent(new PropertyList(List.of(
                new Description("Notes\n\n" + EventParseUtils.wrapInEventFooter("\n".repeat(40_000))))));

            assertTimeoutPreemptively(Duration.ofMillis(500), () ->
                assertThat(EventParseUtils.getDescription(vEvent)).contains("Notes"));
        }

        @Test
        void shouldNotStripLegacyVisioLine() {
            assertThat(EventParseUtils.getDescription(parse("Discuss project updates.\\nVisio: https://meet.example.com/abc")).get())
                .contains("Visio: https://meet.example.com/abc");
        }
    }

    @Nested
    class CreateInstanceVEvent {

        // shared ICS: weekly on Friday, TZID=UTC
        private static final String WEEKLY_UTC_ICS = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:event-1
            DTSTART:20250411T090000Z
            DTEND:20250411T100000Z
            RRULE:FREQ=WEEKLY;BYDAY=FR
            SUMMARY:Weekly Meeting
            DESCRIPTION:Team sync
            LOCATION:Conference Room
            ORGANIZER:mailto:org@example.com
            ATTENDEE:mailto:att@example.com
            EXDATE:20250418T090000Z
            END:VEVENT
            END:VCALENDAR
            """;

        @Test
        void shouldRemoveRruleAndExdate() {
            Calendar calendar = CalendarUtil.parseIcs(WEEKLY_UTC_ICS);
            VEvent master = (VEvent) calendar.getComponent(Component.VEVENT).get();

            VEvent instance = EventParseUtils.createInstanceVEvent(master,
                ZonedDateTime.parse("2025-04-11T09:00:00Z"));

            assertSoftly(softly -> {
                softly.assertThat(instance.getProperty(Property.RRULE)).isEmpty();
                softly.assertThat(instance.getProperty(Property.EXDATE)).isEmpty();
            });
        }

        @Test
        void shouldSetCorrectDtStartForOccurrence() {
            Calendar calendar = CalendarUtil.parseIcs(WEEKLY_UTC_ICS);
            VEvent master = (VEvent) calendar.getComponent(Component.VEVENT).get();

            VEvent instance1 = EventParseUtils.createInstanceVEvent(master,
                ZonedDateTime.parse("2025-04-11T09:00:00Z"));
            VEvent instance2 = EventParseUtils.createInstanceVEvent(master,
                ZonedDateTime.parse("2025-04-25T09:00:00Z"));

            assertSoftly(softly -> {
                softly.assertThat(EventParseUtils.getStartTime(instance1))
                    .isEqualTo(ZonedDateTime.parse("2025-04-11T09:00:00Z"));
                softly.assertThat(EventParseUtils.getStartTime(instance2))
                    .isEqualTo(ZonedDateTime.parse("2025-04-25T09:00:00Z"));
            });
        }

        @Test
        void shouldSetDtStartOfTheMatchingOccurrenceWhenSeveralHappenTheSameDay() {
            Calendar calendar = CalendarUtil.parseIcs(WEEKLY_UTC_ICS.replace("RRULE:FREQ=WEEKLY;BYDAY=FR", "RRULE:FREQ=HOURLY;COUNT=3"));
            VEvent master = (VEvent) calendar.getComponent(Component.VEVENT).get();

            VEvent instance = EventParseUtils.createInstanceVEvent(master, Instant.parse("2025-04-11T10:00:00Z"));

            assertThat(EventParseUtils.getStartTime(instance))
                .isEqualTo(ZonedDateTime.parse("2025-04-11T10:00:00Z"));
        }

        private static final String FLOATING_RDATE_ICS = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:floating-rdate@test
            DTSTART;TZID=Europe/Paris:20261014T090000
            DURATION:PT1H
            RRULE:FREQ=WEEKLY;COUNT=3
            RDATE:20261016T090000
            SUMMARY:Standup
            END:VEVENT
            END:VCALENDAR
            """;

        @Test
        void shouldBuildAFloatingRDateOccurrenceReadInTheMasterZone() {
            VEvent master = (VEvent) CalendarUtil.parseIcs(FLOATING_RDATE_ICS).getComponent(Component.VEVENT).get();

            VEvent instance = EventParseUtils.createInstanceVEvent(master, Instant.parse("2026-10-16T07:00:00Z"));

            ZonedDateTime recurrenceId = EventParseUtils.temporalToZonedDateTime(
                instance.<RecurrenceId<Temporal>>getProperty(Property.RECURRENCE_ID).get().getDate()).get();
            assertSoftly(softly -> {
                softly.assertThat(EventParseUtils.getStartTime(instance))
                    .isEqualTo(ZonedDateTime.parse("2026-10-16T09:00:00+02:00[Europe/Paris]"));
                softly.assertThat(EventParseUtils.getStartTime(instance).toInstant())
                    .isEqualTo(recurrenceId.toInstant());
            });
        }

        @Test
        void shouldRejectAFloatingRDateOccurrenceRequestedAsUtc() {
            VEvent master = (VEvent) CalendarUtil.parseIcs(FLOATING_RDATE_ICS).getComponent(Component.VEVENT).get();

            assertThatThrownBy(() -> EventParseUtils.createInstanceVEvent(master, Instant.parse("2026-10-16T09:00:00Z")))
                .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void shouldBuildAFloatingRDateOccurrenceLyingOnAnotherUtcDay() {
            VEvent master = (VEvent) CalendarUtil.parseIcs(FLOATING_RDATE_ICS
                    .replace("DTSTART;TZID=Europe/Paris:20261014T090000", "DTSTART;TZID=Pacific/Kiritimati:20261014T090000")
                    .replace("RDATE:20261016T090000", "RDATE:20261016T080000"))
                .getComponent(Component.VEVENT).get();

            VEvent instance = EventParseUtils.createInstanceVEvent(master, Instant.parse("2026-10-15T18:00:00Z"));

            assertThat(EventParseUtils.getStartTime(instance).toInstant())
                .isEqualTo(Instant.parse("2026-10-15T18:00:00Z"));
        }

        @Test
        void shouldKeepUnknownProperties() {
            Calendar calendar = CalendarUtil.parseIcs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:recurring-event
                DTSTART:20250829T100000Z
                DTEND:20250829T110000Z
                RRULE:FREQ=DAILY;COUNT=2
                FOOBAR;FOO=bar:baz
                END:VEVENT
                END:VCALENDAR
                """);
            VEvent master = (VEvent) calendar.getComponent(Component.VEVENT).get();

            VEvent instance = EventParseUtils.createInstanceVEvent(master, Instant.parse("2025-08-30T10:00:00Z"));

            assertSoftly(softly -> {
                softly.assertThat(instance.getProperty("FOOBAR").map(Property::getValue)).contains("baz");
                softly.assertThat(instance.getProperty("FOOBAR").flatMap(property -> property.<Parameter>getParameter("FOO"))
                    .map(Parameter::getValue)).contains("bar");
            });
        }

        @Test
        void shouldKeepAlarmsWithUnknownProperties() {
            Calendar calendar = CalendarUtil.parseIcs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:recurring-event
                DTSTART:20250829T100000Z
                DTEND:20250829T110000Z
                RRULE:FREQ=DAILY;COUNT=2
                BEGIN:VALARM
                TRIGGER:-PT15M
                ACTION:EMAIL
                ATTENDEE:mailto:bob@example.com
                DESCRIPTION:Reminder
                FOOBAR:baz
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """);
            VEvent master = (VEvent) calendar.getComponent(Component.VEVENT).get();

            VEvent instance = EventParseUtils.createInstanceVEvent(master, Instant.parse("2025-08-30T10:00:00Z"));

            assertThat(instance.getAlarms())
                .singleElement()
                .satisfies(alarm -> assertThat(alarm.getProperty("FOOBAR").map(Property::getValue)).contains("baz"));
        }

        @Test
        void shouldNotModifyMaster() {
            Calendar calendar = CalendarUtil.parseIcs(WEEKLY_UTC_ICS.replace("EXDATE:20250418T090000Z", "FOOBAR:baz"));
            VEvent master = (VEvent) calendar.getComponent(Component.VEVENT).get();
            String masterBefore = master.toString();

            EventParseUtils.createInstanceVEvent(master, ZonedDateTime.parse("2025-04-11T09:00:00Z"));

            assertThat(master.toString()).isEqualTo(masterBefore);
        }

        @Test
        void shouldPreserveOtherProperties() {
            Calendar calendar = CalendarUtil.parseIcs(WEEKLY_UTC_ICS);
            VEvent master = (VEvent) calendar.getComponent(Component.VEVENT).get();

            VEvent instance = EventParseUtils.createInstanceVEvent(master,
                ZonedDateTime.parse("2025-04-11T09:00:00Z"));

            assertSoftly(softly -> {
                softly.assertThat(instance.getUid())
                    .isPresent()
                    .satisfies(uid -> assertThat(uid.get().getValue()).isEqualTo("event-1"));
                softly.assertThat(instance.getSummary().getValue()).isEqualTo("Weekly Meeting");
                softly.assertThat(instance.getDescription().getValue()).isEqualTo("Team sync");
                softly.assertThat(instance.getLocation().getValue()).isEqualTo("Conference Room");
                softly.assertThat(instance.getProperty(Property.ORGANIZER)).isPresent();
                softly.assertThat(instance.getProperty(Property.ATTENDEE)).isPresent();
            });
        }

        @Test
        void shouldThrowWhenRecurrenceDateNotInRrule() {
            Calendar calendar = CalendarUtil.parseIcs(WEEKLY_UTC_ICS);
            VEvent master = (VEvent) calendar.getComponent(Component.VEVENT).get();
            // April 12 is a Saturday, not in RRULE:FREQ=WEEKLY;BYDAY=FR
            ZonedDateTime notInRrule = ZonedDateTime.parse("2025-04-12T09:00:00Z");

            assertThatThrownBy(() -> EventParseUtils.createInstanceVEvent(master, notInRrule))
                .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void shouldIgnoreUnreadableExDate() {
            String ics = """
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VTIMEZONE
                TZID:Europe/Paris
                BEGIN:STANDARD
                TZOFFSETFROM:+0200
                TZOFFSETTO:+0100
                DTSTART:19701025T030000
                RRULE:FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU
                END:STANDARD
                BEGIN:DAYLIGHT
                TZOFFSETFROM:+0100
                TZOFFSETTO:+0200
                DTSTART:19700329T020000
                RRULE:FREQ=YEARLY;BYMONTH=3;BYDAY=-1SU
                END:DAYLIGHT
                END:VTIMEZONE
                BEGIN:VEVENT
                UID:event-1
                DTSTART;TZID=Europe/Paris:20351002T140000
                DTEND;TZID=Europe/Paris:20351002T150000
                RRULE:FREQ=DAILY;COUNT=5
                EXDATE;TZID=Europe/Paris:20351341T140000
                SUMMARY:Daily
                END:VEVENT
                END:VCALENDAR
                """;
            Calendar calendar = CalendarUtil.parseIcs(ics);
            VEvent master = (VEvent) calendar.getComponent(Component.VEVENT).get();

            VEvent instance = EventParseUtils.createInstanceVEvent(master,
                ZonedDateTime.parse("2035-10-03T14:00:00+02:00[Europe/Paris]"));

            assertThat(instance.toString())
                .contains("RECURRENCE-ID;TZID=Europe/Paris:20351003T140000",
                    "DTSTART;TZID=Europe/Paris:20351003T140000",
                    "DTEND;TZID=Europe/Paris:20351003T150000")
                .doesNotContain("EXDATE");
        }

        @Test
        void shouldHandleUtcDateTime() {
            String ics = """
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:event-1
                DTSTART:20250411T090000Z
                DTEND:20250411T100000Z
                RRULE:FREQ=WEEKLY;BYDAY=FR
                SUMMARY:Weekly Meeting
                END:VEVENT
                END:VCALENDAR
                """;
            Calendar calendar = CalendarUtil.parseIcs(ics);
            VEvent master = (VEvent) calendar.getComponent(Component.VEVENT).get();

            VEvent instance = EventParseUtils.createInstanceVEvent(master,
                ZonedDateTime.parse("2025-04-11T09:00:00Z"));

            assertThat(instance.toString())
                .contains("RECURRENCE-ID:20250411T090000Z",
                    "DTSTART:20250411T090000Z",
                    "DTEND:20250411T100000Z");
        }

        @Test
        void shouldHandleAllDayEvent() {
            String ics = """
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:event-1
                DTSTART;VALUE=DATE:20250411
                DTEND;VALUE=DATE:20250412
                RRULE:FREQ=WEEKLY;BYDAY=FR
                SUMMARY:Weekly All-day Meeting
                END:VEVENT
                END:VCALENDAR
                """;
            Calendar calendar = CalendarUtil.parseIcs(ics);
            VEvent master = (VEvent) calendar.getComponent(Component.VEVENT).get();

            VEvent instance = EventParseUtils.createInstanceVEvent(master, LocalDate.of(2025, 4, 11));

            assertThat(instance.toString())
                .contains("RECURRENCE-ID;VALUE=DATE:20250411",
                    "DTSTART;VALUE=DATE:20250411",
                    "DTEND;VALUE=DATE:20250412");
        }

        @Test
        void shouldPickTheOccurrenceOfTheDayForOverlappingAllDaySeries() {
            String ics = """
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:allday-uid@test
                DTSTART;VALUE=DATE:20260401
                DTEND;VALUE=DATE:20260404
                RRULE:FREQ=DAILY;COUNT=5
                SUMMARY:Off site
                END:VEVENT
                END:VCALENDAR
                """;
            Calendar calendar = CalendarUtil.parseIcs(ics);
            VEvent master = (VEvent) calendar.getComponent(Component.VEVENT).get();

            VEvent instance = EventParseUtils.createInstanceVEvent(master, LocalDate.of(2026, 4, 2));

            assertThat(instance.toString())
                .contains("RECURRENCE-ID;VALUE=DATE:20260402",
                    "DTSTART;VALUE=DATE:20260402",
                    "DTEND;VALUE=DATE:20260405");
        }

        @Test
        void shouldBuildTheRequestedDayForZeroDurationAllDaySeries() {
            String ics = """
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:allday-uid@test
                DTSTART;VALUE=DATE:20260402
                DTEND;VALUE=DATE:20260402
                RRULE:FREQ=DAILY;COUNT=5
                SUMMARY:Off site
                END:VEVENT
                END:VCALENDAR
                """;
            VEvent master = (VEvent) CalendarUtil.parseIcs(ics).getComponent(Component.VEVENT).orElseThrow();

            assertThat(EventParseUtils.calculateRecurrenceSet(master, LocalDate.of(2026, 4, 3)).getStart())
                .isEqualTo(LocalDate.of(2026, 4, 3));
        }

        private static VEvent dailyMaster(String startAndSpan) {
            return (VEvent) CalendarUtil.parseIcs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:ends-before-it-starts@test
                %s
                RRULE:FREQ=DAILY;COUNT=10
                SUMMARY:Off site
                END:VEVENT
                END:VCALENDAR
                """.formatted(startAndSpan.replace("|", "\n"))).getComponent(Component.VEVENT).orElseThrow();
        }

        @ParameterizedTest
        @ValueSource(strings = {
            "DTSTART;VALUE=DATE:20260504|DTEND;VALUE=DATE:20260503",
            "DTSTART;VALUE=DATE:20260504|DTEND;VALUE=DATE:20260404",
            "DTSTART;VALUE=DATE:20260504|DURATION:-P3D"})
        void shouldCreateEveryOccurrenceOfAnAllDaySeriesEndingBeforeItStarts(String startAndSpan) {
            VEvent master = dailyMaster(startAndSpan);

            for (int day = 0; day < 10; day++) {
                LocalDate occurrence = LocalDate.of(2026, 5, 4).plusDays(day);

                assertThat(EventParseUtils.createInstanceVEvent(master, occurrence).getDateTimeStart().getDate())
                    .isEqualTo(occurrence);
            }
        }

        @ParameterizedTest
        @ValueSource(strings = {
            "DTSTART:20260504T100000Z|DTEND:20260504T090000Z",
            "DTSTART:20260504T100000Z|DTEND:20260501T100000Z",
            "DTSTART:20260504T100000Z|DURATION:-P3D",
            "DTSTART:20260504T100000Z|DURATION:-PT72H",
            "DTSTART:20260504T100000|DTEND:20260501T100000",
            "DTSTART;TZID=Europe/Paris:20260504T100000|DTEND;TZID=Europe/Paris:20260501T100000"})
        void shouldCreateEveryOccurrenceOfATimedSeriesEndingBeforeItStarts(String startAndSpan) {
            VEvent master = dailyMaster(startAndSpan);
            Instant firstStart = EventParseUtils.getStartTime(master).toInstant();

            for (int day = 0; day < 10; day++) {
                Instant occurrence = firstStart.plus(Duration.ofDays(day));

                assertThat(EventParseUtils.getStartTime(EventParseUtils.createInstanceVEvent(master, occurrence)).toInstant())
                    .isEqualTo(occurrence);
            }
        }

        @Test
        void shouldKeepTheSpanOfASeriesEndingBeforeItStarts() {
            VEvent master = dailyMaster("DTSTART;VALUE=DATE:20260504|DTEND;VALUE=DATE:20260503");

            assertThat(EventParseUtils.createInstanceVEvent(master, LocalDate.of(2026, 5, 10)).toString())
                .contains("RECURRENCE-ID;VALUE=DATE:20260510",
                    "DTSTART;VALUE=DATE:20260510",
                    "DTEND;VALUE=DATE:20260509");
        }

        @Test
        void shouldRejectADateThatIsNotAnOccurrenceOfASeriesEndingBeforeItStarts() {
            VEvent master = dailyMaster("DTSTART:20260504T100000Z|DTEND:20260501T100000Z");

            assertThatThrownBy(() -> EventParseUtils.createInstanceVEvent(master, Instant.parse("2026-05-10T11:00:00Z")))
                .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void shouldCreateTheInstanceOfTheRequestedDayForZeroDurationAllDaySeries() {
            String ics = """
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:allday-uid@test
                DTSTART;VALUE=DATE:20260402
                DTEND;VALUE=DATE:20260402
                RRULE:FREQ=DAILY;COUNT=5
                SUMMARY:Off site
                END:VEVENT
                END:VCALENDAR
                """;
            VEvent master = (VEvent) CalendarUtil.parseIcs(ics).getComponent(Component.VEVENT).orElseThrow();

            VEvent instance = EventParseUtils.createInstanceVEvent(master, LocalDate.of(2026, 4, 3));

            assertThat(instance.toString())
                .contains("RECURRENCE-ID;VALUE=DATE:20260403",
                    "DTSTART;VALUE=DATE:20260403",
                    "DTEND;VALUE=DATE:20260403");
        }

        @Test
        void shouldRejectARecurrenceDateThatIsNotAnOccurrence() {
            String ics = """
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:daily@test
                DTSTART;TZID=Europe/Paris:20261013T090000
                DTEND;TZID=Europe/Paris:20261013T100000
                RRULE:FREQ=DAILY
                SUMMARY:Standup
                END:VEVENT
                END:VCALENDAR
                """;
            VEvent master = (VEvent) CalendarUtil.parseIcs(ics).getComponent(Component.VEVENT).orElseThrow();

            assertThatThrownBy(() -> EventParseUtils.createInstanceVEvent(master, Instant.parse("2026-12-26T12:52:00Z")))
                .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void shouldRejectAnAllDayRecurrenceDateThatIsNotAnOccurrence() {
            String ics = """
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:event-1
                DTSTART;VALUE=DATE:20250411
                DTEND;VALUE=DATE:20250412
                RRULE:FREQ=WEEKLY;BYDAY=FR
                END:VEVENT
                END:VCALENDAR
                """;
            VEvent master = (VEvent) CalendarUtil.parseIcs(ics).getComponent(Component.VEVENT).orElseThrow();

            assertThatThrownBy(() -> EventParseUtils.createInstanceVEvent(master, LocalDate.of(2025, 4, 12)))
                .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void shouldHandleTimezoneDateTime() {
            String ics = """
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:event-1
                DTSTART;TZID=Asia/Ho_Chi_Minh:20250411T090000
                DTEND;TZID=Asia/Ho_Chi_Minh:20250411T100000
                RRULE:FREQ=WEEKLY;BYDAY=FR
                SUMMARY:Weekly Meeting
                END:VEVENT
                END:VCALENDAR
                """;
            Calendar calendar = CalendarUtil.parseIcs(ics);
            VEvent master = (VEvent) calendar.getComponent(Component.VEVENT).get();

            VEvent instance = EventParseUtils.createInstanceVEvent(master,
                ZonedDateTime.parse("2025-04-11T09:00:00+07:00[Asia/Ho_Chi_Minh]"));

            assertThat(instance.toString())
                .contains("RECURRENCE-ID;TZID=Asia/Ho_Chi_Minh:20250411T090000",
                    "DTSTART;TZID=Asia/Ho_Chi_Minh:20250411T090000",
                    "DTEND;TZID=Asia/Ho_Chi_Minh:20250411T100000");
        }

        @Test
        void shouldRemoveRecurrenceDefinitionProperties() {
            String ics = """
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:rdate@test
                DTSTART;TZID=Europe/Paris:20260401T090000
                DTEND;TZID=Europe/Paris:20260401T100000
                RRULE:FREQ=DAILY;COUNT=5
                RDATE;TZID=Europe/Paris:20260420T090000
                EXDATE;TZID=Europe/Paris:20260403T090000
                SUMMARY:Review
                END:VEVENT
                END:VCALENDAR
                """;
            VEvent master = (VEvent) CalendarUtil.parseIcs(ics).getComponent(Component.VEVENT).orElseThrow();

            VEvent instance = EventParseUtils.createInstanceVEvent(master,
                ZonedDateTime.of(2026, 4, 2, 9, 0, 0, 0, ZoneId.of("Europe/Paris")));

            assertSoftly(softly -> {
                softly.assertThat(instance.getProperties(Property.RRULE)).isEmpty();
                softly.assertThat(instance.getProperties(Property.RDATE)).isEmpty();
                softly.assertThat(instance.getProperties(Property.EXDATE)).isEmpty();
                softly.assertThat(instance.getProperties(Property.RECURRENCE_ID)).hasSize(1);
                softly.assertThat(instance.getProperties(Property.DTSTART)).hasSize(1);
                softly.assertThat(instance.getProperties(Property.DTEND)).hasSize(1);
            });
        }

        @Test
        void shouldRemoveExRule() {
            String ics = """
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:exrule@test
                DTSTART;TZID=Europe/Paris:20260401T090000
                DTEND;TZID=Europe/Paris:20260401T100000
                RRULE:FREQ=DAILY;COUNT=10
                EXRULE:FREQ=WEEKLY;BYDAY=SA,SU
                SUMMARY:Review
                END:VEVENT
                END:VCALENDAR
                """;
            VEvent master = (VEvent) CalendarUtil.parseIcs(ics).getComponent(Component.VEVENT).orElseThrow();

            VEvent instance = EventParseUtils.createInstanceVEvent(master,
                ZonedDateTime.of(2026, 4, 2, 9, 0, 0, 0, ZoneId.of("Europe/Paris")));

            assertThat(instance.getProperties(Property.EXRULE)).isEmpty();
        }

        private static final String DAILY_FLOATING_ICS = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:floating@test
            DTSTART:20261013T013000
            DTEND:20261013T023000
            RRULE:FREQ=DAILY
            END:VEVENT
            END:VCALENDAR
            """;

        @Test
        void createInstanceVEventShouldFindAnOccurrenceOfAFloatingSeriesFromAZonedDateTime() {
            VEvent master = (VEvent) CalendarUtil.parseIcs(DAILY_FLOATING_ICS).getComponent(Component.VEVENT).orElseThrow();

            VEvent instance = EventParseUtils.createInstanceVEvent(master, ZonedDateTime.parse("2027-08-04T01:30:00Z[UTC]"));

            assertThat(instance.getDateTimeStart().getDate()).isEqualTo(Instant.parse("2027-08-04T01:30:00Z"));
        }

        @Test
        void createInstanceVEventShouldFindAnOccurrenceOfAFloatingSeriesFromAnOffsetDateTime() {
            VEvent master = (VEvent) CalendarUtil.parseIcs(DAILY_FLOATING_ICS).getComponent(Component.VEVENT).orElseThrow();

            VEvent instance = EventParseUtils.createInstanceVEvent(master, OffsetDateTime.parse("2027-08-04T01:30:00Z"));

            assertThat(instance.getDateTimeStart().getDate()).isEqualTo(Instant.parse("2027-08-04T01:30:00Z"));
        }

        @Test
        void createInstanceVEventShouldFindAnOccurrenceOfAZonedSeriesFromALocalDateTimeReadInTheSeriesZone() {
            VEvent master = (VEvent) CalendarUtil.parseIcs(DAILY_FLOATING_ICS
                    .replace("DTSTART:20261013T013000", "DTSTART;TZID=Europe/Paris:20261013T033000")
                    .replace("DTEND:20261013T023000", "DTEND;TZID=Europe/Paris:20261013T043000"))
                .getComponent(Component.VEVENT).orElseThrow();

            VEvent instance = EventParseUtils.createInstanceVEvent(master, LocalDateTime.parse("2027-08-04T03:30:00"));

            ZonedDateTime recurrenceId = EventParseUtils.temporalToZonedDateTime(
                instance.<RecurrenceId<Temporal>>getProperty(Property.RECURRENCE_ID).get().getDate()).get();
            assertSoftly(softly -> {
                softly.assertThat(EventParseUtils.getStartTime(instance).toInstant()).isEqualTo(Instant.parse("2027-08-04T01:30:00Z"));
                softly.assertThat(recurrenceId.toInstant()).isEqualTo(Instant.parse("2027-08-04T01:30:00Z"));
            });
        }

        @ParameterizedTest
        @ValueSource(strings = {"DTEND;VALUE=DATE:", "DTEND:", "DTEND;VALUE=DATE:20261399"})
        void createInstanceVEventShouldFindAnOccurrenceOfASeriesWhoseEndIsUnreadable(String dtEnd) {
            VEvent master = (VEvent) CalendarUtil.parseIcs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:empty-dtend@test
                DTSTART;VALUE=DATE:20260401
                %s
                RRULE:FREQ=DAILY;COUNT=5
                SUMMARY:Off site
                END:VEVENT
                END:VCALENDAR
                """.formatted(dtEnd)).getComponent(Component.VEVENT).orElseThrow();

            VEvent instance = EventParseUtils.createInstanceVEvent(master, LocalDate.parse("2026-04-02"));

            assertThat(instance.getDateTimeStart().getDate()).isEqualTo(LocalDate.parse("2026-04-02"));
        }

        @Test
        void createInstanceVEventShouldFindAnOccurrenceOfAFloatingSeriesFromALocalDateTime() {
            VEvent master = (VEvent) CalendarUtil.parseIcs(DAILY_FLOATING_ICS).getComponent(Component.VEVENT).orElseThrow();

            VEvent instance = EventParseUtils.createInstanceVEvent(master, LocalDateTime.parse("2027-08-04T01:30:00"));

            assertThat(EventParseUtils.getStartTime(instance).toInstant()).isEqualTo(Instant.parse("2027-08-04T01:30:00Z"));
        }
    }

    @Test
    void getStartTimeShouldThrowIllegalStateExceptionOnUnparsableDtStart() {
        Calendar calendar = CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:invite-1
            DTSTART;TZID=Unknown/Zone;VALUE=DATE:his section.
            END:VEVENT
            END:VCALENDAR
            """);

        assertThatThrownBy(() -> EventParseUtils.getStartTime(EventParseUtils.getFirstEvent(calendar)))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("invite-1");
    }

    @Test
    void getStartTimeShouldThrowIllegalStateExceptionOnMissingDtStart() {
        Calendar calendar = CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:invite-1
            SUMMARY:No start
            END:VEVENT
            END:VCALENDAR
            """);

        assertThatThrownBy(() -> EventParseUtils.getStartTime(EventParseUtils.getFirstEvent(calendar)))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("invite-1");
    }

    @Nested
    class GetRecurrenceId {
        @Test
        void shouldReturnValueWhenParsable() {
            Calendar calendar = CalendarUtil.parseIcs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:event-1
                RECURRENCE-ID:20350926T090000Z
                DTSTART:20350926T090000Z
                END:VEVENT
                END:VCALENDAR
                """);
            VEvent event = EventParseUtils.getFirstEvent(calendar);

            assertSoftly(softly -> {
                softly.assertThat(EventParseUtils.getRecurrenceId(event)).contains("20350926T090000Z");
                softly.assertThat(EventParseUtils.hasUnparsableRecurrenceId(event)).isFalse();
            });
        }

        @Test
        void shouldReturnEmptyWhenAbsent() {
            Calendar calendar = CalendarUtil.parseIcs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:event-1
                DTSTART:20350926T090000Z
                END:VEVENT
                END:VCALENDAR
                """);
            VEvent event = EventParseUtils.getFirstEvent(calendar);

            assertSoftly(softly -> {
                softly.assertThat(EventParseUtils.getRecurrenceId(event)).isEmpty();
                softly.assertThat(EventParseUtils.hasUnparsableRecurrenceId(event)).isFalse();
            });
        }

        @Test
        void shouldReturnEmptyWhenUnparsable() {
            // Whether ical4j parses an invalid RECURRENCE-ID eagerly or lazily depends on the environment:
            // simulate the lazy parsing failure deterministically.
            RecurrenceId<Instant> unparsableRecurrenceId = new RecurrenceId<>(Instant.parse("2035-09-26T09:00:00Z")) {
                @Override
                public String getValue() {
                    throw new DateTimeParseException("Text '00' could not be parsed at index 0", "00", 0);
                }
            };
            VEvent event = new VEvent();
            event.add(unparsableRecurrenceId);

            assertSoftly(softly -> {
                softly.assertThat(EventParseUtils.getRecurrenceId(event)).isEmpty();
                softly.assertThat(EventParseUtils.hasUnparsableRecurrenceId(event)).isTrue();
            });
        }

        @Test
        void shouldReturnEmptyWhenValueIsEmptyWithTzid() {
            Calendar calendar = CalendarUtil.parseIcs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:event-1
                RECURRENCE-ID;TZID=Europe/Paris:
                DTSTART:20350926T090000Z
                END:VEVENT
                END:VCALENDAR
                """);
            VEvent event = EventParseUtils.getFirstEvent(calendar);

            assertSoftly(softly -> {
                softly.assertThat(EventParseUtils.getRecurrenceId(event)).isEmpty();
                softly.assertThat(EventParseUtils.hasUnparsableRecurrenceId(event)).isTrue();
            });
        }
    }

    @Test
    void keepFirstShouldKeepTheFirstEntryOfEachAddressInOrder() {
        VEvent event = EventParseUtils.getFirstEvent(CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:event-1
            DTSTART:20350926T090000Z
            ATTENDEE;CN=Zoe;PARTSTAT=ACCEPTED:mailto:zoe@example.com
            ATTENDEE;CN=Alice:mailto:alice@example.com
            ATTENDEE;CN=Zoe again;PARTSTAT=DECLINED:mailto:ZOE@example.com
            ATTENDEE;CN=Other Zoe:mailto:zoe@example.org
            ATTENDEE;CN=Room;CUTYPE=RESOURCE:mailto:room@example.com
            ATTENDEE;CN=Same room;CUTYPE=RESOURCE:mailto:room@EXAMPLE.com
            ATTENDEE;CN=Bob:mailto:bob@example.com
            ATTENDEE;CN=Alice again:mailto:alice@example.com
            END:VEVENT
            END:VCALENDAR
            """));

        assertSoftly(softly -> {
            softly.assertThat(EventParseUtils.getAttendees(event, EventParseUtils.DuplicateAttendeePolicy.KEEP_FIRST))
                .extracting(EventFields.Person::cn)
                .containsExactly("Zoe", "Alice", "Other Zoe", "Bob");
            softly.assertThat(EventParseUtils.getResources(event, EventParseUtils.DuplicateAttendeePolicy.KEEP_FIRST))
                .extracting(EventFields.Person::cn)
                .containsExactly("Room");
        });
    }

    @Test
    void createInstanceVEventShouldOnlyReplaceTheRecurrenceAndTheDatesOfTheMaster() {
        VEvent master = EventParseUtils.getFirstEvent(CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:event-1
            DTSTAMP:20350901T090000Z
            DTSTART:20350926T090000Z
            DURATION:PT1H
            SUMMARY:Daily
            RRULE:FREQ=DAILY;COUNT=5
            RDATE:20351010T090000Z
            EXDATE:20350927T090000Z
            ATTENDEE;CN=Bob:mailto:bob@example.com
            X-CUSTOM:value
            BEGIN:VALARM
            ACTION:DISPLAY
            TRIGGER:-PT10M
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """));
        String masterBefore = master.toString();

        VEvent instance = EventParseUtils.createInstanceVEvent(master, Instant.parse("2035-09-28T09:00:00Z"));

        assertSoftly(softly -> {
            softly.assertThat(instance.toString()).isEqualToNormalizingNewlines("""
                BEGIN:VEVENT
                UID:event-1
                DTSTAMP:20350901T090000Z
                SUMMARY:Daily
                ATTENDEE;CN=Bob:mailto:bob@example.com
                X-CUSTOM:value
                RECURRENCE-ID:20350928T090000Z
                DTSTART:20350928T090000Z
                DTEND:20350928T100000Z
                BEGIN:VALARM
                ACTION:DISPLAY
                TRIGGER:-PT10M
                END:VALARM
                END:VEVENT
                """);
            softly.assertThat(master.toString()).isEqualTo(masterBefore);
            softly.assertThat(instance.getAlarms().getFirst()).isNotSameAs(master.getAlarms().getFirst());
        });
    }
}
