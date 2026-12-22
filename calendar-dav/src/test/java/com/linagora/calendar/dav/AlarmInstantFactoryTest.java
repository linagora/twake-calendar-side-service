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

import static org.assertj.core.api.AssertionsForClassTypes.assertThat;
import static org.assertj.core.api.AssertionsForClassTypes.assertThatCode;
import static org.assertj.core.api.AssertionsForClassTypes.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.apache.james.core.MailAddress;
import org.apache.james.core.Username;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.github.fge.lambdas.Throwing;
import com.linagora.calendar.api.CalendarUtil;
import com.linagora.calendar.storage.event.AlarmAction;
import com.linagora.calendar.storage.event.AlarmInstantFactory;
import com.linagora.calendar.storage.event.AlarmInstantFactory.AlarmInstant;

import net.fortuna.ical4j.model.Calendar;
import net.fortuna.ical4j.model.property.RecurrenceId;


public class AlarmInstantFactoryTest {
    private static Calendar farAwayRule(String rule) {
        return CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:recurring-event
            %s
            ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
            BEGIN:VALARM
            TRIGGER:-PT15M
            ACTION:EMAIL
            DESCRIPTION:Reminder
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """.formatted(rule).getBytes(StandardCharsets.UTF_8));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "DTSTART:19800101T000000Z\nRRULE:FREQ=SECONDLY",
        "DTSTART:19800101T000000Z\nRRULE:FREQ=SECONDLY;INTERVAL=3",
        "DTSTART:19800101T000000Z\nRRULE:FREQ=SECONDLY;UNTIL=19800101T000000Z",
        "DTSTART:00010101T000000Z\nRRULE:FREQ=MINUTELY;INTERVAL=1000000"
    })
    void computeNextAlarmInstantShouldReturnOnARuleItCannotSkipAlong(String rule) {
        AlarmInstantFactory factory = new AlarmInstantFactory.Default(
            Clock.fixed(Instant.parse("2025-07-23T00:00:00Z"), ZoneOffset.UTC));

        assertTimeoutPreemptively(Duration.ofSeconds(5),
            () -> factory.computeNextAlarmInstant(farAwayRule(rule), Username.of("bob@example.com")));
    }

    @Test
    void computeNextAlarmInstantShouldReturnOnAByweeknoRuleBelowYearly() {
        String byMinute = java.util.stream.IntStream.rangeClosed(0, 59).mapToObj(String::valueOf).collect(java.util.stream.Collectors.joining(","));
        String byWeekNo = java.util.stream.IntStream.rangeClosed(1, 20).mapToObj(String::valueOf).collect(java.util.stream.Collectors.joining(","));
        Calendar calendar = CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:recurring-event
            DTSTART:20260101T000000Z
            RRULE:FREQ=HOURLY;BYWEEKNO=%s;BYMINUTE=%s;BYSECOND=%s
            ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
            BEGIN:VALARM
            TRIGGER:-PT15M
            ACTION:EMAIL
            DESCRIPTION:Reminder
            END:VALARM
            END:VEVENT
            BEGIN:VEVENT
            UID:recurring-event
            RECURRENCE-ID:20260520T000030Z
            DTSTART:20260520T010000Z
            ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
            END:VEVENT
            END:VCALENDAR
            """.formatted(byWeekNo, byMinute, byMinute).getBytes(StandardCharsets.UTF_8));
        AlarmInstantFactory factory = new AlarmInstantFactory.Default(
            Clock.fixed(Instant.parse("2026-05-01T00:00:00Z"), ZoneOffset.UTC));

        assertTimeoutPreemptively(Duration.ofSeconds(5),
            () -> factory.computeNextAlarmInstant(calendar, Username.of("bob@example.com")));
    }

    @Test
    void computeNextAlarmInstantShouldLowerCaseValarmRecipients() {
        Calendar calendar = CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:event
            DTSTART:20250801T100000Z
            ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
            BEGIN:VALARM
            TRIGGER:-PT15M
            ACTION:EMAIL
            ATTENDEE:mailto:Bob@Example.com
            DESCRIPTION:Reminder
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """.getBytes(StandardCharsets.UTF_8));
        AlarmInstantFactory factory = new AlarmInstantFactory.Default(
            Clock.fixed(Instant.parse("2025-07-23T00:00:00Z"), ZoneOffset.UTC));

        assertThat(factory.computeNextAlarmInstant(calendar, Username.of("bob@example.com")).get().recipients().stream()
            .map(MailAddress::asString).toList())
            .isEqualTo(List.of("bob@example.com"));
    }

    @Test
    void computeNextAlarmInstantShouldStillComputeASecondlyRuleItCanSkipAlong() {
        AlarmInstantFactory factory = new AlarmInstantFactory.Default(
            Clock.fixed(Instant.parse("2025-07-23T00:00:00Z"), ZoneOffset.UTC));

        assertThat(assertTimeoutPreemptively(Duration.ofSeconds(5),
            () -> factory.computeNextAlarmInstant(farAwayRule("DTSTART:20000101T000000Z\nRRULE:FREQ=SECONDLY"), Username.of("bob@example.com")))).isPresent();
    }


    @ParameterizedTest
    @ValueSource(strings = {"BYMONTH", "REPEATED"})
    void computeNextAlarmInstantShouldReturnOnARuleWhosePeriodsHoldTooManyCandidates(String kind) {
        String lists = kind.equals("BYMONTH")
            ? "BYMONTH=" + range(1, 12) + ";BYMONTHDAY=" + range(1, 31) + ";BYHOUR=" + range(0, 23) + ";BYMINUTE=" + range(0, 59) + ";BYSECOND=" + range(0, 59)
            : "BYHOUR=" + "0,".repeat(1000) + "0;BYMINUTE=" + "0,".repeat(1000) + "0;BYSECOND=" + "0,".repeat(1000) + "0";
        AlarmInstantFactory factory = new AlarmInstantFactory.Default(
            Clock.fixed(Instant.parse("2025-07-23T00:00:00Z"), ZoneOffset.UTC));

        assertThat(assertTimeoutPreemptively(Duration.ofSeconds(5),
            () -> factory.computeNextAlarmInstant(farAwayRule("DTSTART:20260101T000000Z\nRRULE:FREQ=YEARLY;" + lists), Username.of("bob@example.com"))))
            .isEmpty();
    }

    @Test
    void computeNextAlarmInstantShouldStillComputeALongCountedSeries() {
        AlarmInstantFactory factory = new AlarmInstantFactory.Default(
            Clock.fixed(Instant.parse("2025-07-23T00:00:00Z"), ZoneOffset.UTC));

        assertThat(assertTimeoutPreemptively(Duration.ofSeconds(5),
            () -> factory.computeNextAlarmInstant(farAwayRule("DTSTART:20000103T090000Z\nRRULE:FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR;COUNT=81920"),
                Username.of("bob@example.com")))).isPresent();
    }

    private static String range(int from, int to) {
        return IntStream.rangeClosed(from, to).mapToObj(String::valueOf).collect(Collectors.joining(","));
    }

    private AlarmInstantFactory testee(Instant clockFixedInstant) {
        return new AlarmInstantFactory.Default(Clock.fixed(clockFixedInstant, ZoneOffset.UTC));
    }

    private Optional<Instant> computeNextAlarmTime(String icsCalendar, Instant instantClock, Username attendee) {
        return testee(instantClock).computeNextAlarmInstant(CalendarUtil.parseIcs(icsCalendar), attendee)
            .map(AlarmInstant::alarmTime);
    }

    @Test
    void shouldRejectRecurringEventWithoutDtStartWithIllegalArgumentException() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:no-start
            RRULE:FREQ=DAILY
            ATTENDEE;PARTSTAT=ACCEPTED:mailto:bob@example.com
            END:VEVENT
            END:VCALENDAR
            """;

        assertThatThrownBy(() -> testee(Instant.parse("2025-03-13T00:00:00Z"))
                .computeNextAlarmInstant(CalendarUtil.parseIcs(ics), Username.of("bob@example.com")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("DTSTART property is required for event with UID no-start");
    }

    @Test
    void shouldReturnEmptyWhenAttendeeHasNotAccepted() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:123456
            DTSTART:20250829T100000Z
            SUMMARY:Test Event
            ATTENDEE;CN=John Doe:mailto:john@example.com
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER:-PT10M
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        Optional<Instant> result = computeNextAlarmTime(ics, Instant.parse("2025-07-28T00:00:00Z"), Username.of("john@example.com"));

        assertThat(result)
            .describedAs("Alarm should not be scheduled when attendee has not accepted the invitation")
            .isEmpty();
    }

    @Test
    void shouldReturnEmptyWhenAttendeeNotFoundInEvent() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:123456
            DTSTART:20250829T100000Z
            SUMMARY:Test Event
            ATTENDEE;CN=Jane Doe;PARTSTAT=ACCEPTED:mailto:jane@example.com
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER:-PT10M
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        Optional<Instant> result = computeNextAlarmTime(ics, Instant.parse("2025-07-28T00:00:00Z"), Username.of("notfound@example.com"));

        assertThat(result)
            .describedAs("Alarm should not be scheduled when the given attendee is not present in the event")
            .isEmpty();
    }


    @Test
    void shouldReturnEmptyWhenEventAlreadyOccurred() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:past-event
            DTSTART:20250720T100000Z
            SUMMARY:Past Event
            ATTENDEE;CN=John Doe;PARTSTAT=ACCEPTED:mailto:john@example.com
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER:-PT10M
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        Optional<Instant> result = computeNextAlarmTime(ics, Instant.parse("2025-07-28T00:00:00Z"), Username.of("john@example.com"));
        assertThat(result)
            .describedAs("Alarm should not be scheduled for past event")
            .isEmpty();
    }

    @Test
    void shouldReturnAlarmInstantWhenAttendeeHasAcceptedAndEventIsInFuture() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:789012
            DTSTART:20250829T100000Z
            SUMMARY:Meeting
            ATTENDEE;CN=Jane Doe;PARTSTAT=ACCEPTED:mailto:jane@example.com
            BEGIN:VALARM
            ACTION:EMAIL
            ATTENDEE:mailto:jane@example.com
            TRIGGER:-PT15M
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        AlarmInstantFactory testee = testee(Instant.parse("2025-07-28T00:00:00Z"));

        Optional<AlarmInstant> result = testee.computeNextAlarmInstant(calendar, Username.of("jane@example.com"));

        // Expected: 2025-08-29T09:45:00Z (15 minutes before 10:00)
        assertThat(result)
            .describedAs("Alarm should be scheduled when event is in the future and attendee has accepted")
            .isPresent()
            .contains(new AlarmInstant(Instant.parse("2025-08-29T09:45:00Z"),
                Instant.parse("2025-08-29T10:00:00Z"),
                Optional.empty(),
                List.of(asMailAddress("jane@example.com")),
                AlarmAction.EMAIL));
    }

    @Test
    void shouldSkipInvalidEmailAlarmRecipient() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:invalid-email-alarm-recipient
            DTSTART:20250829T100000Z
            SUMMARY:Meeting
            ATTENDEE;PARTSTAT=ACCEPTED:mailto:jane@example.com
            BEGIN:VALARM
            ACTION:EMAIL
            ATTENDEE:urn:uuid:not-a-mail-address
            ATTENDEE:mailto:jane@example.com
            TRIGGER:-PT15M
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        AlarmInstantFactory testee = testee(Instant.parse("2025-07-28T00:00:00Z"));

        // When an email VALARM mixes an invalid recipient with a valid one
        Optional<AlarmInstant> result = testee.computeNextAlarmInstant(calendar, Username.of("jane@example.com"));

        // Then the invalid recipient is skipped without preventing the valid alarm recipient
        assertThat(result)
            .describedAs("Invalid email VALARM recipients should be ignored")
            .isPresent()
            .contains(new AlarmInstant(Instant.parse("2025-08-29T09:45:00Z"),
                Instant.parse("2025-08-29T10:00:00Z"),
                Optional.empty(),
                List.of(asMailAddress("jane@example.com")),
                AlarmAction.EMAIL));
    }

    @Test
    void shouldPickCurrentUserSpecificEmailVALARMAmongMultipleVALARMs() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:organizer-specific-email-alarm
            DTSTART:20250829T100000Z
            SUMMARY:Meeting
            ORGANIZER:mailto:organizer@example.com
            ATTENDEE;ROLE=CHAIR;PARTSTAT=ACCEPTED:mailto:organizer@example.com
            ATTENDEE;PARTSTAT=ACCEPTED:mailto:attendee@example.com
            ATTENDEE;PARTSTAT=ACCEPTED:mailto:other-attendee@example.com
            BEGIN:VALARM
            ACTION:EMAIL
            DESCRIPTION:This is an event reminder
            SUMMARY:Alarm notification
            ATTENDEE:mailto:attendee@example.com
            ATTENDEE:mailto:other-attendee@example.com
            TRIGGER:-P0DT0H10M0S
            END:VALARM
            BEGIN:VALARM
            ACTION:EMAIL
            DESCRIPTION:This is an event reminder
            SUMMARY:Alarm notification
            ATTENDEE:mailto:organizer@example.com
            TRIGGER:-P0DT0H05M0S
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        AlarmInstantFactory testee = testee(Instant.parse("2025-07-28T00:00:00Z"));

        // When current user and other attendees are targeted by different email VALARM components
        Optional<AlarmInstant> result = testee.computeNextAlarmInstant(calendar, Username.of("organizer@example.com"));

        // Then the current user calendar keeps only the email VALARM component targeting current user
        assertThat(result)
            .describedAs("Current user should keep only the email VALARM component targeting current user")
            .isPresent()
            .get()
            .satisfies(alarmInstant -> {
                assertThat(alarmInstant.alarmTime()).isEqualTo(Instant.parse("2025-08-29T09:55:00Z"));
                assertThat(alarmInstant.recipients()).isEqualTo(List.of(asMailAddress("organizer@example.com")));
            });
    }

    @Test
    void shouldKeepOnlyCurrentUserWhenSingleEmailVALARMTargetsMultipleAttendees() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:single-email-alarm-multiple-attendees
            DTSTART:20250829T100000Z
            SUMMARY:Meeting
            ORGANIZER:mailto:organizer@example.com
            ATTENDEE;ROLE=CHAIR;PARTSTAT=ACCEPTED:mailto:organizer@example.com
            ATTENDEE;PARTSTAT=ACCEPTED:mailto:attendee@example.com
            ATTENDEE;PARTSTAT=ACCEPTED:mailto:other-attendee@example.com
            BEGIN:VALARM
            ACTION:EMAIL
            DESCRIPTION:This is an event reminder
            SUMMARY:Alarm notification
            ATTENDEE:mailto:organizer@example.com
            ATTENDEE:mailto:attendee@example.com
            ATTENDEE:mailto:other-attendee@example.com
            TRIGGER:-P0DT0H10M0S
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        AlarmInstantFactory testee = testee(Instant.parse("2025-07-28T00:00:00Z"));

        // When a single email VALARM targets current user and other event attendees
        Optional<AlarmInstant> result = testee.computeNextAlarmInstant(calendar, Username.of("organizer@example.com"));

        // Then the current user calendar keeps only the recipient matching current user
        assertThat(result)
            .describedAs("Current user should keep only their own recipient from a multi-attendee email VALARM")
            .isPresent()
            .get()
            .satisfies(alarmInstant -> {
                assertThat(alarmInstant.alarmTime()).isEqualTo(Instant.parse("2025-08-29T09:50:00Z"));
                assertThat(alarmInstant.recipients()).isEqualTo(List.of(asMailAddress("organizer@example.com")));
            });
    }

    @Test
    void shouldFilterTheRecipientsOfEachEmailAlarm() {
        Calendar calendar = CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:several-email-alarms
            DTSTART:20250829T100000Z
            ATTENDEE;PARTSTAT=ACCEPTED:mailto:bob@example.com
            ATTENDEE;PARTSTAT=ACCEPTED:mailto:Alice@example.com
            BEGIN:VALARM
            ACTION:EMAIL
            ATTENDEE:mailto:alice@example.com
            TRIGGER:-PT30M
            END:VALARM
            BEGIN:VALARM
            ACTION:EMAIL
            ATTENDEE:mailto:zoe@example.com
            ATTENDEE:mailto:alice@example.com
            ATTENDEE:mailto:BOB@example.com
            ATTENDEE:mailto:bob@example.com
            ATTENDEE:mailto:zoe@example.com
            TRIGGER:-PT20M
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """);

        assertThat(testee(Instant.parse("2025-07-28T00:00:00Z")).computeNextAlarmInstant(calendar, Username.of("bob@example.com")))
            .get()
            .satisfies(alarmInstant -> {
                assertThat(alarmInstant.alarmTime()).isEqualTo(Instant.parse("2025-08-29T09:40:00Z"));
                assertThat(alarmInstant.recipients()).isEqualTo(List.of(asMailAddress("zoe@example.com"), asMailAddress("bob@example.com")));
            });
    }

    @Test
    void shouldNotComputeAlarmWhenEmailAlarmTargetsOnlyOtherEventAttendee() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:organizer-attendee-alarm
            DTSTART:20250829T100000Z
            SUMMARY:Meeting
            ORGANIZER:mailto:organizer@example.com
            ATTENDEE;ROLE=CHAIR;PARTSTAT=ACCEPTED:mailto:organizer@example.com
            ATTENDEE;PARTSTAT=ACCEPTED:mailto:attendee@example.com
            BEGIN:VALARM
            ACTION:EMAIL
            ATTENDEE:mailto:attendee@example.com
            TRIGGER:-PT15M
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        AlarmInstantFactory testee = testee(Instant.parse("2025-07-28T00:00:00Z"));

        // When email VALARM targets only another event attendee
        Optional<AlarmInstant> result = testee.computeNextAlarmInstant(calendar, Username.of("organizer@example.com"));

        // Then recipient filtering removes this alarm from the current user calendar
        assertThat(result)
            .describedAs("Current user alarm should not keep email VALARM recipients targeting only another event attendee")
            .isEmpty();
    }

    @Test
    void shouldComputeAlarmForAliasRecipient() {
        // Given email VALARM targets alias@example.com, which is not an event attendee but another personal email of the organizer
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:organizer-alias-alarm
            DTSTART:20250829T100000Z
            SUMMARY:Meeting
            ORGANIZER:mailto:organizer@example.com
            ATTENDEE;ROLE=CHAIR;PARTSTAT=ACCEPTED:mailto:organizer@example.com
            ATTENDEE;PARTSTAT=ACCEPTED:mailto:attendee@example.com
            BEGIN:VALARM
            ACTION:EMAIL
            ATTENDEE:mailto:alias@example.com
            TRIGGER:-PT15M
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        AlarmInstantFactory testee = testee(Instant.parse("2025-07-28T00:00:00Z"));

        // When
        Optional<AlarmInstant> result = testee.computeNextAlarmInstant(calendar, Username.of("organizer@example.com"));

        // Then the current user calendar computes the alias recipient alarm
        assertThat(result)
            .describedAs("Current user calendar must schedule VALARM recipients that are not event attendees, such as an alias")
            .isPresent()
            .get()
            .extracting(AlarmInstant::recipients)
            .isEqualTo(List.of(asMailAddress("alias@example.com")));
    }

    @Test
    void shouldKeepAliasAndCurrentUserWhenFilteringMixedEmailAlarmRecipients() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:organizer-attendee-alias-alarm
            DTSTART:20250829T100000Z
            SUMMARY:Meeting
            ORGANIZER:mailto:organizer@example.com
            ATTENDEE;ROLE=CHAIR;PARTSTAT=ACCEPTED:mailto:organizer@example.com
            ATTENDEE;PARTSTAT=ACCEPTED:mailto:attendee@example.com
            BEGIN:VALARM
            ACTION:EMAIL
            ATTENDEE:mailto:organizer@example.com
            ATTENDEE:mailto:attendee@example.com
            ATTENDEE:mailto:alias@example.com
            TRIGGER:-PT15M
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        AlarmInstantFactory testee = testee(Instant.parse("2025-07-28T00:00:00Z"));

        // Given current user, another event attendee, and alias are listed in the same email VALARM
        Optional<AlarmInstant> result = testee.computeNextAlarmInstant(calendar, Username.of("organizer@example.com"));

        // Then AlarmInstantFactory filters out the other event attendee and keeps current user plus alias
        assertThat(result)
            .describedAs("Current user alarm should keep current user and alias recipients only")
            .isPresent()
            .get()
            .extracting(AlarmInstant::recipients)
            .isEqualTo(List.of(asMailAddress("organizer@example.com"),
                asMailAddress("alias@example.com")));
    }

    @Test
    void shouldPickEarliestValidAlarmAmongMultiple() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:multi-alarm-event
            DTSTART:20250829T100000Z
            SUMMARY:Team Meeting
            ATTENDEE;CN=Alice;PARTSTAT=ACCEPTED:mailto:alice@example.com
            
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER:-PT30M
            DESCRIPTION:Alarm 30 minutes before
            END:VALARM
            
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER:-PT10M
            DESCRIPTION:Alarm 10 minutes before
            END:VALARM
            
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER:-PT15M
            DESCRIPTION:Alarm 15 minutes before
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        Optional<Instant> result = computeNextAlarmTime(ics, Instant.parse("2025-07-28T00:00:00Z"), Username.of("alice@example.com"));

        // Expected: 2025-08-29T09:30:00Z (30 minutes before 10:00)
        assertThat(result)
            .describedAs("Should return alarm time from the earliest valid VALARM")
            .isPresent()
            .contains(Instant.parse("2025-08-29T09:30:00Z"));
    }

    @Test
    void shouldPickEarliestValidAlarmWhenEarlierOneExpired() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:multi-alarm-event
            DTSTART:20250829T100000Z
            SUMMARY:Team Meeting
            ATTENDEE;CN=Alice;PARTSTAT=ACCEPTED:mailto:alice@example.com
            
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER:-PT30M
            DESCRIPTION:Alarm 30 minutes before
            END:VALARM
            
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER:-PT10M
            DESCRIPTION:Alarm 10 minutes before
            END:VALARM
            
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER:-PT15M
            DESCRIPTION:Alarm 15 minutes before
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;
        Optional<Instant> result = computeNextAlarmTime(ics,
            Instant.parse("2025-08-29T09:35:00Z"),
            Username.of("alice@example.com"));

        assertThat(result)
            .describedAs("Should pick the next earliest valid alarm (-15m) when earlier ones already passed")
            .isPresent()
            .contains(Instant.parse("2025-08-29T09:45:00Z"));
    }

    @Test
    void shouldIgnorePastAlarmsAndPickValidFutureOne() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:event-with-mixed-alarms
            DTSTART:20250829T100000Z
            SUMMARY:Project Review
            ATTENDEE;CN=Alice;PARTSTAT=ACCEPTED:mailto:alice@example.com
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER:-PT1H
            DESCRIPTION:Alarm 1 hour before
            END:VALARM
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER:-PT10M
            DESCRIPTION:Alarm 10 minutes before
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        // fixedClock is 2025-08-29T09:30:00Z
        // → Alarm -1h = 09:00:00Z (in the past) → ignored
        // → Alarm -10m = 09:50:00Z (in the future) → picked
        Optional<Instant> result = computeNextAlarmTime(ics, Instant.parse("2025-08-29T09:30:00Z"), Username.of("alice@example.com"));

        assertThat(result)
            .describedAs("Only future alarm should be considered")
            .contains(Instant.parse("2025-08-29T09:50:00Z"));
    }

    @Test
    void shouldReturnEmptyWhenAllAlarmsAreInThePastEvenIfEventIsFuture() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:event-all-alarms-past
            DTSTART:20250829T100000Z
            SUMMARY:Design Review
            ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER:-PT2H
            DESCRIPTION:Alarm 2 hours before
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        // fixedClock is 2025-08-29T09:30:00Z
        // → Alarm = 08:00:00Z → already passed
        // → Event = 10:00:00Z → still in the future
        // → But no alarms are valid → result empty
        Optional<Instant> result = computeNextAlarmTime(ics, Instant.parse("2025-08-29T09:30:00Z"), Username.of("bob@example.com"));

        assertThat(result)
            .describedAs("Should return empty when all alarms are already in the past")
            .isEmpty();
    }

    @Test
    void shouldReturnEmptyWhenNoVALARMPresent() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:123456
            DTSTART:20250829T100000Z
            SUMMARY:Test Event
            ATTENDEE;CN=John Doe;PARTSTAT=ACCEPTED:mailto:john@example.com
            END:VEVENT
            END:VCALENDAR
            """;

        Optional<Instant> result = computeNextAlarmTime(ics, Instant.parse("2025-07-28T00:00:00Z"), Username.of("john@example.com"));

        assertThat(result)
            .as("Alarm should not be scheduled when no VALARM is present")
            .isEmpty();
    }

    @Test
    void shouldComputeAlarmInstantBasedOnTriggerRelativeToStart() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:123456
            DTSTART:20250829T100000Z
            SUMMARY:Test Event
            ATTENDEE;CN=John Doe;PARTSTAT=ACCEPTED:mailto:john@example.com
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER;RELATED=START:+PT15M
            DESCRIPTION:Reminder
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        Optional<Instant> result = computeNextAlarmTime(ics, Instant.parse("2025-07-28T00:00:00Z"), Username.of("john@example.com"));

        assertThat(result).contains(Instant.parse("2025-08-29T10:15:00Z"));
    }

    @Test
    void shouldSupportOldOutlookDTSTARTFormat() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:123456
            DTSTART;TZID=UTC:20250829T100000
            DTEND;TZID=UTC:20250829T110000
            SUMMARY:Test Event
            ATTENDEE;CN=John Doe;PARTSTAT=ACCEPTED:mailto:john@example.com
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER;RELATED=START:+PT15M
            DESCRIPTION:Reminder
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        Optional<Instant> result = computeNextAlarmTime(ics, Instant.parse("2025-07-28T00:00:00Z"), Username.of("john@example.com"));

        assertThat(result).contains(Instant.parse("2025-08-29T10:15:00Z"));
    }

    static Stream<Arguments> invalidAlarms() {
        return Stream.of(
            Arguments.of("No TRIGGER", """
                BEGIN:VALARM
                ACTION:EMAIL
                DESCRIPTION:Reminder
                END:VALARM""".trim()),
            Arguments.of("TRIGGER with non-duration", """
                BEGIN:VALARM
                TRIGGER:INVALID
                ACTION:EMAIL
                DESCRIPTION:Reminder
                END:VALARM""".trim()),
            Arguments.of("TRIGGER with missing ACTION", """
                BEGIN:VALARM
                TRIGGER:-PT15M
                DESCRIPTION:Reminder
                END:VALARM""".trim()),
            Arguments.of("VALARM with no fields", """
                BEGIN:VALARM
                END:VALARM""".trim())
        );
    }

    @ParameterizedTest(name = "{index} - {0}")
    @MethodSource("invalidAlarms")
    void shouldReturnEmptyForInvalidAlarms(String description, String valarmContent) throws Exception {
        String calendarContent = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:123456
            DTSTART:20250829T100000Z
            DTEND:20250829T110000Z
            ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
            SUMMARY:Test Event
            %s
            END:VEVENT
            END:VCALENDAR
            """.formatted(valarmContent);

        Calendar calendar = CalendarUtil.parseIcs(calendarContent);
        Username attendee = Username.of("bob@example.com");
        AlarmInstantFactory testee = testee(Instant.parse("2025-07-28T00:00:00Z"));

        assertThat(testee.computeNextAlarmInstant(calendar, attendee)).isEmpty();
    }

    @Test
    void shouldComputeAlarmInstantWhenGoogleCalendarFormat() {
        String calendarContent = """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//Sabre//Sabre VObject 4.2.2//EN
            BEGIN:VTIMEZONE
            TZID:Asia/Ho_Chi_Minh
            BEGIN:STANDARD
            TZOFFSETFROM:+0700
            TZOFFSETTO:+0700
            TZNAME:ICT
            DTSTART:19700101T000000
            END:STANDARD
            END:VTIMEZONE
            BEGIN:VEVENT
            DTSTART:20250801T060000Z
            DTEND:20250801T063000Z
            DTSTAMP:20250730T024759Z
            ORGANIZER;CN=Tung Tran Van;SCHEDULE-STATUS=1.1:mailto:tungtv202@tmail.tld
            UID:33bg1ra5vmcbn5e6asvtmtbm4g@google.com
            ATTENDEE;CUTYPE=INDIVIDUAL;ROLE=REQ-PARTICIPANT;PARTSTAT=ACCEPTED;RSVP=TRUE
             ;CN=vttran@domain.tld;X-NUM-GUESTS=0:mailto:vttran@domain.tld
            ATTENDEE;CUTYPE=INDIVIDUAL;ROLE=REQ-PARTICIPANT;PARTSTAT=ACCEPTED;RSVP=TRUE
             ;CN=Tung Tran Van;X-NUM-GUESTS=0:mailto:tungtv202@tmail.tld
            X-GOOGLE-CONFERENCE:https://meet.google.com/gmg-zwji-oxc
            X-MICROSOFT-CDO-OWNERAPPTID:-450465403
            CREATED:20250730T024757Z
            DESCRIPTION:-::~:~::~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~
             :~:~:~:~:~:~:~:~::~:~::-\\nJoin with Google Meet: https://meet.google.com/g
             mg-zwji-oxc\\n\\nLearn more about Meet at: https://support.google.com/a/user
             s/answer/9282720\\n\\nPlease do not edit this section.\\n-::~:~::~:~:~:~:~:~:
             ~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~::~:~::-
            LAST-MODIFIED:20250730T024757Z
            LOCATION:
            SEQUENCE:0
            STATUS:CONFIRMED
            SUMMARY:Gmail 2
            TRANSP:OPAQUE
            BEGIN:VALARM
            ACTION:EMAIL
            DESCRIPTION:This is an event reminder
            TRIGGER:-P0DT0H30M0S
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(calendarContent);
        Username attendee = Username.of("vttran@domain.tld");
        AlarmInstantFactory testee = testee(Instant.parse("2025-07-28T00:00:00Z"));

        assertThat(testee.computeNextAlarmInstant(calendar, attendee)
            .map(AlarmInstant::alarmTime))
            .isEqualTo(Optional.of(Instant.parse("2025-08-01T05:30:00Z")) /* 30 minutes before 06:00 UTC */);
    }

    @Test
    void shouldComputeAlarmInstantWhenOutlookCalendarFormat() {
        String calendarContent = """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//Sabre//Sabre VObject 4.2.2//EN
            BEGIN:VTIMEZONE
            TZID:Asia/Ho_Chi_Minh
            BEGIN:STANDARD
            TZOFFSETFROM:+0700
            TZOFFSETTO:+0700
            TZNAME:ICT
            DTSTART:19700101T000000
            END:STANDARD
            END:VTIMEZONE
            BEGIN:VEVENT
            ORGANIZER;CN=karen karen;SCHEDULE-STATUS=1.1:mailto:outlook_EDB053B6A879EC0
             2@outlook.com
            ATTENDEE;ROLE=REQ-PARTICIPANT;PARTSTAT=ACCEPTED;RSVP=TRUE;CN=tungtv@linagor
             a.ltd:mailto:tungtv@linagora.ltd
            DESCRIPTION;LANGUAGE=vi-VN:from outlook\\n\\n................................
             ..........................................................................
             ...............................\\nTham gia cuộc họp trực tuyến<http
             s://teams.live.com/meet/9392947982999?p=qcrvLRJ0ODK2a5uraK>\\n.............
             ..........................................................................
             ..................................................\\n
            UID:040000008200E00074C5B7101A82E00800000000ACB6EBCFFF00DC01000000000000000
             010000000FA8EAE1FBF89674F92C0CF70B16CEC80
            SUMMARY;LANGUAGE=vi-VN:Outlook 2
            DTSTART:20250801T043000Z
            DTEND:20250801T050000Z
            CLASS:PUBLIC
            PRIORITY:5
            DTSTAMP:20250730T031245Z
            TRANSP:OPAQUE
            STATUS:CONFIRMED
            SEQUENCE:0
            LOCATION;LANGUAGE=vi-VN:Cuộc họp trong Microsoft Teams
            X-MICROSOFT-CDO-APPT-SEQUENCE:0
            X-MICROSOFT-CDO-OWNERAPPTID:2123887532
            X-MICROSOFT-CDO-BUSYSTATUS:TENTATIVE
            X-MICROSOFT-CDO-INTENDEDSTATUS:BUSY
            X-MICROSOFT-CDO-ALLDAYEVENT:FALSE
            X-MICROSOFT-CDO-IMPORTANCE:1
            X-MICROSOFT-CDO-INSTTYPE:0
            X-MICROSOFT-ONLINEMEETINGINFORMATION:{"OnlineMeetingChannelId":null\\\\\\,"Onl
             ineMeetingProvider":4}
            X-MICROSOFT-SKYPETEAMSMEETINGURL:https://teams.live.com/meet/9392947982995?
             p=qcrvLRJ0ODK2a5uraK
            X-MICROSOFT-SCHEDULINGSERVICEUPDATEURL:https://api.scheduler.teams.microsof
             t.com/teamsforlife/9392947982995
            X-MICROSOFT-SKYPETEAMSPROPERTIES:{"cid":"19:meeting_ODUyYTcxZmMtMzk5Yi00MzU
             4LTk5ZGYtNjRhYTViMGY1OWVl@thread.v2"\\\\\\,"rid":0\\\\\\,"mid":0\\\\\\,"uid":null\\\\
             \\,"private":true\\\\\\,"type":0}
            X-MICROSOFT-DONOTFORWARDMEETING:FALSE
            X-MICROSOFT-DISALLOW-COUNTER:FALSE
            X-MICROSOFT-REQUESTEDATTENDANCEMODE:DEFAULT
            X-MICROSOFT-ISRESPONSEREQUESTED:TRUE
            X-MICROSOFT-LOCATIONDISPLAYNAME:Cuộc họp trong Microsoft Teams
            X-MICROSOFT-LOCATIONSOURCE:None
            X-MICROSOFT-LOCATIONS:[{"DisplayName":"Cuộc họp trong Microsoft Teams"\\
             \\\\,"LocationAnnotation":""\\\\\\,"LocationUri":""\\\\\\,"LocationStreet":""\\\\\\,"
             LocationCity":""\\\\\\,"LocationState":""\\\\\\,"LocationCountry":""\\\\\\,"Locatio
             nPostalCode":""\\\\\\,"LocationFullAddress":""}]
            BEGIN:VALARM
            DESCRIPTION:REMINDER
            TRIGGER;RELATED=START:-PT15M
            ACTION:EMAIL
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(calendarContent);
        Username attendee = Username.of("tungtv@linagora.ltd");
        AlarmInstantFactory testee = testee(Instant.parse("2025-07-28T00:00:00Z"));

        assertThat(testee.computeNextAlarmInstant(calendar, attendee)
            .map(AlarmInstant::alarmTime))
            .isEqualTo(Optional.of(Instant.parse("2025-08-01T04:15:00Z")) /* 15 minutes before 04:30 UTC */);
    }

    @Test
    void shouldReturnEmptyWhenEventIsCancelled() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:789012
            DTSTART:20250829T100000Z
            DTEND:20250829T110000Z
            SUMMARY:Meeting
            ATTENDEE;CN=Jane Doe;PARTSTAT=ACCEPTED:mailto:jane@example.com
            STATUS:CANCELLED
            BEGIN:VALARM
            ACTION:EMAIL
            ATTENDEE:mailto:jane1@example.com
            ATTENDEE:mailto:jane2@example.com
            TRIGGER:-PT15M
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        AlarmInstantFactory testee = testee(Instant.parse("2025-07-28T00:00:00Z"));

        Optional<AlarmInstant> result = testee.computeNextAlarmInstant(calendar, Username.of("jane@example.com"));
        assertThat(result)
            .isEmpty();
    }

    @Test
    void shouldReturnEmptyWhenCalendarMethodIsCancel() {
        // A cancellation sent by the organizer carries METHOD:CANCEL, without necessarily setting STATUS:CANCELLED
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            METHOD:CANCEL
            BEGIN:VEVENT
            UID:789012
            DTSTAMP:20250728T000000Z
            SEQUENCE:2
            DTSTART:20250829T100000Z
            DTEND:20250829T110000Z
            SUMMARY:Meeting
            ORGANIZER:mailto:john@example.com
            ATTENDEE;CN=Jane Doe;PARTSTAT=ACCEPTED:mailto:jane@example.com
            BEGIN:VALARM
            ACTION:EMAIL
            ATTENDEE:mailto:jane@example.com
            TRIGGER:-PT30M
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        AlarmInstantFactory testee = testee(Instant.parse("2025-07-28T00:00:00Z"));

        assertThat(testee.computeNextAlarmInstant(calendar, Username.of("jane@example.com")))
            .isEmpty();
    }

    @Test
    void shouldPickLatestVersionWhenMultipleVEventsSameUIDWithoutRecurrence() {
        // two VEVENT with same UID, different SEQUENCE
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:same-uid-event
            DTSTART:20250829T100000Z
            SUMMARY:Old Version
            SEQUENCE:0
            ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER:-PT15M
            END:VALARM
            END:VEVENT
            
            BEGIN:VEVENT
            UID:same-uid-event
            DTSTART:20250829T110000Z
            SUMMARY:New Version
            SEQUENCE:2
            ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER:-PT10M
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        Username attendee = Username.of("bob@example.com");

        AlarmInstantFactory testee = testee(Instant.parse("2025-08-28T00:00:00Z"));
        Optional<AlarmInstantFactory.AlarmInstant> result = testee.computeNextAlarmInstant(calendar, attendee);

        assertThat(result)
            .describedAs("Should pick the VEVENT with highest SEQUENCE as the latest version")
            .isPresent()
            .get()
            .extracting(AlarmInstantFactory.AlarmInstant::eventStartTime)
            .isEqualTo(Instant.parse("2025-08-29T11:00:00Z"));
    }

    @Test
    void shouldIgnoreOverrideWithUnparsableRecurrenceId() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:weekly
            DTSTART:20260608T083000Z
            RRULE:FREQ=WEEKLY
            ATTENDEE;PARTSTAT=ACCEPTED:mailto:bob@example.com
            BEGIN:VALARM
            ACTION:DISPLAY
            TRIGGER:-PT15M
            END:VALARM
            END:VEVENT
            BEGIN:VEVENT
            UID:weekly
            RECURRENCE-ID;TZID=Unknown/Zone:20260165T083000
            DTSTART:20260615T093000Z
            ATTENDEE;PARTSTAT=ACCEPTED:mailto:bob@example.com
            END:VEVENT
            END:VCALENDAR
            """;

        Optional<AlarmInstantFactory.AlarmInstant> alarm = testee(Instant.parse("2026-06-01T00:00:00Z"))
            .computeNextAlarmInstant(CalendarUtil.parseIcs(ics), Username.of("bob@example.com"));

        assertThat(alarm.map(AlarmInstantFactory.AlarmInstant::alarmTime))
            .contains(Instant.parse("2026-06-08T08:15:00Z"));
    }

    @Nested
    class RecurrenceEventTest {
        @Test
        void shouldReturnCorrectAlarmInstantForEachOccurrenceInRRule() {
            String calendarContent = """
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:recurring-event
                DTSTART:20250829T100000Z
                DTEND:20250829T110000Z
                RRULE:FREQ=DAILY;COUNT=3
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                SUMMARY:Daily Standup
                BEGIN:VALARM
                TRIGGER:-PT15M
                ACTION:EMAIL
                ATTENDEE:mailto:bob@example.com
                DESCRIPTION:Reminder
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """;

            Calendar calendar = CalendarUtil.parseIcs(calendarContent);
            Username attendee = Username.of("bob@example.com");
            MailAddress alarmRecipient = asMailAddress("bob@example.com");
            // Define recurrence instances
            Instant start1 = Instant.parse("2025-08-29T10:00:00Z");
            Instant start2 = Instant.parse("2025-08-30T10:00:00Z");
            Instant start3 = Instant.parse("2025-08-31T10:00:00Z");

            AlarmInstant alarm1 = new AlarmInstant(
                start1.minus(15, ChronoUnit.MINUTES), start1,
                Optional.of(new RecurrenceId<>(start1)),
                List.of(alarmRecipient),
                AlarmAction.EMAIL);

            AlarmInstant alarm2 = new AlarmInstant(
                start2.minus(15, ChronoUnit.MINUTES), start2,
                Optional.of(new RecurrenceId<>(start2)),
                List.of(alarmRecipient),
                AlarmAction.EMAIL);

            AlarmInstant alarm3 = new AlarmInstant(
                start3.minus(15, ChronoUnit.MINUTES), start3,
                Optional.of(new RecurrenceId<>(start3)),
                List.of(alarmRecipient),
                AlarmAction.EMAIL);

            Map<Instant, Optional<AlarmInstant>> testCases = Map.of(
                Instant.parse("2025-08-28T12:00:00Z"), Optional.of(alarm1), // Before all → returns alarm 1
                Instant.parse("2025-08-29T12:00:00Z"), Optional.of(alarm2), // After alarm 1 → returns alarm 2
                Instant.parse("2025-08-30T12:00:00Z"), Optional.of(alarm3), // After alarm 2 → returns alarm 3
                Instant.parse("2025-08-31T12:00:00Z"), Optional.empty()     /* After all alarms → empty */);


            for (Map.Entry<Instant, Optional<AlarmInstant>> entry : testCases.entrySet()) {
                Instant now = entry.getKey();
                Optional<AlarmInstant> expectedAlarm = entry.getValue();

                AlarmInstantFactory testee = testee(now);
                assertThat(testee.computeNextAlarmInstant(calendar, attendee))
                    .describedAs("Should return correct alarm for time %s", now)
                    .isEqualTo(expectedAlarm);
            }
        }

        @Test
        void shouldHandleBiWeeklyRecurrenceWithUntilInFuture() {
            String calendarContent = """
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:recurring-event
                DTSTART:20250806T090000Z
                DTEND:20250806T100000Z
                RRULE:FREQ=WEEKLY;INTERVAL=2;UNTIL=20251001T000000Z
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                SUMMARY:Bi-Weekly Sync
                BEGIN:VALARM
                TRIGGER:-PT15M
                ACTION:EMAIL
                DESCRIPTION:Reminder
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """;

            Calendar calendar = CalendarUtil.parseIcs(calendarContent);
            Username attendee = Username.of("bob@example.com");

            /*
                Occurrences (bi-weekly from 2025-08-06):
                - 2025-08-06T09:00Z → Alarm: 2025-08-06T08:45Z
                - 2025-08-20T09:00Z → Alarm: 2025-08-20T08:45Z
                - 2025-09-03T09:00Z → Alarm: 2025-09-03T08:45Z
                - 2025-09-17T09:00Z → Alarm: 2025-09-17T08:45Z
             */

            Map<Instant, Optional<Instant>> testCases = Map.of(
                Instant.parse("2025-08-01T00:00:00Z"), Optional.of(Instant.parse("2025-08-06T08:45:00Z")),
                Instant.parse("2025-08-06T10:00:00Z"), Optional.of(Instant.parse("2025-08-20T08:45:00Z")),
                Instant.parse("2025-08-21T00:00:00Z"), Optional.of(Instant.parse("2025-09-03T08:45:00Z")),
                Instant.parse("2025-09-17T09:00:01Z"), Optional.empty() /* after last alarm */);

            for (Map.Entry<Instant, Optional<Instant>> entry : testCases.entrySet()) {
                Instant now = entry.getKey();
                Optional<Instant> expectedAlarm = entry.getValue();

                AlarmInstantFactory testee = testee(now);

                assertThat(testee.computeNextAlarmInstant(calendar, attendee))
                    .map(AlarmInstant::alarmTime)
                    .describedAs("Should return correct alarm for fixed clock at %s", now)
                    .isEqualTo(expectedAlarm);
            }
        }

        @Test
        void shouldRespectEXDATEInRecurringEvents() {
            String calendarContent = """
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:recurring-event
                DTSTART:20250829T100000Z
                DTEND:20250829T110000Z
                RRULE:FREQ=DAILY;COUNT=4
                EXDATE:20250830T100000Z,20250831T100000Z
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                SUMMARY:Daily Standup
                BEGIN:VALARM
                TRIGGER:-PT15M
                ACTION:EMAIL
                DESCRIPTION:Reminder
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """;

            Calendar calendar = CalendarUtil.parseIcs(calendarContent);
            Username attendee = Username.of("bob@example.com");

            // RRULE: 2025-08-29, 2025-08-30, 2025-08-31, 2025-09-01
            // EXDATE: 2025-08-30, 2025-08-31
            // Remaining alarms:
            // - 2025-08-29T10:00Z → alarm: 09:45Z
            // - 2025-09-01T10:00Z → alarm: 09:45Z

            Map<Instant, Optional<Instant>> testCases = Map.of(
                Instant.parse("2025-08-28T12:00:00Z"), Optional.of(Instant.parse("2025-08-29T09:45:00Z")), // before all
                Instant.parse("2025-08-29T12:00:00Z"), Optional.of(Instant.parse("2025-09-01T09:45:00Z")), // after 1st, skip 2 & 3
                Instant.parse("2025-09-01T12:00:00Z"), Optional.empty() /* all passed */);

            for (Map.Entry<Instant, Optional<Instant>> entry : testCases.entrySet()) {
                Instant now = entry.getKey();
                Optional<Instant> expectedAlarm = entry.getValue();

                AlarmInstantFactory testee = testee(now);

                assertThat(testee.computeNextAlarmInstant(calendar, attendee)
                    .map(AlarmInstant::alarmTime))
                    .describedAs("Should return correct alarm considering multiple EXDATEs for time %s", now)
                    .isEqualTo(expectedAlarm);
            }
        }

        @Test
        void shouldRespectOverriddenRecurrenceInstance() {
            String calendarContent = """
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:recurring-event
                DTSTART:20250801T100000Z
                DTEND:20250801T110000Z
                RRULE:FREQ=WEEKLY;COUNT=3
                ATTENDEE;CN=Alice;PARTSTAT=ACCEPTED:mailto:alice@example.com
                SUMMARY:Weekly Meeting
                BEGIN:VALARM
                TRIGGER:-PT15M
                ACTION:EMAIL
                DESCRIPTION:Reminder
                END:VALARM
                END:VEVENT
                
                BEGIN:VEVENT
                UID:recurring-event
                RECURRENCE-ID:20250815T100000Z
                DTSTART:20250816T140000Z
                DTEND:20250816T150000Z
                ATTENDEE;CN=Alice;PARTSTAT=ACCEPTED:mailto:alice@example.com
                SUMMARY:Rescheduled Weekly Meeting
                BEGIN:VALARM
                TRIGGER:-PT15M
                ACTION:EMAIL
                DESCRIPTION:Rescheduled Reminder
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """;

            /*
             * Original occurrences:
             * - 2025-08-01T10:00:00Z → alarm at 09:45:00Z
             * - 2025-08-08T10:00:00Z → alarm at 09:45:00Z
             * - 2025-08-15T10:00:00Z → replaced by 2025-08-16T14:00:00Z → alarm at 13:45:00Z
             */

            Instant fixedNow = Instant.parse("2025-08-08T10:00:01Z"); // after second alarm, before third
            Username attendee = Username.of("alice@example.com");
            Optional<Instant> result = computeNextAlarmTime(calendarContent, fixedNow, attendee);

            // Expect alarm of overridden occurrence → 2025-08-16T13:45:00Z
            assertThat(result).contains(Instant.parse("2025-08-16T13:45:00Z"));
        }

        @Test
        void shouldReturnAlarmOfThirdOccurrenceWhenSecondOverriddenAndDeclined() {
            String calendarContent = """
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:recurring-event
                DTSTART:20250829T100000Z
                DTEND:20250829T110000Z
                RRULE:FREQ=WEEKLY;COUNT=3
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                SUMMARY:Weekly Meeting
                BEGIN:VALARM
                TRIGGER:-PT15M
                ACTION:EMAIL
                DESCRIPTION:Reminder
                END:VALARM
                END:VEVENT
                
                BEGIN:VEVENT
                UID:recurring-event
                RECURRENCE-ID:20250905T100000Z
                DTSTART:20250905T100000Z
                DTEND:20250905T110000Z
                ATTENDEE;CN=Bob;PARTSTAT=DECLINED:mailto:bob@example.com
                SUMMARY:Weekly Meeting (Override)
                BEGIN:VALARM
                TRIGGER:-PT15M
                ACTION:EMAIL
                DESCRIPTION:Reminder
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """;

            // Fix clock between 1st and 2nd occurrence => next expected is 2nd
            Optional<Instant> result = computeNextAlarmTime(calendarContent, Instant.parse("2025-09-01T00:00:00Z"),
                Username.of("bob@example.com"));

            // 2nd is DECLINED, so should skip to 3rd: 2025-09-12T10:00:00Z - 15m
            assertThat(result).contains(Instant.parse("2025-09-12T09:45:00Z"));
        }

        @Test
        void shouldSkipDeclinedAndUseOverriddenNextOccurrence() {
            String calendarContent = """
                BEGIN:VCALENDAR
                VERSION:2.0
                
                BEGIN:VEVENT
                UID:recurring-event
                DTSTART:20250829T100000Z
                DTEND:20250829T110000Z
                RRULE:FREQ=WEEKLY;COUNT=3
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                SUMMARY:Weekly Sync
                BEGIN:VALARM
                TRIGGER:-PT15M
                ACTION:EMAIL
                DESCRIPTION:Reminder
                END:VALARM
                END:VEVENT
                
                BEGIN:VEVENT
                UID:recurring-event
                RECURRENCE-ID:20250905T100000Z
                DTSTART:20250905T100000Z
                DTEND:20250905T110000Z
                ATTENDEE;CN=Bob;PARTSTAT=DECLINED:mailto:bob@example.com
                SUMMARY:Weekly Sync (Declined)
                BEGIN:VALARM
                TRIGGER:-PT15M
                ACTION:EMAIL
                DESCRIPTION:Reminder
                END:VALARM
                END:VEVENT
                
                BEGIN:VEVENT
                UID:recurring-event
                RECURRENCE-ID:20250912T100000Z
                DTSTART:20250912T120000Z
                DTEND:20250912T130000Z
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                SUMMARY:Weekly Sync (Time Changed)
                BEGIN:VALARM
                TRIGGER:-PT15M
                ACTION:EMAIL
                DESCRIPTION:Reminder
                END:VALARM
                END:VEVENT
                
                END:VCALENDAR
                """;

            // Fix clock between 1st and 2nd occurrence
            Optional<Instant> result = computeNextAlarmTime(calendarContent, Instant.parse("2025-09-01T00:00:00Z"), Username.of("bob@example.com"));

            // 3rd occurrence is overridden
            assertThat(result).contains(Instant.parse("2025-09-12T11:45:00Z"));
        }

        @Test
        void shouldSkipOverriddenOccurrenceWithoutAlarmAndReturnNothingWhenNoFurtherAlarmExists() {
            String calendarContent = """
                BEGIN:VCALENDAR
                VERSION:2.0
                
                BEGIN:VEVENT
                UID:recurring-event
                DTSTART:20250829T100000Z
                DTEND:20250829T110000Z
                RRULE:FREQ=WEEKLY;COUNT=2
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                SUMMARY:Weekly Sync
                BEGIN:VALARM
                TRIGGER:-PT15M
                ACTION:EMAIL
                DESCRIPTION:Reminder
                END:VALARM
                END:VEVENT
                
                BEGIN:VEVENT
                UID:recurring-event
                RECURRENCE-ID:20250905T100000Z
                DTSTART:20250905T100000Z
                DTEND:20250905T110000Z
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                SUMMARY:Weekly Sync (No Alarm)
                END:VEVENT
                
                END:VCALENDAR
                """;

            Calendar calendar = CalendarUtil.parseIcs(calendarContent);
            Username attendee = Username.of("bob@example.com");

            // Fix clock after first occurrence, but before second (which is overridden and has no alarm)
            AlarmInstantFactory testee = testee(Instant.parse("2025-09-01T00:00:00Z"));

            // The second overridden occurrence has no VALARM -> expect no upcoming alarms
            assertThat(testee.computeNextAlarmInstant(calendar, attendee)).isEmpty();
        }

        @Test
        void shouldReturnEmptyWhenMasterAndOverrideCancelled() {
            String ics = """
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:rec-456
                DTSTART:20250829T100000Z
                DTEND:20250829T110000Z
                SUMMARY:Daily Meeting
                RRULE:FREQ=DAILY;COUNT=2
                STATUS:CANCELLED
                ATTENDEE;CN=Jane Doe;PARTSTAT=ACCEPTED:mailto:jane@example.com
                BEGIN:VALARM
                ACTION:EMAIL
                ATTENDEE:mailto:jane@example.com
                TRIGGER:-PT15M
                END:VALARM
                END:VEVENT
                
                BEGIN:VEVENT
                UID:rec-456
                RECURRENCE-ID:20250830T100000Z
                DTSTART:20250830T100000Z
                DTEND:20250830T110000Z
                SUMMARY:Daily Meeting (Override also cancelled)
                STATUS:CANCELLED
                ATTENDEE;CN=Jane Doe;PARTSTAT=ACCEPTED:mailto:jane@example.com
                BEGIN:VALARM
                ACTION:EMAIL
                ATTENDEE:mailto:jane@example.com
                TRIGGER:-PT15M
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """;

            Calendar calendar = CalendarUtil.parseIcs(ics);
            AlarmInstantFactory testee = testee(Instant.parse("2025-08-29T00:00:00Z"));

            Optional<AlarmInstant> result = testee.computeNextAlarmInstant(calendar, Username.of("jane@example.com"));
            assertThat(result).isEmpty();
        }

        @Test
        void shouldReturnAlarmWhenMasterCancelledButOverrideActive() {
            String ics = """
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:rec-123
                DTSTART:20250829T100000Z
                DTEND:20250829T110000Z
                SUMMARY:Daily Meeting
                RRULE:FREQ=DAILY;COUNT=2
                STATUS:CANCELLED
                ATTENDEE;CN=Jane Doe;PARTSTAT=ACCEPTED:mailto:jane@example.com
                BEGIN:VALARM
                ACTION:EMAIL
                ATTENDEE:mailto:jane@example.com
                TRIGGER:-PT15M
                END:VALARM
                END:VEVENT
                
                BEGIN:VEVENT
                UID:rec-123
                RECURRENCE-ID:20250830T100000Z
                DTSTART:20250830T100000Z
                DTEND:20250830T110000Z
                SUMMARY:Daily Meeting (Override active)
                ATTENDEE;CN=Jane Doe;PARTSTAT=ACCEPTED:mailto:jane@example.com
                BEGIN:VALARM
                ACTION:EMAIL
                ATTENDEE:mailto:jane@example.com
                TRIGGER:-PT15M
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """;

            Calendar calendar = CalendarUtil.parseIcs(ics);
            AlarmInstantFactory testee = testee(Instant.parse("2025-08-29T00:00:00Z"));

            Optional<AlarmInstant> result = testee.computeNextAlarmInstant(calendar, Username.of("jane@example.com"));
            assertThat(result)
                .isPresent()
                .get()
                .extracting(AlarmInstant::eventStartTime)
                .isEqualTo(Instant.parse("2025-08-30T10:00:00Z"));
        }

        @Test
        void shouldIterativelyReturnNextAlarmsForRecurringEvent() {
            String ics = """
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:recurring-event
                DTSTART:20250829T100000Z
                DTEND:20250829T110000Z
                RRULE:FREQ=DAILY;COUNT=3
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                SUMMARY:Daily Standup
                BEGIN:VALARM
                ACTION:EMAIL
                TRIGGER:-PT15M
                DESCRIPTION:Reminder
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """;

            Calendar calendar = CalendarUtil.parseIcs(ics);
            Username user = Username.of("bob@example.com");
            AlarmInstantFactory factory = testee(Instant.parse("2025-08-28T00:00:00Z"));

            // Expected alarms for the 3 recurrences
            Instant alarm1 = Instant.parse("2025-08-29T09:45:00Z");
            Instant alarm2 = Instant.parse("2025-08-30T09:45:00Z");
            Instant alarm3 = Instant.parse("2025-08-31T09:45:00Z");

            // First call: no sinceInstant → first alarm
            Optional<AlarmInstant> first = factory.computeNextAlarmInstant(calendar, user, Optional.empty());
            assertThat(first)
                .describedAs("First call should return the first recurrence alarm")
                .isPresent()
                .get()
                .extracting(AlarmInstant::alarmTime)
                .isEqualTo(alarm1);

            // Second call: sinceInstant = alarm1 → next occurrence
            Optional<AlarmInstant> second = factory.computeNextAlarmInstant(calendar, user, first.map(AlarmInstant::alarmTime));
            assertThat(second)
                .describedAs("Second call should return the next recurrence alarm")
                .isPresent()
                .get()
                .extracting(AlarmInstant::alarmTime)
                .isEqualTo(alarm2);

            // Third call: sinceInstant = alarm2 → third occurrence
            Optional<AlarmInstant> third = factory.computeNextAlarmInstant(calendar, user, second.map(AlarmInstant::alarmTime));
            assertThat(third)
                .describedAs("Third call should return the next recurrence alarm")
                .isPresent()
                .get()
                .extracting(AlarmInstant::alarmTime)
                .isEqualTo(alarm3);

            // Fourth call: sinceInstant = alarm3 → no more recurrences
            Optional<AlarmInstant> fourth = factory.computeNextAlarmInstant(calendar, user, third.map(AlarmInstant::alarmTime));
            assertThat(fourth)
                .describedAs("Should return empty after all recurrence alarms are consumed")
                .isEmpty();
        }

        @Test
        void shouldUseNewestDtStampWhenRecurringOverridesHaveSameRecurrenceId() {
            String ics = """
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:duplicate-recurrence-id
                DTSTART:20260511T093000Z
                DTEND:20260511T103000Z
                RRULE:FREQ=DAILY;COUNT=1
                ATTENDEE;PARTSTAT=ACCEPTED:mailto:jane@example.com
                BEGIN:VALARM
                ACTION:EMAIL
                ATTENDEE:mailto:jane@example.com
                TRIGGER:-PT15M
                END:VALARM
                END:VEVENT
                BEGIN:VEVENT
                UID:duplicate-recurrence-id
                DTSTART:20260511T093000Z
                DTEND:20260511T103000Z
                RECURRENCE-ID:20260511T093000Z
                SEQUENCE:2
                DTSTAMP:20260510T182419Z
                ATTENDEE;PARTSTAT=DECLINED:mailto:jane@example.com
                BEGIN:VALARM
                ACTION:EMAIL
                ATTENDEE:mailto:jane@example.com
                TRIGGER:-PT15M
                END:VALARM
                END:VEVENT
                BEGIN:VEVENT
                UID:duplicate-recurrence-id
                DTSTART:20260511T093000Z
                DTEND:20260511T103000Z
                RECURRENCE-ID:20260511T093000Z
                SEQUENCE:1
                DTSTAMP:20260510T182440Z
                ATTENDEE;PARTSTAT=ACCEPTED:mailto:jane@example.com
                BEGIN:VALARM
                ACTION:EMAIL
                ATTENDEE:mailto:jane@example.com
                TRIGGER:-PT15M
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """;

            Optional<AlarmInstant> result = testee(Instant.parse("2026-05-10T00:00:00Z"))
                .computeNextAlarmInstant(CalendarUtil.parseIcs(ics), Username.of("jane@example.com"));

            assertThat(result)
                .describedAs("The override with the latest DTSTAMP should win, even when its SEQUENCE is lower")
                .isPresent()
                .get()
                .extracting(AlarmInstant::alarmTime)
                .isEqualTo(Instant.parse("2026-05-11T09:15:00Z"));
        }

        @Test
        void shouldUseNewestSequenceWhenDuplicateRecurringOverridesHaveSameDtStamp() {
            String ics = """
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:duplicate-recurrence-id-same-dtstamp
                DTSTART:20260511T093000Z
                DTEND:20260511T103000Z
                RRULE:FREQ=DAILY;COUNT=1
                ATTENDEE;PARTSTAT=ACCEPTED:mailto:jane@example.com
                BEGIN:VALARM
                ACTION:EMAIL
                ATTENDEE:mailto:jane@example.com
                TRIGGER:-PT15M
                END:VALARM
                END:VEVENT
                BEGIN:VEVENT
                UID:duplicate-recurrence-id-same-dtstamp
                DTSTART:20260511T093000Z
                DTEND:20260511T103000Z
                RECURRENCE-ID:20260511T093000Z
                SEQUENCE:1
                DTSTAMP:20260510T182440Z
                ATTENDEE;PARTSTAT=ACCEPTED:mailto:jane@example.com
                BEGIN:VALARM
                ACTION:EMAIL
                ATTENDEE:mailto:jane@example.com
                TRIGGER:-PT15M
                END:VALARM
                END:VEVENT
                BEGIN:VEVENT
                UID:duplicate-recurrence-id-same-dtstamp
                DTSTART:20260511T093000Z
                DTEND:20260511T103000Z
                RECURRENCE-ID:20260511T093000Z
                SEQUENCE:2
                DTSTAMP:20260510T182440Z
                ATTENDEE;PARTSTAT=DECLINED:mailto:jane@example.com
                BEGIN:VALARM
                ACTION:EMAIL
                ATTENDEE:mailto:jane@example.com
                TRIGGER:-PT15M
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """;

            Optional<AlarmInstant> result = testee(Instant.parse("2026-05-10T00:00:00Z"))
                .computeNextAlarmInstant(CalendarUtil.parseIcs(ics), Username.of("jane@example.com"));

            assertThat(result)
                .describedAs("When DTSTAMP is equal, the override with the highest SEQUENCE should win")
                .isEmpty();
        }

        @Test
        void shouldIterativelyReturnNextAlarmsAcrossMultipleVALARMsInRecurringEvent() {
            String ics = """
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:recurring-multi-alarm
                DTSTART:20250829T100000Z
                DTEND:20250829T110000Z
                RRULE:FREQ=DAILY;COUNT=3
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                SUMMARY:Daily Meeting
                BEGIN:VALARM
                ACTION:EMAIL
                TRIGGER:-PT30M
                DESCRIPTION:Alarm 30m before
                END:VALARM
                BEGIN:VALARM
                ACTION:EMAIL
                TRIGGER:-PT10M
                DESCRIPTION:Alarm 10m before
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """;

            Calendar calendar = CalendarUtil.parseIcs(ics);
            Username user = Username.of("bob@example.com");
            AlarmInstantFactory factory = testee(Instant.parse("2025-08-28T00:00:00Z"));

            // Expected order of all alarms
            List<Instant> expectedAlarms = List.of(
                Instant.parse("2025-08-29T09:30:00Z"),
                Instant.parse("2025-08-29T09:50:00Z"),
                Instant.parse("2025-08-30T09:30:00Z"),
                Instant.parse("2025-08-30T09:50:00Z"),
                Instant.parse("2025-08-31T09:30:00Z"),
                Instant.parse("2025-08-31T09:50:00Z"));

            Optional<AlarmInstant> current = factory.computeNextAlarmInstant(calendar, user, Optional.empty());

            for (Instant expected : expectedAlarms) {
                assertThat(current)
                    .describedAs("Should return alarm at %s", expected)
                    .isPresent()
                    .get()
                    .extracting(AlarmInstant::alarmTime)
                    .isEqualTo(expected);

                // use current alarm as sinceInstant for next iteration
                current = factory.computeNextAlarmInstant(calendar, user, current.map(AlarmInstant::alarmTime));
            }

            // after all alarms consumed
            assertThat(current)
                .describedAs("No more alarms after all occurrences processed")
                .isEmpty();
        }

        @Test
        void shouldSupportRecurringEventWithTzidUtcDTSTARTFormat() {
            String ics = """
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:recurring-tzid-utc
                DTSTART;TZID=UTC:20260608T083000
                DTEND;TZID=UTC:20260608T093000
                RRULE:FREQ=WEEKLY
                SUMMARY:Weekly Meeting
                ATTENDEE;CN=John Doe;PARTSTAT=ACCEPTED:mailto:john@example.com
                BEGIN:VALARM
                ACTION:EMAIL
                TRIGGER:-PT15M
                DESCRIPTION:Reminder
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """;

            Optional<Instant> result = computeNextAlarmTime(ics, Instant.parse("2026-06-08T09:00:00Z"), Username.of("john@example.com"));

            assertThat(result).contains(Instant.parse("2026-06-15T08:15:00Z"));
        }

        @Test
        void shouldNotThrowDateTimeParseExceptionWhenMasterHasNoRRule() {
            String ics = """
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VTIMEZONE
                TZID:Europe/Paris
                BEGIN:STANDARD
                DTSTART:19701025T030000
                TZOFFSETFROM:+0200
                TZOFFSETTO:+0100
                END:STANDARD
                END:VTIMEZONE
                BEGIN:VEVENT
                UID:first
                DTSTART;TZID=Unknown/Zone;VALUE=DATE:2026016
                END:VEVENT
                BEGIN:VEVENT
                UID:second
                DTSTART:20260608T083000Z
                RRULE:FREQ=WEEKLY
                END:VEVENT
                END:VCALENDAR
                """;

            assertThatCode(() -> testee(Instant.parse("2025-03-13T00:00:00Z"))
                    .computeNextAlarmInstant(CalendarUtil.parseIcs(ics), Username.of("bob@example.com")))
                .doesNotThrowAnyException();
        }

        @Test
        void shouldUseTheVEventCarryingTheRRuleAsMaster() {
            String ics = """
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:first
                DTSTART:20260601T083000Z
                ATTENDEE;CN=John Doe;PARTSTAT=ACCEPTED:mailto:john@example.com
                END:VEVENT
                BEGIN:VEVENT
                UID:second
                DTSTART:20260608T083000Z
                RRULE:FREQ=WEEKLY
                ATTENDEE;CN=John Doe;PARTSTAT=ACCEPTED:mailto:john@example.com
                BEGIN:VALARM
                ACTION:EMAIL
                TRIGGER:-PT15M
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """;

            Optional<Instant> result = computeNextAlarmTime(ics, Instant.parse("2026-06-08T09:00:00Z"), Username.of("john@example.com"));

            assertThat(result).contains(Instant.parse("2026-06-15T08:15:00Z"));
        }

        @Test
        void shouldFallBackToNonRecurringComputationWhenNoMasterCarriesTheRRule() {
            String ics = """
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:event
                DTSTART:20260608T083000Z
                ATTENDEE;CN=John Doe;PARTSTAT=ACCEPTED:mailto:john@example.com
                BEGIN:VALARM
                ACTION:EMAIL
                TRIGGER:-PT15M
                END:VALARM
                END:VEVENT
                BEGIN:VEVENT
                UID:event
                RECURRENCE-ID:20260615T083000Z
                DTSTART:20260615T083000Z
                RRULE:FREQ=WEEKLY
                END:VEVENT
                END:VCALENDAR
                """;

            Optional<Instant> result = computeNextAlarmTime(ics, Instant.parse("2026-06-01T00:00:00Z"), Username.of("john@example.com"));

            assertThat(result).contains(Instant.parse("2026-06-08T08:15:00Z"));
        }
    }

    @Test
    void shouldComputeAlarmInstantForAllDayEvent() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:allday-event
            DTSTART;VALUE=DATE:20250829
            DTEND;VALUE=DATE:20250830
            SUMMARY:All Day Event
            ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER:-PT15M
            DESCRIPTION:Reminder before all-day event
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        Username attendee = Username.of("bob@example.com");

        // All-day event starts at 2025-08-29T00:00:00Z (implicit)
        // Alarm = 2025-08-28T23:45:00Z
        Instant expectedAlarm = Instant.parse("2025-08-28T23:45:00Z");

        AlarmInstantFactory testee = testee(Instant.parse("2025-08-28T00:00:00Z"));

        assertThat(testee.computeNextAlarmInstant(calendar, attendee))
            .map(AlarmInstant::alarmTime)
            .describedAs("Should compute alarm 15 minutes before all-day event start (midnight UTC)")
            .contains(expectedAlarm);
    }

    @Test
    void shouldComputeAlarmInstantForRecurringAllDayEvent() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:recurring-allday-event
            DTSTART;VALUE=DATE:20250829
            DTEND;VALUE=DATE:20250830
            RRULE:FREQ=DAILY;COUNT=3
            SUMMARY:Recurring All Day Event
            ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER:-PT15M
            DESCRIPTION:Reminder for all-day recurring event
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        Username attendee = Username.of("bob@example.com");

        Map<Instant, Optional<Instant>> testCases = Map.of(
            Instant.parse("2025-08-28T12:00:00Z"), Optional.of(Instant.parse("2025-08-28T23:45:00Z")),
            Instant.parse("2025-08-29T12:00:00Z"), Optional.of(Instant.parse("2025-08-29T23:45:00Z")),
            Instant.parse("2025-08-30T12:00:00Z"), Optional.of(Instant.parse("2025-08-30T23:45:00Z")),
            Instant.parse("2025-09-01T00:00:00Z"), Optional.empty());

        for (Map.Entry<Instant, Optional<Instant>> entry : testCases.entrySet()) {
            Instant now = entry.getKey();
            Optional<Instant> expectedAlarm = entry.getValue();

            AlarmInstantFactory testee = testee(now);

            assertThat(testee.computeNextAlarmInstant(calendar, attendee))
                .map(AlarmInstant::alarmTime)
                .describedAs("Should return correct alarm for all-day recurring event at %s", now)
                .isEqualTo(expectedAlarm);
        }
    }

    @Test
    void shouldRespectOverriddenAllDayRecurrenceAlarmTrigger() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:recurring-allday-event
            DTSTART;VALUE=DATE:20250829
            DTEND;VALUE=DATE:20250830
            RRULE:FREQ=DAILY;COUNT=3
            SUMMARY:Recurring All Day Event
            ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER:-PT15M
            DESCRIPTION:Default Reminder
            END:VALARM
            END:VEVENT
            
            BEGIN:VEVENT
            UID:recurring-allday-event
            RECURRENCE-ID;VALUE=DATE:20250830
            DTSTART;VALUE=DATE:20250830
            DTEND;VALUE=DATE:20250831
            SUMMARY:Recurring All Day Event (Overridden Alarm)
            ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER:-PT20M
            DESCRIPTION:Overridden Reminder
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        Username attendee = Username.of("bob@example.com");

        Map<Instant, Optional<Instant>> testCases = Map.of(
            // 1st occurrence: 2025-08-29 all-day → alarm 15m before midnight → 2025-08-28T23:45Z
            Instant.parse("2025-08-28T12:00:00Z"), Optional.of(Instant.parse("2025-08-28T23:45:00Z")),
            // 2nd occurrence overridden: 2025-08-30 all-day → alarm 20m before midnight → 2025-08-29T23:40Z
            Instant.parse("2025-08-29T12:00:00Z"), Optional.of(Instant.parse("2025-08-29T23:40:00Z")),
            // After all recurrences → no alarms
            Instant.parse("2025-08-31T00:00:00Z"), Optional.empty()
        );

        for (Map.Entry<Instant, Optional<Instant>> entry : testCases.entrySet()) {
            Instant now = entry.getKey();
            Optional<Instant> expectedAlarm = entry.getValue();

            AlarmInstantFactory testee = testee(now);

            assertThat(testee.computeNextAlarmInstant(calendar, attendee))
                .map(AlarmInstant::alarmTime)
                .describedAs("Should return correct alarm for overridden all-day recurrence at %s", now)
                .isEqualTo(expectedAlarm);
        }
    }


    @Test
    void shouldRespectOverriddenAllDayRecurrenceInstance() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:recurring-allday-event
            DTSTART;VALUE=DATE:20250829
            DTEND;VALUE=DATE:20250830
            RRULE:FREQ=DAILY;COUNT=3
            SUMMARY:Recurring All Day Event
            ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER:-PT15M
            DESCRIPTION:Reminder
            END:VALARM
            END:VEVENT
            
            BEGIN:VEVENT
            UID:recurring-allday-event
            RECURRENCE-ID;VALUE=DATE:20250830
            DTSTART;VALUE=DATE:20250901
            DTEND;VALUE=DATE:20250902
            SUMMARY:Rescheduled All Day Event
            ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER:-PT15M
            DESCRIPTION:Rescheduled Reminder
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        Username attendee = Username.of("bob@example.com");

        Map<Instant, Optional<Instant>> testCases = Map.of(
            Instant.parse("2025-08-28T12:00:00Z"), Optional.of(Instant.parse("2025-08-28T23:45:00Z")),
            Instant.parse("2025-08-29T12:00:00Z"), Optional.of(Instant.parse("2025-08-30T23:45:00Z")),
            Instant.parse("2025-09-02T12:00:00Z"), Optional.empty());

        for (Map.Entry<Instant, Optional<Instant>> entry : testCases.entrySet()) {
            Instant now = entry.getKey();
            Optional<Instant> expectedAlarm = entry.getValue();

            AlarmInstantFactory testee = testee(now);

            assertThat(testee.computeNextAlarmInstant(calendar, attendee))
                .map(AlarmInstant::alarmTime)
                .describedAs("Should return correct alarm for overridden all-day recurrence at %s", now)
                .isEqualTo(expectedAlarm);
        }
    }

    @Test
    void shouldReturnOnlyAlarmAfterSinceInstant() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            DTSTART:20250829T100000Z
            ATTENDEE;PARTSTAT=ACCEPTED:mailto:bob@example.com
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER:-PT30M
            END:VALARM
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER:-PT15M
            END:VALARM
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER:-PT10M
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        AlarmInstantFactory testee = testee(Instant.parse("2025-08-28T00:00:00Z"));
        Username user = Username.of("bob@example.com");

        Instant sinceInstant = Instant.parse("2025-08-29T09:45:00Z"); // -15m
        Optional<AlarmInstant> result = testee.computeNextAlarmInstant(calendar, user, Optional.of(sinceInstant));

        assertThat(result)
            .isPresent()
            .get()
            .extracting(AlarmInstant::alarmTime)
            .isEqualTo(Instant.parse("2025-08-29T09:50:00Z"));
    }

    @Test
    void shouldIterativelyReturnNextAlarmsUsingSinceInstant() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            DTSTART:20250829T100000Z
            ATTENDEE;PARTSTAT=ACCEPTED:mailto:bob@example.com
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER:-PT30M
            END:VALARM
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER:-PT15M
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        Username user = Username.of("bob@example.com");
        AlarmInstantFactory factory = testee(Instant.parse("2025-08-28T00:00:00Z"));

        // First call: sinceInstant empty → earliest alarm
        Optional<AlarmInstant> first = factory.computeNextAlarmInstant(calendar, user, Optional.empty());
        assertThat(first)
            .describedAs("First call should return the earliest alarm")
            .isPresent()
            .get()
            .extracting(AlarmInstant::alarmTime)
            .isEqualTo(Instant.parse("2025-08-29T09:30:00Z"));

        // Second call: sinceInstant = alarm1 → next alarm
        Optional<AlarmInstant> second = factory.computeNextAlarmInstant(calendar, user, first.map(AlarmInstant::alarmTime));
        assertThat(second)
            .describedAs("Second call should return the next alarm after the first one")
            .isPresent()
            .get()
            .extracting(AlarmInstant::alarmTime)
            .isEqualTo(Instant.parse("2025-08-29T09:45:00Z"));

        // Third call: sinceInstant = alarm2 → no more alarms
        Optional<AlarmInstant> third = factory.computeNextAlarmInstant(calendar, user, second.map(AlarmInstant::alarmTime));
        assertThat(third)
            .describedAs("Should return empty after all alarms have been returned")
            .isEmpty();
    }

    @Test
    void shouldNotReturnAlarmEqualToSinceInstant() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            DTSTART:20250829T100000Z
            ATTENDEE;PARTSTAT=ACCEPTED:mailto:bob@example.com
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER:-PT15M
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        AlarmInstantFactory testee = testee(Instant.parse("2025-08-28T00:00:00Z"));
        Username user = Username.of("bob@example.com");

        // Alarm = 09:45Z, sinceInstant = same value
        Optional<AlarmInstant> result = testee.computeNextAlarmInstant(calendar, user,
            Optional.of(Instant.parse("2025-08-29T09:45:00Z")));

        assertThat(result)
            .describedAs("Should not return alarm when sinceInstant equals alarm time")
            .isEmpty();
    }

    @Test
    void shouldReturnEmptyWhenSinceInstantAfterAllAlarms() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            DTSTART:20250829T100000Z
            ATTENDEE;PARTSTAT=ACCEPTED:mailto:bob@example.com
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER:-PT30M
            END:VALARM
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER:-PT15M
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        AlarmInstantFactory testee = testee(Instant.parse("2025-08-28T00:00:00Z"));
        Username user = Username.of("bob@example.com");

        // sinceInstant after last alarm (09:45Z)
        Instant sinceInstant = Instant.parse("2025-08-29T09:50:00Z");
        Optional<AlarmInstant> result = testee.computeNextAlarmInstant(calendar, user, Optional.of(sinceInstant));

        assertThat(result)
            .describedAs("Should return empty when sinceInstant is after all alarms")
            .isEmpty();

    }

    @Test
    void shouldHandleSinceInstantForAllDayEvent() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:allday-event
            DTSTART;VALUE=DATE:20250829
            DTEND;VALUE=DATE:20250830
            SUMMARY:All Day Event
            ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
            BEGIN:VALARM
            ACTION:EMAIL
            TRIGGER:-PT15M
            DESCRIPTION:Reminder before all-day event
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        Username user = Username.of("bob@example.com");

        // All-day event starts at 2025-08-29T00:00:00Z -> alarm 2025-08-28T23:45:00Z
        AlarmInstantFactory testee = testee(Instant.parse("2025-08-28T23:40:00Z"));
        Optional<AlarmInstant> resultBefore = testee
            .computeNextAlarmInstant(calendar, user, Optional.empty());

        assertThat(resultBefore)
            .describedAs("Should return alarm when sinceInstant before alarm")
            .isPresent()
            .get()
            .extracting(AlarmInstant::alarmTime)
            .isEqualTo(Instant.parse("2025-08-28T23:45:00Z"));

        // If sinceInstant after alarm => no alarm
        Optional<AlarmInstant> resultAfter = testee.computeNextAlarmInstant(calendar, user, resultBefore.map(AlarmInstant::alarmTime));
        assertThat(resultAfter)
            .describedAs("Should return empty when sinceInstant after all-day alarm")
            .isEmpty();
    }

    @Test
    void shouldReturnCorrectAlarmInstantWhenActionIsDisplay() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:display-action-event
            DTSTART:20250829T100000Z
            SUMMARY:Display Action Event
            ATTENDEE;CN=Jane Doe;PARTSTAT=ACCEPTED:mailto:jane@example.com
            BEGIN:VALARM
            ACTION:DISPLAY
            TRIGGER:-PT15M
            DESCRIPTION:Pop-up reminder
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar calendar = CalendarUtil.parseIcs(ics);
        AlarmInstantFactory testee = testee(Instant.parse("2025-07-28T00:00:00Z"));

        Optional<AlarmInstant> result = testee.computeNextAlarmInstant(calendar, Username.of("jane@example.com"));

        assertThat(result)
            .describedAs("Should schedule DISPLAY action alarms and set action to DISPLAY")
            .isPresent()
            .contains(new AlarmInstant(Instant.parse("2025-08-29T09:45:00Z"),
                Instant.parse("2025-08-29T10:00:00Z"),
                Optional.empty(),
                List.of(),
                AlarmAction.DISPLAY));
    }

    // In 2026, Europe/Paris goes from CET (+01:00) to CEST (+02:00) on March 29 at 02:00,
    // and back on October 25 at 03:00
    @Nested
    class DaylightSavingTimeTest {

        private static final Username BOB = Username.of("bob@example.com");

        private Calendar parisEvent(String dtStart, String dtEnd, String rrule, String trigger) {
            return CalendarUtil.parseIcs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//Sabre//Sabre VObject 4.2.2//EN
                BEGIN:VTIMEZONE
                TZID:Europe/Paris
                BEGIN:DAYLIGHT
                TZOFFSETFROM:+0100
                TZOFFSETTO:+0200
                TZNAME:CEST
                DTSTART:19700329T020000
                RRULE:FREQ=YEARLY;BYMONTH=3;BYDAY=-1SU
                END:DAYLIGHT
                BEGIN:STANDARD
                TZOFFSETFROM:+0200
                TZOFFSETTO:+0100
                TZNAME:CET
                DTSTART:19701025T030000
                RRULE:FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU
                END:STANDARD
                END:VTIMEZONE
                BEGIN:VEVENT
                UID:dst-event
                DTSTART;TZID=Europe/Paris:%s
                DTEND;TZID=Europe/Paris:%s
                %s
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                SUMMARY:Daily Standup
                BEGIN:VALARM
                ACTION:EMAIL
                TRIGGER:%s
                DESCRIPTION:Reminder
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """.formatted(dtStart, dtEnd, rrule, trigger));
        }

        private List<AlarmInstant> allAlarms(Calendar calendar, Instant clock) {
            AlarmInstantFactory factory = testee(clock);
            List<AlarmInstant> alarms = new ArrayList<>();
            Optional<AlarmInstant> next = factory.computeNextAlarmInstant(calendar, BOB, Optional.empty());
            while (next.isPresent() && alarms.size() < 10) {
                alarms.add(next.get());
                next = factory.computeNextAlarmInstant(calendar, BOB, next.map(AlarmInstant::alarmTime));
            }
            return alarms;
        }

        @Test
        void recurringAlarmShouldKeepTheWallClockTimeWhenSwitchingToSummerTime() {
            Calendar calendar = parisEvent("20260328T100000", "20260328T110000",
                "RRULE:FREQ=DAILY;COUNT=3", "-PT15M");

            List<AlarmInstant> alarms = allAlarms(calendar, Instant.parse("2026-03-27T00:00:00Z"));

            assertThat(alarms.stream().map(AlarmInstant::eventStartTime).toList())
                .describedAs("10:00 in Paris is 09:00Z in CET, then 08:00Z in CEST")
                .isEqualTo(List.of(Instant.parse("2026-03-28T09:00:00Z"),
                    Instant.parse("2026-03-29T08:00:00Z"),
                    Instant.parse("2026-03-30T08:00:00Z")));
            assertThat(alarms.stream().map(AlarmInstant::alarmTime).toList())
                .isEqualTo(List.of(Instant.parse("2026-03-28T08:45:00Z"),
                    Instant.parse("2026-03-29T07:45:00Z"),
                    Instant.parse("2026-03-30T07:45:00Z")));
        }

        @Test
        void recurringAlarmShouldKeepTheWallClockTimeWhenSwitchingToWinterTime() {
            Calendar calendar = parisEvent("20261024T100000", "20261024T110000",
                "RRULE:FREQ=DAILY;COUNT=3", "-PT15M");

            List<AlarmInstant> alarms = allAlarms(calendar, Instant.parse("2026-10-23T00:00:00Z"));

            assertThat(alarms.stream().map(AlarmInstant::eventStartTime).toList())
                .describedAs("10:00 in Paris is 08:00Z in CEST, then 09:00Z in CET")
                .isEqualTo(List.of(Instant.parse("2026-10-24T08:00:00Z"),
                    Instant.parse("2026-10-25T09:00:00Z"),
                    Instant.parse("2026-10-26T09:00:00Z")));
            assertThat(alarms.stream().map(AlarmInstant::alarmTime).toList())
                .isEqualTo(List.of(Instant.parse("2026-10-24T07:45:00Z"),
                    Instant.parse("2026-10-25T08:45:00Z"),
                    Instant.parse("2026-10-26T08:45:00Z")));
        }

        @Test
        void weeklyAlarmShouldKeepTheWallClockTimeAcrossTheSwitch() {
            Calendar calendar = parisEvent("20260323T090000", "20260323T100000",
                "RRULE:FREQ=WEEKLY;COUNT=2", "-PT15M");

            List<AlarmInstant> alarms = allAlarms(calendar, Instant.parse("2026-03-22T00:00:00Z"));

            assertThat(alarms.stream().map(AlarmInstant::alarmTime).toList())
                .isEqualTo(List.of(Instant.parse("2026-03-23T07:45:00Z"),
                    Instant.parse("2026-03-30T06:45:00Z")));
        }

        @Test
        void alarmShouldBeAnExactDurationBeforeAnEventRightAfterTheSwitch() {
            // 03:30 CEST is 01:30Z: two hours before is 23:30Z, i.e. 00:30 CET on the wall
            // clock, and not 01:30 on the wall clock
            Calendar calendar = parisEvent("20260329T033000", "20260329T043000", "", "-PT2H");

            Optional<AlarmInstant> alarm = testee(Instant.parse("2026-03-27T00:00:00Z"))
                .computeNextAlarmInstant(calendar, BOB);

            assertThat(alarm.map(AlarmInstant::alarmTime))
                .contains(Instant.parse("2026-03-28T23:30:00Z"));
        }

        @Test
        void eventInTheSkippedHourShouldBeReadWithTheOffsetBeforeTheGap() {
            // 02:30 does not exist on March 29: RFC 5545 reads it with the offset before the
            // gap, +01:00, which is 03:30 CEST
            Calendar calendar = parisEvent("20260329T023000", "20260329T033000", "", "-PT15M");

            Optional<AlarmInstant> alarm = testee(Instant.parse("2026-03-27T00:00:00Z"))
                .computeNextAlarmInstant(calendar, BOB);

            assertThat(alarm.map(AlarmInstant::eventStartTime))
                .contains(Instant.parse("2026-03-29T01:30:00Z"));
            assertThat(alarm.map(AlarmInstant::alarmTime))
                .contains(Instant.parse("2026-03-29T01:15:00Z"));
        }

        @Test
        void eventInTheRepeatedHourShouldBeReadAsItsFirstOccurrence() {
            // 02:30 happens twice on October 25: RFC 5545 takes the first one, in CEST
            Calendar calendar = parisEvent("20261025T023000", "20261025T033000", "", "-PT15M");

            Optional<AlarmInstant> alarm = testee(Instant.parse("2026-10-23T00:00:00Z"))
                .computeNextAlarmInstant(calendar, BOB);

            assertThat(alarm.map(AlarmInstant::eventStartTime))
                .contains(Instant.parse("2026-10-25T00:30:00Z"));
            assertThat(alarm.map(AlarmInstant::alarmTime))
                .contains(Instant.parse("2026-10-25T00:15:00Z"));
        }

        @Test
        void oldDailySeriesShouldKeepTheWallClockTimeOfNominalTriggersAcrossTheSwitch() {
            Calendar calendar = parisEvent("20100101T100000", "20100101T110000", "RRULE:FREQ=DAILY", "-P1D");

            Optional<AlarmInstant> alarm = testee(Instant.parse("2026-10-24T12:00:00Z"))
                .computeNextAlarmInstant(calendar, BOB);

            // The alarm of the October 25 occurrence rang on October 24 at 10:00 CEST (08:00Z). The next one is
            // October 25 at 10:00 CET (09:00Z), one day before October 26 at 10:00 CET
            assertThat(alarm.map(AlarmInstant::alarmTime))
                .contains(Instant.parse("2026-10-25T09:00:00Z"));
            assertThat(alarm.map(AlarmInstant::eventStartTime))
                .contains(Instant.parse("2026-10-26T09:00:00Z"));
            assertThat(alarm.flatMap(AlarmInstant::recurrenceId).map(RecurrenceId::getDate))
                .contains(ZonedDateTime.of(2026, 10, 26, 10, 0, 0, 0, ZoneId.of("Europe/Paris")));
        }
    }

    @Nested
    class LongRunningSeriesTest {

        private static final Username BOB = Username.of("bob@example.com");
        private static final Instant NOW = Instant.parse("2026-10-28T00:00:00Z");

        private Calendar series(String dtStart, String rrule, String trigger) {
            return CalendarUtil.parseIcs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:long-running-series
                %s
                RRULE:%s
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                BEGIN:VALARM
                TRIGGER:%s
                ACTION:EMAIL
                ATTENDEE:mailto:bob@example.com
                DESCRIPTION:Reminder
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """.formatted(dtStart, rrule, trigger));
        }

        private Optional<AlarmInstant> nextAlarm(Calendar calendar) {
            return testee(NOW).computeNextAlarmInstant(calendar, BOB);
        }

        private List<Instant> nextAlarmTimes(Calendar calendar, int count) {
            AlarmInstantFactory factory = testee(NOW);
            List<Instant> alarmTimes = new ArrayList<>();
            Optional<AlarmInstant> next = factory.computeNextAlarmInstant(calendar, BOB, Optional.empty());
            while (next.isPresent() && alarmTimes.size() < count) {
                alarmTimes.add(next.get().alarmTime());
                next = factory.computeNextAlarmInstant(calendar, BOB, next.map(AlarmInstant::alarmTime));
            }
            return alarmTimes;
        }

        private AlarmInstant emailAlarm(Instant alarmTime, Instant eventStart) {
            return new AlarmInstant(alarmTime, eventStart, Optional.of(new RecurrenceId<>(eventStart)),
                List.of(asMailAddress("bob@example.com")), AlarmAction.EMAIL);
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void nextAlarmOfAnOldHourlySeriesShouldBeComputedQuickly() {
            Calendar calendar = series("DTSTART:20150101T083000Z", "FREQ=HOURLY", "-PT5M");

            assertThat(nextAlarm(calendar))
                .contains(emailAlarm(Instant.parse("2026-10-28T00:25:00Z"), Instant.parse("2026-10-28T00:30:00Z")));
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void nextAlarmOfADailySeriesSince1900ShouldBeComputedQuickly() {
            Calendar calendar = series("DTSTART:19000101T090000Z", "FREQ=DAILY", "-PT15M");

            assertThat(nextAlarm(calendar))
                .contains(emailAlarm(Instant.parse("2026-10-28T08:45:00Z"), Instant.parse("2026-10-28T09:00:00Z")));
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void nextAlarmOfAWeeklySeriesStartedInTheMiddleAgesShouldBeComputedQuickly() {
            Calendar calendar = series("DTSTART;TZID=UTC:10130304T083000", "FREQ=WEEKLY", "-PT15M");

            Optional<AlarmInstant> alarm = nextAlarm(calendar);

            assertThat(alarm.map(AlarmInstant::eventStartTime))
                .hasValueSatisfying(start -> {
                    assertThat(start).isAfter(NOW);
                    assertThat(start).isBefore(NOW.plus(7, ChronoUnit.DAYS));
                    assertThat(start.atZone(ZoneOffset.UTC).toLocalTime()).isEqualTo(LocalTime.of(8, 30));
                });
            assertThat(alarm.map(alarmInstant -> alarmInstant.eventStartTime().minus(15, ChronoUnit.MINUTES)))
                .isEqualTo(alarm.map(AlarmInstant::alarmTime));
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void nextAlarmOfAnOldMinutelySeriesShouldBeComputedQuickly() {
            Calendar calendar = series("DTSTART:20150101T083000Z", "FREQ=MINUTELY", "-PT5M");

            // 00:05 rings at 00:00, which is not after now: the first alarm is the one of 00:06
            assertThat(nextAlarm(calendar))
                .contains(emailAlarm(Instant.parse("2026-10-28T00:01:00Z"), Instant.parse("2026-10-28T00:06:00Z")));
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void nextAlarmOfAnOldSecondlySeriesShouldBeComputedQuickly() {
            Calendar calendar = series("DTSTART:20150101T083000Z", "FREQ=SECONDLY", "-PT5M");

            assertThat(nextAlarm(calendar))
                .contains(emailAlarm(Instant.parse("2026-10-28T00:00:01Z"), Instant.parse("2026-10-28T00:05:01Z")));
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void nextAlarmOfAnOldSeriesWithAnIntervalShouldBeComputedQuickly() {
            // 2015-01-01T08:30Z plus a multiple of 7 minutes: 2026-10-28T00:04Z is the first one after 00:00
            Calendar calendar = series("DTSTART:20150101T083000Z", "FREQ=MINUTELY;INTERVAL=7", "-PT1M");

            assertThat(nextAlarm(calendar))
                .contains(emailAlarm(Instant.parse("2026-10-28T00:03:00Z"), Instant.parse("2026-10-28T00:04:00Z")));
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void nextAlarmsOfAnOldHourlySeriesShouldBeReturnedIteratively() {
            Calendar calendar = series("DTSTART:20150101T083000Z", "FREQ=HOURLY", "-PT5M");

            assertThat(nextAlarmTimes(calendar, 5))
                .isEqualTo(List.of(Instant.parse("2026-10-28T00:25:00Z"),
                    Instant.parse("2026-10-28T01:25:00Z"),
                    Instant.parse("2026-10-28T02:25:00Z"),
                    Instant.parse("2026-10-28T03:25:00Z"),
                    Instant.parse("2026-10-28T04:25:00Z")));
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void sinceInstantFarAfterNowShouldBeHandledQuickly() {
            Calendar calendar = series("DTSTART:20150101T083000Z", "FREQ=MINUTELY", "-PT5M");

            Optional<AlarmInstant> alarm = testee(NOW)
                .computeNextAlarmInstant(calendar, BOB, Optional.of(Instant.parse("2027-04-28T00:00:00Z")));

            assertThat(alarm)
                .contains(emailAlarm(Instant.parse("2027-04-28T00:01:00Z"), Instant.parse("2027-04-28T00:06:00Z")));
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void positiveTriggerShouldRingAfterTheStartOfTheNextOccurrence() {
            Calendar calendar = series("DTSTART:20150101T083000Z", "FREQ=HOURLY", "PT10M");

            assertThat(nextAlarm(calendar))
                .contains(emailAlarm(Instant.parse("2026-10-28T00:40:00Z"), Instant.parse("2026-10-28T00:30:00Z")));
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void positiveAndNegativeTriggersShouldBeCombinedOnAnOldSeries() {
            Calendar calendar = CalendarUtil.parseIcs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:long-running-series
                DTSTART:20150101T083000Z
                RRULE:FREQ=HOURLY
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                BEGIN:VALARM
                TRIGGER:PT10M
                ACTION:DISPLAY
                END:VALARM
                BEGIN:VALARM
                TRIGGER:-PT10M
                ACTION:DISPLAY
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """);

            assertThat(nextAlarmTimes(calendar, 4))
                .isEqualTo(List.of(Instant.parse("2026-10-28T00:20:00Z"),
                    Instant.parse("2026-10-28T00:40:00Z"),
                    Instant.parse("2026-10-28T01:20:00Z"),
                    Instant.parse("2026-10-28T01:40:00Z")));
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void longerTriggerOfALaterOccurrenceShouldWinOverShorterTriggerOfTheNextOccurrence() {
            Calendar calendar = CalendarUtil.parseIcs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:long-running-series
                DTSTART:20100101T100000Z
                RRULE:FREQ=DAILY
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                BEGIN:VALARM
                TRIGGER:-PT5M
                ACTION:DISPLAY
                END:VALARM
                BEGIN:VALARM
                TRIGGER:-P1DT1H
                ACTION:DISPLAY
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """);

            // Today's occurrence rings at 09:55 (its one day earlier alarm is gone), but tomorrow's one rings
            // one day and one hour before it, at 09:00 today
            Optional<AlarmInstant> alarm = testee(Instant.parse("2026-10-28T08:00:00Z")).computeNextAlarmInstant(calendar, BOB);

            assertThat(alarm.map(AlarmInstant::alarmTime)).contains(Instant.parse("2026-10-28T09:00:00Z"));
            assertThat(alarm.map(AlarmInstant::eventStartTime)).contains(Instant.parse("2026-10-29T10:00:00Z"));
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void exDateOnTheNextOccurrenceOfAnOldSeriesShouldBeSkipped() {
            Calendar calendar = CalendarUtil.parseIcs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:long-running-series
                DTSTART:20150101T083000Z
                RRULE:FREQ=HOURLY
                EXDATE:20261028T003000Z,20261028T013000Z
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                BEGIN:VALARM
                TRIGGER:-PT5M
                ACTION:DISPLAY
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """);

            assertThat(nextAlarm(calendar).map(AlarmInstant::alarmTime))
                .contains(Instant.parse("2026-10-28T02:25:00Z"));
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void declinedOverrideOfTheNextOccurrenceOfAnOldSeriesShouldBeSkipped() {
            Calendar calendar = CalendarUtil.parseIcs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:long-running-series
                DTSTART:20150101T083000Z
                RRULE:FREQ=HOURLY
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                BEGIN:VALARM
                TRIGGER:-PT5M
                ACTION:DISPLAY
                END:VALARM
                END:VEVENT
                BEGIN:VEVENT
                UID:long-running-series
                RECURRENCE-ID:20261028T003000Z
                DTSTART:20261028T003000Z
                ATTENDEE;CN=Bob;PARTSTAT=DECLINED:mailto:bob@example.com
                BEGIN:VALARM
                TRIGGER:-PT5M
                ACTION:DISPLAY
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """);

            assertThat(nextAlarm(calendar).map(AlarmInstant::alarmTime))
                .contains(Instant.parse("2026-10-28T01:25:00Z"));
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void movedOverrideShouldReplaceItsOccurrenceInAnOldSeries() {
            Calendar calendar = CalendarUtil.parseIcs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:long-running-series
                DTSTART:20150101T083000Z
                RRULE:FREQ=HOURLY
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                BEGIN:VALARM
                TRIGGER:-PT5M
                ACTION:DISPLAY
                END:VALARM
                END:VEVENT
                BEGIN:VEVENT
                UID:long-running-series
                RECURRENCE-ID:20261028T003000Z
                DTSTART:20261028T030000Z
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                BEGIN:VALARM
                TRIGGER:-PT5M
                ACTION:DISPLAY
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """);

            assertThat(nextAlarmTimes(calendar, 5))
                .describedAs("00:30 moved to 03:00")
                .isEqualTo(List.of(Instant.parse("2026-10-28T01:25:00Z"),
                    Instant.parse("2026-10-28T02:25:00Z"),
                    Instant.parse("2026-10-28T02:55:00Z"),
                    Instant.parse("2026-10-28T03:25:00Z"),
                    Instant.parse("2026-10-28T04:25:00Z")));
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void laterOverrideWithAnEarlierAlarmShouldWin() {
            Calendar calendar = CalendarUtil.parseIcs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:long-running-series
                DTSTART:20100101T100000Z
                RRULE:FREQ=DAILY
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                BEGIN:VALARM
                TRIGGER:-PT15M
                ACTION:DISPLAY
                END:VALARM
                END:VEVENT
                BEGIN:VEVENT
                UID:long-running-series
                RECURRENCE-ID:20261101T100000Z
                DTSTART:20261101T100000Z
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                BEGIN:VALARM
                TRIGGER:-P4DT2H
                ACTION:DISPLAY
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """);

            Optional<AlarmInstant> alarm = nextAlarm(calendar);

            assertThat(alarm.map(AlarmInstant::alarmTime)).contains(Instant.parse("2026-10-28T08:00:00Z"));
            assertThat(alarm.map(AlarmInstant::eventStartTime)).contains(Instant.parse("2026-11-01T10:00:00Z"));
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void overrideShouldBeUsedWhenTheMasterOfAnOldSeriesIsNotAccepted() {
            Calendar calendar = CalendarUtil.parseIcs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:long-running-series
                DTSTART:20150101T083000Z
                RRULE:FREQ=HOURLY
                ATTENDEE;CN=Bob;PARTSTAT=NEEDS-ACTION:mailto:bob@example.com
                BEGIN:VALARM
                TRIGGER:-PT5M
                ACTION:DISPLAY
                END:VALARM
                END:VEVENT
                BEGIN:VEVENT
                UID:long-running-series
                RECURRENCE-ID:20261102T083000Z
                DTSTART:20261102T083000Z
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                BEGIN:VALARM
                TRIGGER:-PT10M
                ACTION:DISPLAY
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """);

            assertThat(nextAlarm(calendar).map(AlarmInstant::alarmTime))
                .contains(Instant.parse("2026-11-02T08:20:00Z"));
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void overrideWhoseRecurrenceIdIsNotAnOccurrenceShouldBeIgnored() {
            Calendar calendar = CalendarUtil.parseIcs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:long-running-series
                DTSTART:20150101T083000Z
                RRULE:FREQ=HOURLY
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                BEGIN:VALARM
                TRIGGER:-PT5M
                ACTION:DISPLAY
                END:VALARM
                END:VEVENT
                BEGIN:VEVENT
                UID:long-running-series
                RECURRENCE-ID:20261028T001500Z
                DTSTART:20261028T001500Z
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                BEGIN:VALARM
                TRIGGER:-PT1M
                ACTION:DISPLAY
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """);

            assertThat(nextAlarm(calendar).map(AlarmInstant::alarmTime))
                .contains(Instant.parse("2026-10-28T00:25:00Z"));
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void manyOverridesOfAnOldSeriesShouldBeHandledQuickly() {
            StringBuilder overrides = new StringBuilder();
            Instant firstOverride = Instant.parse("2026-10-28T10:30:00Z");
            for (int i = 0; i < 500; i++) {
                String recurrenceId = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)
                    .format(firstOverride.plus(i, ChronoUnit.HOURS));
                overrides.append("""
                    BEGIN:VEVENT
                    UID:long-running-series
                    RECURRENCE-ID:%1$s
                    DTSTART:%1$s
                    ATTENDEE;CN=Bob;PARTSTAT=DECLINED:mailto:bob@example.com
                    END:VEVENT
                    """.formatted(recurrenceId));
            }
            Calendar calendar = CalendarUtil.parseIcs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:long-running-series
                DTSTART:20150101T083000Z
                RRULE:FREQ=HOURLY
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                BEGIN:VALARM
                TRIGGER:-PT5M
                ACTION:DISPLAY
                END:VALARM
                END:VEVENT
                %sEND:VCALENDAR
                """.formatted(overrides));

            assertThat(testee(Instant.parse("2026-10-28T10:00:00Z")).computeNextAlarmInstant(calendar, BOB).map(AlarmInstant::alarmTime))
                .describedAs("The 500 hours from 10:30 are declined")
                .contains(firstOverride.plus(500, ChronoUnit.HOURS).minus(5, ChronoUnit.MINUTES));
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void emailAlarmTargetingOnlyAnotherAttendeeOfAnOldSeriesShouldBeIgnoredQuickly() {
            Calendar calendar = CalendarUtil.parseIcs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:long-running-series
                DTSTART:20150101T083000Z
                RRULE:FREQ=MINUTELY
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                ATTENDEE;CN=Alice;PARTSTAT=ACCEPTED:mailto:alice@example.com
                BEGIN:VALARM
                TRIGGER:-PT5M
                ACTION:EMAIL
                ATTENDEE:mailto:alice@example.com
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """);

            assertThat(nextAlarm(calendar)).isEmpty();
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void oldSeriesWithoutAlarmShouldBeIgnoredQuickly() {
            Calendar calendar = CalendarUtil.parseIcs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:long-running-series
                DTSTART:20150101T083000Z
                RRULE:FREQ=SECONDLY
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                END:VEVENT
                END:VCALENDAR
                """);

            assertThat(nextAlarm(calendar)).isEmpty();
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void cancelledOldSeriesShouldBeIgnoredQuickly() {
            Calendar calendar = CalendarUtil.parseIcs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:long-running-series
                DTSTART:20150101T083000Z
                RRULE:FREQ=MINUTELY
                STATUS:CANCELLED
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                BEGIN:VALARM
                TRIGGER:-PT5M
                ACTION:DISPLAY
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """);

            assertThat(nextAlarm(calendar)).isEmpty();
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void notAcceptedOldSeriesShouldBeIgnoredQuickly() {
            Calendar calendar = CalendarUtil.parseIcs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:long-running-series
                DTSTART:20150101T083000Z
                RRULE:FREQ=SECONDLY
                ATTENDEE;CN=Bob;PARTSTAT=TENTATIVE:mailto:bob@example.com
                BEGIN:VALARM
                TRIGGER:-PT5M
                ACTION:DISPLAY
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """);

            assertThat(nextAlarm(calendar)).isEmpty();
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void seriesEndedByUntilShouldNotRing() {
            Calendar calendar = series("DTSTART:20150101T083000Z", "FREQ=HOURLY;UNTIL=20200101T000000Z", "-PT5M");

            assertThat(nextAlarm(calendar)).isEmpty();
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void seriesEndedByCountShouldNotRing() {
            Calendar calendar = series("DTSTART:20150101T090000Z", "FREQ=DAILY;COUNT=10", "-PT15M");

            assertThat(nextAlarm(calendar)).isEmpty();
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void oldSeriesWithAFutureCountShouldRing() {
            // 2015-01-01 plus 5000 days is in 2028
            Calendar calendar = series("DTSTART:20150101T090000Z", "FREQ=DAILY;COUNT=5000", "-PT15M");

            assertThat(nextAlarm(calendar))
                .contains(emailAlarm(Instant.parse("2026-10-28T08:45:00Z"), Instant.parse("2026-10-28T09:00:00Z")));
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void hugeCountShouldBeCappedQuickly() {
            // Capped to 81920 seconds, the series ends on January 2, 2015
            Calendar calendar = series("DTSTART:20150101T083000Z", "FREQ=SECONDLY;COUNT=1000000000", "-PT5M");

            assertThat(nextAlarm(calendar)).isEmpty();
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void countShouldBeCappedTo81920Occurrences() {
            // Occurrence n starts n minutes after 2026-09-01T18:00Z: the 81920th one (n = 81919) starts at
            // 2026-10-28T15:19Z, the next ones are dropped
            Calendar calendar = series("DTSTART:20260901T180000Z", "FREQ=MINUTELY;COUNT=100000", "-PT5M");
            AlarmInstantFactory factory = testee(NOW);

            Optional<AlarmInstant> lastAlarm = factory.computeNextAlarmInstant(calendar, BOB, Optional.of(Instant.parse("2026-10-28T15:13:00Z")));

            assertThat(lastAlarm)
                .contains(emailAlarm(Instant.parse("2026-10-28T15:14:00Z"), Instant.parse("2026-10-28T15:19:00Z")));
            assertThat(factory.computeNextAlarmInstant(calendar, BOB, lastAlarm.map(AlarmInstant::alarmTime)))
                .isEmpty();
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void countedAllDaySeriesShouldRing() {
            Calendar calendar = series("DTSTART;VALUE=DATE:20100315", "FREQ=YEARLY;COUNT=100", "-P1D");

            assertThat(nextAlarm(calendar).map(AlarmInstant::alarmTime))
                .contains(Instant.parse("2027-03-14T00:00:00Z"));
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void countedSeriesWithManyOverridesShouldBeHandledQuickly() {
            StringBuilder overrides = new StringBuilder();
            Instant firstOverride = Instant.parse("2026-10-28T10:30:00Z");
            for (int i = 0; i < 500; i++) {
                String recurrenceId = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)
                    .format(firstOverride.plus(i, ChronoUnit.HOURS));
                overrides.append("""
                    BEGIN:VEVENT
                    UID:long-running-series
                    RECURRENCE-ID:%1$s
                    DTSTART:%1$s
                    ATTENDEE;CN=Bob;PARTSTAT=DECLINED:mailto:bob@example.com
                    END:VEVENT
                    """.formatted(recurrenceId));
            }
            // Capped to 81920 hours, the series ends in 2029
            Calendar calendar = CalendarUtil.parseIcs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:long-running-series
                DTSTART:20200101T003000Z
                RRULE:FREQ=HOURLY;COUNT=1000000
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                BEGIN:VALARM
                TRIGGER:-PT5M
                ACTION:DISPLAY
                END:VALARM
                END:VEVENT
                %sEND:VCALENDAR
                """.formatted(overrides));

            assertThat(testee(Instant.parse("2026-10-28T10:00:00Z")).computeNextAlarmInstant(calendar, BOB).map(AlarmInstant::alarmTime))
                .describedAs("The 500 hours from 10:30 are declined")
                .contains(firstOverride.plus(500, ChronoUnit.HOURS).minus(5, ChronoUnit.MINUTES));
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void distantTriggersOfASecondlySeriesShouldBeHandledQuickly() {
            // Only an occurrence 300 days later could ring earlier than the -PT1M alarm: the iteration is capped
            // to 81920 occurrences instead of going through 300 days of seconds
            Calendar calendar = CalendarUtil.parseIcs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:long-running-series
                DTSTART:20150101T083000Z
                RRULE:FREQ=SECONDLY
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                BEGIN:VALARM
                TRIGGER:-PT1M
                ACTION:DISPLAY
                END:VALARM
                BEGIN:VALARM
                TRIGGER:-P300D
                ACTION:DISPLAY
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """);

            assertThat(nextAlarm(calendar).map(AlarmInstant::alarmTime))
                .contains(Instant.parse("2026-10-28T00:00:01Z"));
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void oldWeeklySeriesOnSeveralDaysShouldRingInOrder() {
            // 2015-01-05 is a Monday, 2026-10-28 a Wednesday
            Calendar calendar = series("DTSTART:20150105T090000Z", "FREQ=WEEKLY;BYDAY=MO,WE,FR", "-PT15M");

            assertThat(nextAlarmTimes(calendar, 3))
                .isEqualTo(List.of(Instant.parse("2026-10-28T08:45:00Z"),
                    Instant.parse("2026-10-30T08:45:00Z"),
                    Instant.parse("2026-11-02T08:45:00Z")));
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void oldMonthlySeriesOnTheLastFridayShouldRing() {
            Calendar calendar = series("DTSTART:20120127T090000Z", "FREQ=MONTHLY;BYDAY=-1FR", "-PT15M");

            assertThat(nextAlarmTimes(calendar, 2))
                .isEqualTo(List.of(Instant.parse("2026-10-30T08:45:00Z"),
                    Instant.parse("2026-11-27T08:45:00Z")));
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void oldYearlyAllDaySeriesShouldRing() {
            Calendar calendar = series("DTSTART;VALUE=DATE:20100315", "FREQ=YEARLY", "-P1D");

            Optional<AlarmInstant> alarm = nextAlarm(calendar);

            assertThat(alarm.map(AlarmInstant::alarmTime)).contains(Instant.parse("2027-03-14T00:00:00Z"));
            assertThat(alarm.map(AlarmInstant::eventStartTime)).contains(Instant.parse("2027-03-15T00:00:00Z"));
            assertThat(alarm.flatMap(AlarmInstant::recurrenceId).map(RecurrenceId::getDate))
                .contains(LocalDate.of(2027, 3, 15));
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void oldDailyAllDaySeriesShouldRing() {
            Calendar calendar = series("DTSTART;VALUE=DATE:20000101", "FREQ=DAILY", "-PT15H");

            // Today started at now: the next occurrence is tomorrow, 15 hours before is today at 09:00
            assertThat(nextAlarmTimes(calendar, 2))
                .isEqualTo(List.of(Instant.parse("2026-10-28T09:00:00Z"),
                    Instant.parse("2026-10-29T09:00:00Z")));
        }

        @Test
        @Timeout(value = 2, unit = TimeUnit.SECONDS)
        void excludedDateOfAnOldAllDaySeriesShouldBeSkipped() {
            Calendar calendar = CalendarUtil.parseIcs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:long-running-series
                DTSTART;VALUE=DATE:20000101
                RRULE:FREQ=DAILY
                EXDATE;VALUE=DATE:20261029
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                BEGIN:VALARM
                TRIGGER:-PT15H
                ACTION:DISPLAY
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """);

            assertThat(nextAlarm(calendar).map(AlarmInstant::alarmTime))
                .contains(Instant.parse("2026-10-29T09:00:00Z"));
        }

        @Test
        void eachExcludedDateShouldBeSkippedWhateverThePropertyHoldingIt() {
            Calendar calendar = CalendarUtil.parseIcs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:long-running-series
                DTSTART;VALUE=DATE:20000101
                RRULE:FREQ=DAILY;COUNT=20000
                EXDATE;VALUE=DATE:20261029,20261030
                EXDATE;VALUE=DATE:20261030
                EXDATE;VALUE=DATE:20261031
                ATTENDEE;CN=Bob;PARTSTAT=ACCEPTED:mailto:bob@example.com
                BEGIN:VALARM
                TRIGGER:-PT15H
                ACTION:DISPLAY
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """);

            assertThat(nextAlarm(calendar).map(AlarmInstant::alarmTime))
                .contains(Instant.parse("2026-10-31T09:00:00Z"));
        }
    }

    @Test
    void shouldHonorExDatesAndOverridesInAnEmbeddedWindowsTimezone() {
        // Given a weekday series at 11:30 local time with a 15-minute reminder, using an embedded Windows timezone
        // whose offset is UTC+1 in November. November 5 and 11 are excluded; November 12 is moved to 12:00 local time.
        Calendar calendar = CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VTIMEZONE
            TZID:Romance Standard Time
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
            UID:windows-timezone-series
            DTSTART;TZID=Romance Standard Time:20261005T113000
            RRULE:FREQ=WEEKLY;COUNT=50;BYDAY=MO,TU,WE,TH,FR
            EXDATE;TZID=Romance Standard Time:20261105T113000
            EXDATE;TZID=Romance Standard Time:20261111T113000
            ATTENDEE;PARTSTAT=ACCEPTED:mailto:bob@example.com
            BEGIN:VALARM
            ACTION:DISPLAY
            TRIGGER:-PT15M
            END:VALARM
            END:VEVENT
            BEGIN:VEVENT
            UID:windows-timezone-series
            RECURRENCE-ID;TZID=Romance Standard Time:20261112T113000
            DTSTART;TZID=Romance Standard Time:20261112T120000
            ATTENDEE;PARTSTAT=ACCEPTED:mailto:bob@example.com
            BEGIN:VALARM
            ACTION:DISPLAY
            TRIGGER:-PT15M
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """);

        Username bob = Username.of("bob@example.com");
        AlarmInstantFactory factory = testee(Instant.parse("2026-11-11T00:00:00Z"));

        // When looking for the next alarm from November 11
        assertThat(factory.computeNextAlarmInstant(calendar, bob)).hasValueSatisfying(alarm -> {
            // Then skip the excluded November 11 occurrence and use the November 12 override:
            // 12:00 local is 11:00 UTC, with its reminder at 10:45 UTC.
            assertThat(alarm.eventStartTime()).isEqualTo(Instant.parse("2026-11-12T11:00:00Z"));
            assertThat(alarm.alarmTime()).isEqualTo(Instant.parse("2026-11-12T10:45:00Z"));
        });

        // When looking strictly after the override's alarm time
        assertThat(factory.computeNextAlarmInstant(calendar, bob, Optional.of(Instant.parse("2026-11-12T10:45:00Z"))))
            .hasValueSatisfying(alarm -> {
                // Then resume the regular series on November 13: 11:30 local is 10:30 UTC,
                // with its reminder at 10:15 UTC, rather than returning the override's alarm again.
                assertThat(alarm.eventStartTime()).isEqualTo(Instant.parse("2026-11-13T10:30:00Z"));
                assertThat(alarm.alarmTime()).isEqualTo(Instant.parse("2026-11-13T10:15:00Z"));
            });
    }

    @Test
    void shouldIgnoreUnparsableExDate() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:weekly
            DTSTART:20260608T083000Z
            RRULE:FREQ=WEEKLY
            EXDATE;TZID=Unknown/Zone:20260165T083000
            ATTENDEE;PARTSTAT=ACCEPTED:mailto:bob@example.com
            BEGIN:VALARM
            ACTION:DISPLAY
            TRIGGER:-PT15M
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        Optional<AlarmInstantFactory.AlarmInstant> alarm = testee(Instant.parse("2026-06-01T00:00:00Z"))
            .computeNextAlarmInstant(CalendarUtil.parseIcs(ics), Username.of("bob@example.com"));

        assertThat(alarm.map(AlarmInstantFactory.AlarmInstant::alarmTime))
            .contains(Instant.parse("2026-06-08T08:15:00Z"));
    }

    @Test
    void shouldKeepReadableExDatesWhenAnotherIsUnparsable() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:weekly
            DTSTART:20260608T083000Z
            RRULE:FREQ=WEEKLY
            EXDATE;TZID=Unknown/Zone:20260165T083000
            EXDATE:20260608T083000Z
            ATTENDEE;PARTSTAT=ACCEPTED:mailto:bob@example.com
            BEGIN:VALARM
            ACTION:DISPLAY
            TRIGGER:-PT15M
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """;

        Optional<AlarmInstantFactory.AlarmInstant> alarm = testee(Instant.parse("2026-06-01T00:00:00Z"))
            .computeNextAlarmInstant(CalendarUtil.parseIcs(ics), Username.of("bob@example.com"));

        assertThat(alarm.map(AlarmInstantFactory.AlarmInstant::alarmTime))
            .contains(Instant.parse("2026-06-15T08:15:00Z"));
    }

    @Test
    void shouldRejectRecurringAllDayEventWithUnparsableDtStartWithIllegalStateException() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VTIMEZONE
            TZID:Europe/Paris
            BEGIN:STANDARD
            DTSTART:19701025T030000
            TZOFFSETFROM:+0200
            TZOFFSETTO:+0100
            END:STANDARD
            END:VTIMEZONE
            BEGIN:VEVENT
            UID:allday
            DTSTART;TZID=Unknown/Zone;VALUE=DATE:2026016
            RRULE:FREQ=WEEKLY
            ATTENDEE;PARTSTAT=ACCEPTED:mailto:bob@example.com
            END:VEVENT
            END:VCALENDAR
            """;

        assertThatThrownBy(() -> testee(Instant.parse("2025-03-13T00:00:00Z"))
                .computeNextAlarmInstant(CalendarUtil.parseIcs(ics), Username.of("bob@example.com")))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("DTSTART property is missing or invalid for event with UID allday");
    }

    private MailAddress asMailAddress(String email) {
        return Throwing.supplier(() -> new MailAddress(email)).get();
    }

}
