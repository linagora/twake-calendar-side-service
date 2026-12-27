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

package com.linagora.calendar.dav.dto;

import static net.javacrumbs.jsonunit.assertj.JsonAssertions.assertThatJson;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.AssertionsForClassTypes.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

public class VCalendarDtoTest {

    private static final String VALID_JSON = """
        {
          "_links": {
            "self": {
                "href": "\\/calendars\\/686f3edd543b4d0056c3f05d.json"
            }
          },
          "_embedded": {
            "dav:item": [
              {
                "data": [
                  "vcalendar",
                  [
                    ["version", {}, "text", "2.0"],
                    ["prodid", {}, "text", "-//Sabre//Sabre VObject 4.2.2//EN"]
                  ],
                  [
                    [
                      "vevent",
                      [
                        ["uid", {}, "text", "1234-5678-9012"],
                        ["summary", {}, "text", "Team Meeting"],
                        ["dtstart", {"tzid": "Asia/Ho_Chi_Minh"}, "date-time", "2025-07-11T09:30:00"],
                        ["dtend", {"tzid": "Asia/Ho_Chi_Minh"}, "date-time", "2025-07-11T10:30:00"]
                      ],
                      []
                    ]
                  ]
                ]
              }
            ]
          }
        }
        """;

    @Test
    void shouldParseValidJsonSuccessfully() throws JsonProcessingException {
        CalendarReportJsonResponse response = CalendarReportJsonResponse.from(VALID_JSON);
        VCalendarDto vCalendarDto = VCalendarDto.from(response);
        assertThatJson(new ObjectMapper().writeValueAsString(vCalendarDto.value()))
            .isEqualTo("""
                [
                  "vcalendar",
                  [
                    ["version", {}, "text", "2.0"],
                    ["prodid", {}, "text", "-//Sabre//Sabre VObject 4.2.2//EN"]
                  ],
                  [
                    [
                      "vevent",
                      [
                        ["uid", {}, "text", "1234-5678-9012"],
                        ["summary", {}, "text", "Team Meeting"],
                        ["dtstart", {"tzid": "Asia/Ho_Chi_Minh"}, "date-time", "2025-07-11T09:30:00"],
                        ["dtend", {"tzid": "Asia/Ho_Chi_Minh"}, "date-time", "2025-07-11T10:30:00"]
                      ],
                      []
                    ]
                  ]
                ]
                """);
    }

    @Test
    void isCancelledShouldReturnFalseWhenVEventDoesNotHaveCancelledStatus() throws JsonProcessingException {
        CalendarReportJsonResponse response = CalendarReportJsonResponse.from(VALID_JSON);

        assertThat(VCalendarDto.from(response).isCancelled()).isFalse();
    }

    @Test
    void isCancelledShouldReturnTrueWhenVEventHasCancelledStatus() throws JsonProcessingException {
        String cancelledJson = VALID_JSON.replace("""
                        ["summary", {}, "text", "Team Meeting"],
            """, """
                        ["summary", {}, "text", "Team Meeting"],
                        ["status", {}, "text", "CANCELLED"],
            """);
        CalendarReportJsonResponse response = CalendarReportJsonResponse.from(cancelledJson);

        assertThat(VCalendarDto.from(response).isCancelled()).isTrue();
    }

    @Test
    void isCancelledShouldIgnoreStatusOutsideVEvent() throws JsonProcessingException {
        String cancelledCalendarStatusJson = VALID_JSON.replace("""
                    ["prodid", {}, "text", "-//Sabre//Sabre VObject 4.2.2//EN"]
            """, """
                    ["prodid", {}, "text", "-//Sabre//Sabre VObject 4.2.2//EN"],
                    ["status", {}, "text", "CANCELLED"]
            """);
        CalendarReportJsonResponse response = CalendarReportJsonResponse.from(cancelledCalendarStatusJson);

        assertThat(VCalendarDto.from(response).isCancelled()).isFalse();
    }

    @Test
    void shouldThrowWhenEmbeddedMissing() throws JsonProcessingException {
        String missingEmbeddedJson = """
            {
                "someOtherField": {}
            }
            """;
        CalendarReportJsonResponse response = CalendarReportJsonResponse.from(missingEmbeddedJson);

        assertThatThrownBy(() -> VCalendarDto.from(response))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("Missing '_embedded' field in response");
    }

    @Test
    void shouldThrowWhenDavItemIsEmpty() throws JsonProcessingException {
        String emptyDavItemJson = """
            {
                "_embedded": {
                    "dav:item": []
                }
            }
            """;

        CalendarReportJsonResponse response = CalendarReportJsonResponse.from(emptyDavItemJson);
        assertThatThrownBy(() -> VCalendarDto.from(response))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("Expected non-empty 'dav:item' array in response");
    }

    @Test
    void shouldThrowWhenDataMissing() throws JsonProcessingException {
        String missingDataJson = """
            {
                "_embedded": {
                    "dav:item": [
                        {
                            "notData": []
                        }
                    ]
                }
            }
            """;
        CalendarReportJsonResponse response = CalendarReportJsonResponse.from(missingDataJson);
        assertThatThrownBy(() -> VCalendarDto.from(response))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("Missing or invalid 'data' field in 'dav:item'");
    }

    private static final String SERIES = """
        ["vevent", [
          ["uid", {}, "text", "uid"],
          ["rrule", {}, "recur", {"freq": "DAILY"}],
          ["organizer", {"cn": "Owner"}, "cal-address", "mailto:owner@domain.tld"],
          ["attendee", {"partstat": "ACCEPTED", "schedule-status": "1.1"}, "cal-address", "mailto:Bob@external.tld"],
          ["attendee", {"schedule-status": "5.1"}, "cal-address", "mailto:alice@domain.tld"]
        ], []]""";
    private static final String OCCURRENCE_WITHOUT_BOB = """
        ["vevent", [
          ["uid", {}, "text", "uid"],
          ["recurrence-id", {"tzid": "Europe/Paris"}, "date-time", "2026-12-28T10:00:00"],
          ["summary", {}, "text", "Private"],
          ["attendee", {}, "cal-address", "mailto:alice@domain.tld"]
        ], []]""";
    private static final String OCCURRENCE_WITH_BOB = """
        ["vevent", [
          ["uid", {}, "text", "uid"],
          ["recurrence-id", {}, "date-time", "2026-12-29T10:00:00Z"],
          ["attendee", {}, "cal-address", "MAILTO:bob@external.tld"]
        ], []]""";

    @Test
    void visibleToShouldLeaveOutTheOccurrencesOfOthers() throws JsonProcessingException {
        VCalendarDto dto = calendar(SERIES, OCCURRENCE_WITHOUT_BOB, OCCURRENCE_WITH_BOB);

        assertThatJson(dto.visibleTo("bob@external.tld").orElseThrow().value()).isEqualTo(calendar("""
            ["vevent", [
              ["uid", {}, "text", "uid"],
              ["rrule", {}, "recur", {"freq": "DAILY"}],
              ["organizer", {"cn": "Owner"}, "cal-address", "mailto:owner@domain.tld"],
              ["attendee", {"partstat": "ACCEPTED"}, "cal-address", "mailto:Bob@external.tld"],
              ["attendee", {}, "cal-address", "mailto:alice@domain.tld"],
              ["exdate", {"tzid": "Europe/Paris"}, "date-time", "2026-12-28T10:00:00"]
            ], []]""", OCCURRENCE_WITH_BOB).value());
        assertThatJson(dto.value()).isEqualTo(calendar(SERIES, OCCURRENCE_WITHOUT_BOB, OCCURRENCE_WITH_BOB).value());
    }

    @Test
    void visibleToShouldLeaveOutTheSeriesOfOneInvitedToAnOccurrence() throws JsonProcessingException {
        assertThatJson(calendar(OCCURRENCE_WITHOUT_BOB, OCCURRENCE_WITH_BOB).visibleTo("bob@external.tld").orElseThrow().value())
            .isEqualTo(calendar(OCCURRENCE_WITH_BOB).value());
    }

    @Test
    void visibleToShouldBeEmptyForOneWhoIsNotInvited() throws JsonProcessingException {
        assertThat(calendar(SERIES, OCCURRENCE_WITH_BOB).visibleTo("eve@external.tld")).isEmpty();
    }

    @Test
    void visibleToShouldLeaveOutTheAlarmsOfTheOwner() throws JsonProcessingException {
        String event = """
            ["vevent", [["attendee", {}, "cal-address", "mailto:bob@external.tld"]], [%s]]""";

        assertThatJson(calendar(event.formatted("""
            ["valarm", [["action", {}, "text", "EMAIL"], ["attendee", {}, "cal-address", "mailto:owner@domain.tld"]], []]"""))
            .visibleTo("bob@external.tld").orElseThrow().value())
            .isEqualTo(calendar(event.formatted("")).value());
    }

    @Test
    void publicCreatorShouldBeTheOneOfTheEvent() throws JsonProcessingException {
        assertThat(calendar(SERIES).publicCreator()).isEmpty();
        assertThat(calendar("""
            ["vevent", [["x-publicly-creator", {}, "unknown", "bob@external.tld"]], []]""").publicCreator()).contains("bob@external.tld");
    }

    private static VCalendarDto calendar(String... vEvents) throws JsonProcessingException {
        return new VCalendarDto(new ObjectMapper().readTree("""
            ["vcalendar", [["version", {}, "text", "2.0"]], [["vtimezone", [["tzid", {}, "text", "Europe/Paris"]], []], %s]]"""
            .formatted(String.join(",", vEvents))));
    }
}
