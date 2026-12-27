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

package com.linagora.calendar.dav.importer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.linagora.calendar.api.CalendarUtil;
import com.linagora.calendar.storage.event.EventParseUtils;

import net.fortuna.ical4j.model.Calendar;
import net.fortuna.ical4j.model.Component;
import net.fortuna.ical4j.model.Parameter;
import net.fortuna.ical4j.model.Property;
import net.fortuna.ical4j.model.component.VEvent;


class EventToImportTest {
    @Test
    void parseShouldNotFailTheFileOnAnEventItCannotRender() {
        byte[] ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:good-event
            DTSTART:20260601T100000Z
            END:VEVENT
            BEGIN:VEVENT
            UID:bad-event
            DTSTART;TZID=Europe/Paris:
            END:VEVENT
            END:VCALENDAR
            """.replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8);

        assertThat(EventToImport.parse(ics)).extracting(EventToImport::uid).containsExactlyInAnyOrder("good-event", "bad-event");
    }


    @Test
    void parseShouldSupportUnknownProperties() {
        byte[] ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:event-1
            DTSTART:20251020T100000Z
            MSUMARY:All day
            END:VEVENT
            END:VCALENDAR
            """.getBytes(StandardCharsets.UTF_8);

        assertThat(EventToImport.parse(ics))
            .singleElement()
            .satisfies(event -> assertThat(new String(event.ics(), StandardCharsets.UTF_8)).contains("MSUMARY:All day"));
    }

    @Test
    void parseShouldSplitEventsByUid() {
        byte[] ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:event-1
            DTSTART:20251020T100000Z
            MSUMARY:All day
            END:VEVENT
            BEGIN:VEVENT
            UID:event-2
            DTSTART:20251021T100000Z
            SUMMARY:Other
            END:VEVENT
            END:VCALENDAR
            """.getBytes(StandardCharsets.UTF_8);

        assertThat(EventToImport.parse(ics))
            .hasSize(2)
            .allSatisfy(event -> assertThat(new String(event.ics(), StandardCharsets.UTF_8))
                .contains("UID:" + event.uid())
                .containsOnlyOnce("BEGIN:VEVENT"));
    }

    @Test
    void importedIcsShouldParseBackAParameterHoldingALoneQuote() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//test//EN
            BEGIN:VEVENT
            UID:lone-quote
            DTSTAMP:20260101T000000Z
            DTSTART:20260102T090000Z
            ATTACH;VALUE=URI;X-EXTRA="^'":CID:part1@example.org
            END:VEVENT
            END:VCALENDAR
            """.replace("\n", "\r\n");
        EventToImport event = EventToImport.parse(ics.getBytes(StandardCharsets.UTF_8)).getFirst();

        Calendar readBack = CalendarUtil.parseIcs(event.ics());

        assertThat(readBack.<VEvent>getComponent(Component.VEVENT).orElseThrow().getProperty(Property.ATTACH).orElseThrow()
            .getParameter("X-EXTRA").orElseThrow().getValue())
            .isEqualTo("\"");
    }

    @Test
    void importedIcsShouldParseBackAParameterStartingWithAnEqualsSign() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//test//EN
            BEGIN:VEVENT
            UID:equals-name
            DTSTAMP:20260101T000000Z
            DTSTART:20260102T090000Z
            ATTACH;VALUE=URI;FILENAME="=":https://drive.example.org/public?sharecode=1
            END:VEVENT
            END:VCALENDAR
            """.replace("\n", "\r\n");
        EventToImport event = EventToImport.parse(ics.getBytes(StandardCharsets.UTF_8)).getFirst();

        Property attach = CalendarUtil.parseIcs(event.ics()).<VEvent>getComponent(Component.VEVENT).orElseThrow()
            .getProperty(Property.ATTACH).orElseThrow();

        assertSoftly(softly -> {
            softly.assertThat(attach.getValue()).isEqualTo("https://drive.example.org/public?sharecode=1");
            softly.assertThat(attach.getParameter("FILENAME").orElseThrow().getValue()).isEqualTo("=");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"a/b/c", "//x", "/", "E/"})
    void importedIcsShouldKeepAnFmtTypeAsWritten(String fmtType) {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//test//EN
            BEGIN:VEVENT
            UID:fmttype
            DTSTAMP:20260101T000000Z
            DTSTART:20260102T090000Z
            ATTACH;FMTTYPE=%s:https://example.org/f
            END:VEVENT
            END:VCALENDAR
            """.formatted(fmtType).replace("\n", "\r\n");
        EventToImport event = EventToImport.parse(ics.getBytes(StandardCharsets.UTF_8)).getFirst();

        Property attach = CalendarUtil.parseIcs(event.ics()).<VEvent>getComponent(Component.VEVENT).orElseThrow()
            .getProperty(Property.ATTACH).orElseThrow();

        assertThat(attach.getParameter(Parameter.FMTTYPE).orElseThrow().getValue()).isEqualTo(fmtType);
    }

    @Test
    void importedIcsShouldOnlyHoldTheTimeZonesTheEventRefersTo() {
        String zones = Stream.of("Start", "End", "Excluded", "Added", "Occurrence", "Alarm", "Custom", "Property", "Unused", "Default")
            .map(tzid -> vTimeZone(tzid, "+0100"))
            .collect(Collectors.joining());
        byte[] ics = calendar("X-WR-TIMEZONE:Default\n" + zones + """
            BEGIN:VEVENT
            UID:event-1
            DTSTART;TZID=Start:20260601T100000
            DTEND;TZID=End:20260601T110000
            RRULE:FREQ=DAILY;COUNT=5
            EXDATE;TZID=Excluded:20260602T100000
            RDATE;TZID=Added:20260702T100000
            X-CUSTOM;TZID=Custom:20260602T100000
            TZID:Property
            BEGIN:VALARM
            ACTION:DISPLAY
            TRIGGER:-PT10M
            X-SNOOZED;TZID=Alarm:20260602T100000
            END:VALARM
            END:VEVENT
            BEGIN:VEVENT
            UID:event-1
            RECURRENCE-ID;TZID=Occurrence:20260603T100000
            DTSTART;TZID=Start:20260603T120000
            END:VEVENT
            BEGIN:VEVENT
            UID:event-2
            DTSTART:20260601T100000Z
            END:VEVENT
            BEGIN:VEVENT
            UID:event-3
            DTSTART;TZID=End:20260601T100000
            DTEND;TZID=Start:20260601T110000
            END:VEVENT
            """);

        assertThat(tzIdsOf(ics))
            .containsEntry("event-1", List.of("Start", "End", "Excluded", "Added", "Occurrence", "Alarm", "Custom", "Property", "Default"))
            .containsEntry("event-2", List.of("Default"))
            .containsEntry("event-3", List.of("Start", "End", "Default"));
    }

    @Test
    void importedIcsShouldHoldASingleDefinitionOfATimeZone() {
        byte[] ics = calendar(vTimeZone("Custom", "+0300") + vTimeZone("Custom", "+0500") + """
            BEGIN:VEVENT
            UID:event-1
            DTSTART;TZID=Custom:20260601T100000
            END:VEVENT
            """);

        String importedIcs = new String(EventToImport.parse(ics).getFirst().ics(), StandardCharsets.UTF_8);

        assertThat(importedIcs).containsOnlyOnce("BEGIN:VTIMEZONE").contains("TZOFFSETTO:+0300");
        assertThat(startOf(importedIcs)).isEqualTo(startOf(new String(ics, StandardCharsets.UTF_8))).isEqualTo(Instant.parse("2026-06-01T07:00:00Z"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"RRULE:FREQ=DAILY", "RRULE:FREQ=YEARLY;BYMONTH=10", "RRULE:FREQ=YEARLY;BYMONTH=10;BYMONTHDAY=-31"})
    void importedIcsShouldHoldTheDefinitionOfATimeZoneTheFileIsReadWith(String rule) {
        String unreadable = vTimeZone("Custom", "+0300").replace("END:STANDARD", rule + "\nEND:STANDARD");
        byte[] ics = calendar(unreadable + vTimeZone("Custom", "+0500") + """
            BEGIN:VEVENT
            UID:event-1
            DTSTART;TZID=Custom:20260601T100000
            END:VEVENT
            """);

        String importedIcs = new String(EventToImport.parse(ics).getFirst().ics(), StandardCharsets.UTF_8);

        assertThat(startOf(importedIcs)).isEqualTo(startOf(new String(ics, StandardCharsets.UTF_8)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "Custom"})
    void parseShouldSupportSeveralUnusableDefinitionsOfATimeZone(String tzid) {
        String unusable = vTimeZone(tzid, "+0300").replace("END:STANDARD", "RRULE:FREQ=DAILY\nEND:STANDARD");
        byte[] ics = calendar(unusable + unusable + """
            BEGIN:VEVENT
            UID:event-1
            DTSTART:20260601T100000Z
            END:VEVENT
            """);

        assertThat(startOf(new String(EventToImport.parse(ics).getFirst().ics(), StandardCharsets.UTF_8)))
            .isEqualTo(Instant.parse("2026-06-01T10:00:00Z"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Custom\\, Zone", "custom, ZONE", "Custom, Zone"})
    void importedIcsShouldHoldATimeZoneWhoseIdIsSpelledDifferently(String reference) {
        byte[] ics = calendar(vTimeZone("Other", "+0100") + vTimeZone("Custom\\, Zone", "+0300") + """
            BEGIN:VEVENT
            UID:event-1
            DTSTART;TZID="%s":20260601T100000
            END:VEVENT
            """.formatted(reference));

        assertThat(tzIdsOf(ics)).isEqualTo(Map.of("event-1", List.of("Custom, Zone")));
    }

    @Test
    void importedIcsShouldOnlyHoldTheEventAndWhatItNeeds() {
        byte[] ics = calendar("PRODID:-//test//EN\nCALSCALE:GREGORIAN\nMETHOD:PUBLISH\nX-WR-CALNAME:Name\nX-LARGE:value\n"
            + vTimeZone("Todo", "+0100") + """
            BEGIN:VEVENT
            UID:event-1
            DTSTART:20260601T100000Z
            END:VEVENT
            BEGIN:VTODO
            UID:todo-1
            DTSTART;TZID=Todo:20260601T100000
            END:VTODO
            """);

        Calendar imported = CalendarUtil.parseIcs(EventToImport.parse(ics).getFirst().ics());

        assertSoftly(softly -> {
            softly.assertThat(imported.getComponents().stream().map(Component::getName)).containsExactly("VEVENT");
            softly.assertThat(imported.getProperties().stream().map(Property::getName)).containsExactlyInAnyOrder("PRODID", "VERSION", "CALSCALE");
        });
    }

    @Test
    void importedIcsShouldNotMultiplyTheSizeOfTheFile() {
        byte[] ics = calendar("X-LARGE:" + "a".repeat(100_000) + "\n" + events(100, "DTSTART:20260601T100000Z"));

        assertThat(EventToImport.parse(ics).stream().mapToLong(event -> event.ics().length).sum()).isLessThan(ics.length);
    }

    @Test
    void parseShouldRefuseAFileWhoseTimeZoneCopiesAreTooLarge() {
        String largeZone = vTimeZone("Large", "+0100").replace("TZID:Large", "TZID:Large\nX-LARGE:" + "a".repeat(1024 * 1024));

        assertThatThrownBy(() -> EventToImport.parse(calendar(largeZone + events(300, "DTSTART;TZID=Large:20260601T100000"))))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("too large to be copied");
        assertThat(EventToImport.parse(calendar(largeZone + events(200, "DTSTART;TZID=Large:20260601T100000")))).hasSize(200);
    }

    private static String events(int count, String start) {
        return IntStream.range(0, count)
            .mapToObj(i -> "BEGIN:VEVENT\nUID:event-" + i + "\n" + start + "\nEND:VEVENT\n")
            .collect(Collectors.joining());
    }

    private static byte[] calendar(String content) {
        return ("BEGIN:VCALENDAR\nVERSION:2.0\n" + content + "END:VCALENDAR\n").replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8);
    }

    private static String vTimeZone(String tzid, String offset) {
        return """
            BEGIN:VTIMEZONE
            TZID:%s
            BEGIN:STANDARD
            DTSTART:19700101T000000
            TZOFFSETFROM:%s
            TZOFFSETTO:%s
            END:STANDARD
            END:VTIMEZONE
            """.formatted(tzid, offset, offset);
    }

    private static Map<String, List<String>> tzIdsOf(byte[] ics) {
        return EventToImport.parse(ics).stream()
            .collect(Collectors.toMap(EventToImport::uid, event -> CalendarUtil.parseIcs(event.ics()).getComponents(Component.VTIMEZONE).stream()
                .map(timeZone -> timeZone.getRequiredProperty(Property.TZID).getValue())
                .toList()));
    }

    private static Instant startOf(String ics) {
        return EventParseUtils.getStartTime(EventParseUtils.getFirstEvent(CalendarUtil.parseIcs(ics))).toInstant();
    }
}
