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

import static org.assertj.core.api.AssertionsForClassTypes.assertThat;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

public class CalendarAlarmMessageDTOTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void shouldReturnTrueWhenValarmExists() throws Exception {
        String json = """
            ["vcalendar", [],
              [["vevent", [],
                [["valarm", [], []]]
              ]]
            ]
            """;
        JsonNode node = mapper.readTree(json);
        assertThat(CalendarAlarmMessageDTO.hasVALARMComponent(node)).isTrue();
    }

    @Test
    void shouldReturnFalseWhenNoValarm() throws Exception {
        String json = """
            ["vcalendar", [],
              [["vevent", [],
                [["summary", {}, "text", "Meeting"]]
              ]]
            ]
            """;
        JsonNode node = mapper.readTree(json);
        assertThat(CalendarAlarmMessageDTO.hasVALARMComponent(node)).isFalse();
    }

    @Test
    void shouldReturnFalseForNullNode() {
        assertThat(CalendarAlarmMessageDTO.hasVALARMComponent(null)).isFalse();
    }

    @Test
    void shouldWorkWithObjectMixedStructure() throws Exception {
        String json = """
            {"vcalendar": ["vevent", [], [["valarm", [], []]]]}
            """;
        JsonNode node = mapper.readTree(json);
        assertThat(CalendarAlarmMessageDTO.hasVALARMComponent(node)).isTrue();
    }

    @Test
    void hasVEventShouldBeTrueWhenCalendarContainsAVEvent() throws Exception {
        String json = """
            ["vcalendar", [],
              [["vevent",
                [["uid", {}, "text", "abc"]],
                []
              ]]
            ]
            """;
        assertThat(message(json).hasVEvent()).isTrue();
    }

    @Test
    void hasVEventShouldBeFalseWhenCalendarOnlyContainsAVTodo() throws Exception {
        String json = """
            ["vcalendar", [],
              [["vtodo",
                [["uid", {}, "text", "9b20b7cb-0549-49c7-9ea9-24abf6f39f96"],
                 ["status", {}, "text", "COMPLETED"]],
                []
              ]]
            ]
            """;
        assertThat(message(json).hasVEvent()).isFalse();
    }

    @Test
    void hasVEventShouldBeTrueWhenAVEventPropertyIsUnparseable() throws Exception {
        String json = """
            ["vcalendar", [],
              [["vevent",
                [["uid", {}, "text", "abc"],
                 ["dtstart", {}, "date-time", "not-a-date"]],
                []
              ]]
            ]
            """;
        assertThat(message(json).hasVEvent()).isTrue();
    }

    private CalendarAlarmMessageDTO message(String json) throws Exception {
        return new CalendarAlarmMessageDTO("/calendars/abc/abc/event.ics", mapper.readTree(json), Optional.empty(), false);
    }
}
