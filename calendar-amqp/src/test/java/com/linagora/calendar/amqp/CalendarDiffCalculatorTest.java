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

package com.linagora.calendar.amqp;

import static net.javacrumbs.jsonunit.assertj.JsonAssertions.assertThatJson;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.time.temporal.Temporal;
import java.util.List;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.linagora.calendar.amqp.CalendarDiffCalculator.EventDiff;
import com.linagora.calendar.amqp.CalendarDiffCalculator.StringPropertyChange;
import com.linagora.calendar.api.CalendarUtil;
import com.linagora.calendar.storage.event.EventParseUtils;

import net.fortuna.ical4j.model.Calendar;
import net.fortuna.ical4j.model.Component;
import net.fortuna.ical4j.model.Period;
import net.fortuna.ical4j.model.Property;
import net.fortuna.ical4j.model.component.VEvent;
import net.fortuna.ical4j.model.property.RecurrenceId;

class CalendarDiffCalculatorTest {

    private static final String RECIPIENT = "bob@example.com";

    private static Calendar parse(String ics) {
        return CalendarUtil.parseIcs(ics);
    }

    private static Calendar parseWithUnparsableRecurrenceIds(String ics) {
        Calendar calendar = parse(ics);
        calendar.getComponents(Component.VEVENT).stream()
            .map(VEvent.class::cast)
            .filter(vevent -> vevent.getProperty(Property.RECURRENCE_ID).isPresent())
            .forEach(vevent -> vevent.replace(unparsableRecurrenceId()));
        return calendar;
    }

    // Whether ical4j parses an invalid RECURRENCE-ID eagerly or lazily depends on the environment:
    // simulate the lazy parsing failure deterministically.
    private static RecurrenceId<Instant> unparsableRecurrenceId() {
        return new RecurrenceId<>(Instant.parse("2026-04-08T10:00:00Z")) {
            @Override
            public String getValue() {
                throw new DateTimeParseException("Text '00' could not be parsed at index 0", "00", 0);
            }
        };
    }

    @Nested
    class RecurringRequestUpdate {

        private static final String UTC_SERIES_ACROSS_DST = """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//Test//Test//EN
            METHOD:REQUEST
            BEGIN:VEVENT
            UID:weekly-dst@test
            DTSTART:20261013T120000Z
            DTEND:20261013T130000Z
            RRULE:FREQ=WEEKLY;COUNT=3;BYDAY=TU
            SUMMARY:Weekly meeting
            ORGANIZER:mailto:alice@example.com
            ATTENDEE:mailto:bob@example.com
            END:VEVENT
            END:VCALENDAR
            """;

        private static final String PARIS_SERIES_ACROSS_DST = UTC_SERIES_ACROSS_DST
            .replace("DTSTART:20261013T120000Z", "DTSTART;TZID=Europe/Paris:20261013T140000")
            .replace("DTEND:20261013T130000Z", "DTEND;TZID=Europe/Paris:20261013T150000");

        @Test
        void timezoneChangeShiftsFutureOccurrencesAfterDaylightSavingEnds() {
            assertThat(occurrenceStartInstants(parse(UTC_SERIES_ACROSS_DST)))
                .containsExactly(
                    Instant.parse("2026-10-13T12:00:00Z"),
                    Instant.parse("2026-10-20T12:00:00Z"),
                    Instant.parse("2026-10-27T12:00:00Z"));
            assertThat(occurrenceStartInstants(parse(PARIS_SERIES_ACROSS_DST)))
                .containsExactly(
                    Instant.parse("2026-10-13T12:00:00Z"),
                    Instant.parse("2026-10-20T12:00:00Z"),
                    Instant.parse("2026-10-27T13:00:00Z"));
        }

        @Test
        void calculateShouldNotifyMasterWhenTimezoneChangeShiftsFutureOccurrences() {
            List<EventDiff> diffs = CalendarDiffCalculator.calculate(
                RECIPIENT, parse(PARIS_SERIES_ACROSS_DST), parse(UTC_SERIES_ACROSS_DST));

            assertThat(diffs)
                .as("The series shifts by one hour after Paris ends daylight saving time on 2026-10-25")
                .singleElement()
                .satisfies(diff -> assertThat(diff.vevent().getRecurrenceId()).isNull());
        }

        private static List<Instant> occurrenceStartInstants(Calendar calendar) {
            Period<Instant> window = new Period<>(
                Instant.parse("2026-10-13T00:00:00Z"), Instant.parse("2026-11-01T00:00:00Z"));
            return EventParseUtils.getFirstEvent(calendar).<Temporal>calculateRecurrenceSet(window).stream()
                .map(period -> EventParseUtils.temporalToZonedDateTime(period.getStart()).orElseThrow().toInstant())
                .sorted()
                .toList();
        }

        private static final String MASTER_AND_EXCEPTION_OLD = """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//Test//Test//EN
            METHOD:REQUEST
            
            BEGIN:VEVENT
            UID:uid-recur@test
            DTSTART:20260401T100000Z
            DTEND:20260401T110000Z
            RRULE:FREQ=WEEKLY
            SUMMARY:Weekly sync
            SEQUENCE:1
            ATTENDEE:mailto:bob@example.com
            ORGANIZER:mailto:alice@example.com
            END:VEVENT
            
            BEGIN:VEVENT
            UID:uid-recur@test
            RECURRENCE-ID:20260408T100000Z
            DTSTART:20260408T120000Z
            DTEND:20260408T130000Z
            SUMMARY:Weekly sync (moved)
            SEQUENCE:1
            ATTENDEE:mailto:bob@example.com
            ORGANIZER:mailto:alice@example.com
            END:VEVENT
            
            END:VCALENDAR
            """;

        @Test
        void unchangedRecurringUpdateReturnsNoDiff() {
            List<EventDiff> diffs = CalendarDiffCalculator.calculate(
                RECIPIENT, parse(MASTER_AND_EXCEPTION_OLD), parse(MASTER_AND_EXCEPTION_OLD));

            assertThat(diffs).isEmpty();
        }

        @Test
        void unparsableRecurrenceIdShouldBeSkipped() {
            String newIcs = MASTER_AND_EXCEPTION_OLD.replace("SUMMARY:Weekly sync (moved)", "SUMMARY:Weekly sync (renamed)");

            List<EventDiff> diffs = CalendarDiffCalculator.calculate(RECIPIENT,
                parseWithUnparsableRecurrenceIds(newIcs), parseWithUnparsableRecurrenceIds(MASTER_AND_EXCEPTION_OLD));

            assertThat(diffs).isEmpty();
        }

        @Test
        void overrideWithEmptyRecurrenceIdShouldBeSkipped() {
            Calendar calendar = parse("""
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:e1
                DTSTART:20350925T090000Z
                RRULE:FREQ=DAILY;COUNT=3
                ORGANIZER:mailto:alice@example.com
                ATTENDEE:mailto:bob@example.com
                END:VEVENT
                BEGIN:VEVENT
                UID:e1
                RECURRENCE-ID;TZID=Europe/Paris:
                DTSTART:20350926T090000Z
                ATTENDEE:mailto:bob@example.com
                END:VEVENT
                END:VCALENDAR
                """);

            assertThat(CalendarDiffCalculator.calculate(RECIPIENT, calendar, calendar)).isEmpty();
        }

        @Test
        void unparsableRecurrenceIdShouldNotShadowTheMaster() {
            String exceptionFirstOld = """
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//Test//Test//EN
                BEGIN:VEVENT
                UID:uid-recur@test
                RECURRENCE-ID:20260408T100000Z
                DTSTART:20260408T120000Z
                DTEND:20260408T130000Z
                SUMMARY:Weekly sync (moved)
                ATTENDEE:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                BEGIN:VEVENT
                UID:uid-recur@test
                DTSTART:20260401T100000Z
                DTEND:20260401T110000Z
                RRULE:FREQ=WEEKLY
                SUMMARY:Weekly sync
                ATTENDEE:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                END:VCALENDAR
                """;
            String newIcs = exceptionFirstOld.replace("SUMMARY:Weekly sync\n", "SUMMARY:Weekly sync (renamed)\n");

            List<EventDiff> diffs = CalendarDiffCalculator.calculate(RECIPIENT,
                parseWithUnparsableRecurrenceIds(newIcs), parseWithUnparsableRecurrenceIds(exceptionFirstOld));

            assertThat(diffs).singleElement()
                .satisfies(diff -> {
                    assertThat(diff.vevent().getRecurrenceId()).isNull();
                    assertThat(diff.vevent().getProperty(Property.SUMMARY).map(Property::getValue)).contains("Weekly sync (renamed)");
                });
        }

        @Test
        void singleEventBecomingRecurringShouldBeANewEvent() {
            String singleOld = """
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//Test//Test//EN
                BEGIN:VEVENT
                UID:uid-recur@test
                DTSTART:20260401T100000Z
                DTEND:20260401T110000Z
                SUMMARY:Weekly sync
                SEQUENCE:1
                ATTENDEE:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                END:VCALENDAR
                """;
            String recurringNew = singleOld
                .replace("SEQUENCE:1", "SEQUENCE:2")
                .replace("SUMMARY:Weekly sync", "SUMMARY:Weekly sync\nRRULE:FREQ=WEEKLY");

            List<EventDiff> diffs = CalendarDiffCalculator.calculate(RECIPIENT, parse(recurringNew), parse(singleOld));

            assertThat(diffs).singleElement()
                .satisfies(diff -> {
                    assertThat(diff.isNewEvent()).isTrue();
                    assertThat(diff.changes()).isEmpty();
                    assertThat(diff.vevent().getProperty(Property.RRULE)).isPresent();
                });
        }

        @Test
        void recurrenceRuleOnlyChangeShouldBeANewEventForTheMasterOnly() {
            String newIcs = MASTER_AND_EXCEPTION_OLD.replace("RRULE:FREQ=WEEKLY", "RRULE:FREQ=DAILY");

            List<EventDiff> diffs = CalendarDiffCalculator.calculate(RECIPIENT, parse(newIcs), parse(MASTER_AND_EXCEPTION_OLD));

            assertThat(diffs).singleElement()
                .satisfies(diff -> {
                    assertThat(diff.isNewEvent()).isTrue();
                    assertThat(diff.vevent().getRecurrenceId()).isNull();
                    assertThat(diff.vevent().getProperty(Property.RRULE).map(Property::getValue)).contains("FREQ=DAILY");
                });
        }

        @Test
        void changedExceptionReturnsOneDiffWithSummaryChange() {
            String newIcs = """
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//Test//Test//EN
                METHOD:REQUEST
                
                BEGIN:VEVENT
                UID:uid-recur@test
                DTSTART:20260401T100000Z
                DTEND:20260401T110000Z
                RRULE:FREQ=WEEKLY
                SUMMARY:Weekly sync
                SEQUENCE:1
                ATTENDEE:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                
                BEGIN:VEVENT
                UID:uid-recur@test
                RECURRENCE-ID:20260408T100000Z
                DTSTART:20260408T120000Z
                DTEND:20260408T130000Z
                SUMMARY:Weekly sync UPDATED
                SEQUENCE:2
                ATTENDEE:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                
                END:VCALENDAR
                """;

            List<EventDiff> eventDiffs = CalendarDiffCalculator.calculate(
                RECIPIENT, parse(newIcs), parse(MASTER_AND_EXCEPTION_OLD));

            assertThat(eventDiffs).hasSize(1);
            EventDiff eventDiff = eventDiffs.getFirst();
            StringPropertyChange summaryChange = (StringPropertyChange) eventDiff.changes().orElseThrow().getFirst();

            assertSoftly(softly -> {
                softly.assertThat(eventDiff.isNewEvent()).isFalse();
                softly.assertThat(summaryChange.propertyName()).isEqualTo(Property.SUMMARY);
                softly.assertThat(summaryChange.previous()).isEqualTo("Weekly sync (moved)");
                softly.assertThat(summaryChange.current()).isEqualTo("Weekly sync UPDATED");
                softly.assertThat(eventDiff.vevent().toString())
                    .isEqualToIgnoringNewLines("""
                        BEGIN:VEVENT
                        UID:uid-recur@test
                        RECURRENCE-ID:20260408T100000Z
                        DTSTART:20260408T120000Z
                        DTEND:20260408T130000Z
                        SUMMARY:Weekly sync UPDATED
                        SEQUENCE:2
                        ATTENDEE:mailto:bob@example.com
                        ORGANIZER:mailto:alice@example.com
                        END:VEVENT""".trim());
            });
        }

        @Test
        void changedMasterAndExceptionReturnsTwoDiffs() {
            String newIcs = """
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//Test//Test//EN
                METHOD:REQUEST
                
                BEGIN:VEVENT
                UID:uid-recur@test
                DTSTART:20260401T100000Z
                DTEND:20260401T110000Z
                RRULE:FREQ=WEEKLY
                SUMMARY:Weekly sync UPDATED
                SEQUENCE:2
                ATTENDEE:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                
                BEGIN:VEVENT
                UID:uid-recur@test
                RECURRENCE-ID:20260408T100000Z
                DTSTART:20260408T120000Z
                DTEND:20260408T130000Z
                SUMMARY:Weekly sync (moved) UPDATED
                SEQUENCE:2
                ATTENDEE:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                
                END:VCALENDAR
                """;

            List<EventDiff> diffs = CalendarDiffCalculator.calculate(
                RECIPIENT, parse(newIcs), parse(MASTER_AND_EXCEPTION_OLD));

            assertThat(diffs).hasSize(2)
                .allSatisfy(diff -> {
                    assertThat(diff.isNewEvent()).isFalse();
                    assertThat(diff.changes()).isPresent();
                });
        }

        @Test
        void newExceptionComparedAgainstMasterStillProducesDiff() {
            String oldIcs = """
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//Test//Test//EN
                METHOD:REQUEST
                BEGIN:VEVENT
                UID:uid-recur2@test
                DTSTART:20260401T100000Z
                DTEND:20260401T110000Z
                RRULE:FREQ=WEEKLY
                SUMMARY:Weekly sync
                SEQUENCE:1
                ATTENDEE:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                END:VCALENDAR
                """;
            String newIcs = """
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//Test//Test//EN
                METHOD:REQUEST
                
                BEGIN:VEVENT
                UID:uid-recur2@test
                DTSTART:20260401T100000Z
                DTEND:20260401T110000Z
                RRULE:FREQ=WEEKLY
                SUMMARY:Weekly sync
                SEQUENCE:1
                ATTENDEE:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                
                BEGIN:VEVENT
                UID:uid-recur2@test
                RECURRENCE-ID:20260408T100000Z
                DTSTART:20260409T100000Z
                DTEND:20260409T110000Z
                SUMMARY:Weekly sync (moved to Wednesday)
                SEQUENCE:1
                ATTENDEE:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                END:VCALENDAR
                """;

            List<EventDiff> diffs = CalendarDiffCalculator.calculate(
                RECIPIENT, parse(newIcs), parse(oldIcs));

            assertThat(diffs).singleElement()
                .satisfies(diff -> {
                    assertThat(diff.isNewEvent()).isFalse();
                    assertThat(diff.changes()).isPresent();
                });
        }

        @Test
        void invalidRecurrenceIdShouldNotFail() {
            // RRULE is weekly on Tuesday. DTSTART is set to a Tuesday (2035-09-25),
            String oldIcs = """
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//Test//Test//EN
                METHOD:REQUEST
                BEGIN:VEVENT
                UID:uid-recur-invalid@test
                DTSTART;TZID=Europe/Paris:20350925T090000
                DTEND;TZID=Europe/Paris:20350925T100000
                RRULE:FREQ=WEEKLY;BYDAY=TU
                SUMMARY:Weekly sync
                ATTENDEE:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                END:VCALENDAR
                """;

            // The override RECURRENCE-ID is intentionally set to Wednesday (2035-09-26),
            // which is NOT generated by RRULE:FREQ=WEEKLY;BYDAY=TU.
            String newIcs = """
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//Test//Test//EN
                METHOD:REQUEST
                BEGIN:VEVENT
                UID:uid-recur-invalid@test
                DTSTART;TZID=Europe/Paris:20350925T090000
                DTEND;TZID=Europe/Paris:20350925T100000
                RRULE:FREQ=WEEKLY;BYDAY=TU
                SUMMARY:Weekly sync
                ATTENDEE:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                BEGIN:VEVENT
                UID:uid-recur-invalid@test
                RECURRENCE-ID;TZID=Europe/Paris:20350926T090000
                DTSTART;TZID=Europe/Paris:20350926T110000
                DTEND;TZID=Europe/Paris:20350926T120000
                SUMMARY:Weekly sync moved
                ATTENDEE:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                END:VCALENDAR
                """;

            List<EventDiff> diffs = CalendarDiffCalculator.calculate(RECIPIENT, parse(newIcs), parse(oldIcs));

            assertThat(diffs).singleElement()
                .satisfies(diff -> {
                    assertThat(diff.isNewEvent()).isFalse();
                    assertThat(diff.changes()).isPresent();
                });
        }

        private static final String MASTER_WITH_OVERRIDE = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:uid-recur-unparsable@test
            DTSTART:20350925T090000Z
            DTEND:20350925T100000Z
            RRULE:FREQ=WEEKLY
            SUMMARY:Weekly sync
            ORGANIZER:mailto:alice@example.com
            ATTENDEE;PARTSTAT=NEEDS-ACTION:mailto:bob@example.com
            END:VEVENT
            BEGIN:VEVENT
            UID:uid-recur-unparsable@test
            RECURRENCE-ID:20350926T090000Z
            DTSTART:20350926T110000Z
            DTEND:20350926T120000Z
            SUMMARY:Weekly sync moved
            ORGANIZER:mailto:alice@example.com
            ATTENDEE;PARTSTAT=NEEDS-ACTION:mailto:bob@example.com
            END:VEVENT
            END:VCALENDAR
            """;

        private static final String MASTER_ONLY = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:uid-recur-unparsable@test
            DTSTART:20350925T090000Z
            DTEND:20350925T100000Z
            RRULE:FREQ=WEEKLY
            SUMMARY:Weekly sync
            ORGANIZER:mailto:alice@example.com
            ATTENDEE;PARTSTAT=NEEDS-ACTION:mailto:bob@example.com
            END:VEVENT
            END:VCALENDAR
            """;

        static class UnparsableRecurrenceId extends RecurrenceId<Temporal> {
            UnparsableRecurrenceId(String value) {
                super(value);
            }

            @Override
            public Temporal getDate() {
                throw new DateTimeParseException("Unparsable RECURRENCE-ID", "mailto:john@example.com", 0);
            }
        }

        private static Calendar withUnparsableOverrideRecurrenceId(Calendar calendar) {
            VEvent override = calendar.<VEvent>getComponents(Component.VEVENT).getLast();
            override.remove(override.getRecurrenceId());
            override.add(new UnparsableRecurrenceId("20350926T090000Z"));
            return calendar;
        }

        @Test
        void droppedOverrideWithUnparsableRecurrenceIdShouldBeIgnored() {
            Calendar oldCalendar = withUnparsableOverrideRecurrenceId(parse(MASTER_WITH_OVERRIDE));
            Calendar newCalendar = parse(MASTER_ONLY);

            assertThat(CalendarDiffCalculator.calculate(RECIPIENT, newCalendar, oldCalendar)).isEmpty();
        }

        @Test
        void newOverrideWithUnparsableRecurrenceIdShouldBeDiffedAgainstMaster() {
            Calendar oldCalendar = parse(MASTER_ONLY);
            Calendar newCalendar = withUnparsableOverrideRecurrenceId(parse(MASTER_WITH_OVERRIDE));

            List<EventDiff> diffs = CalendarDiffCalculator.calculate(RECIPIENT, newCalendar, oldCalendar);

            assertThat(diffs).singleElement()
                .satisfies(diff -> assertThat(diff.serializeChanges().orElseThrow().toString()).contains("summary"));
        }

        @Test
        void recurringOverrideShouldUseOccurrenceAsPreviousDateTime() {
            // Given: A recurring DAILY event (COUNT=3) without existing override in the old calendar
            String oldIcs = """
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//Test//Test//EN
                METHOD:REQUEST
                BEGIN:VEVENT
                UID:uid-recur-daily@test
                DTSTART:20260401T100000Z
                DTEND:20260401T110000Z
                RRULE:FREQ=DAILY;COUNT=3
                SUMMARY:Daily standup
                SEQUENCE:1
                ATTENDEE:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                END:VCALENDAR
                """;
            // When: A new override occurrence is added on day 2 with a shifted DTSTART/DTEND
            String newIcs = """
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//Test//Test//EN
                METHOD:REQUEST
                
                BEGIN:VEVENT
                UID:uid-recur-daily@test
                DTSTART:20260401T100000Z
                DTEND:20260401T110000Z
                RRULE:FREQ=DAILY;COUNT=3
                SUMMARY:Daily standup
                SEQUENCE:1
                ATTENDEE:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                
                BEGIN:VEVENT
                UID:uid-recur-daily@test
                RECURRENCE-ID:20260402T100000Z
                DTSTART:20260402T150000Z
                DTEND:20260402T160000Z
                SUMMARY:Daily standup
                SEQUENCE:2
                ATTENDEE:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                END:VCALENDAR
                """;

            List<EventDiff> diffs = CalendarDiffCalculator.calculate(
                RECIPIENT, parse(newIcs), parse(oldIcs));

            // Then: The diff computes `previous` from the day-2 master occurrence, not from day-1 master DTSTART/DTEND
            assertThat(diffs).singleElement()
                .satisfies(diff -> {
                    assertThat(diff.isNewEvent()).isFalse();
                    assertThatJson(diff.serializeChanges().orElseThrow().toString())
                        .isEqualTo("""
                            {
                                "dtstart": {
                                    "previous": {
                                        "isAllDay": false,
                                        "date": "2026-04-02 10:00:00.000000",
                                        "timezone_type": 3,
                                        "timezone": "Z"
                                    },
                                    "current": {
                                        "isAllDay": false,
                                        "date": "2026-04-02 15:00:00.000000",
                                        "timezone_type": 3,
                                        "timezone": "Z"
                                    }
                                },
                                "dtend": {
                                    "previous": {
                                        "isAllDay": false,
                                        "date": "2026-04-02 11:00:00.000000",
                                        "timezone_type": 3,
                                        "timezone": "Z"
                                    },
                                    "current": {
                                        "isAllDay": false,
                                        "date": "2026-04-02 16:00:00.000000",
                                        "timezone_type": 3,
                                        "timezone": "Z"
                                    }
                                }
                            }""");
                });
        }

        @Test
        void existingRecurringOverrideDateTimeUpdateShouldUsePreviousOverrideDateTime() {
            // Given: A recurring DAILY event (COUNT=3) with an existing override occurrence on day 2
            String oldIcs = """
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//Test//Test//EN
                METHOD:REQUEST
                BEGIN:VEVENT
                UID:uid-recur-daily-update@test
                DTSTART:20260401T100000Z
                DTEND:20260401T110000Z
                RRULE:FREQ=DAILY;COUNT=3
                SUMMARY:Daily standup
                SEQUENCE:1
                ATTENDEE:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                BEGIN:VEVENT
                UID:uid-recur-daily-update@test
                RECURRENCE-ID:20260402T100000Z
                DTSTART:20260402T150000Z
                DTEND:20260402T160000Z
                SUMMARY:Daily standup
                SEQUENCE:2
                ATTENDEE:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                END:VCALENDAR
                """;
            // When: The same override occurrence is updated with a new DTSTART/DTEND
            String newIcs = """
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//Test//Test//EN
                METHOD:REQUEST
                BEGIN:VEVENT
                UID:uid-recur-daily-update@test
                DTSTART:20260401T100000Z
                DTEND:20260401T110000Z
                RRULE:FREQ=DAILY;COUNT=3
                SUMMARY:Daily standup
                SEQUENCE:1
                ATTENDEE:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                BEGIN:VEVENT
                UID:uid-recur-daily-update@test
                RECURRENCE-ID:20260402T100000Z
                DTSTART:20260402T170000Z
                DTEND:20260402T180000Z
                SUMMARY:Daily standup
                SEQUENCE:3
                ATTENDEE:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                END:VCALENDAR
                """;

            List<EventDiff> diffs = CalendarDiffCalculator.calculate(
                RECIPIENT, parse(newIcs), parse(oldIcs));

            // Then: The diff uses the previous override datetime as `previous`, not the master occurrence datetime
            assertThat(diffs).singleElement()
                .satisfies(diff -> {
                    assertThat(diff.isNewEvent()).isFalse();
                    assertThatJson(diff.serializeChanges().orElseThrow().toString())
                        .isEqualTo("""
                            {
                                "dtstart": {
                                    "previous": {
                                        "isAllDay": false,
                                        "date": "2026-04-02 15:00:00.000000",
                                        "timezone_type": 3,
                                        "timezone": "Z"
                                    },
                                    "current": {
                                        "isAllDay": false,
                                        "date": "2026-04-02 17:00:00.000000",
                                        "timezone_type": 3,
                                        "timezone": "Z"
                                    }
                                },
                                "dtend": {
                                    "previous": {
                                        "isAllDay": false,
                                        "date": "2026-04-02 16:00:00.000000",
                                        "timezone_type": 3,
                                        "timezone": "Z"
                                    },
                                    "current": {
                                        "isAllDay": false,
                                        "date": "2026-04-02 18:00:00.000000",
                                        "timezone_type": 3,
                                        "timezone": "Z"
                                    }
                                }
                            }""");
                });
        }

        @Test
        void newExceptionWithRecipientOnlyInExceptionMarksIsNewEvent() {
            String oldIcs = """
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//Test//Test//EN
                METHOD:REQUEST
                BEGIN:VEVENT
                UID:uid-recur3@test
                DTSTART:20260401T100000Z
                DTEND:20260401T110000Z
                RRULE:FREQ=WEEKLY
                SUMMARY:Private weekly
                SEQUENCE:1
                ATTENDEE:mailto:charlie@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                END:VCALENDAR
                """;
            String newIcs = """
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//Test//Test//EN
                METHOD:REQUEST
                
                BEGIN:VEVENT
                UID:uid-recur3@test
                DTSTART:20260401T100000Z
                DTEND:20260401T110000Z
                RRULE:FREQ=WEEKLY
                SUMMARY:Private weekly
                SEQUENCE:1
                ATTENDEE:mailto:charlie@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                
                BEGIN:VEVENT
                UID:uid-recur3@test
                RECURRENCE-ID:20260408T100000Z
                DTSTART:20260408T100000Z
                DTEND:20260408T110000Z
                SUMMARY:Private weekly
                SEQUENCE:1
                ATTENDEE:mailto:charlie@example.com
                ATTENDEE:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                
                END:VCALENDAR
                """;

            List<EventDiff> diffs = CalendarDiffCalculator.calculate(
                RECIPIENT, parse(newIcs), parse(oldIcs));

            assertThat(diffs).singleElement()
                .satisfies(diff -> assertThat(diff.isNewEvent()).isTrue());
        }

        @Test
        void dateTimeChangeInExceptionKeepsExpectedMetadata() {
            String oldIcs = """
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//Test//Test//EN
                METHOD:REQUEST
                
                BEGIN:VEVENT
                UID:uid-recur4@test
                DTSTART:20260401T100000Z
                DTEND:20260401T110000Z
                RRULE:FREQ=WEEKLY
                SUMMARY:Weekly sync
                ATTENDEE:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                
                BEGIN:VEVENT
                UID:uid-recur4@test
                RECURRENCE-ID:20260408T100000Z
                DTSTART:20260408T120000Z
                DTEND:20260408T130000Z
                SUMMARY:Weekly sync
                ATTENDEE:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                END:VCALENDAR
                """;
            String newIcs = """
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//Test//Test//EN
                METHOD:REQUEST
                
                BEGIN:VEVENT
                UID:uid-recur4@test
                DTSTART:20260401T100000Z
                DTEND:20260401T110000Z
                RRULE:FREQ=WEEKLY
                SUMMARY:Weekly sync
                ATTENDEE:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                
                BEGIN:VEVENT
                UID:uid-recur4@test
                RECURRENCE-ID:20260408T100000Z
                DTSTART:20260408T140000Z
                DTEND:20260408T150000Z
                SUMMARY:Weekly sync
                ATTENDEE:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                END:VCALENDAR
                """;

            List<EventDiff> diffs = CalendarDiffCalculator.calculate(
                RECIPIENT, parse(newIcs), parse(oldIcs));

            assertThat(diffs).singleElement()
                .satisfies(diff ->
                    assertThatJson(diff.serializeChanges().orElseThrow().toString())
                        .isEqualTo("""
                            {
                                "dtstart": {
                                    "previous": {
                                        "isAllDay": false,
                                        "date": "2026-04-08 12:00:00.000000",
                                        "timezone_type": 3,
                                        "timezone": "Z"
                                    },
                                    "current": {
                                        "isAllDay": false,
                                        "date": "2026-04-08 14:00:00.000000",
                                        "timezone_type": 3,
                                        "timezone": "Z"
                                    }
                                },
                                "dtend": {
                                    "previous": {
                                        "isAllDay": false,
                                        "date": "2026-04-08 13:00:00.000000",
                                        "timezone_type": 3,
                                        "timezone": "Z"
                                    },
                                    "current": {
                                        "isAllDay": false,
                                        "date": "2026-04-08 15:00:00.000000",
                                        "timezone_type": 3,
                                        "timezone": "Z"
                                    }
                                }
                            }"""));
        }

        private static final String OLD_UTC = """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//Linagora//Twake-Calendar//EN
            BEGIN:VEVENT
            UID:event-uid@test
            DTSTART:20261013T120000Z
            DTEND:20261013T130000Z
            RRULE:FREQ=WEEKLY;BYDAY=TU
            SUMMARY:Weekly meeting
            ORGANIZER:mailto:alice@example.com
            ATTENDEE:mailto:bob@example.com
            END:VEVENT
            BEGIN:VEVENT
            UID:event-uid@test
            RECURRENCE-ID:20261020T120000Z
            DTSTART:20261020T130000Z
            DTEND:20261020T140000Z
            SUMMARY:Weekly meeting moved
            ORGANIZER:mailto:alice@example.com
            ATTENDEE:mailto:bob@example.com
            END:VEVENT
            END:VCALENDAR
            """;

        private static final String NEW_PARIS = """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//Linagora//Twake-Calendar//EN
            BEGIN:VEVENT
            UID:event-uid@test
            DTSTART:20261013T120000Z
            DTEND:20261013T130000Z
            RRULE:FREQ=WEEKLY;BYDAY=TU
            SUMMARY:Weekly meeting
            ORGANIZER:mailto:alice@example.com
            ATTENDEE:mailto:bob@example.com
            END:VEVENT
            BEGIN:VEVENT
            UID:event-uid@test
            RECURRENCE-ID;TZID=Europe/Paris:20261020T140000
            DTSTART;TZID=Europe/Paris:20261020T160000
            DTEND;TZID=Europe/Paris:20261020T170000
            SUMMARY:Weekly meeting moved
            ORGANIZER:mailto:alice@example.com
            ATTENDEE:mailto:bob@example.com
            END:VEVENT
            END:VCALENDAR
            """;

        @Test
        void calculateShouldNotifyAnOverrideOnceWhenItsRecurrenceIdChangesForm() {
            List<EventDiff> diffs = CalendarDiffCalculator.calculate(RECIPIENT, parse(NEW_PARIS), parse(OLD_UTC));

            assertThat(diffs)
                .filteredOn(diff -> diff.vevent().getRecurrenceId() != null)
                .singleElement()
                .satisfies(diff -> assertThat(diff.isNewEvent()).isFalse());
        }

        @Test
        void calculateShouldNotNotifyTheUnchangedMasterWhenAnOverrideRecurrenceIdChangesForm() {
            List<EventDiff> diffs = CalendarDiffCalculator.calculate(RECIPIENT, parse(NEW_PARIS), parse(OLD_UTC));

            assertThat(diffs)
                .filteredOn(diff -> diff.vevent().getRecurrenceId() == null)
                .isEmpty();
        }

        @Test
        void calculateShouldNotNotifyWhenOnlyTheOverrideTimezoneRepresentationChanges() {
            String sameInstantsInParis = NEW_PARIS
                .replace("DTSTART;TZID=Europe/Paris:20261020T160000", "DTSTART;TZID=Europe/Paris:20261020T150000")
                .replace("DTEND;TZID=Europe/Paris:20261020T170000", "DTEND;TZID=Europe/Paris:20261020T160000");

            List<EventDiff> diffs = CalendarDiffCalculator.calculate(RECIPIENT, parse(sameInstantsInParis), parse(OLD_UTC));

            assertThat(diffs).isEmpty();
        }
    }

    @Nested
    class SingleEventDiff {

        private static final String BASE_ICS = """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//Test//Test//EN
            METHOD:REQUEST
            BEGIN:VEVENT
            UID:uid-single@test
            DTSTART:20260401T100000Z
            DTEND:20260401T110000Z
            SUMMARY:Team meeting
            LOCATION:Room A
            DESCRIPTION:Discuss roadmap
            ATTENDEE:mailto:bob@example.com
            ORGANIZER:mailto:alice@example.com
            END:VEVENT
            END:VCALENDAR
            """;

        @Test
        void recipientNotAttendingReturnsNoDiff() {
            String ics = """
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//Test//Test//EN
                METHOD:REQUEST
                BEGIN:VEVENT
                UID:uid-single@test
                DTSTART:20260401T100000Z
                DTEND:20260401T110000Z
                SUMMARY:Team meeting
                ATTENDEE:mailto:charlie@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                END:VCALENDAR
                """;

            List<EventDiff> diffs = CalendarDiffCalculator.calculate(
                RECIPIENT, parse(ics), parse(ics));

            assertThat(diffs).isEmpty();
        }

        @Test
        void alarmOnlyUpdateReturnsNoDiff() {
            String newIcs = """
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//Test//Test//EN
                METHOD:REQUEST
                BEGIN:VEVENT
                UID:uid-single@test
                DTSTART:20260401T100000Z
                DTEND:20260401T110000Z
                SUMMARY:Team meeting
                LOCATION:Room A
                DESCRIPTION:Discuss roadmap
                ATTENDEE:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                BEGIN:VALARM
                ACTION:DISPLAY
                DESCRIPTION:Reminder
                TRIGGER:-PT10M
                END:VALARM
                END:VEVENT
                END:VCALENDAR
                """;

            List<EventDiff> diffs = CalendarDiffCalculator.calculate(
                RECIPIENT, parse(newIcs), parse(BASE_ICS));

            assertThat(diffs).isEmpty();
        }

        @Test
        void newRecipientAddedMarksIsNewEvent() {
            String oldIcs = """
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//Test//Test//EN
                METHOD:REQUEST
                BEGIN:VEVENT
                UID:uid-single@test
                DTSTART:20260401T100000Z
                DTEND:20260401T110000Z
                SUMMARY:Team meeting
                ATTENDEE:mailto:charlie@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                END:VCALENDAR
                """;

            List<EventDiff> diffs = CalendarDiffCalculator.calculate(
                RECIPIENT, parse(BASE_ICS), parse(oldIcs));

            assertThat(diffs).singleElement()
                .satisfies(diff -> assertThat(diff.isNewEvent()).isTrue());
        }

        @Test
        void summaryChangeReturnsDiff() {
            String newIcs = """
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//Test//Test//EN
                METHOD:REQUEST
                BEGIN:VEVENT
                UID:uid-single@test
                DTSTART:20260401T100000Z
                DTEND:20260401T110000Z
                SUMMARY:Team meeting UPDATED
                LOCATION:Room A
                DESCRIPTION:Discuss roadmap
                ATTENDEE:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                END:VCALENDAR
                """;

            List<EventDiff> diffs = CalendarDiffCalculator.calculate(
                RECIPIENT, parse(newIcs), parse(BASE_ICS));

            assertThat(diffs).singleElement()
                .satisfies(diff -> {
                    assertThat(diff.isNewEvent()).isFalse();
                    assertThatJson(diff.serializeChanges().orElseThrow().toString())
                        .isEqualTo("""
                            {
                                "summary": {
                                    "previous": "Team meeting",
                                    "current": "Team meeting UPDATED"
                                }
                            }""");
                });
        }

        @Test
        void locationChangeReturnsDiff() {
            String newIcs = """
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//Test//Test//EN
                METHOD:REQUEST
                BEGIN:VEVENT
                UID:uid-single@test
                DTSTART:20260401T100000Z
                DTEND:20260401T110000Z
                SUMMARY:Team meeting
                LOCATION:Room B
                DESCRIPTION:Discuss roadmap
                ATTENDEE:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                END:VCALENDAR
                """;

            List<EventDiff> diffs = CalendarDiffCalculator.calculate(
                RECIPIENT, parse(newIcs), parse(BASE_ICS));

            assertThat(diffs).singleElement()
                .satisfies(diff -> {
                    assertThat(diff.isNewEvent()).isFalse();
                    assertThatJson(diff.serializeChanges().orElseThrow().toString())
                        .isEqualTo("""
                            {
                                "location": {
                                    "previous": "Room A",
                                    "current": "Room B"
                                }
                            }""");
                });
        }

        @Test
        void dtendChangeReturnsDiff() {
            String newIcs = """
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//Test//Test//EN
                METHOD:REQUEST
                BEGIN:VEVENT
                UID:uid-single@test
                DTSTART:20260401T100000Z
                DTEND:20260401T120000Z
                SUMMARY:Team meeting
                LOCATION:Room A
                DESCRIPTION:Discuss roadmap
                ATTENDEE:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                END:VCALENDAR
                """;

            List<EventDiff> diffs = CalendarDiffCalculator.calculate(
                RECIPIENT, parse(newIcs), parse(BASE_ICS));

            assertThat(diffs).singleElement()
                .satisfies(diff -> {
                    assertThat(diff.isNewEvent()).isFalse();
                    assertThatJson(diff.serializeChanges().orElseThrow().toString())
                        .isEqualTo("""
                            {
                                "dtend": {
                                    "previous": {
                                        "isAllDay": false,
                                        "date": "2026-04-01 11:00:00.000000",
                                        "timezone_type": 3,
                                        "timezone": "Z"
                                    },
                                    "current": {
                                        "isAllDay": false,
                                        "date": "2026-04-01 12:00:00.000000",
                                        "timezone_type": 3,
                                        "timezone": "Z"
                                    }
                                }
                            }""");
                });
        }
    }

    @Nested
    class OrganizerAcceptedTransition {

        @Test
        void organizerTransitionFromNeedsActionToAcceptedReturnsDiff() {
            String oldIcs = """
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//Test//Test//EN
                METHOD:REQUEST
                BEGIN:VEVENT
                UID:uid-organizer@test
                DTSTART:20260401T100000Z
                DTEND:20260401T110000Z
                SUMMARY:Team meeting
                ATTENDEE;PARTSTAT=NEEDS-ACTION:mailto:alice@example.com
                ATTENDEE;PARTSTAT=ACCEPTED:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                END:VCALENDAR
                """;
            String newIcs = """
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//Test//Test//EN
                METHOD:REQUEST
                BEGIN:VEVENT
                UID:uid-organizer@test
                DTSTART:20260401T100000Z
                DTEND:20260401T110000Z
                SUMMARY:Team meeting
                ATTENDEE;PARTSTAT=ACCEPTED:mailto:alice@example.com
                ATTENDEE;PARTSTAT=ACCEPTED:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                END:VEVENT
                END:VCALENDAR
                """;

            List<EventDiff> diffs = CalendarDiffCalculator.calculate(
                RECIPIENT, parse(newIcs), parse(oldIcs));

            assertThat(diffs).singleElement()
                .satisfies(diff -> {
                    assertThat(diff.isNewEvent()).isFalse();
                    assertThat(diff.serializeChanges()).isEmpty();
                });
        }
    }

    @Nested
    class OrganizerDeclinedBookingTransition {

        private String ics(String organizerPartStat, String publiclyCreated) {
            return """
                BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//Test//Test//EN
                METHOD:REQUEST
                BEGIN:VEVENT
                UID:uid-declined-booking@test
                DTSTART:20260401T100000Z
                DTEND:20260401T110000Z
                SUMMARY:Booked slot
                ATTENDEE;PARTSTAT={organizerPartStat};ROLE=CHAIR:mailto:alice@example.com
                ATTENDEE;PARTSTAT=ACCEPTED:mailto:bob@example.com
                ORGANIZER:mailto:alice@example.com
                {publiclyCreated}
                END:VEVENT
                END:VCALENDAR
                """.replace("{organizerPartStat}", organizerPartStat)
                .replace("{publiclyCreated}", publiclyCreated);
        }

        @ParameterizedTest
        @ValueSource(strings = {"ACCEPTED", "NEEDS-ACTION", "TENTATIVE"})
        void organizerDecliningBookingReturnsDiffEvenWithoutOtherChanges(String organizerPartStat) {
            List<EventDiff> diffs = CalendarDiffCalculator.calculate(RECIPIENT,
                parse(ics("DECLINED", "X-PUBLICLY-CREATED:true")),
                parse(ics(organizerPartStat, "X-PUBLICLY-CREATED:true")));

            assertThat(diffs).singleElement()
                .satisfies(diff -> {
                    assertThat(diff.isNewEvent()).isFalse();
                    assertThat(diff.serializeChanges()).isEmpty();
                });
        }

        @Test
        void organizerDecliningOrdinaryMeetingReturnsNoDiff() {
            List<EventDiff> diffs = CalendarDiffCalculator.calculate(RECIPIENT,
                parse(ics("DECLINED", "DESCRIPTION:Not a booking")),
                parse(ics("NEEDS-ACTION", "DESCRIPTION:Not a booking")));

            assertThat(diffs).isEmpty();
        }

        @Test
        void alreadyDeclinedBookingReturnsNoDiff() {
            List<EventDiff> diffs = CalendarDiffCalculator.calculate(RECIPIENT,
                parse(ics("DECLINED", "X-PUBLICLY-CREATED:true")),
                parse(ics("DECLINED", "X-PUBLICLY-CREATED:true")));

            assertThat(diffs).isEmpty();
        }

        @Test
        void duplicatedDeclinedOrganizerAttendeeAfterTheFirstOneReturnsNoDiff() {
            String newIcs = ics("ACCEPTED", "X-PUBLICLY-CREATED:true")
                .replace("ORGANIZER:", "ATTENDEE;PARTSTAT=DECLINED:mailto:alice@example.com\nORGANIZER:");

            List<EventDiff> diffs = CalendarDiffCalculator.calculate(RECIPIENT,
                parse(newIcs),
                parse(ics("ACCEPTED", "X-PUBLICLY-CREATED:true")));

            assertThat(diffs).isEmpty();
        }
    }

    @Test
    void calculateShouldReturnNothingForAnUnchangedEventWithDuplicatedOrganizerAttendee() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:event-uid@test
            DTSTART:20260401T103000Z
            DTEND:20260401T113000Z
            SUMMARY:Sprint sync
            ORGANIZER;CN=Bob:mailto:bob@example.com
            ATTENDEE;PARTSTAT=NEEDS-ACTION:mailto:bob@example.com
            ATTENDEE;PARTSTAT=ACCEPTED:mailto:bob@example.com
            ATTENDEE;PARTSTAT=NEEDS-ACTION;CN=Alice:mailto:alice@example.com
            END:VEVENT
            END:VCALENDAR
            """;

        assertThat(CalendarDiffCalculator.calculate("alice@example.com", parse(ics), parse(ics)))
            .isEmpty();
    }

    @Test
    void calculateShouldNotFailWhenOrganizerIsAbsent() {
        // organizerAcceptedTransition is evaluated for any update the recipient attends:
        // a missing ORGANIZER must not crash the diff computation.
        String oldIcs = """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//Test//Test//EN
            METHOD:REQUEST
            BEGIN:VEVENT
            UID:uid-no-organizer@test
            DTSTART:20260401T100000Z
            DTEND:20260401T110000Z
            SUMMARY:Old summary
            SEQUENCE:1
            ATTENDEE:mailto:bob@example.com
            END:VEVENT
            END:VCALENDAR
            """;
        String newIcs = """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//Test//Test//EN
            METHOD:REQUEST
            BEGIN:VEVENT
            UID:uid-no-organizer@test
            DTSTART:20260401T100000Z
            DTEND:20260401T110000Z
            SUMMARY:New summary
            SEQUENCE:2
            ATTENDEE:mailto:bob@example.com
            END:VEVENT
            END:VCALENDAR
            """;

        List<EventDiff> diffs = CalendarDiffCalculator.calculate(RECIPIENT, parse(newIcs), parse(oldIcs));

        assertThat(diffs).singleElement()
            .satisfies(diff -> assertThat(diff.serializeChanges().orElseThrow().toString()).contains("summary"));
    }

    @Test
    void calculateShouldNotTreatASimilarAddressAsTheRecipient() {
        String template = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:event-1
            DTSTART:20350925T090000Z
            DTEND:20350925T100000Z
            SUMMARY:%s
            ORGANIZER:mailto:alice@example.com
            ATTENDEE;PARTSTAT=NEEDS-ACTION:mailto:bigjohn@example.com
            ATTENDEE;PARTSTAT=NEEDS-ACTION:mailto:john@example.com.other.org
            END:VEVENT
            END:VCALENDAR
            """;

        assertThat(CalendarDiffCalculator.calculate("john@example.com",
            parse(template.formatted("New title")), parse(template.formatted("Old title"))))
            .isEmpty();
    }

    @Test
    void calculateShouldMatchTheRecipientCaseInsensitively() {
        String template = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:event-1
            DTSTART:20350925T090000Z
            DTEND:20350925T100000Z
            SUMMARY:%s
            ORGANIZER:mailto:alice@example.com
            ATTENDEE;PARTSTAT=NEEDS-ACTION:MAILTO:John@Example.com
            END:VEVENT
            END:VCALENDAR
            """;

        assertThat(CalendarDiffCalculator.calculate("john@example.com",
            parse(template.formatted("New title")), parse(template.formatted("Old title"))))
            .hasSize(1);
    }

    @Test
    void calculateShouldHandleAPreviousVersionWithoutMaster() {
        String oldIcs = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:series-1
            RECURRENCE-ID:20350925T090000Z
            DTSTART:20350925T090000Z
            DTEND:20350925T100000Z
            ORGANIZER:mailto:alice@example.com
            ATTENDEE;PARTSTAT=ACCEPTED:mailto:alice@example.com
            ATTENDEE;PARTSTAT=NEEDS-ACTION:mailto:bob@example.com
            END:VEVENT
            END:VCALENDAR
            """;
        String newIcs = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:series-1
            RECURRENCE-ID:20350925T090000Z
            DTSTART:20350925T090000Z
            DTEND:20350925T100000Z
            ORGANIZER:mailto:alice@example.com
            ATTENDEE;PARTSTAT=ACCEPTED:mailto:alice@example.com
            ATTENDEE;PARTSTAT=NEEDS-ACTION:mailto:bob@example.com
            END:VEVENT
            BEGIN:VEVENT
            UID:series-1
            RECURRENCE-ID:20351002T090000Z
            DTSTART:20351002T090000Z
            DTEND:20351002T100000Z
            ORGANIZER:mailto:alice@example.com
            ATTENDEE;PARTSTAT=ACCEPTED:mailto:alice@example.com
            ATTENDEE;PARTSTAT=NEEDS-ACTION:mailto:bob@example.com
            END:VEVENT
            END:VCALENDAR
            """;

        List<EventDiff> diffs = CalendarDiffCalculator.calculate(RECIPIENT, parse(newIcs), parse(oldIcs));

        assertThat(diffs).singleElement()
            .satisfies(diff -> assertThat(diff.isNewEvent()).isTrue());
    }

    @Test
    void dateTimeChangesShouldReportTheTzidOfAnEmbeddedVTimezone() {
        // Given: an event whose time zone comes from an embedded VTIMEZONE, which ical4j reads as a zone
        // with a generated id
        String oldIcs = """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//Test//Test//EN
            METHOD:REQUEST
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
            UID:uid-embedded-vtimezone@test
            DTSTART;TZID=Asia/Ho_Chi_Minh:20260411T100000
            DTEND;TZID=Asia/Ho_Chi_Minh:20260411T110000
            SUMMARY:Sprint planning
            SEQUENCE:1
            ATTENDEE:mailto:bob@example.com
            ORGANIZER:mailto:alice@example.com
            END:VEVENT
            END:VCALENDAR
            """;
        String newIcs = """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//Test//Test//EN
            METHOD:REQUEST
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
            UID:uid-embedded-vtimezone@test
            DTSTART;TZID=Asia/Ho_Chi_Minh:20260411T150000
            DTEND;TZID=Asia/Ho_Chi_Minh:20260411T160000
            SUMMARY:Sprint planning
            SEQUENCE:1
            ATTENDEE:mailto:bob@example.com
            ORGANIZER:mailto:alice@example.com
            END:VEVENT
            END:VCALENDAR
            """;

        List<EventDiff> diffs = CalendarDiffCalculator.calculate(RECIPIENT, parse(newIcs), parse(oldIcs));

        // Then: the changes name the zone by its TZID, not by the ical4j generated id
        assertThat(diffs).singleElement()
            .satisfies(diff -> assertThatJson(diff.serializeChanges().orElseThrow().toString())
                .isEqualTo("""
                    {
                        "dtstart": {
                            "previous": {"isAllDay": false, "date": "2026-04-11 10:00:00.000000", "timezone_type": 3, "timezone": "Asia/Ho_Chi_Minh"},
                            "current": {"isAllDay": false, "date": "2026-04-11 15:00:00.000000", "timezone_type": 3, "timezone": "Asia/Ho_Chi_Minh"}
                        },
                        "dtend": {
                            "previous": {"isAllDay": false, "date": "2026-04-11 11:00:00.000000", "timezone_type": 3, "timezone": "Asia/Ho_Chi_Minh"},
                            "current": {"isAllDay": false, "date": "2026-04-11 16:00:00.000000", "timezone_type": 3, "timezone": "Asia/Ho_Chi_Minh"}
                        }
                    }"""));
    }

    @Nested
    class OccurrencesWithoutPreviousOverride {
        private static final String VERSION = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:series
            DTSTART;TZID=Europe/Paris:20260401T100000
            DURATION:PT1H
            RRULE:FREQ=DAILY;COUNT=5
            EXDATE;TZID=Europe/Paris:20260404T100000
            SUMMARY:Standup
            LOCATION:Room 1
            X-CUSTOM:value
            ORGANIZER:mailto:alice@example.com
            ATTENDEE;PARTSTAT=%s:mailto:alice@example.com
            ATTENDEE:mailto:%s
            BEGIN:VALARM
            ACTION:DISPLAY
            TRIGGER:-PT10M
            END:VALARM
            END:VEVENT
            %sEND:VCALENDAR
            """;

        private static String override(String recurrenceId, String organizerPartStat, String attendee, String summary) {
            return """
                BEGIN:VEVENT
                UID:series
                RECURRENCE-ID;TZID=Europe/Paris:%s
                DTSTART;TZID=Europe/Paris:%s
                DURATION:PT1H
                SUMMARY:%s
                LOCATION:Room 1
                ORGANIZER:mailto:alice@example.com
                ATTENDEE;PARTSTAT=%s:mailto:alice@example.com
                ATTENDEE:mailto:%s
                END:VEVENT
                """.formatted(recurrenceId, recurrenceId, summary, organizerPartStat, attendee);
        }

        @Test
        void shouldBeComparedToTheOccurrencesOfTheMaster() {
            String overrides = override("20260402T100000", "ACCEPTED", RECIPIENT, "Renamed")
                + override("20260403T100000", "ACCEPTED", RECIPIENT, "Standup")
                + override("20260404T100000", "ACCEPTED", RECIPIENT, "Excluded before");

            List<EventDiff> diffs = CalendarDiffCalculator.calculate(RECIPIENT,
                parse(VERSION.formatted("ACCEPTED", RECIPIENT, overrides)), parse(VERSION.formatted("ACCEPTED", RECIPIENT, "")));

            assertSoftly(softly -> {
                softly.assertThat(diffs).extracting(EventDiff::isNewEvent).containsOnly(false);
                softly.assertThat(diffs).extracting(diff -> EventParseUtils.getRecurrenceId(diff.vevent()).orElseThrow())
                    .containsExactly("20260402T100000", "20260403T100000", "20260404T100000");
                softly.assertThat(diffs).extracting(diff -> diff.serializeChanges().map(changes -> String.join(",", changes.propertyStream().map(java.util.Map.Entry::getKey).toList())).orElse(""))
                    // An excluded date is no occurrence of the master: the override is compared to the master itself
                    .containsExactly("summary", "", "summary,dtstart,dtend");
            });
        }

        @Test
        void shouldBeNewWhenTheRecipientWasNotAttendingTheMaster() {
            String overrides = override("20260402T100000", "ACCEPTED", RECIPIENT, "Standup");

            assertThat(CalendarDiffCalculator.calculate(RECIPIENT,
                parse(VERSION.formatted("ACCEPTED", "carol@example.com", overrides)), parse(VERSION.formatted("ACCEPTED", "carol@example.com", ""))))
                .singleElement()
                .satisfies(diff -> assertThat(diff.isNewEvent()).isTrue());
        }

        @Test
        void shouldBeNotifiedWhenTheRecipientWasAttendingTheMasterOnly() {
            String overrides = override("20260402T100000", "ACCEPTED", "carol@example.com", "Standup");

            assertThat(CalendarDiffCalculator.calculate(RECIPIENT,
                parse(VERSION.formatted("ACCEPTED", RECIPIENT, overrides)), parse(VERSION.formatted("ACCEPTED", RECIPIENT, ""))))
                .singleElement()
                .satisfies(diff -> assertThat(diff.isNewEvent()).isFalse());
        }
    }
}
