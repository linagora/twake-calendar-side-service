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
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.linagora.calendar.api.CalendarUtil;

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
}
