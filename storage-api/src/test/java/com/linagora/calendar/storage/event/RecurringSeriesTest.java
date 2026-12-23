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
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.Temporal;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.linagora.calendar.api.CalendarUtil;

import net.fortuna.ical4j.model.Component;
import net.fortuna.ical4j.model.component.VEvent;

class RecurringSeriesTest {
    private static final Instant FIRST = Instant.parse("2026-04-01T08:00:00Z");
    private static final Instant SECOND = Instant.parse("2026-04-02T08:00:00Z");
    private static final Instant LAST = Instant.parse("2026-04-30T08:00:00Z");
    private static final Instant AFTER_LAST = Instant.parse("2026-05-01T08:00:00Z");

    @Test
    void shouldStopAtCountWhateverTheOrderOfTheLookups() {
        RecurringSeries series = series("RRULE:FREQ=DAILY;COUNT=30");

        assertThat(start(series, SECOND)).isEqualTo(SECOND);
        assertNotAnOccurrence(series, AFTER_LAST);
        assertThat(start(series, LAST)).isEqualTo(LAST);
        assertThat(start(series, FIRST)).isEqualTo(FIRST);
        assertNotAnOccurrence(series, AFTER_LAST);
    }

    @Test
    void shouldCountOnlyTheOccurrencesFromTheStart() {
        // The Monday and Tuesday of the first week precede DTSTART, a Wednesday
        RecurringSeries series = series("RRULE:FREQ=WEEKLY;BYDAY=MO,TU,WE;COUNT=3");

        assertNotAnOccurrence(series, Instant.parse("2026-03-31T08:00:00Z"));
        assertThat(start(series, Instant.parse("2026-04-07T08:00:00Z"))).isEqualTo(Instant.parse("2026-04-07T08:00:00Z"));
        assertNotAnOccurrence(series, Instant.parse("2026-04-08T08:00:00Z"));
    }

    @Test
    void shouldStopExclusionRuleAtItsCount() {
        RecurringSeries series = series("RRULE:FREQ=DAILY;COUNT=30\nEXRULE:FREQ=DAILY;COUNT=2");

        assertNotAnOccurrence(series, FIRST);
        assertThat(start(series, LAST)).isEqualTo(LAST);
        assertNotAnOccurrence(series, SECOND);
        assertThat(start(series, Instant.parse("2026-04-03T08:00:00Z"))).isEqualTo(Instant.parse("2026-04-03T08:00:00Z"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "EXDATE:20260402T080000Z",
        "EXDATE;TZID=Europe/Paris:20260402T100000",
        "EXDATE;TZID=America/New_York:20260402T040000",
        "EXDATE:20260420T080000Z,20260402T080000Z",
        "EXDATE:20260420T080000Z\nEXDATE:20260402T080000Z"})
    void shouldRefuseExcludedDateInAnyForm(String exDate) {
        RecurringSeries series = series("RRULE:FREQ=DAILY;COUNT=30\n" + exDate);

        assertThat(start(series, FIRST)).isEqualTo(FIRST);
        assertNotAnOccurrence(series, SECOND);
        assertThat(start(series, LAST)).isEqualTo(LAST);
    }

    @Test
    void shouldFindRecurrenceDatesFarFromEachOther() {
        RecurringSeries series = series("RDATE:20270105T090000Z,20260402T080000Z");

        assertThat(start(series, Instant.parse("2027-01-05T09:00:00Z"))).isEqualTo(Instant.parse("2027-01-05T09:00:00Z"));
        assertThat(start(series, SECOND)).isEqualTo(SECOND);
        assertNotAnOccurrence(series, AFTER_LAST);
    }

    /**
     * As ical4j, which cannot add the hour of the event to a date.
     */
    @Test
    void shouldRefuseAnyDateWhenARecurrenceDateCannotLastAsTheEvent() {
        RecurringSeries series = series("RRULE:FREQ=DAILY;COUNT=30\nRDATE;VALUE=DATE:20280105");

        assertNotAnOccurrence(series, FIRST);
        assertNotAnOccurrence(series, FIRST);
    }

    @Test
    void shouldFindRecurrenceDateTimeOfAllDaySeries() {
        RecurringSeries series = RecurringSeries.of(event("DTSTART;VALUE=DATE:20260401\nDURATION:PT1H\nRRULE:FREQ=DAILY;COUNT=2\nRDATE:20260410T080000Z"));
        Instant recurrenceDate = Instant.parse("2026-04-10T08:00:00Z");

        assertThat(start(series, recurrenceDate)).isEqualTo(recurrenceDate);
    }

    /**
     * ical4j expands these days to the ones of the whole month: the COUNT then covers several weeks.
     */
    @Test
    void shouldFindOccurrencesOfHourlyRuleOnDaysOfAMonth() {
        RecurringSeries series = RecurringSeries.of(event("DTSTART:20260321T080000Z\nRRULE:FREQ=HOURLY;COUNT=4;BYDAY=TU;BYMONTH=4"));

        Stream.of("2026-04-07T00:00:00Z", "2026-04-14T00:00:00Z", "2026-04-21T00:00:00Z", "2026-04-28T00:00:00Z")
            .map(Instant::parse)
            .forEach(occurrence -> assertThat(start(series, occurrence)).isEqualTo(occurrence));
    }

    @Test
    void shouldSupportDates() {
        RecurringSeries series = RecurringSeries.of(event("DTSTART;VALUE=DATE:20260401\nRRULE:FREQ=DAILY;COUNT=30\nEXDATE;VALUE=DATE:20260402"));

        assertThat(series.occurrenceAt(LocalDate.of(2026, 4, 30)).getStart()).isEqualTo(LocalDate.of(2026, 4, 30));
        assertNotAnOccurrence(series, LocalDate.of(2026, 4, 2));
        assertNotAnOccurrence(series, LocalDate.of(2026, 5, 1));
    }

    /**
     * Without its COUNT, ical4j would skip to the date: too far from the start for the int it counts the periods with, it
     * would never get there.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        DTSTART:19900101T000000Z                          | RRULE:FREQ=SECONDLY;COUNT=2                                | 2030-01-01T00:00:00Z
        DTSTART:19900101T000000Z                          | RRULE:FREQ=SECONDLY;INTERVAL=5;COUNT=2                     | 2030-01-01T00:00:00Z
        DTSTART:00010101T000000Z                          | RRULE:FREQ=MINUTELY;COUNT=2                                | 2100-01-01T00:00:00Z
        DTSTART:19900101T000000Z                          | RRULE:FREQ=YEARLY;COUNT=2\\nEXRULE:FREQ=SECONDLY;COUNT=2 | 2030-01-01T00:00:00Z
        DTSTART:19900101T000000Z\\nDTEND:19600101T000000Z | RRULE:FREQ=SECONDLY;COUNT=2                                | 2030-01-01T00:00:00Z
        """)
    void shouldRefuseADateFarPastTheLastOccurrence(String dates, String rules, Instant recurrenceDate) {
        RecurringSeries series = RecurringSeries.of(event((dates + "\n" + rules).replace("\\n", "\n")));

        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> assertNotAnOccurrence(series, recurrenceDate));
    }

    @Test
    void instancesShouldNotShareTheirProperties() {
        RecurringSeries series = series("RRULE:FREQ=DAILY;COUNT=30\nSUMMARY:Standup");
        series.createInstance(FIRST).getSummary().setValue("Changed");

        assertThat(series.createInstance(SECOND).getSummary().getValue()).isEqualTo("Standup");
    }

    private static Instant start(RecurringSeries series, Temporal recurrenceDate) {
        return EventParseUtils.parseTimeAsInstant(series.createInstance(recurrenceDate).getDateTimeStart()).orElseThrow();
    }

    private static void assertNotAnOccurrence(RecurringSeries series, Temporal recurrenceDate) {
        assertThatThrownBy(() -> series.createInstance(recurrenceDate))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("Cannot calculateRecurrenceSet");
    }

    private static RecurringSeries series(String recurrence) {
        return RecurringSeries.of(event("DTSTART;TZID=Europe/Paris:20260401T100000\nDTEND;TZID=Europe/Paris:20260401T110000\n" + recurrence));
    }

    private static VEvent event(String properties) {
        return (VEvent) CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:series@test
            %s
            END:VEVENT
            END:VCALENDAR
            """.formatted(properties)).getComponent(Component.VEVENT).orElseThrow();
    }
}
