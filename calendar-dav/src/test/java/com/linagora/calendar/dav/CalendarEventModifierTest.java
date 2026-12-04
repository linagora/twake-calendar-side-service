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
import static org.assertj.core.api.AssertionsForClassTypes.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.apache.james.core.MailAddress;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.linagora.calendar.api.CalendarUtil;
import com.linagora.calendar.dav.CalendarEventUpdatePatch.AddAttendeePatch;
import com.linagora.calendar.dav.CalendarEventUpdatePatch.AttendeePartStatusUpdatePatch;

import net.fortuna.ical4j.model.Calendar;
import net.fortuna.ical4j.model.Component;
import net.fortuna.ical4j.model.Parameter;
import net.fortuna.ical4j.model.component.VEvent;
import net.fortuna.ical4j.model.parameter.Cn;
import net.fortuna.ical4j.model.parameter.PartStat;
import net.fortuna.ical4j.model.property.Attendee;

public class CalendarEventModifierTest {
    static final DateTimeFormatter DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmssX");
    static final String START_DATE_SAMPLE_VALUE = "20250320T150000Z";
    static final String END_DATE_SAMPLE_VALUE = "20250320T160000Z";
    static final ZonedDateTime START_DATE_SAMPLE = ZonedDateTime.parse(START_DATE_SAMPLE_VALUE, DATE_TIME_FORMATTER);
    static final ZonedDateTime END_DATE_SAMPLE = ZonedDateTime.parse(END_DATE_SAMPLE_VALUE, DATE_TIME_FORMATTER);

    public static final Calendar SAMPLE_CALENDAR = CalendarUtil.parseIcs(
        """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//Example Corp//NONSGML Event//EN
            METHOD:REQUEST
            BEGIN:VEVENT
            UID:123456789@example.com
            DTSTAMP:20250318T120000Z
            DTSTART:%s
            DTEND:%s
            SUMMARY:Project Kickoff Meeting
            DESCRIPTION:Discuss project scope and deliverables.
            LOCATION:Conference Room A
            ORGANIZER:mailto:organizer@example.com
            ATTENDEE;CN=John Doe;RSVP=TRUE:mailto:johndoe@example.com
            ATTENDEE;CN=Jane Smith;RSVP=TRUE:mailto:janesmith@example.com
            SEQUENCE:2
            END:VEVENT
            END:VCALENDAR""".formatted(START_DATE_SAMPLE_VALUE, END_DATE_SAMPLE_VALUE).getBytes(StandardCharsets.UTF_8));

    @Nested
    class AddAttendeePatchTest {

        @Test
        void shouldNotLetTheDisplayNameInjectPropertiesInTheEvent() throws Exception {
            // Given a display name holding a lone CR followed by a property
            AddAttendeePatch patch = new AddAttendeePatch(new MailAddress("cedric@example.com"), Optional.of("Cedric\rX-INJECTED:1"), PartStat.NEEDS_ACTION);

            // When the attendee is added and the event written then read back
            Calendar updated = CalendarEventModifier.of(patch).apply(SAMPLE_CALENDAR);
            VEvent vEvent = CalendarUtil.parseIcs(updated.toString().getBytes(StandardCharsets.UTF_8))
                .<VEvent>getComponent(Component.VEVENT).orElseThrow();

            // Then the attendee keeps the whole display name and no property was injected
            Attendee attendee = vEvent.getAttendees().stream()
                .filter(candidate -> candidate.getCalAddress().toASCIIString().equals("mailto:cedric@example.com"))
                .findFirst()
                .orElseThrow();
            assertThat(attendee.<Cn>getParameter(Parameter.CN).map(Cn::getValue)).contains("Cedric X-INJECTED:1");
            assertThat(vEvent.getProperty("X-INJECTED")).isEmpty();
        }
    }

    @Nested
    class AttendeePartStatusPatchTest {

        @ParameterizedTest
        @ValueSource(strings = {"ACCEPTED", "DECLINED", "TENTATIVE"})
        void shouldUpdateAttendeePartStat(String partStatValue) {
            Calendar updatedCalendar = CalendarEventModifier.of(new AttendeePartStatusUpdatePatch("johndoe@example.com", new PartStat(partStatValue))).apply(SAMPLE_CALENDAR);

            assertThat(updatedCalendar.toString())
                .contains("ATTENDEE;CN=John Doe;RSVP=TRUE;PARTSTAT=" + partStatValue + ":mailto:johndoe@example.com");
        }

        @Test
        void shouldNotChangeOtherAttendeePartStat() {
            String attendee1 = "johndoe@example.com";
            String attendee2 = "janesmith@example.com";

            Calendar updated1 = CalendarEventModifier.of(new AttendeePartStatusUpdatePatch(attendee1, PartStat.ACCEPTED)).apply(SAMPLE_CALENDAR);

            Calendar updated2 = CalendarEventModifier.of(new AttendeePartStatusUpdatePatch(attendee2, PartStat.DECLINED)).apply(updated1);

            VEvent updatedVEvent = (VEvent) updated2.getComponent(VEvent.VEVENT).get();

            Optional<Attendee> found = updatedVEvent.getAttendees()
                .stream()
                .filter(a -> a.getCalAddress().toString().contains(attendee1))
                .findFirst();

            assertThat(found)
                .isPresent()
                .hasValueSatisfying(attendee -> assertThat(attendee.getParameter("PARTSTAT").get().getValue()).isEqualTo("ACCEPTED"));
        }

        @Test
        void shouldThrowIfPartStatUnchanged() {
            String attendee1 = "johndoe@example.com";

            Calendar updated1 = CalendarEventModifier.of(new AttendeePartStatusUpdatePatch(attendee1, PartStat.ACCEPTED)).apply(SAMPLE_CALENDAR);

            assertThatThrownBy(() -> CalendarEventModifier.of(new AttendeePartStatusUpdatePatch(attendee1, PartStat.ACCEPTED))
                .apply(updated1))
                .isInstanceOf(CalendarEventModifier.NoUpdateRequiredException.class);
        }

        @Test
        void shouldThrowIfAttendeeNotFound() {
            String nonExistingAttendee = UUID.randomUUID() + "@example.com";

            assertThatThrownBy(() ->
                CalendarEventModifier.of(new AttendeePartStatusUpdatePatch(nonExistingAttendee, PartStat.ACCEPTED)).apply(SAMPLE_CALENDAR))
                .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void shouldAllowChangingAttendeePartStat() {
            String attendee = "johndoe@example.com";

            Calendar updated1 = CalendarEventModifier.of(new AttendeePartStatusUpdatePatch(attendee, PartStat.ACCEPTED)).apply(SAMPLE_CALENDAR);

            Calendar updated2 = CalendarEventModifier.of(new AttendeePartStatusUpdatePatch(attendee, PartStat.DECLINED)).apply(updated1);

            VEvent updatedVEvent = (VEvent) updated2.getComponent(VEvent.VEVENT).get();

            Optional<Attendee> found = updatedVEvent.getAttendees()
                .stream()
                .filter(a -> a.getCalAddress().toString().contains(attendee))
                .findFirst();

            assertThat(found)
                .isPresent()
                .hasValueSatisfying(attendeeProp ->
                    assertThat(attendeeProp.getParameter("PARTSTAT").get().getValue()).isEqualTo("DECLINED"));
        }

        @Test
        void shouldOnlyUpdateFirstAttendeeLineWhenAddressIsDuplicated() {
            Calendar calendar = CalendarUtil.parseIcs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//Test//EN
                BEGIN:VEVENT
                UID:dup-attendee
                DTSTAMP:20251001T000000Z
                DTSTART:20251020T100000Z
                DURATION:PT1H
                SUMMARY:Meeting
                ORGANIZER:mailto:organizer@example.com
                ATTENDEE;PARTSTAT=ACCEPTED:mailto:organizer@example.com
                ATTENDEE;PARTSTAT=NEEDS-ACTION;CN=Bob:mailto:bob@example.com
                ATTENDEE;PARTSTAT=NEEDS-ACTION;ROLE=OPT-PARTICIPANT:mailto:bob@example.com
                END:VEVENT
                END:VCALENDAR
                """.replace("\n", "\r\n"));

            Calendar updated = CalendarEventModifier.of(new AttendeePartStatusUpdatePatch("bob@example.com", PartStat.DECLINED))
                .apply(calendar);

            VEvent updatedVEvent = (VEvent) updated.getComponent(VEvent.VEVENT).get();
            List<Attendee> attendees = updatedVEvent.getAttendees();

            assertThat(attendees.size()).isEqualTo(3);
            assertThat(attendees.get(1).getParameter("CN").get().getValue()).isEqualTo("Bob");
            assertThat(attendees.get(1).getParameter("PARTSTAT").get().getValue()).isEqualTo("DECLINED");
            assertThat(attendees.get(2).getParameter("ROLE").get().getValue()).isEqualTo("OPT-PARTICIPANT");
            assertThat(attendees.get(2).getParameter("PARTSTAT").get().getValue()).isEqualTo("NEEDS-ACTION");
        }

        @Test
        void shouldUpdateOrganizerAttendeeLineWithoutTouchingOrganizerNorOtherAttendees() {
            Calendar calendar = CalendarUtil.parseIcs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//Test//EN
                BEGIN:VEVENT
                UID:dup-attendee
                DTSTAMP:20251001T000000Z
                DTSTART:20251020T100000Z
                DURATION:PT1H
                SUMMARY:Meeting
                ORGANIZER;CN=Organizer:mailto:organizer@example.com
                ATTENDEE;PARTSTAT=ACCEPTED:mailto:organizer@example.com
                ATTENDEE;PARTSTAT=NEEDS-ACTION;CN=Bob:mailto:bob@example.com
                ATTENDEE;PARTSTAT=NEEDS-ACTION;ROLE=OPT-PARTICIPANT:mailto:bob@example.com
                END:VEVENT
                END:VCALENDAR
                """.replace("\n", "\r\n"));

            Calendar updated = CalendarEventModifier.of(new AttendeePartStatusUpdatePatch("organizer@example.com", PartStat.TENTATIVE))
                .apply(calendar);

            VEvent updatedVEvent = (VEvent) updated.getComponent(VEvent.VEVENT).get();
            List<Attendee> attendees = updatedVEvent.getAttendees();

            assertThat(attendees.size()).isEqualTo(3);
            assertThat(attendees.get(0).getCalAddress().toASCIIString()).isEqualTo("mailto:organizer@example.com");
            assertThat(attendees.get(0).getParameter("PARTSTAT").get().getValue()).isEqualTo("TENTATIVE");
            assertThat(attendees.get(1).getParameter("CN").get().getValue()).isEqualTo("Bob");
            assertThat(attendees.get(1).getParameter("PARTSTAT").get().getValue()).isEqualTo("NEEDS-ACTION");
            assertThat(attendees.get(2).getParameter("ROLE").get().getValue()).isEqualTo("OPT-PARTICIPANT");
            assertThat(attendees.get(2).getParameter("PARTSTAT").get().getValue()).isEqualTo("NEEDS-ACTION");
            assertThat(updatedVEvent.getOrganizer().getParameter("CN").get().getValue()).isEqualTo("Organizer");
            assertThat(updatedVEvent.getOrganizer().getCalAddress().toASCIIString()).isEqualTo("mailto:organizer@example.com");
        }

        static final Calendar RECURRING_CALENDAR = CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//Test//EN
            BEGIN:VEVENT
            UID:recurring
            DTSTAMP:20251001T000000Z
            RECURRENCE-ID:20251027T100000Z
            DTSTART:20251027T140000Z
            DURATION:PT1H
            SUMMARY:Weekly (moved once)
            ORGANIZER:mailto:organizer@example.com
            ATTENDEE;PARTSTAT=NEEDS-ACTION:mailto:bob@example.com
            SEQUENCE:2
            END:VEVENT
            BEGIN:VEVENT
            UID:recurring
            DTSTAMP:20251001T000000Z
            DTSTART:20251020T100000Z
            DURATION:PT1H
            RRULE:FREQ=WEEKLY
            SUMMARY:Weekly
            ORGANIZER:mailto:organizer@example.com
            ATTENDEE;PARTSTAT=NEEDS-ACTION:mailto:bob@example.com
            ATTENDEE;PARTSTAT=NEEDS-ACTION:mailto:alice@example.com
            SEQUENCE:1
            END:VEVENT
            BEGIN:VEVENT
            UID:recurring
            DTSTAMP:20251001T000000Z
            RECURRENCE-ID:20251103T100000Z
            DTSTART:20251103T100000Z
            DURATION:PT1H
            SUMMARY:Weekly (alice only)
            ORGANIZER:mailto:organizer@example.com
            ATTENDEE;PARTSTAT=NEEDS-ACTION:mailto:alice@example.com
            SEQUENCE:1
            END:VEVENT
            END:VCALENDAR
            """.replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8));

        private static List<VEvent> vEvents(Calendar calendar) {
            return calendar.getComponents(Component.VEVENT).stream()
                .map(VEvent.class::cast)
                .toList();
        }

        private static String partStat(VEvent vEvent, String attendeeEmail) {
            return vEvent.getAttendees().stream()
                .filter(attendee -> attendee.getCalAddress().toASCIIString().equals("mailto:" + attendeeEmail))
                .findFirst()
                .flatMap(attendee -> attendee.<PartStat>getParameter(Parameter.PARTSTAT))
                .map(PartStat::getValue)
                .orElseThrow();
        }

        @Test
        void shouldUpdateAttendeePartStatOfEveryVEventTheAttendeeIsInvitedTo() {
            Calendar updated = CalendarEventModifier.of(new AttendeePartStatusUpdatePatch("bob@example.com", PartStat.TENTATIVE))
                .apply(RECURRING_CALENDAR);

            List<VEvent> vEvents = vEvents(updated);
            assertThat(partStat(vEvents.get(0), "bob@example.com")).isEqualTo("TENTATIVE");
            assertThat(partStat(vEvents.get(1), "bob@example.com")).isEqualTo("TENTATIVE");
        }

        @Test
        void shouldBumpSequenceOfEveryUpdatedVEvent() {
            Calendar updated = CalendarEventModifier.of(new AttendeePartStatusUpdatePatch("bob@example.com", PartStat.TENTATIVE))
                .apply(RECURRING_CALENDAR);

            List<VEvent> vEvents = vEvents(updated);
            assertThat(vEvents.get(0).getSequence().getSequenceNo()).isEqualTo(3);
            assertThat(vEvents.get(1).getSequence().getSequenceNo()).isEqualTo(2);
        }

        @Test
        void shouldLeaveUntouchedTheVEventsTheAttendeeIsNotInvitedTo() {
            Calendar updated = CalendarEventModifier.of(new AttendeePartStatusUpdatePatch("bob@example.com", PartStat.TENTATIVE))
                .apply(RECURRING_CALENDAR);

            VEvent aliceOnlyOccurrence = vEvents(updated).get(2);
            assertThat(aliceOnlyOccurrence.getSequence().getSequenceNo()).isEqualTo(1);
            assertThat(partStat(aliceOnlyOccurrence, "alice@example.com")).isEqualTo("NEEDS-ACTION");
        }

        @Test
        void shouldOnlyBumpSequenceOfTheVEventsWhosePartStatChanged() {
            Calendar answeredOnce = CalendarEventModifier.of(new AttendeePartStatusUpdatePatch("bob@example.com", PartStat.TENTATIVE))
                .apply(RECURRING_CALENDAR);
            Calendar overrideAccepted = CalendarUtil.parseIcs(answeredOnce.toString()
                .replaceFirst("PARTSTAT=TENTATIVE", "PARTSTAT=ACCEPTED")
                .getBytes(StandardCharsets.UTF_8));

            Calendar updated = CalendarEventModifier.of(new AttendeePartStatusUpdatePatch("bob@example.com", PartStat.ACCEPTED))
                .apply(overrideAccepted);

            List<VEvent> vEvents = vEvents(updated);
            assertThat(vEvents.get(0).getSequence().getSequenceNo()).isEqualTo(3);
            assertThat(vEvents.get(1).getSequence().getSequenceNo()).isEqualTo(3);
            assertThat(partStat(vEvents.get(1), "bob@example.com")).isEqualTo("ACCEPTED");
        }

        @Test
        void shouldOnlyUpdateTheAnsweredOccurrenceWhenARecurrenceIdIsGiven() {
            Calendar updated = CalendarEventModifier.of(new AttendeePartStatusUpdatePatch("bob@example.com", PartStat.TENTATIVE,
                    Optional.of("20251027T100000Z")))
                .apply(RECURRING_CALENDAR);

            List<VEvent> vEvents = vEvents(updated);
            assertThat(partStat(vEvents.get(0), "bob@example.com")).isEqualTo("TENTATIVE");
            assertThat(vEvents.get(0).getSequence().getSequenceNo()).isEqualTo(3);
            assertThat(partStat(vEvents.get(1), "bob@example.com")).isEqualTo("NEEDS-ACTION");
            assertThat(vEvents.get(1).getSequence().getSequenceNo()).isEqualTo(1);
        }

        @Test
        void shouldThrowIfTheAnsweredOccurrenceIsNotOverridden() {
            assertThatThrownBy(() -> CalendarEventModifier.of(new AttendeePartStatusUpdatePatch("bob@example.com", PartStat.ACCEPTED,
                    Optional.of("20251110T100000Z")))
                .apply(RECURRING_CALENDAR))
                .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void shouldThrowIfTheAttendeeIsNotInvitedToTheAnsweredOccurrence() {
            assertThatThrownBy(() -> CalendarEventModifier.of(new AttendeePartStatusUpdatePatch("bob@example.com", PartStat.ACCEPTED,
                    Optional.of("20251103T100000Z")))
                .apply(RECURRING_CALENDAR))
                .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void shouldThrowIfAttendeeIsInvitedToNoVEvent() {
            assertThatThrownBy(() -> CalendarEventModifier.of(new AttendeePartStatusUpdatePatch("unknown@example.com", PartStat.ACCEPTED))
                .apply(RECURRING_CALENDAR))
                .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void shouldIncrementSequenceWhenChangingEvent() {
        String attendee = "johndoe@example.com";
        Calendar newCalendar = CalendarEventModifier.of(new AttendeePartStatusUpdatePatch(attendee, PartStat.ACCEPTED))
            .apply(SAMPLE_CALENDAR);

        VEvent parsedNewCalendar = (VEvent) newCalendar.getComponent(VEvent.VEVENT).get();

        assertThat(parsedNewCalendar.getSequence().getValue())
            .isEqualTo("3");
    }

    @Test
    void shouldAddSequenceDefaultWhenAbsentSEQUENCE() {
        Calendar absentSequenceCalendar = CalendarUtil.parseIcs((
            """
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//Example Corp//NONSGML Event//EN
                METHOD:REQUEST
                BEGIN:VEVENT
                UID:123456789@example.com
                DTSTAMP:20250318T120000Z
                DTSTART:%s
                DTEND:%s
                SUMMARY:Project Kickoff Meeting
                DESCRIPTION:Discuss project scope and deliverables.
                LOCATION:Conference Room A
                ORGANIZER:mailto:organizer@example.com
                ATTENDEE;CN=John Doe;RSVP=TRUE:mailto:johndoe@example.com
                ATTENDEE;CN=Jane Smith;RSVP=TRUE:mailto:janesmith@example.com
                END:VEVENT
                END:VCALENDAR
                """.formatted(START_DATE_SAMPLE_VALUE, END_DATE_SAMPLE_VALUE)).getBytes(StandardCharsets.UTF_8));

        String attendee = "johndoe@example.com";
        Calendar newCalendar = CalendarEventModifier.of(new AttendeePartStatusUpdatePatch(attendee, PartStat.ACCEPTED))
            .apply(absentSequenceCalendar);

        VEvent parsedNewCalendar = (VEvent) newCalendar.getComponent(VEvent.VEVENT).get();

        assertThat(parsedNewCalendar.getSequence().getValue())
            .isEqualTo("1");
    }

    @Test
    void shouldKeepOtherPropertiesWhenChangingEvent() {
        String attendee = "johndoe@example.com";
        Calendar newCalendar = CalendarEventModifier.of(new AttendeePartStatusUpdatePatch(attendee, PartStat.ACCEPTED))
            .apply(SAMPLE_CALENDAR);

        Function<String, String> filterFunction = input -> Arrays.stream(input.split("\r?\n"))
            .filter(line -> !line.startsWith("DTSTAMP:")
                && !line.startsWith("SEQUENCE:")
                && !line.startsWith("ATTENDEE;"))
            .collect(Collectors.joining("\n")).trim();

        assertThat(filterFunction.apply(SAMPLE_CALENDAR.toString()))
            .isEqualToNormalizingNewlines(filterFunction.apply(newCalendar.toString()));

        assertThat(newCalendar.toString())
            .contains("""
                    ATTENDEE;CN=John Doe;RSVP=TRUE;PARTSTAT=ACCEPTED:mailto:johndoe@example.com""".trim(),
                """
                    ATTENDEE;CN=Jane Smith;RSVP=TRUE:mailto:janesmith@example.com""".trim());
    }

    @Test
    void shouldThrowWhenNoVEventPresent() {
        Calendar noVEventCalendar = CalendarUtil.parseIcs("""
                BEGIN:VCALENDAR
                VERSION:2.0
                END:VCALENDAR
                """.stripIndent().getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> CalendarEventModifier
            .of(new AttendeePartStatusUpdatePatch("johndoe@example.com", PartStat.ACCEPTED))
            .apply(noVEventCalendar))
            .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void applyShouldSupportUnknownProperties() {
        Calendar calendar = CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//Example Corp//NONSGML Event//EN
            BEGIN:VEVENT
            UID:rsvp-1
            DTSTAMP:20251001T100000Z
            DTSTART:20251020T100000Z
            DURATION:PT1H
            FOOBAR:baz
            ORGANIZER:mailto:organizer@example.com
            ATTENDEE;PARTSTAT=NEEDS-ACTION:mailto:bob@example.com
            END:VEVENT
            END:VCALENDAR
            """);

        Calendar updated = CalendarEventModifier.of(new AttendeePartStatusUpdatePatch("bob@example.com", PartStat.ACCEPTED))
            .apply(calendar);

        assertThat(updated.toString()).contains("PARTSTAT=ACCEPTED", "FOOBAR:baz");
    }

    @Test
    void applyShouldNotModifyTheOriginalCalendarWhenItHasUnknownProperties() {
        Calendar calendar = CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//Example Corp//NONSGML Event//EN
            BEGIN:VEVENT
            UID:rsvp-1
            DTSTAMP:20251001T100000Z
            DTSTART:20251020T100000Z
            DURATION:PT1H
            FOOBAR:baz
            ORGANIZER:mailto:organizer@example.com
            ATTENDEE;PARTSTAT=NEEDS-ACTION:mailto:bob@example.com
            END:VEVENT
            END:VCALENDAR
            """);

        CalendarEventModifier.of(new AttendeePartStatusUpdatePatch("bob@example.com", PartStat.ACCEPTED))
            .apply(calendar);

        assertThat(calendar.toString()).contains("PARTSTAT=NEEDS-ACTION")
            .doesNotContain("PARTSTAT=ACCEPTED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"2.0"})
    void applyShouldSupportVersionPropertyInsideVEvent(String version) {
        Calendar updated = CalendarEventModifier.of(new AttendeePartStatusUpdatePatch("bob@example.com", PartStat.ACCEPTED))
            .apply(calendarWithVEventVersion(version));

        assertThat(updated.toString()).contains("PARTSTAT=ACCEPTED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.0;2.0", ";", "abc", ""})
    void applyShouldRejectInvalidVersionPropertyInsideVEventWithIllegalArgumentException(String version) {
        assertThatThrownBy(() -> CalendarEventModifier.of(new AttendeePartStatusUpdatePatch("bob@example.com", PartStat.ACCEPTED))
            .apply(calendarWithVEventVersion(version)))
            .isInstanceOf(IllegalArgumentException.class);
    }

    private static Calendar calendarWithVEventVersion(String version) {
        return CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//Example Corp//NONSGML Event//EN
            BEGIN:VEVENT
            UID:rsvp-1
            DTSTAMP:20251001T100000Z
            DTSTART:20251020T100000Z
            DURATION:PT1H
            VERSION:%s
            ORGANIZER:mailto:organizer@example.com
            ATTENDEE;PARTSTAT=NEEDS-ACTION:mailto:bob@example.com
            END:VEVENT
            END:VCALENDAR
            """.formatted(version));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "20251020T1000Europe/MadridT2H",
        "20252020T100000",
        "20251057T100000",
        "20251020T480000",
        "20251020T108000",
        "notadate"
    })
    void applyShouldRejectUnparsableDatesWithIllegalArgumentException(String dtStart) {
        Calendar calendar = CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:rec@example.com
            DTSTART;TZID=Europe/Paris:%s
            DURATION:PT1H
            ATTENDEE;PARTSTAT=NEEDS-ACTION:mailto:bob@example.com
            END:VEVENT
            END:VCALENDAR
            """.formatted(dtStart).getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> CalendarEventModifier
            .of(new AttendeePartStatusUpdatePatch("bob@example.com", PartStat.ACCEPTED))
            .apply(calendar))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldKeepBackslashesOfParameterValues() {
        Calendar calendar = CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//Sabre//Sabre VObject 4.2.2//EN
            BEGIN:VEVENT
            UID:rsvp-backslash@example.com
            DTSTAMP:20251001T080000Z
            DTSTART:20251020T100000Z
            DURATION:PT1H
            SUMMARY:Weekly
            ORGANIZER;CN=Org:mailto:organizer@example.com
            ATTENDEE;PARTSTAT=NEEDS-ACTION;CN=CORP\\Zoé Martin:mailto:zoe@example.com
            ATTENDEE;PARTSTAT=NEEDS-ACTION;ROLE=X-CHAIR\\:mailto:bob@example.com
            END:VEVENT
            END:VCALENDAR
            """.replace("\n", "\r\n"));

        Calendar updated = CalendarEventModifier.of(new AttendeePartStatusUpdatePatch("zoe@example.com", PartStat.DECLINED))
            .apply(calendar);
        Calendar updatedBob = CalendarEventModifier.of(new AttendeePartStatusUpdatePatch("bob@example.com", PartStat.ACCEPTED))
            .apply(updated);
        Calendar reread = CalendarUtil.parseIcs(updatedBob.toString());

        VEvent event = (VEvent) reread.getComponent(Component.VEVENT).get();
        Attendee zoe = attendee(event, "mailto:zoe@example.com");
        Attendee bob = attendee(event, "mailto:bob@example.com");

        assertThat(zoe.getParameter(Parameter.CN).get().getValue()).isEqualTo("CORP\\Zoé Martin");
        assertThat(zoe.getParameter(Parameter.PARTSTAT).get().getValue()).isEqualTo("DECLINED");
        assertThat(bob.getParameter(Parameter.ROLE).get().getValue()).isEqualTo("X-CHAIR\\");
        assertThat(bob.getParameter(Parameter.PARTSTAT).get().getValue()).isEqualTo("ACCEPTED");
    }

    private static Attendee attendee(VEvent event, String calAddress) {
        return event.getAttendees().stream()
            .filter(attendee -> attendee.getCalAddress().toASCIIString().equals(calAddress))
            .findFirst()
            .get();
    }
}
