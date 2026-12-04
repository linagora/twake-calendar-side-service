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

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.ref.Reference;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

class JCalTimeZonesTest {
    private static final String CUSTOM_PARIS = """
        ["vcalendar",[],[["vtimezone",[["tzid",{},"text","Custom/Paris"]],[
          ["standard",[["dtstart",{},"date-time","1970-10-25T03:00:00"],
                       ["tzoffsetfrom",{},"utc-offset","+02:00"],["tzoffsetto",{},"utc-offset","+01:00"],
                       ["rrule",{},"recur",{"freq":"YEARLY","bymonth":10,"byday":"-1SU"}]],[]],
          ["daylight",[["dtstart",{},"date-time","1970-03-29T02:00:00"],
                       ["tzoffsetfrom",{},"utc-offset","+01:00"],["tzoffsetto",{},"utc-offset","+02:00"],
                       ["rrule",{},"recur",{"freq":"YEARLY","bymonth":3,"byday":"-1SU"}]],[]]]]]]""";

    @Test
    void aZoneDefinedByAVTimezoneShouldStayUsableAfterGarbageCollections() throws Exception {
        JsonNode vcalendar = new ObjectMapper().readTree(CUSTOM_PARIS);
        JCalTimeZones timeZones = JCalTimeZones.of(vcalendar);
        ZoneId zone = timeZones.zoneOf("Custom/Paris");

        // ical4j serves the rules of the zone only while the registry of the parsed ICS is reachable
        for (int i = 0; i < 5; i++) {
            System.gc();
            Thread.sleep(100);
        }

        assertThat(ZonedDateTime.of(LocalDateTime.parse("2025-07-01T10:00:00"), zone).toInstant())
            .isEqualTo(Instant.parse("2025-07-01T08:00:00Z"));
        Reference.reachabilityFence(timeZones);
    }

    @Test
    void aVTimezoneLeftOutShouldNotDiscardTheOthers() throws Exception {
        JsonNode vcalendar = new ObjectMapper().readTree(CUSTOM_PARIS.replace("""
            ["vcalendar",[],[""", """
            ["vcalendar",[],[["vtimezone",[["tzid",{},"text","Custom\\rX"]],[
              ["standard",[["dtstart",{},"date-time","1970-01-01T00:00:00"],
                           ["tzoffsetfrom",{},"utc-offset","+05:00"],["tzoffsetto",{},"utc-offset","+05:00"]],[]]]],"""));
        JCalTimeZones timeZones = JCalTimeZones.of(vcalendar);

        assertThat(ZonedDateTime.of(LocalDateTime.parse("2025-07-01T10:00:00"), timeZones.zoneOf("Custom/Paris")).toInstant())
            .isEqualTo(Instant.parse("2025-07-01T08:00:00Z"));
        Reference.reachabilityFence(timeZones);
    }
}
