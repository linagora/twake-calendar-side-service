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

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.AssertionsForInterfaceTypes.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import jakarta.mail.internet.AddressException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.github.fge.lambdas.Throwing;
import com.linagora.calendar.api.CalendarUtil;
import com.linagora.calendar.storage.CalendarURL;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.event.EventFields;
import com.linagora.calendar.storage.eventsearch.CalendarEvents;
import com.linagora.calendar.storage.eventsearch.EventUid;

import net.fortuna.ical4j.model.Component;
import net.fortuna.ical4j.model.component.VEvent;


public class EventFieldConverterTest {
    @ParameterizedTest
    @ValueSource(strings = {"P400000000000DT1H", "P400000000000D", "not-a-duration"})
    void fromCreatedMessageShouldStillIndexAnEventWhoseDurationIsUnusable(String duration) {
        String json = """
            {"eventPath":"/calendars/base1/calendar1/event1.ics","event":["vcalendar",[],[["vevent",[
            ["uid",{},"text","event-1"],
            ["dtstart",{},"date-time","2025-04-19T10:00:00Z"],
            ["duration",{},"duration","%s"]],[]]]],"import":false}""".formatted(duration);

        CalendarEventMessage.CreatedOrUpdated message = CalendarEventMessage.CreatedOrUpdated.deserialize(json.getBytes(StandardCharsets.UTF_8));

        assertThatCode(message::extractCalendarEvents).doesNotThrowAnyException();
    }


    @Test
    void fromBasicCreatedMessageShouldSucceed() throws AddressException {
        String json = """
            {
                 "eventPath": "\\/calendars\\/6801fcef72cc50005a04e5fb\\/6801fcef72cc50005a04e5fb\\/a0b5a363-e56f-490b-bfa7-89111b0fdd9b.ics",
                 "event": [
                     "vcalendar",
                     [
                         [
                             "version",
                             {},
                             "text",
                             "2.0"
                         ],
                         [
                             "prodid",
                             {},
                             "text",
                             "-\\/\\/Sabre\\/\\/Sabre VObject 4.2.2\\/\\/EN"
                         ]
                     ],
                     [
                         [
                             "vtimezone",
                             [
                                 [
                                     "tzid",
                                     {},
                                     "text",
                                     "Asia\\/Jakarta"
                                 ]
                             ],
                             [
                                 [
                                     "standard",
                                     [
                                         [
                                             "tzoffsetfrom",
                                             {},
                                             "utc-offset",
                                             "+07:00"
                                         ],
                                         [
                                             "tzoffsetto",
                                             {},
                                             "utc-offset",
                                             "+07:00"
                                         ],
                                         [
                                             "tzname",
                                             {},
                                             "text",
                                             "WIB"
                                         ],
                                         [
                                             "dtstart",
                                             {},
                                             "date-time",
                                             "1970-01-01T00:00:00"
                                         ]
                                     ],
                                     []
                                 ]
                             ]
                         ],
                         [
                             "vevent",
                             [
                                 [
                                     "uid",
                                     {},
                                     "text",
                                     "a0b5a363-e56f-490b-bfa7-89111b0fdd9b"
                                 ],
                                 [
                                     "transp",
                                     {},
                                     "text",
                                     "OPAQUE"
                                 ],
                                 [
                                     "dtstart",
                                     {
                                         "tzid": "Asia\\/Saigon"
                                     },
                                     "date-time",
                                     "2025-04-19T11:00:00"
                                 ],
                                 [
                                     "dtend",
                                     {
                                         "tzid": "Asia\\/Saigon"
                                     },
                                     "date-time",
                                     "2025-04-19T11:30:00"
                                 ],
                                 [
                                     "class",
                                     {},
                                     "text",
                                     "PUBLIC"
                                 ],
                                 [
                                     "summary",
                                     {},
                                     "text",
                                     "Title 1"
                                 ],
                                 [
                                     "description",
                                     {},
                                     "text",
                                     "note tung"
                                 ],
                                 [
                                     "organizer",
                                     {
                                         "cn": "John1 Doe1"
                                     },
                                     "cal-address",
                                     "mailto:user1@open-paas.org"
                                 ],
                                 [
                                     "attendee",
                                     {
                                         "partstat": "NEEDS-ACTION",
                                         "rsvp": "TRUE",
                                         "role": "REQ-PARTICIPANT",
                                         "cutype": "INDIVIDUAL",
                                         "cn": "John2 Doe2",
                                         "schedule-status": "1.1"
                                     },
                                     "cal-address",
                                     "mailto:user2@open-paas.org"
                                 ],
                                 [
                                     "attendee",
                                     {
                                         "partstat": "ACCEPTED",
                                         "rsvp": "FALSE",
                                         "role": "CHAIR",
                                         "cutype": "INDIVIDUAL"
                                     },
                                     "cal-address",
                                     "mailto:user1@open-paas.org"
                                 ],
                                 [
                                     "dtstamp",
                                     {},
                                     "date-time",
                                     "2025-04-18T07:47:48Z"
                                 ],
                                 [
                                     "location",
                                     {},
                                     "text",
                                     "Room 42, Main Office"
                                 ]
                             ],
                             []
                         ]
                     ]
                 ],
                 "import": true,
                 "etag": "\\"f066260d3a4fca51ae0de0618e9555cc\\""
             }""";

        CalendarEventMessage createdMessage = CalendarEventMessage.CreatedOrUpdated.deserialize(json.getBytes(StandardCharsets.UTF_8));

        assertThat(createdMessage.eventPath)
            .isEqualTo("/calendars/6801fcef72cc50005a04e5fb/6801fcef72cc50005a04e5fb/a0b5a363-e56f-490b-bfa7-89111b0fdd9b.ics");
        assertThat(createdMessage.isImport).isTrue();

        Set<EventFields> eventProperties = EventFieldConverter.from(createdMessage).events();

        assertThat(eventProperties).hasSize(1);
        EventFields eventFieldsActual = eventProperties.iterator().next();

        EventFields eventFieldsExpected = EventFields.builder()
            .calendarURL(new CalendarURL(new OpenPaaSId("6801fcef72cc50005a04e5fb"), new OpenPaaSId("6801fcef72cc50005a04e5fb")))
            .uid(new EventUid("a0b5a363-e56f-490b-bfa7-89111b0fdd9b"))
            .summary("Title 1")
            .location("Room 42, Main Office")
            .description("note tung")
            .clazz("PUBLIC")
            .start(Instant.parse("2025-04-19T04:00:00Z"))
            .end(Instant.parse("2025-04-19T04:30:00Z"))
            .dtStamp(Instant.parse("2025-04-18T07:47:48Z"))
            .organizer(EventFields.Person.of("John1 Doe1", "user1@open-paas.org"))
            .addAttendee(EventFields.Person.of("John2 Doe2", "user2@open-paas.org"))
            .addAttendee(EventFields.Person.of(null, "user1@open-paas.org"))
            .resourceName("a0b5a363-e56f-490b-bfa7-89111b0fdd9b.ics")
            .build();

        assertThat(eventFieldsActual).isEqualTo(eventFieldsExpected);
    }

    @Test
    void fromCreatedMessageShouldExtractBookingLink() {
        String json = """
            {
                 "eventPath": "\\/calendars\\/6801fcef72cc50005a04e5fb\\/6801fcef72cc50005a04e5fb\\/booking-event.ics",
                 "event": [
                     "vcalendar",
                     [
                         [ "version", {}, "text", "2.0" ],
                         [ "prodid", {}, "text", "-\\/\\/Twake Calendar\\/\\/Public Booking\\/\\/EN" ]
                     ],
                     [
                         [
                             "vevent",
                             [
                                 [ "uid", {}, "text", "booking-event" ],
                                 [ "dtstart", {}, "date-time", "2025-04-19T11:00:00Z" ],
                                 [ "dtstamp", {}, "date-time", "2025-04-18T07:47:48Z" ],
                                 [ "summary", {}, "text", "Booked slot" ],
                                 [ "x-openpaas-booking-link", {}, "text", "a1b2c3d4-e5f6-4a5b-8c7d-0e1f2a3b4c5d" ]
                             ],
                             []
                         ]
                     ]
                 ],
                 "import": true,
                 "etag": "\\"f066260d3a4fca51ae0de0618e9555cc\\""
             }""";

        CalendarEventMessage createdMessage = CalendarEventMessage.CreatedOrUpdated.deserialize(json.getBytes(StandardCharsets.UTF_8));

        Set<EventFields> eventProperties = EventFieldConverter.from(createdMessage).events();

        assertThat(eventProperties).hasSize(1);
        assertThat(eventProperties.iterator().next().bookingLinkId())
            .isEqualTo("a1b2c3d4-e5f6-4a5b-8c7d-0e1f2a3b4c5d");
    }

    @Test
    void fromCreatedMessageWithRecurrenceEventShouldSucceed() {
        String json = """
            {
                     "eventPath": "\\/calendars\\/68242f7f7617140059448fb4\\/68242f7f7617140059448fb4\\/87d9d3ab-e2f5-4613-8e9c-dbc11afa69e6.ics",
                     "event": [
                         "vcalendar",
                         [
                             [
                                 "version",
                                 {},
                                 "text",
                                 "2.0"
                             ],
                             [
                                 "prodid",
                                 {},
                                 "text",
                                 "-\\/\\/Sabre\\/\\/Sabre VObject 4.2.2\\/\\/EN"
                             ]
                         ],
                         [
                             [
                                 "vtimezone",
                                 [
                                     [
                                         "tzid",
                                         {},
                                         "text",
                                         "Asia\\/Jakarta"
                                     ]
                                 ],
                                 [
                                     [
                                         "standard",
                                         [
                                             [
                                                 "tzoffsetfrom",
                                                 {},
                                                 "utc-offset",
                                                 "+07:00"
                                             ],
                                             [
                                                 "tzoffsetto",
                                                 {},
                                                 "utc-offset",
                                                 "+07:00"
                                             ],
                                             [
                                                 "tzname",
                                                 {},
                                                 "text",
                                                 "WIB"
                                             ],
                                             [
                                                 "dtstart",
                                                 {},
                                                 "date-time",
                                                 "1970-01-01T00:00:00"
                                             ]
                                         ],
                                         []
                                     ]
                                 ]
                             ],
                             [
                                 "vevent",
                                 [
                                     [
                                         "uid",
                                         {},
                                         "text",
                                         "87d9d3ab-e2f5-4613-8e9c-dbc11afa69e6"
                                     ],
                                     [
                                         "transp",
                                         {},
                                         "text",
                                         "OPAQUE"
                                     ],
                                     [
                                         "dtstart",
                                         {
                                             "tzid": "Asia\\/Saigon"
                                         },
                                         "date-time",
                                         "2025-05-16T11:00:00"
                                     ],
                                     [
                                         "dtend",
                                         {
                                             "tzid": "Asia\\/Saigon"
                                         },
                                         "date-time",
                                         "2025-05-16T11:30:00"
                                     ],
                                     [
                                         "class",
                                         {},
                                         "text",
                                         "PUBLIC"
                                     ],
                                     [
                                         "summary",
                                         {},
                                         "text",
                                         "Re3"
                                     ],
                                     [
                                         "rrule",
                                         {},
                                         "recur",
                                         {
                                             "freq": "WEEKLY",
                                             "count": 4,
                                             "byday": "TH"
                                         }
                                     ],
                                     [
                                         "organizer",
                                         {
                                             "cn": "John1 Doe1"
                                         },
                                         "cal-address",
                                         "mailto:user1@open-paas.org"
                                     ],
                                     [
                                         "attendee",
                                         {
                                             "partstat": "ACCEPTED",
                                             "rsvp": "FALSE",
                                             "role": "CHAIR",
                                             "cutype": "INDIVIDUAL"
                                         },
                                         "cal-address",
                                         "mailto:user1@open-paas.org"
                                     ],
                                     [
                                         "dtstamp",
                                         {},
                                         "date-time",
                                         "2025-05-14T06:08:28Z"
                                     ]
                                 ],
                                 []
                             ]
                         ]
                     ],
                     "import": false,
                     "etag": "\\"c4b9e923145228ae00e1242df7454e4f\\""
                 }""";

        CalendarEventMessage createdMessage = CalendarEventMessage.CreatedOrUpdated.deserialize(json.getBytes(StandardCharsets.UTF_8));
        Set<EventFields> eventProperties = EventFieldConverter.from(createdMessage).events();
        assertThat(eventProperties).hasSize(1);
        EventFields eventFieldsActual = eventProperties.iterator().next();
        assertThat(eventFieldsActual.isRecurrentMaster()).isTrue();
    }

    @Test
    void fromCreatedMessageWithResourceShouldSucceed() throws Exception {
        String json = """
            {
                "eventPath": "\\/calendars\\/68242f7f7617140059448fb4\\/68242f7f7617140059448fb4\\/9114801a-2b53-467e-b093-a7916922ebfa.ics",
                "event": [
                    "vcalendar",
                    [
                        [
                            "version",
                            {},
                            "text",
                            "2.0"
                        ],
                        [
                            "prodid",
                            {},
                            "text",
                            "-\\/\\/Sabre\\/\\/Sabre VObject 4.2.2\\/\\/EN"
                        ]
                    ],
                    [
                        [
                            "vtimezone",
                            [
                                [
                                    "tzid",
                                    {},
                                    "text",
                                    "Asia\\/Jakarta"
                                ]
                            ],
                            [
                                [
                                    "standard",
                                    [
                                        [
                                            "tzoffsetfrom",
                                            {},
                                            "utc-offset",
                                            "+07:00"
                                        ],
                                        [
                                            "tzoffsetto",
                                            {},
                                            "utc-offset",
                                            "+07:00"
                                        ],
                                        [
                                            "tzname",
                                            {},
                                            "text",
                                            "WIB"
                                        ],
                                        [
                                            "dtstart",
                                            {},
                                            "date-time",
                                            "1970-01-01T00:00:00"
                                        ]
                                    ],
                                    []
                                ]
                            ]
                        ],
                        [
                            "vevent",
                            [
                                [
                                    "uid",
                                    {},
                                    "text",
                                    "9114801a-2b53-467e-b093-a7916922ebfa"
                                ],
                                [
                                    "transp",
                                    {},
                                    "text",
                                    "OPAQUE"
                                ],
                                [
                                    "dtstart",
                                    {
                                        "tzid": "Europe\\/Kiev"
                                    },
                                    "date-time",
                                    "2025-05-21T11:00:00"
                                ],
                                [
                                    "dtend",
                                    {
                                        "tzid": "Europe\\/Kiev"
                                    },
                                    "date-time",
                                    "2025-05-21T11:30:00"
                                ],
                                [
                                    "class",
                                    {},
                                    "text",
                                    "PUBLIC"
                                ],
                                [
                                    "summary",
                                    {},
                                    "text",
                                    "Resource"
                                ],
                                [
                                    "organizer",
                                    {
                                        "cn": "John1 Doe1"
                                    },
                                    "cal-address",
                                    "mailto:user1@open-paas.org"
                                ],
                                [
                                    "attendee",
                                    {
                                        "partstat": "NEEDS-ACTION",
                                        "rsvp": "TRUE",
                                        "role": "REQ-PARTICIPANT",
                                        "cutype": "INDIVIDUAL",
                                        "cn": "John7 Doe7",
                                        "schedule-status": "1.1"
                                    },
                                    "cal-address",
                                    "mailto:user7@open-paas.org"
                                ],
                                [
                                    "attendee",
                                    {
                                        "partstat": "TENTATIVE",
                                        "rsvp": "TRUE",
                                        "role": "REQ-PARTICIPANT",
                                        "cutype": "RESOURCE",
                                        "cn": "Test resource",
                                        "schedule-status": "5.1"
                                    },
                                    "cal-address",
                                    "mailto:a111@open-paas.org"
                                ],
                                [
                                    "attendee",
                                    {
                                        "partstat": "TENTATIVE",
                                        "rsvp": "TRUE",
                                        "role": "REQ-PARTICIPANT",
                                        "cutype": "RESOURCE",
                                        "cn": "Test resource2",
                                        "schedule-status": "5.1"
                                    },
                                    "cal-address",
                                    "mailto:b222@open-paas.org"
                                ],
                                [
                                    "attendee",
                                    {
                                        "partstat": "ACCEPTED",
                                        "rsvp": "FALSE",
                                        "role": "CHAIR",
                                        "cutype": "INDIVIDUAL"
                                    },
                                    "cal-address",
                                    "mailto:user1@open-paas.org"
                                ],
                                [
                                    "dtstamp",
                                    {},
                                    "date-time",
                                    "2025-05-14T06:49:36Z"
                                ]
                            ],
                            []
                        ]
                    ]
                ],
                "import": false,
                "etag": "\\"bb4e95379613d94178c1a75483f24e77\\""
            }""";


        CalendarEventMessage createdMessage = CalendarEventMessage.CreatedOrUpdated.deserialize(json.getBytes(StandardCharsets.UTF_8));
        Set<EventFields> eventProperties = EventFieldConverter.from(createdMessage).events();
        assertThat(eventProperties).hasSize(1);
        EventFields eventFieldsActual = eventProperties.iterator().next();

        assertThat(eventFieldsActual.resources())
            .containsExactlyInAnyOrder(EventFields.Person.of("Test resource", "a111@open-paas.org"),
                EventFields.Person.of("Test resource2", "b222@open-paas.org"));

        assertThat(eventFieldsActual.attendees())
            .containsExactlyInAnyOrder(EventFields.Person.of(null, "user1@open-paas.org"),
                EventFields.Person.of("John7 Doe7", "user7@open-paas.org"));
    }

    @Test
    void fromCreatedMessageWithAllDayShouldSucceed() {
        String json = """
            {
                "eventPath": "\\/calendars\\/68242f7f7617140059448fb4\\/68242f7f7617140059448fb4\\/71a48b8d-396f-4363-bac9-05a32bada4c6.ics",
                "event": [
                    "vcalendar",
                    [
                        [
                            "version",
                            {},
                            "text",
                            "2.0"
                        ],
                        [
                            "prodid",
                            {},
                            "text",
                            "-\\/\\/Sabre\\/\\/Sabre VObject 4.2.2\\/\\/EN"
                        ]
                    ],
                    [
                        [
                            "vtimezone",
                            [
                                [
                                    "tzid",
                                    {},
                                    "text",
                                    "Asia\\/Jakarta"
                                ]
                            ],
                            [
                                [
                                    "standard",
                                    [
                                        [
                                            "tzoffsetfrom",
                                            {},
                                            "utc-offset",
                                            "+07:00"
                                        ],
                                        [
                                            "tzoffsetto",
                                            {},
                                            "utc-offset",
                                            "+07:00"
                                        ],
                                        [
                                            "tzname",
                                            {},
                                            "text",
                                            "WIB"
                                        ],
                                        [
                                            "dtstart",
                                            {},
                                            "date-time",
                                            "1970-01-01T00:00:00"
                                        ]
                                    ],
                                    []
                                ]
                            ]
                        ],
                        [
                            "vevent",
                            [
                                [
                                    "uid",
                                    {},
                                    "text",
                                    "71a48b8d-396f-4363-bac9-05a32bada4c6"
                                ],
                                [
                                    "transp",
                                    {},
                                    "text",
                                    "OPAQUE"
                                ],
                                [
                                    "dtstart",
                                    {},
                                    "date",
                                    "2025-05-23"
                                ],
                                [
                                    "dtend",
                                    {},
                                    "date",
                                    "2025-05-26"
                                ],
                                [
                                    "class",
                                    {},
                                    "text",
                                    "CONFIDENTIAL"
                                ],
                                [
                                    "location",
                                    {},
                                    "text",
                                    "location2"
                                ],
                                [
                                    "summary",
                                    {},
                                    "text",
                                    "Full topping"
                                ],
                                [
                                    "description",
                                    {},
                                    "text",
                                    "Note 9"
                                ],
                                [
                                    "organizer",
                                    {
                                        "cn": "John1 Doe1"
                                    },
                                    "cal-address",
                                    "mailto:user1@open-paas.org"
                                ],
                                [
                                    "attendee",
                                    {
                                        "partstat": "NEEDS-ACTION",
                                        "rsvp": "TRUE",
                                        "role": "REQ-PARTICIPANT",
                                        "cutype": "INDIVIDUAL",
                                        "cn": "John9 Doe9",
                                        "schedule-status": "1.1"
                                    },
                                    "cal-address",
                                    "mailto:user9@open-paas.org"
                                ],
                                [
                                    "attendee",
                                    {
                                        "partstat": "ACCEPTED",
                                        "rsvp": "FALSE",
                                        "role": "CHAIR",
                                        "cutype": "INDIVIDUAL"
                                    },
                                    "cal-address",
                                    "mailto:user1@open-paas.org"
                                ],
                                [
                                    "dtstamp",
                                    {},
                                    "date-time",
                                    "2025-05-14T07:07:37Z"
                                ]
                            ],
                            [
                                [
                                    "valarm",
                                    [
                                        [
                                            "trigger",
                                            {},
                                            "duration",
                                            "-PT1H"
                                        ],
                                        [
                                            "action",
                                            {},
                                            "text",
                                            "EMAIL"
                                        ],
                                        [
                                            "attendee",
                                            {},
                                            "cal-address",
                                            "mailto:user1@open-paas.org"
                                        ],
                                        [
                                            "summary",
                                            {},
                                            "text",
                                            "Full topping"
                                        ],
                                        [
                                            "description",
                                            {},
                                            "text",
                                            "This is an automatic alarm sent by OpenPaas\\\\nThe event Full topping will start in 9 days\\\\nstart: Fri May 23 2025 04:00:00 GMT+0300 \\\\nend: Mon May 26 2025 04:00:00 GMT+0300 \\\\nlocation: location2 \\\\nclass: CONFIDENTIAL \\\\n"
                                        ]
                                    ],
                                    []
                                ]
                            ]
                        ]
                    ]
                ],
                "import": false,
                "etag": "\\"bc8b928eb972fb9b6f6a2fd80a763b83\\""
            }""";

        CalendarEventMessage createdMessage = CalendarEventMessage.CreatedOrUpdated.deserialize(json.getBytes(StandardCharsets.UTF_8));
        Set<EventFields> eventProperties = EventFieldConverter.from(createdMessage).events();
        assertThat(eventProperties).hasSize(1);
        EventFields eventFieldsActual = eventProperties.iterator().next();

        assertSoftly(Throwing.consumer(softly -> {
            softly.assertThat(eventFieldsActual.allDay()).isTrue();
            softly.assertThat(eventFieldsActual.start())
                .isEqualTo(Instant.parse("2025-05-23T00:00:00Z"));
            softly.assertThat(eventFieldsActual.end())
                .isEqualTo(Instant.parse("2025-05-26T00:00:00Z"));
            softly.assertThat(eventFieldsActual.durationInDays())
                .isEqualTo(3);
        }));
    }


    @Test
    void fromDeletedMessageShouldSucceed() {
        String json = """
            {
                "eventPath": "\\/calendars\\/6801fcef72cc50005a04e5fb\\/6801fcef72cc50005a04e5fb\\/a0b5a363-e56f-490b-bfa7-89111b0fdd9b.ics",
                "event": [
                    "vcalendar",
                    [
                        [
                            "version",
                            {},
                            "text",
                            "2.0"
                        ],
                        [
                            "prodid",
                            {},
                            "text",
                            "-\\/\\/Sabre\\/\\/Sabre VObject 4.2.2\\/\\/EN"
                        ]
                    ],
                    [
                        [
                            "vtimezone",
                            [
                                [
                                    "tzid",
                                    {},
                                    "text",
                                    "Asia\\/Jakarta"
                                ]
                            ],
                            [
                                [
                                    "standard",
                                    [
                                        [
                                            "tzoffsetfrom",
                                            {},
                                            "utc-offset",
                                            "+07:00"
                                        ],
                                        [
                                            "tzoffsetto",
                                            {},
                                            "utc-offset",
                                            "+07:00"
                                        ],
                                        [
                                            "tzname",
                                            {},
                                            "text",
                                            "WIB"
                                        ],
                                        [
                                            "dtstart",
                                            {},
                                            "date-time",
                                            "1970-01-01T00:00:00"
                                        ]
                                    ],
                                    []
                                ]
                            ]
                        ],
                        [
                            "vevent",
                            [
                                [
                                    "uid",
                                    {},
                                    "text",
                                    "a0b5a363-e56f-490b-bfa7-89111b0fdd9b"
                                ],
                                [
                                    "transp",
                                    {},
                                    "text",
                                    "OPAQUE"
                                ],
                                [
                                    "dtstart",
                                    {
                                        "tzid": "Asia\\/Saigon"
                                    },
                                    "date-time",
                                    "2025-04-19T11:00:00"
                                ],
                                [
                                    "dtend",
                                    {
                                        "tzid": "Asia\\/Saigon"
                                    },
                                    "date-time",
                                    "2025-04-19T11:30:00"
                                ],
                                [
                                    "class",
                                    {},
                                    "text",
                                    "PUBLIC"
                                ],
                                [
                                    "summary",
                                    {},
                                    "text",
                                    "Title 1"
                                ],
                                [
                                    "description",
                                    {},
                                    "text",
                                    "note tung"
                                ],
                                [
                                    "organizer",
                                    {
                                        "cn": "John1 Doe1"
                                    },
                                    "cal-address",
                                    "mailto:user1@open-paas.org"
                                ],
                                [
                                    "attendee",
                                    {
                                        "partstat": "ACCEPTED",
                                        "role": "REQ-PARTICIPANT",
                                        "cutype": "INDIVIDUAL",
                                        "cn": "John2 Doe2",
                                        "schedule-status": "2.0"
                                    },
                                    "cal-address",
                                    "mailto:user2@open-paas.org"
                                ],
                                [
                                    "attendee",
                                    {
                                        "partstat": "ACCEPTED",
                                        "rsvp": "FALSE",
                                        "role": "CHAIR",
                                        "cutype": "INDIVIDUAL"
                                    },
                                    "cal-address",
                                    "mailto:user1@open-paas.org"
                                ],
                                [
                                    "dtstamp",
                                    {},
                                    "date-time",
                                    "2025-04-18T07:47:48Z"
                                ]
                            ],
                            []
                        ]
                    ]
                ],
                "import": false
            }
            """;
        CalendarEventMessage.Deleted deletedMessage = CalendarEventMessage.Deleted.deserialize(json.getBytes(StandardCharsets.UTF_8));
        assertThat(deletedMessage.extractEventUid())
            .containsExactlyInAnyOrder(new EventUid("a0b5a363-e56f-490b-bfa7-89111b0fdd9b"));
        assertThat(deletedMessage.extractCalendarURL())
            .isEqualTo(new CalendarURL(new OpenPaaSId("6801fcef72cc50005a04e5fb"), new OpenPaaSId("6801fcef72cc50005a04e5fb")));
    }

    @Test
    void fromUpdateMessageWithRecurrenceEventShouldSucceed() throws Exception {
        String json = """
            {
                "eventPath": "\\/calendars\\/68242f7f7617140059448fb4\\/68242f7f7617140059448fb4\\/87d9d3ab-e2f5-4613-8e9c-dbc11afa69e6.ics",
                "event": [
                    "vcalendar",
                    [
                        [
                            "version",
                            {},
                            "text",
                            "2.0"
                        ],
                        [
                            "prodid",
                            {},
                            "text",
                            "-\\/\\/Sabre\\/\\/Sabre VObject 4.2.2\\/\\/EN"
                        ]
                    ],
                    [
                        [
                            "vtimezone",
                            [
                                [
                                    "tzid",
                                    {},
                                    "text",
                                    "Asia\\/Jakarta"
                                ]
                            ],
                            [
                                [
                                    "standard",
                                    [
                                        [
                                            "tzoffsetfrom",
                                            {},
                                            "utc-offset",
                                            "+07:00"
                                        ],
                                        [
                                            "tzoffsetto",
                                            {},
                                            "utc-offset",
                                            "+07:00"
                                        ],
                                        [
                                            "tzname",
                                            {},
                                            "text",
                                            "WIB"
                                        ],
                                        [
                                            "dtstart",
                                            {},
                                            "date-time",
                                            "1970-01-01T00:00:00"
                                        ]
                                    ],
                                    []
                                ]
                            ]
                        ],
                        [
                            "vevent",
                            [
                                [
                                    "uid",
                                    {},
                                    "text",
                                    "87d9d3ab-e2f5-4613-8e9c-dbc11afa69e6"
                                ],
                                [
                                    "transp",
                                    {},
                                    "text",
                                    "OPAQUE"
                                ],
                                [
                                    "dtstart",
                                    {
                                        "tzid": "Asia\\/Saigon"
                                    },
                                    "date-time",
                                    "2025-05-16T11:00:00"
                                ],
                                [
                                    "dtend",
                                    {
                                        "tzid": "Asia\\/Saigon"
                                    },
                                    "date-time",
                                    "2025-05-16T11:30:00"
                                ],
                                [
                                    "class",
                                    {},
                                    "text",
                                    "PUBLIC"
                                ],
                                [
                                    "summary",
                                    {},
                                    "text",
                                    "Re3"
                                ],
                                [
                                    "rrule",
                                    {},
                                    "recur",
                                    {
                                        "freq": "WEEKLY",
                                        "count": 4,
                                        "byday": "TH"
                                    }
                                ],
                                [
                                    "organizer",
                                    {
                                        "cn": "John1 Doe1"
                                    },
                                    "cal-address",
                                    "mailto:user1@open-paas.org"
                                ],
                                [
                                    "attendee",
                                    {
                                        "partstat": "ACCEPTED",
                                        "rsvp": "FALSE",
                                        "role": "CHAIR",
                                        "cutype": "INDIVIDUAL"
                                    },
                                    "cal-address",
                                    "mailto:user1@open-paas.org"
                                ],
                                [
                                    "dtstamp",
                                    {},
                                    "date-time",
                                    "2025-05-14T06:08:28Z"
                                ]
                            ],
                            []
                        ],
                        [
                            "vevent",
                            [
                                [
                                    "uid",
                                    {},
                                    "text",
                                    "87d9d3ab-e2f5-4613-8e9c-dbc11afa69e6"
                                ],
                                [
                                    "transp",
                                    {},
                                    "text",
                                    "OPAQUE"
                                ],
                                [
                                    "dtstart",
                                    {
                                        "tzid": "Asia\\/Saigon"
                                    },
                                    "date-time",
                                    "2025-05-29T13:00:00"
                                ],
                                [
                                    "dtend",
                                    {
                                        "tzid": "Asia\\/Saigon"
                                    },
                                    "date-time",
                                    "2025-05-29T13:30:00"
                                ],
                                [
                                    "class",
                                    {},
                                    "text",
                                    "PUBLIC"
                                ],
                                [
                                    "summary",
                                    {},
                                    "text",
                                    "Re3"
                                ],
                                [
                                    "organizer",
                                    {
                                        "cn": "John1 Doe1"
                                    },
                                    "cal-address",
                                    "mailto:user1@open-paas.org"
                                ],
                                [
                                    "dtstamp",
                                    {},
                                    "date-time",
                                    "2025-05-14T06:08:28Z"
                                ],
                                [
                                    "recurrence-id",
                                    {},
                                    "date-time",
                                    "2025-05-29T04:00:00Z"
                                ],
                                [
                                    "attendee",
                                    {
                                        "partstat": "ACCEPTED",
                                        "rsvp": "FALSE",
                                        "role": "CHAIR",
                                        "cutype": "INDIVIDUAL",
                                        "cn": "John1 Doe1"
                                    },
                                    "cal-address",
                                    "mailto:user1@open-paas.org"
                                ],
                                [
                                    "sequence",
                                    {},
                                    "integer",
                                    1
                                ]
                            ],
                            []
                        ]
                    ]
                ],
                "import": false,
                "old_event": [
                    "vcalendar",
                    [
                        [
                            "version",
                            {},
                            "text",
                            "2.0"
                        ],
                        [
                            "prodid",
                            {},
                            "text",
                            "-\\/\\/Sabre\\/\\/Sabre VObject 4.2.2\\/\\/EN"
                        ]
                    ],
                    [
                        [
                            "vtimezone",
                            [
                                [
                                    "tzid",
                                    {},
                                    "text",
                                    "Asia\\/Jakarta"
                                ]
                            ],
                            [
                                [
                                    "standard",
                                    [
                                        [
                                            "tzoffsetfrom",
                                            {},
                                            "utc-offset",
                                            "+07:00"
                                        ],
                                        [
                                            "tzoffsetto",
                                            {},
                                            "utc-offset",
                                            "+07:00"
                                        ],
                                        [
                                            "tzname",
                                            {},
                                            "text",
                                            "WIB"
                                        ],
                                        [
                                            "dtstart",
                                            {},
                                            "date-time",
                                            "1970-01-01T00:00:00"
                                        ]
                                    ],
                                    []
                                ]
                            ]
                        ],
                        [
                            "vevent",
                            [
                                [
                                    "uid",
                                    {},
                                    "text",
                                    "87d9d3ab-e2f5-4613-8e9c-dbc11afa69e6"
                                ],
                                [
                                    "transp",
                                    {},
                                    "text",
                                    "OPAQUE"
                                ],
                                [
                                    "dtstart",
                                    {
                                        "tzid": "Asia\\/Saigon"
                                    },
                                    "date-time",
                                    "2025-05-16T11:00:00"
                                ],
                                [
                                    "dtend",
                                    {
                                        "tzid": "Asia\\/Saigon"
                                    },
                                    "date-time",
                                    "2025-05-16T11:30:00"
                                ],
                                [
                                    "class",
                                    {},
                                    "text",
                                    "PUBLIC"
                                ],
                                [
                                    "summary",
                                    {},
                                    "text",
                                    "Re3"
                                ],
                                [
                                    "rrule",
                                    {},
                                    "recur",
                                    {
                                        "freq": "WEEKLY",
                                        "count": 4,
                                        "byday": "TH"
                                    }
                                ],
                                [
                                    "organizer",
                                    {
                                        "cn": "John1 Doe1"
                                    },
                                    "cal-address",
                                    "mailto:user1@open-paas.org"
                                ],
                                [
                                    "attendee",
                                    {
                                        "partstat": "ACCEPTED",
                                        "rsvp": "FALSE",
                                        "role": "CHAIR",
                                        "cutype": "INDIVIDUAL"
                                    },
                                    "cal-address",
                                    "mailto:user1@open-paas.org"
                                ],
                                [
                                    "dtstamp",
                                    {},
                                    "date-time",
                                    "2025-05-14T06:08:28Z"
                                ]
                            ],
                            []
                        ]
                    ]
                ],
                "etag": "\\"e0cea89930c0a1511025be631510ce60\\""
            }""";

        CalendarEventMessage.CreatedOrUpdated updatedMessage = CalendarEventMessage.CreatedOrUpdated.deserialize(json.getBytes(StandardCharsets.UTF_8));

        CalendarURL calendarURL = updatedMessage.extractCalendarURL();
        assertThat(calendarURL)
            .isEqualTo(new CalendarURL(new OpenPaaSId("68242f7f7617140059448fb4"), new OpenPaaSId("68242f7f7617140059448fb4")));

        CalendarEvents calendarEvents = updatedMessage.extractCalendarEvents();

        EventFields masterEvents = EventFields.builder()
            .calendarURL(calendarURL)
            .uid("87d9d3ab-e2f5-4613-8e9c-dbc11afa69e6")
            .start(Instant.parse("2025-05-16T04:00:00Z"))
            .end(Instant.parse("2025-05-16T04:30:00Z"))
            .clazz("PUBLIC")
            .summary("Re3")
            .isRecurrentMaster(true)
            .dtStamp(Instant.parse("2025-05-14T06:08:28Z"))
            .organizer(EventFields.Person.of("John1 Doe1", "user1@open-paas.org"))
            .addAttendee(EventFields.Person.of(null, "user1@open-paas.org"))
            .resourceName("87d9d3ab-e2f5-4613-8e9c-dbc11afa69e6.ics")
            .build();

        EventFields recurrenceEvent = EventFields.builder()
            .calendarURL(calendarURL)
            .uid("87d9d3ab-e2f5-4613-8e9c-dbc11afa69e6")
            .start(Instant.parse("2025-05-29T06:00:00Z"))
            .end(Instant.parse("2025-05-29T06:30:00Z"))
            .clazz("PUBLIC")
            .summary("Re3")
            .isRecurrentMaster(false)
            .recurrenceId("20250529T040000Z")
            .organizer(EventFields.Person.of("John1 Doe1", "user1@open-paas.org"))
            .addAttendee(EventFields.Person.of("John1 Doe1", "user1@open-paas.org"))
            .dtStamp(Instant.parse("2025-05-14T06:08:28Z"))
            .sequence(1)
            .resourceName("87d9d3ab-e2f5-4613-8e9c-dbc11afa69e6.ics")
            .build();

        assertThat(calendarEvents)
            .isEqualTo(CalendarEvents.of(masterEvents, recurrenceEvent));
    }

    @Test
    void fromCreatedMessageShouldSucceedWhenDtEndFieldIsReplacedByDuration() throws AddressException {
        String json = """
            {
                 "eventPath": "\\/calendars\\/6801fcef72cc50005a04e5fb\\/6801fcef72cc50005a04e5fb\\/a0b5a363-e56f-490b-bfa7-89111b0fdd9b.ics",
                 "event": [
                     "vcalendar",
                     [
                         [
                             "version",
                             {},
                             "text",
                             "2.0"
                         ],
                         [
                             "prodid",
                             {},
                             "text",
                             "-\\/\\/Sabre\\/\\/Sabre VObject 4.2.2\\/\\/EN"
                         ]
                     ],
                     [
                         [
                             "vtimezone",
                             [
                                 [
                                     "tzid",
                                     {},
                                     "text",
                                     "Asia\\/Jakarta"
                                 ]
                             ],
                             [
                                 [
                                     "standard",
                                     [
                                         [
                                             "tzoffsetfrom",
                                             {},
                                             "utc-offset",
                                             "+07:00"
                                         ],
                                         [
                                             "tzoffsetto",
                                             {},
                                             "utc-offset",
                                             "+07:00"
                                         ],
                                         [
                                             "tzname",
                                             {},
                                             "text",
                                             "WIB"
                                         ],
                                         [
                                             "dtstart",
                                             {},
                                             "date-time",
                                             "1970-01-01T00:00:00"
                                         ]
                                     ],
                                     []
                                 ]
                             ]
                         ],
                         [
                             "vevent",
                             [
                                 [
                                     "uid",
                                     {},
                                     "text",
                                     "a0b5a363-e56f-490b-bfa7-89111b0fdd9b"
                                 ],
                                 [
                                     "transp",
                                     {},
                                     "text",
                                     "OPAQUE"
                                 ],
                                 [
                                     "dtstart",
                                     {
                                         "tzid": "Asia\\/Saigon"
                                     },
                                     "date-time",
                                     "2025-04-19T11:00:00"
                                 ],
                                 [
                                     "duration",
                                     {},
                                     "duration",
                                     "PT30M"
                                 ],
                                 [
                                     "class",
                                     {},
                                     "text",
                                     "PUBLIC"
                                 ],
                                 [
                                     "summary",
                                     {},
                                     "text",
                                     "Title 1"
                                 ],
                                 [
                                     "description",
                                     {},
                                     "text",
                                     "note tung"
                                 ],
                                 [
                                     "organizer",
                                     {
                                         "cn": "John1 Doe1"
                                     },
                                     "cal-address",
                                     "mailto:user1@open-paas.org"
                                 ],
                                 [
                                     "attendee",
                                     {
                                         "partstat": "NEEDS-ACTION",
                                         "rsvp": "TRUE",
                                         "role": "REQ-PARTICIPANT",
                                         "cutype": "INDIVIDUAL",
                                         "cn": "John2 Doe2",
                                         "schedule-status": "1.1"
                                     },
                                     "cal-address",
                                     "mailto:user2@open-paas.org"
                                 ],
                                 [
                                     "attendee",
                                     {
                                         "partstat": "ACCEPTED",
                                         "rsvp": "FALSE",
                                         "role": "CHAIR",
                                         "cutype": "INDIVIDUAL"
                                     },
                                     "cal-address",
                                     "mailto:user1@open-paas.org"
                                 ],
                                 [
                                     "dtstamp",
                                     {},
                                     "date-time",
                                     "2025-04-18T07:47:48Z"
                                 ],
                                 [
                                     "location",
                                     {},
                                     "text",
                                     "Room 42, Main Office"
                                 ]
                             ],
                             []
                         ]
                     ]
                 ],
                 "import": true,
                 "etag": "\\"f066260d3a4fca51ae0de0618e9555cc\\""
             }""";

        CalendarEventMessage createdMessage = CalendarEventMessage.CreatedOrUpdated.deserialize(json.getBytes(StandardCharsets.UTF_8));

        assertThat(createdMessage.eventPath)
            .isEqualTo("/calendars/6801fcef72cc50005a04e5fb/6801fcef72cc50005a04e5fb/a0b5a363-e56f-490b-bfa7-89111b0fdd9b.ics");
        assertThat(createdMessage.isImport).isTrue();

        Set<EventFields> eventProperties = EventFieldConverter.from(createdMessage).events();

        assertThat(eventProperties).hasSize(1);
        EventFields eventFieldsActual = eventProperties.iterator().next();

        EventFields eventFieldsExpected = EventFields.builder()
            .calendarURL(new CalendarURL(new OpenPaaSId("6801fcef72cc50005a04e5fb"), new OpenPaaSId("6801fcef72cc50005a04e5fb")))
            .uid(new EventUid("a0b5a363-e56f-490b-bfa7-89111b0fdd9b"))
            .summary("Title 1")
            .location("Room 42, Main Office")
            .description("note tung")
            .clazz("PUBLIC")
            .start(Instant.parse("2025-04-19T04:00:00Z"))
            .end(Instant.parse("2025-04-19T04:30:00Z"))
            .dtStamp(Instant.parse("2025-04-18T07:47:48Z"))
            .organizer(EventFields.Person.of("John1 Doe1", "user1@open-paas.org"))
            .addAttendee(EventFields.Person.of("John2 Doe2", "user2@open-paas.org"))
            .addAttendee(EventFields.Person.of(null, "user1@open-paas.org"))
            .resourceName("a0b5a363-e56f-490b-bfa7-89111b0fdd9b.ics")
            .build();

        assertThat(eventFieldsActual).isEqualTo(eventFieldsExpected);
    }

    @Test
    void fromCreatedMessageShouldKeepEventFieldsWhenOnlyAttendeesAreMalformed() throws AddressException {
        String json = """
            {
                "eventPath": "/calendars/6801fcef72cc50005a04e5fb/6801fcef72cc50005a04e5fb/malformed-attendee-event.ics",
                "event": [
                    "vcalendar",
                    [["version", {}, "text", "2.0"]],
                    [[
                        "vevent",
                        [
                            ["uid", {}, "text", "malformed-attendee-event"],
                            ["dtstart", {"tzid": "Asia/Saigon"}, "date-time", "2025-04-19T11:00:00"],
                            ["dtend", {"tzid": "Asia/Saigon"}, "date-time", "2025-04-19T11:30:00"],
                            ["summary", {}, "text", "Malformed attendee event"],
                            ["organizer", {"cn": "John1 Doe1"}, "cal-address", "mailto:user1@open-paas.org"],
                            ["attendee", {"cutype": "INDIVIDUAL", "cn": "Radia OUBRAHAM"}, "cal-address", "urn:uuid:radia-oubraham"],
                            ["dtstamp", {}, "date-time", "2025-04-18T07:47:48Z"]
                        ],
                        []
                    ]]
                ],
                "import": false
            }""";

        CalendarEventMessage createdMessage = CalendarEventMessage.CreatedOrUpdated.deserialize(json.getBytes(StandardCharsets.UTF_8));

        Set<EventFields> eventProperties = EventFieldConverter.from(createdMessage).events();

        assertThat(eventProperties).hasSize(1);
        EventFields eventFieldsActual = eventProperties.iterator().next();
        EventFields.Person expectedOrganizer = EventFields.Person.of("John1 Doe1", "user1@open-paas.org");
        assertSoftly(softly -> {
            softly.assertThat(eventFieldsActual.uid()).isEqualTo(new EventUid("malformed-attendee-event"));
            softly.assertThat(eventFieldsActual.summary()).isEqualTo("Malformed attendee event");
            softly.assertThat(eventFieldsActual.start()).isEqualTo(Instant.parse("2025-04-19T04:00:00Z"));
            softly.assertThat(eventFieldsActual.end()).isEqualTo(Instant.parse("2025-04-19T04:30:00Z"));
            softly.assertThat(eventFieldsActual.dtStamp()).isEqualTo(Instant.parse("2025-04-18T07:47:48Z"));
            softly.assertThat(eventFieldsActual.organizer()).isEqualTo(expectedOrganizer);
            softly.assertThat(eventFieldsActual.attendees()).isEmpty();
        });
    }

    @Test
    void fromDeletedMessageShouldExtractUidWhenAttendeeIsMalformed() {
        String json = """
            {
                "eventPath": "/calendars/6801fcef72cc50005a04e5fb/6801fcef72cc50005a04e5fb/malformed-attendee-event.ics",
                "event": [
                    "vcalendar",
                    [["version", {}, "text", "2.0"]],
                    [[
                        "vevent",
                        [
                            ["uid", {}, "text", "malformed-attendee-event"],
                            ["dtstart", {"tzid": "Asia/Saigon"}, "date-time", "2025-04-19T11:00:00"],
                            ["dtend", {"tzid": "Asia/Saigon"}, "date-time", "2025-04-19T11:30:00"],
                            ["summary", {}, "text", "Malformed attendee event"],
                            ["organizer", {"cn": "John1 Doe1"}, "cal-address", "mailto:user1@open-paas.org"],
                            ["attendee", {"cutype": "INDIVIDUAL", "cn": "Radia OUBRAHAM"}, "cal-address", "mailto:Radia%20OUBRAHAM%20%3Croubraham@example.ltd%3E"],
                            ["dtstamp", {}, "date-time", "2025-04-18T07:47:48Z"]
                        ],
                        []
                    ]]
                ],
                "import": false
            }""";

        CalendarEventMessage.Deleted deletedMessage = CalendarEventMessage.Deleted.deserialize(json.getBytes(StandardCharsets.UTF_8));

        assertThat(deletedMessage.extractEventUid())
            .containsExactly(new EventUid("malformed-attendee-event"));
    }

    @Test
    void fromCreatedMessageShouldKeepEventFieldsWhenOrganizerIsMalformed() throws AddressException {
        String json = """
            {
                "eventPath": "/calendars/6801fcef72cc50005a04e5fb/6801fcef72cc50005a04e5fb/malformed-organizer-event.ics",
                "event": [
                    "vcalendar",
                    [["version", {}, "text", "2.0"]],
                    [[
                        "vevent",
                        [
                            ["uid", {}, "text", "malformed-organizer-event"],
                            ["dtstart", {"tzid": "Asia/Saigon"}, "date-time", "2025-04-19T11:00:00"],
                            ["dtend", {"tzid": "Asia/Saigon"}, "date-time", "2025-04-19T11:30:00"],
                            ["summary", {}, "text", "Malformed organizer event"],
                            ["organizer", {}, "cal-address", "mailto:ORGANIZER"],
                            ["attendee", {"cutype": "INDIVIDUAL", "cn": "John2 Doe2"}, "cal-address", "mailto:user2@open-paas.org"],
                            ["dtstamp", {}, "date-time", "2025-04-18T07:47:48Z"]
                        ],
                        []
                    ]]
                ],
                "import": false
            }""";

        CalendarEventMessage createdMessage = CalendarEventMessage.CreatedOrUpdated.deserialize(json.getBytes(StandardCharsets.UTF_8));

        Set<EventFields> eventProperties = EventFieldConverter.from(createdMessage).events();

        assertThat(eventProperties).hasSize(1);
        EventFields eventFieldsActual = eventProperties.iterator().next();
        EventFields.Person expectedAttendee = EventFields.Person.of("John2 Doe2", "user2@open-paas.org");
        assertSoftly(softly -> {
            softly.assertThat(eventFieldsActual.uid()).isEqualTo(new EventUid("malformed-organizer-event"));
            softly.assertThat(eventFieldsActual.summary()).isEqualTo("Malformed organizer event");
            softly.assertThat(eventFieldsActual.start()).isEqualTo(Instant.parse("2025-04-19T04:00:00Z"));
            softly.assertThat(eventFieldsActual.end()).isEqualTo(Instant.parse("2025-04-19T04:30:00Z"));
            softly.assertThat(eventFieldsActual.dtStamp()).isEqualTo(Instant.parse("2025-04-18T07:47:48Z"));
            softly.assertThat(eventFieldsActual.organizer()).isNull();
            softly.assertThat(eventFieldsActual.attendees())
                .containsExactly(expectedAttendee);
        });
    }

    @Test
    void fromDeletedMessageShouldExtractUidWhenOrganizerIsMalformed() {
        String json = """
            {
                "eventPath": "/calendars/6801fcef72cc50005a04e5fb/6801fcef72cc50005a04e5fb/malformed-organizer-event.ics",
                "event": [
                    "vcalendar",
                    [["version", {}, "text", "2.0"]],
                    [[
                        "vevent",
                        [
                            ["uid", {}, "text", "malformed-organizer-event"],
                            ["dtstart", {"tzid": "Asia/Saigon"}, "date-time", "2025-04-19T11:00:00"],
                            ["dtend", {"tzid": "Asia/Saigon"}, "date-time", "2025-04-19T11:30:00"],
                            ["summary", {}, "text", "Malformed organizer event"],
                            ["organizer", {}, "cal-address", "mailto:ORGANIZER"],
                            ["attendee", {"cutype": "INDIVIDUAL", "cn": "John2 Doe2"}, "cal-address", "mailto:user2@open-paas.org"],
                            ["dtstamp", {}, "date-time", "2025-04-18T07:47:48Z"]
                        ],
                        []
                    ]]
                ],
                "import": false
            }""";

        CalendarEventMessage.Deleted deletedMessage = CalendarEventMessage.Deleted.deserialize(json.getBytes(StandardCharsets.UTF_8));

        assertThat(deletedMessage.extractEventUid())
            .containsExactly(new EventUid("malformed-organizer-event"));
    }

    @Test
    void hasVEventShouldBeFalseWhenCalendarOnlyContainsAVTodo() {
        String json = """
            {
                "eventPath": "/calendars/5f859a35e488d7002632459a/28762502-ad59-4044-8467-ddbb4a3aa0f1/d91e9fa9-ab9d-4745-bc04-f5fd0d490fc7.ics",
                "event": ["vcalendar",
                    [["prodid", {}, "text", "-//Mozilla.org/NONSGML Mozilla Calendar V1.1//EN"], ["version", {}, "text", "2.0"]],
                    [["vtodo",
                        [["dtstamp", {}, "date-time", "2026-11-03T15:10:51Z"],
                         ["uid", {}, "text", "d91e9fa9-ab9d-4745-bc04-f5fd0d490fc7"],
                         ["summary", {}, "text", "suivi AKH"],
                         ["percent-complete", {}, "integer", 0]],
                        []]]],
                "import": false
            }
            """;

        CalendarEventMessage.CreatedOrUpdated message = CalendarEventMessage.CreatedOrUpdated.deserialize(json.getBytes(StandardCharsets.UTF_8));

        assertThat(message.hasVEvent()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"2147483648", "\"x\"", "\"\""})
    void fromShouldIgnoreAnInvalidSequence(String sequence) {
        String json = """
            {"eventPath":"/calendars/base1/calendar1/event1.ics",
             "event":["vcalendar",[],[["vevent",[
                ["uid",{},"text","event-1"],
                ["dtstart",{},"date-time","2025-04-19T10:00:00Z"],
                ["sequence",{},"integer",%s]],[]]]],
             "import":false}""".formatted(sequence);

        CalendarEventMessage message = CalendarEventMessage.CreatedOrUpdated.deserialize(json.getBytes(StandardCharsets.UTF_8));

        EventFields fields = EventFieldConverter.from(message).events().iterator().next();
        assertSoftly(softly -> {
            softly.assertThat(fields.uid()).isEqualTo(new EventUid("event-1"));
            softly.assertThat(fields.sequence()).isEmpty();
        });
    }

    @Test
    void fromShouldIgnoreARecurrenceIdWithoutValue() {
        String json = """
            {"eventPath":"/calendars/base1/calendar1/event1.ics",
             "event":["vcalendar",[],[["vevent",[
                ["uid",{},"text","event-1"],
                ["dtstart",{},"date-time","2025-04-19T10:00:00Z"],
                ["recurrence-id",{},"date-time"]],[]]]],
             "import":false}""";

        CalendarEventMessage message = CalendarEventMessage.CreatedOrUpdated.deserialize(json.getBytes(StandardCharsets.UTF_8));

        EventFields fields = EventFieldConverter.from(message).events().iterator().next();
        assertSoftly(softly -> {
            softly.assertThat(fields.uid()).isEqualTo(new EventUid("event-1"));
            softly.assertThat(fields.recurrenceId()).isEmpty();
        });
    }

    private static Instant dtStart(String tzidParameter, String value) {
        String json = """
            {"eventPath":"/calendars/base1/calendar1/event1.ics",
             "event":["vcalendar",[],[["vevent",[
                ["uid",{},"text","event-1"],
                ["dtstart",%s,"date-time","%s"]],[]]]],
             "import":false}""".formatted(tzidParameter, value);

        CalendarEventMessage message = CalendarEventMessage.CreatedOrUpdated.deserialize(json.getBytes(StandardCharsets.UTF_8));

        return EventFieldConverter.from(message).events().iterator().next().start();
    }

    @Test
    void dateTimeWithTzidShouldBeReadInThatZone() {
        assertThat(dtStart("{\"tzid\":\"Europe/Paris\"}", "2026-11-18T10:00:00"))
            .isEqualTo(Instant.parse("2026-11-18T09:00:00Z"));
    }

    @Test
    void dateTimeWithoutTzidNorOffsetShouldBeReadAsUtc() {
        assertThat(dtStart("{}", "2026-11-18T10:00:00"))
            .isEqualTo(Instant.parse("2026-11-18T10:00:00Z"));
    }

    @Test
    void dateTimeOffsetShouldWinOverTzid() {
        assertThat(dtStart("{\"tzid\":\"Europe/Paris\"}", "2026-11-18T10:00:00+05:00"))
            .isEqualTo(Instant.parse("2026-11-18T05:00:00Z"));
    }

    @Test
    void dateTimeWithUnknownTzidShouldBeReadAsGmt() {
        assertThat(dtStart("{\"tzid\":\"Not/AZone\"}", "2026-11-18T10:00:00"))
            .isEqualTo(Instant.parse("2026-11-18T10:00:00Z"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-a-date", "2026-11-18", "2026-02-30T10:00:00", "2026-11-18T10:00:00+25:00"})
    void invalidDateTimeShouldBeRejected(String value) {
        assertThatThrownBy(() -> dtStart("{}", value))
            .isInstanceOf(CalendarEventDeserializeException.class);
    }

    private static final CalendarURL REINDEX_URL = new CalendarURL(new OpenPaaSId("6801fcef72cc50005a04e5fb"), new OpenPaaSId("6801fcef72cc50005a04e5fb"));

    /**
     * The event indexed from the jCal Sabre publishes, as {@link EventIndexerConsumer} does.
     */
    private static EventFields live(String calendarComponents) {
        String json = """
            {"eventPath": "/calendars/6801fcef72cc50005a04e5fb/6801fcef72cc50005a04e5fb/event.ics",
             "event": ["vcalendar", [["version", {}, "text", "2.0"]], [%s]]}""".formatted(calendarComponents);
        return EventFieldConverter.from(CalendarEventMessage.CreatedOrUpdated.deserialize(json.getBytes(StandardCharsets.UTF_8)))
            .events().iterator().next();
    }

    /**
     * The same event indexed from its ICS, as the WebAdmin reindexing does.
     */
    private static EventFields reindexed(String vevent) {
        String ics = ("BEGIN:VCALENDAR\nVERSION:2.0\n" + vevent + "END:VCALENDAR\n").replace("\n", "\r\n");
        VEvent vEvent = CalendarUtil.parseIcs(ics).<VEvent>getComponent(Component.VEVENT).orElseThrow();
        return EventFields.fromVEvent(vEvent, REINDEX_URL, "event.ics");
    }

    @Test
    void recurrenceIdShouldWinOverRruleWhateverTheOrder() {
        EventFields live = live("""
            ["vevent", [["uid", {}, "text", "event-1"],
                        ["dtstamp", {}, "date-time", "2025-01-01T00:00:00Z"],
                        ["dtstart", {}, "date", "2025-04-02"],
                        ["recurrence-id", {}, "date", "2025-04-02"],
                        ["rrule", {}, "recur", {"freq": "DAILY"}]], []]""");
        EventFields reindexed = reindexed("""
            BEGIN:VEVENT
            UID:event-1
            DTSTAMP:20250101T000000Z
            DTSTART;VALUE=DATE:20250402
            RECURRENCE-ID;VALUE=DATE:20250402
            RRULE:FREQ=DAILY
            END:VEVENT
            """);

        assertSoftly(softly -> {
            softly.assertThat(live.isRecurrentMaster()).isFalse();
            softly.assertThat(live.isRecurrentMaster()).isEqualTo(reindexed.isRecurrentMaster());
        });
    }

    @Test
    void rruleWithoutRecurrenceIdShouldBeAMaster() {
        EventFields live = live("""
            ["vevent", [["uid", {}, "text", "event-1"],
                        ["dtstart", {}, "date", "2025-04-02"],
                        ["rrule", {}, "recur", {"freq": "DAILY"}]], []]""");

        assertThat(live.isRecurrentMaster()).isTrue();
    }

    @Test
    void eventWithoutRruleNorRecurrenceIdShouldNotTellWhetherItIsAMaster() {
        EventFields live = live("""
            ["vevent", [["uid", {}, "text", "event-1"],
                        ["dtstart", {}, "date", "2025-04-02"]], []]""");

        assertThat(live.isRecurrentMaster()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  "})
    void blankOpenPaasPropertiesShouldNotBeIndexed(String blank) {
        EventFields live = live("""
            ["vevent", [["uid", {}, "text", "event-1"],
                        ["dtstart", {}, "date-time", "2025-04-02T10:00:00Z"],
                        ["x-openpaas-videoconference", {}, "unknown", "%s"],
                        ["x-openpaas-booking-link", {}, "text", "%s"]], []]""".formatted(blank, blank));
        EventFields reindexed = reindexed("""
            BEGIN:VEVENT
            UID:event-1
            DTSTART:20250402T100000Z
            X-OPENPAAS-VIDEOCONFERENCE:%s
            X-OPENPAAS-BOOKING-LINK:%s
            END:VEVENT
            """.formatted(blank, blank));

        assertSoftly(softly -> {
            softly.assertThat(live.videoconferenceUrl()).isNull();
            softly.assertThat(live.bookingLinkId()).isNull();
            softly.assertThat(reindexed.videoconferenceUrl()).isNull();
            softly.assertThat(reindexed.bookingLinkId()).isNull();
        });
    }

    @Test
    void firstNonBlankOpenPaasPropertiesShouldBeIndexed() {
        EventFields live = live("""
            ["vevent", [["uid", {}, "text", "event-1"],
                        ["dtstart", {}, "date-time", "2025-04-02T10:00:00Z"],
                        ["x-openpaas-videoconference", {}, "unknown", " "],
                        ["x-openpaas-videoconference", {}, "unknown", "https://visio.example.org/first"],
                        ["x-openpaas-videoconference", {}, "unknown", "https://visio.example.org/second"],
                        ["x-openpaas-booking-link", {}, "text", "first"],
                        ["x-openpaas-booking-link", {}, "text", "second"]], []]""");
        EventFields reindexed = reindexed("""
            BEGIN:VEVENT
            UID:event-1
            DTSTART:20250402T100000Z
            X-OPENPAAS-VIDEOCONFERENCE:\s
            X-OPENPAAS-VIDEOCONFERENCE:https://visio.example.org/first
            X-OPENPAAS-VIDEOCONFERENCE:https://visio.example.org/second
            X-OPENPAAS-BOOKING-LINK:first
            X-OPENPAAS-BOOKING-LINK:second
            END:VEVENT
            """);

        assertSoftly(softly -> {
            softly.assertThat(live.videoconferenceUrl()).isEqualTo("https://visio.example.org/first");
            softly.assertThat(live.bookingLinkId()).isEqualTo("first");
            softly.assertThat(live.videoconferenceUrl()).isEqualTo(reindexed.videoconferenceUrl());
            softly.assertThat(live.bookingLinkId()).isEqualTo(reindexed.bookingLinkId());
        });
    }

    @Test
    void textValuesShouldBeTrimmedAsTheReindexingDoes() {
        EventFields live = live("""
            ["vevent", [["uid", {}, "text", "event-1 "],
                        ["dtstamp", {}, "date-time", "2025-01-01T00:00:00Z"],
                        ["dtstart", {}, "date", "2025-04-02"],
                        ["summary", {}, "text", " \\tWeekly \\u0001"],
                        ["location", {}, "text", "Room 1 "],
                        ["description", {}, "text", " \\n Agenda \\n "],
                        ["class", {}, "text", "PUBLIC "],
                        ["x-openpaas-videoconference", {}, "unknown", " https://visio.example.org/abc "]], []]""");
        EventFields reindexed = reindexed("""
            BEGIN:VEVENT
            UID:event-1\s
            DTSTAMP:20250101T000000Z
            DTSTART;VALUE=DATE:20250402
            SUMMARY:\s\tWeekly \u0001
            LOCATION:Room 1\s
            DESCRIPTION:\s\\n Agenda \\n\s
            CLASS:PUBLIC\s
            X-OPENPAAS-VIDEOCONFERENCE: https://visio.example.org/abc\s
            END:VEVENT
            """);

        assertSoftly(softly -> {
            softly.assertThat(live.uid()).isEqualTo(new EventUid("event-1"));
            softly.assertThat(live.summary()).isEqualTo("Weekly");
            softly.assertThat(live.description()).isEqualTo("\n Agenda \n");
            softly.assertThat(live.uid()).isEqualTo(reindexed.uid());
            softly.assertThat(live.summary()).isEqualTo(reindexed.summary());
            softly.assertThat(live.location()).isEqualTo(reindexed.location());
            softly.assertThat(live.description()).isEqualTo(reindexed.description());
            softly.assertThat(live.clazz()).isEqualTo(reindexed.clazz());
            softly.assertThat(live.videoconferenceUrl()).isEqualTo(reindexed.videoconferenceUrl());
        });
    }

    @Test
    void trimAsIcal4jShouldKeepLineBreaksAndNonAsciiSpaces() {
        assertSoftly(softly -> {
            softly.assertThat(EventFieldConverter.EventPropertyDeserializer.trimAsIcal4j("\n x \n\t")).isEqualTo("\n x \n");
            softly.assertThat(EventFieldConverter.EventPropertyDeserializer.trimAsIcal4j("\u00a0x\u00a0")).isEqualTo("\u00a0x\u00a0");
            softly.assertThat(EventFieldConverter.EventPropertyDeserializer.trimAsIcal4j(" \r\u0000 ")).isEmpty();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"-_-_-_-_-_-_-_-",
        "-::~:~::~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~::~:~::-"})
    void visioFooterOfTheDescriptionShouldNotBeIndexed(String separator) {
        String description = "Agenda\n" + separator + "\nVisio: https://visio.example.org/abc\n" + separator;
        EventFields live = live("""
            ["vevent", [["uid", {}, "text", "event-1"],
                        ["dtstart", {}, "date-time", "2025-04-02T10:00:00Z"],
                        ["description", {}, "text", "%s"]], []]""".formatted(description.replace("\n", "\\n")));
        EventFields reindexed = reindexed("""
            BEGIN:VEVENT
            UID:event-1
            DTSTART:20250402T100000Z
            DESCRIPTION:%s
            END:VEVENT
            """.formatted(description.replace("\n", "\\n")));

        assertSoftly(softly -> {
            softly.assertThat(live.description()).isEqualTo("Agenda");
            softly.assertThat(live.description()).isEqualTo(reindexed.description());
        });
    }

    @Test
    void descriptionHoldingOnlyAFooterShouldNotBeIndexed() {
        EventFields live = live("""
            ["vevent", [["uid", {}, "text", "event-1"],
                        ["dtstart", {}, "date-time", "2025-04-02T10:00:00Z"],
                        ["description", {}, "text", "-_-_-_-_-_-_-_-\\nVisio: https://visio.example.org/abc\\n-_-_-_-_-_-_-_-"]], []]""");

        assertThat(live.description()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"""
        ["dtend", {}, "date-time", "2025-04-02T11:00:00Z"],
        ["duration", {}, "duration", "PT5H"]""", """
        ["duration", {}, "duration", "PT5H"],
        ["dtend", {}, "date-time", "2025-04-02T11:00:00Z"]"""})
    void dtEndShouldWinOverDuration(String endProperties) {
        EventFields live = live("""
            ["vevent", [["uid", {}, "text", "event-1"],
                        ["dtstart", {}, "date-time", "2025-04-02T10:00:00Z"],%s], []]""".formatted(endProperties));
        EventFields reindexed = reindexed("""
            BEGIN:VEVENT
            UID:event-1
            DTSTART:20250402T100000Z
            DTEND:20250402T110000Z
            DURATION:PT5H
            END:VEVENT
            """);

        assertSoftly(softly -> {
            softly.assertThat(live.end()).isEqualTo(Instant.parse("2025-04-02T11:00:00Z"));
            softly.assertThat(live.end()).isEqualTo(reindexed.end());
        });
    }

    private static final String CUSTOM_VTIMEZONE_JCAL = """
        ["vtimezone", [["tzid", {}, "text", "Custom/Zone"]], [
            ["standard", [["dtstart", {}, "date-time", "1970-10-25T03:00:00"], ["tzoffsetfrom", {}, "utc-offset", "+02:00"],
                          ["tzoffsetto", {}, "utc-offset", "+01:00"], ["rrule", {}, "recur", {"freq": "YEARLY", "bymonth": 10, "byday": "-1SU"}]], []],
            ["daylight", [["dtstart", {}, "date-time", "1970-03-29T02:00:00"], ["tzoffsetfrom", {}, "utc-offset", "+01:00"],
                          ["tzoffsetto", {}, "utc-offset", "+02:00"], ["rrule", {}, "recur", {"freq": "YEARLY", "bymonth": [3], "byday": ["-1SU"]}]], []]]]""";

    private static final String CUSTOM_VTIMEZONE_ICS = """
        BEGIN:VTIMEZONE
        TZID:Custom/Zone
        BEGIN:STANDARD
        DTSTART:19701025T030000
        TZOFFSETFROM:+0200
        TZOFFSETTO:+0100
        RRULE:FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU
        END:STANDARD
        BEGIN:DAYLIGHT
        DTSTART:19700329T020000
        TZOFFSETFROM:+0100
        TZOFFSETTO:+0200
        RRULE:FREQ=YEARLY;BYMONTH=3;BYDAY=-1SU
        END:DAYLIGHT
        END:VTIMEZONE
        """;

    @Test
    void liveIndexingShouldUseTheVTimezoneOfTheEvent() {
        EventFields live = live("""
            ["vevent", [["uid", {}, "text", "event-1"],
                        ["dtstart", {"tzid": "Custom/Zone"}, "date-time", "2025-03-31T00:00:00"],
                        ["dtend", {"tzid": "Custom/Zone"}, "date-time", "2025-11-03T00:00:00"]], []],
            """ + CUSTOM_VTIMEZONE_JCAL);
        EventFields reindexed = reindexed(CUSTOM_VTIMEZONE_ICS + """
            BEGIN:VEVENT
            UID:event-1
            DTSTART;TZID=Custom/Zone:20250331T000000
            DTEND;TZID=Custom/Zone:20251103T000000
            END:VEVENT
            """);

        assertSoftly(softly -> {
            softly.assertThat(live.start()).isEqualTo(Instant.parse("2025-03-30T22:00:00Z"));
            softly.assertThat(live.end()).isEqualTo(Instant.parse("2025-11-02T23:00:00Z"));
            softly.assertThat(live.start()).isEqualTo(reindexed.start());
            softly.assertThat(live.end()).isEqualTo(reindexed.end());
        });
    }

    @Test
    void vtimezoneShouldBeFoundWhateverItsPlaceInTheCalendar() {
        EventFields live = live(CUSTOM_VTIMEZONE_JCAL + """
            ,
            ["vevent", [["uid", {}, "text", "event-1"],
                        ["dtstart", {"tzid": "Custom/Zone"}, "date-time", "2025-03-31T00:00:00"]], []]""");

        assertThat(live.start()).isEqualTo(Instant.parse("2025-03-30T22:00:00Z"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "Romance Standard Time | 2025-11-02T00:30:00 | Romance Standard Time:20251102T003000",
        "India Standard Time | 2022-03-22T17:05:00 | India Standard Time:20220322T170500",
        "UTC+01:00 | 2022-03-22T02:30:00 | \"UTC+01:00\":20220322T023000",
        "EST | 2025-03-30T02:30:00 | EST:20250330T023000",
        "europe/paris | 2025-03-30T02:30:00 | europe/paris:20250330T023000",
        "Not/AZone | 2025-03-30T02:30:00 | Not/AZone:20250330T023000",
        "Africa/Casablanca | 2066-03-27T15:45:00 | Africa/Casablanca:20660327T154500",
        "Europe/Paris | 2025-03-30T02:30:00 | Europe/Paris:20250330T023000",
        "Europe/Paris | 2025-10-26T02:30:00 | Europe/Paris:20251026T023000"})
    void tzidWithoutVTimezoneShouldBeResolvedAsTheReindexingDoes(String tzid, String jcalValue, String icsValue) {
        EventFields live = live("""
            ["vevent", [["uid", {}, "text", "event-1"],
                        ["dtstart", {"tzid": "%s"}, "date-time", "%s"]], []]""".formatted(tzid, jcalValue));
        EventFields reindexed = reindexed("""
            BEGIN:VEVENT
            UID:event-1
            DTSTART;TZID=%s
            END:VEVENT
            """.formatted(icsValue));

        assertThat(live.start()).isEqualTo(reindexed.start());
    }

    @Test
    void windowsZoneNameShouldBeResolved() {
        EventFields live = live("""
            ["vevent", [["uid", {}, "text", "event-1"],
                        ["dtstart", {"tzid": "Romance Standard Time"}, "date-time", "2025-11-02T00:30:00"]], []]""");

        assertThat(live.start()).isEqualTo(Instant.parse("2025-11-01T23:30:00Z"));
    }

    @Test
    void vtimezoneOfAGloballyKnownTzidShouldNotOverrideIt() {
        EventFields live = live("""
            ["vevent", [["uid", {}, "text", "event-1"],
                        ["dtstart", {"tzid": "Europe/Paris"}, "date-time", "2025-03-31T00:00:00"]], []],
            """ + CUSTOM_VTIMEZONE_JCAL.replace("Custom/Zone", "Europe/Paris").replace("+02:00", "+05:00"));

        assertThat(live.start()).isEqualTo(Instant.parse("2025-03-30T22:00:00Z"));
    }

    @Test
    void unreadableVTimezoneShouldBeHandledAsAnUnknownTzid() {
        EventFields live = live("""
            ["vevent", [["uid", {}, "text", "event-1"],
                        ["dtstart", {"tzid": "Custom/Zone"}, "date-time", "2025-03-31T00:00:00"]], []],
            """ + CUSTOM_VTIMEZONE_JCAL.replace("\"freq\": \"YEARLY\"", "\"freq\": \"YEARLY;BYHOUR=1\""));

        assertThat(live.start()).isEqualTo(Instant.parse("2025-03-31T00:00:00Z"));
    }

    @Test
    void vtimezoneOfSubDailyRulesShouldBeHandledAsAnUnknownTzid() {
        EventFields live = live("""
            ["vevent", [["uid", {}, "text", "event-1"],
                        ["dtstart", {"tzid": "Custom/Zone"}, "date-time", "2025-03-31T00:00:00"]], []],
            """ + CUSTOM_VTIMEZONE_JCAL.replace("\"freq\": \"YEARLY\"", "\"freq\": \"MINUTELY\""));
        EventFields reindexed = reindexed(CUSTOM_VTIMEZONE_ICS.replace("FREQ=YEARLY", "FREQ=MINUTELY") + """
            BEGIN:VEVENT
            UID:event-1
            DTSTART;TZID=Custom/Zone:20250331T000000
            END:VEVENT
            """);

        assertSoftly(softly -> {
            softly.assertThat(live.start()).isEqualTo(Instant.parse("2025-03-31T00:00:00Z"));
            softly.assertThat(live.start()).isEqualTo(reindexed.start());
        });
    }

    @Test
    void firstDefinitionOfATzidShouldWinAsForTheReindexing() {
        String otherDefinitionJcal = CUSTOM_VTIMEZONE_JCAL.replace("+02:00", "+05:00").replace("+01:00", "+04:00");
        String otherDefinitionIcs = CUSTOM_VTIMEZONE_ICS.replace("+0200", "+0500").replace("+0100", "+0400");
        EventFields live = live(CUSTOM_VTIMEZONE_JCAL + ",\n" + otherDefinitionJcal + """
            ,
            ["vevent", [["uid", {}, "text", "event-1"],
                        ["dtstart", {"tzid": "Custom/Zone"}, "date-time", "2025-03-31T00:00:00"]], []]""");
        EventFields reindexed = reindexed(CUSTOM_VTIMEZONE_ICS + otherDefinitionIcs + """
            BEGIN:VEVENT
            UID:event-1
            DTSTART;TZID=Custom/Zone:20250331T000000
            END:VEVENT
            """);

        assertSoftly(softly -> {
            softly.assertThat(live.start()).isEqualTo(reindexed.start());
            softly.assertThat(live.start()).isEqualTo(Instant.parse("2025-03-30T22:00:00Z"));
        });
    }

    @Test
    void durationInDaysShouldBeNominalAcrossDstChange() {
        EventFields live = live("""
            ["vevent", [["uid", {}, "text", "event-1"],
                        ["dtstamp", {}, "date-time", "2025-01-01T00:00:00Z"],
                        ["dtstart", {"tzid": "Europe/Paris"}, "date-time", "2025-03-29T10:00:00"],
                        ["duration", {}, "duration", "P1D"]], []]""");

        assertThat(live.end()).isEqualTo(Instant.parse("2025-03-30T08:00:00Z"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "{\"tzid\": \"Australia/Lord_Howe\"} | date-time | 2025-03-30T00:00:00 | P2W | ;TZID=Australia/Lord_Howe:20250330T000000",
        "{\"tzid\": \"Europe/Paris\"} | date-time | 2025-03-29T10:00:00 | P1DT1H | ;TZID=Europe/Paris:20250329T100000",
        "{\"tzid\": \"Europe/Paris\"} | date-time | 2025-03-29T10:00:00 | PT24H | ;TZID=Europe/Paris:20250329T100000",
        "{\"tzid\": \"Europe/Paris\"} | date-time | 2025-10-27T10:00:00 | -P2D | ;TZID=Europe/Paris:20251027T100000",
        "{\"tzid\": \"Romance Standard Time\"} | date-time | 2025-03-29T10:00:00 | P1D | ;TZID=Romance Standard Time:20250329T100000",
        "{} | date-time | 2025-03-29T10:00:00Z | P1D | :20250329T100000Z",
        "{} | date-time | 2025-03-29T10:00:00 | P1D | :20250329T100000",
        "{} | date | 2025-03-29 | P1D | ;VALUE=DATE:20250329"})
    void durationEndShouldBeTheOneOfTheReindexing(String parameters, String type, String jcalValue, String duration, String icsStart) {
        EventFields live = live("""
            ["vevent", [["uid", {}, "text", "event-1"],
                        ["dtstart", %s, "%s", "%s"],
                        ["duration", {}, "duration", "%s"]], []]""".formatted(parameters, type, jcalValue, duration));
        EventFields reindexed = reindexed("""
            BEGIN:VEVENT
            UID:event-1
            DTSTART%s
            DURATION:%s
            END:VEVENT
            """.formatted(icsStart, duration));

        assertThat(live.end()).isEqualTo(reindexed.end());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "{} | date | 2025-03-19 | ;VALUE=DATE:20250319 | 20250319",
        "{} | date-time | 2025-03-19T10:00:00Z | :20250319T100000Z | 20250319T100000Z",
        "{} | date-time | 2025-03-19T10:00:00 | :20250319T100000 | 20250319T100000",
        "{\"tzid\": \"Europe/Paris\"} | date-time | 2025-03-19T10:00:00 | ;TZID=Europe/Paris:20250319T100000 | 20250319T100000",
        "{\"tzid\": \"Europe/Paris\"} | date-time | 2025-03-30T02:30:00 | ;TZID=Europe/Paris:20250330T023000 | 20250330T033000",
        "{\"tzid\": \"Romance Standard Time\"} | date-time | 2025-03-30T02:30:00 | ;TZID=Romance Standard Time:20250330T023000 | 20250330T033000",
        "{\"tzid\": \"Not/AZone\"} | date-time | 2025-03-30T02:30:00 | ;TZID=Not/AZone:20250330T023000 | 20250330T023000",
        "{\"tzid\": \"EST\"} | date-time | 2025-03-09T02:30:00 | ;TZID=EST:20250309T023000 | 20250309T023000"})
    void recurrenceIdShouldBeTheSameForLiveAndReindex(String parameters, String type, String jcalValue, String icsValue, String expected) {
        EventFields live = live("""
            ["vevent", [["uid", {}, "text", "event-1"],
                        ["dtstamp", {}, "date-time", "2025-01-01T00:00:00Z"],
                        ["dtstart", %s, "%s", "%s"],
                        ["recurrence-id", %s, "%s", "%s"]], []]""".formatted(parameters, type, jcalValue, parameters, type, jcalValue));
        EventFields reindexed = reindexed("""
            BEGIN:VEVENT
            UID:event-1
            DTSTAMP:20250101T000000Z
            DTSTART%s
            RECURRENCE-ID%s
            END:VEVENT
            """.formatted(icsValue, icsValue));

        assertSoftly(softly -> {
            softly.assertThat(live.recurrenceId()).contains(expected);
            softly.assertThat(live.recurrenceId()).isEqualTo(reindexed.recurrenceId());
        });
    }

    @Test
    void recurrenceIdOfACustomZoneShouldBeTheSameForLiveAndReindex() {
        EventFields live = live("""
            ["vevent", [["uid", {}, "text", "event-1"],
                        ["dtstart", {"tzid": "Custom/Zone"}, "date-time", "2025-03-30T02:30:00"],
                        ["recurrence-id", {"tzid": "Custom/Zone"}, "date-time", "2025-03-30T02:30:00"]], []],
            """ + CUSTOM_VTIMEZONE_JCAL);
        EventFields reindexed = reindexed(CUSTOM_VTIMEZONE_ICS + """
            BEGIN:VEVENT
            UID:event-1
            DTSTART;TZID=Custom/Zone:20250330T023000
            RECURRENCE-ID;TZID=Custom/Zone:20250330T023000
            END:VEVENT
            """);

        assertThat(live.recurrenceId()).isEqualTo(reindexed.recurrenceId());
    }

    @Test
    void unreadableRecurrenceIdShouldStillMakeAnOverride() {
        EventFields live = live("""
            ["vevent", [["uid", {}, "text", "event-1"],
                        ["dtstart", {}, "date", "2025-03-19"],
                        ["recurrence-id", {}, "date", "not-a-date"]], []]""");

        assertSoftly(softly -> {
            softly.assertThat(live.recurrenceId()).isEmpty();
            softly.assertThat(live.isRecurrentMaster()).isFalse();
        });
    }

    @Test
    void firstOfARepeatedPropertyShouldBeIndexedAsForTheReindexing() {
        EventFields live = live("""
            ["vevent", [["uid", {}, "text", "event-1"],
                        ["uid", {}, "text", "event-2"],
                        ["dtstart", {}, "date-time", "2025-03-19T10:00:00Z"],
                        ["dtstart", {}, "date-time", "2025-03-20T10:00:00Z"],
                        ["dtend", {}, "date-time", "2025-03-19T11:00:00Z"],
                        ["dtend", {}, "date-time", "2025-03-20T11:00:00Z"],
                        ["recurrence-id", {}, "date-time", "2025-03-19T10:00:00Z"],
                        ["recurrence-id", {}, "date-time", "2025-03-20T10:00:00Z"],
                        ["summary", {}, "text", "first"],
                        ["summary", {}, "text", "second"],
                        ["sequence", {}, "integer", 1],
                        ["sequence", {}, "integer", 2],
                        ["attendee", {}, "cal-address", "mailto:bob@example.org"],
                        ["attendee", {}, "cal-address", "mailto:alice@example.org"]], []]""");
        EventFields reindexed = reindexed("""
            BEGIN:VEVENT
            UID:event-1
            UID:event-2
            DTSTART:20250319T100000Z
            DTSTART:20250320T100000Z
            DTEND:20250319T110000Z
            DTEND:20250320T110000Z
            RECURRENCE-ID:20250319T100000Z
            RECURRENCE-ID:20250320T100000Z
            SUMMARY:first
            SUMMARY:second
            SEQUENCE:1
            SEQUENCE:2
            ATTENDEE:mailto:bob@example.org
            ATTENDEE:mailto:alice@example.org
            END:VEVENT
            """);

        assertSoftly(softly -> {
            softly.assertThat(live.uid()).isEqualTo(reindexed.uid());
            softly.assertThat(live.start()).isEqualTo(reindexed.start());
            softly.assertThat(live.end()).isEqualTo(reindexed.end());
            softly.assertThat(live.recurrenceId()).contains("20250319T100000Z").isEqualTo(reindexed.recurrenceId());
            softly.assertThat(live.summary()).isEqualTo(reindexed.summary());
            softly.assertThat(live.sequence()).isEqualTo(reindexed.sequence());
            softly.assertThat(live.attendees()).extracting(EventFields.Person::email)
                .containsExactlyElementsOf(reindexed.attendees().stream().map(EventFields.Person::email).toList())
                .hasSize(2);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"resource", "Resource", "RESOURCE"})
    void resourceCutypeShouldBeCaseInsensitiveAsOnReindex(String cutype) {
        EventFields live = live("""
            ["vevent", [["uid", {}, "text", "event-1"],
                        ["dtstamp", {}, "date-time", "2025-01-01T00:00:00Z"],
                        ["dtstart", {}, "date-time", "2025-04-02T10:00:00Z"],
                        ["attendee", {"cutype": "%s"}, "cal-address", "mailto:room@example.org"]], []]""".formatted(cutype));
        EventFields reindexed = reindexed("""
            BEGIN:VEVENT
            UID:event-1
            DTSTAMP:20250101T000000Z
            DTSTART:20250402T100000Z
            ATTENDEE;CUTYPE=%s:mailto:room@example.org
            END:VEVENT
            """.formatted(cutype));

        assertSoftly(softly -> {
            softly.assertThat(live.attendees()).isEmpty();
            softly.assertThat(live.resources()).extracting(person -> person.email().asString())
                .containsExactly("room@example.org");
            softly.assertThat(live.hasResources()).isEqualTo(reindexed.hasResources()).isTrue();
        });
    }

    @Test
    void nonAsciiAddressShouldNotBeTruncated() {
        EventFields live = live("""
            ["vevent", [["uid", {}, "text", "event-1"],
                        ["dtstamp", {}, "date-time", "2025-01-01T00:00:00Z"],
                        ["dtstart", {}, "date-time", "2025-04-02T10:00:00Z"],
                        ["organizer", {}, "cal-address", "mailto:émile@sub.domain.example.com"],
                        ["attendee", {"cutype": "INDIVIDUAL"}, "cal-address", "mailto:émile@sub.domain.example.com"],
                        ["attendee", {"cutype": "RESOURCE", "cn": "C"}, "cal-address", "mailto:émile@sub.domain.example.com"]], []]""");

        assertSoftly(softly -> {
            softly.assertThat(live.organizer().email().asString()).isEqualTo("émile@sub.domain.example.com");
            softly.assertThat(live.attendees()).extracting(person -> person.email().asString())
                .containsOnly("émile@sub.domain.example.com");
            softly.assertThat(live.resources()).extracting(person -> person.email().asString())
                .containsOnly("émile@sub.domain.example.com");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"mailto:x%40example.org", "mailto:mailto:x@example.org", "MAILTO:x@example.org", "x@example.org",
        "mailto:%C3%A9mile%40example.org", "mailto:émile@sub.domain.example.com", "mailto:x%20y@example.org",
        "mailto:\\\"x y\\\"@example.org", "mailto:x@example.org?subject=a", "mailto:Bob <x@example.org>", "mailto:",
        "urn:uuid:1234", "mailto:x+tag@example.org", "mailto:x@[127.0.0.1]", "mailto:x%zz@example.org", "mailto:x@example.org#f",
        "mailto:%3Cx@example.org%3E", "mailto:Bob%20%3Cx@example.org%3E", "mailto:x@%C3%A9xample.org", "mailto:a@b@example.org",
        "mailto:x%2540example.org", "mailto://x@example.org", "mailto:x@example.org,y@example.org"})
    void liveIndexingShouldReadACalAddressAsTheReindexingDoes(String calAddress) {
        EventFields live = live("""
            ["vevent", [["uid", {}, "text", "event-1"],
                        ["dtstamp", {}, "date-time", "2025-01-01T00:00:00Z"],
                        ["dtstart", {}, "date-time", "2025-04-02T10:00:00Z"],
                        ["organizer", {}, "cal-address", "%1$s"],
                        ["attendee", {"cutype": "INDIVIDUAL"}, "cal-address", "%1$s"],
                        ["attendee", {"cutype": "RESOURCE"}, "cal-address", "%1$s"]], []]""".formatted(calAddress));
        EventFields reindexed = reindexed("""
            BEGIN:VEVENT
            UID:event-1
            DTSTAMP:20250101T000000Z
            DTSTART:20250402T100000Z
            ORGANIZER:%1$s
            ATTENDEE;CUTYPE=INDIVIDUAL:%1$s
            ATTENDEE;CUTYPE=RESOURCE:%1$s
            END:VEVENT
            """.formatted(calAddress.replace("\\\"", "\"")));

        assertSoftly(softly -> {
            softly.assertThat(Optional.ofNullable(live.organizer()).map(person -> person.email().asString()))
                .isEqualTo(Optional.ofNullable(reindexed.organizer()).map(person -> person.email().asString()));
            softly.assertThat(live.attendees()).extracting(person -> person.email().asString())
                .isEqualTo(reindexed.attendees().stream().map(person -> person.email().asString()).toList());
            softly.assertThat(live.resources()).extracting(person -> person.email().asString())
                .isEqualTo(reindexed.resources().stream().map(person -> person.email().asString()).toList());
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"mailto:bad address", "mailto:a|b@example.org", "urn:uuid:1234"})
    void firstOrganizerShouldWinEvenWhenInvalid(String firstOrganizer) {
        EventFields live = live("""
            ["vevent", [["uid", {}, "text", "event-1"],
                        ["dtstamp", {}, "date-time", "2025-01-01T00:00:00Z"],
                        ["dtstart", {}, "date-time", "2025-04-02T10:00:00Z"],
                        ["organizer", {}, "cal-address", "%s"],
                        ["organizer", {}, "cal-address", "mailto:b@example.org"]], []]""".formatted(firstOrganizer));
        EventFields reindexed = reindexed("""
            BEGIN:VEVENT
            UID:event-1
            DTSTAMP:20250101T000000Z
            DTSTART:20250402T100000Z
            ORGANIZER:%s
            ORGANIZER:mailto:b@example.org
            END:VEVENT
            """.formatted(firstOrganizer));

        assertThat(Optional.ofNullable(live.organizer()).map(person -> person.email().asString()))
            .isEqualTo(Optional.ofNullable(reindexed.organizer()).map(person -> person.email().asString()));
    }

    @Test
    void invalidRepeatedDtStartShouldNotFailTheEvent() {
        EventFields live = live("""
            ["vevent", [["uid", {}, "text", "event-1"],
                        ["dtstamp", {}, "date-time", "2025-01-01T00:00:00Z"],
                        ["dtstart", {}, "date-time", "2025-04-02T10:00:00Z"],
                        ["dtstart", {}, "date-time", "garbage"]], []]""");

        assertThat(live.start()).isEqualTo(Instant.parse("2025-04-02T10:00:00Z"));
    }

    @Test
    void indexingShouldKeepEachDistinctEvent() {
        List<String> summaries = IntStream.range(0, 64)
            .mapToObj(i -> IntStream.range(0, 6).mapToObj(bit -> (i >> bit & 1) == 0 ? "Aa" : "BB").collect(Collectors.joining()))
            .toList();
        String vevents = Stream.concat(summaries.stream(), summaries.stream())
            .map("""
                ["vevent", [["uid", {}, "text", "event-1"], ["dtstart", {}, "date-time", "2025-04-02T10:00:00Z"],
                            ["summary", {}, "text", "%s"]], []]"""::formatted)
            .collect(Collectors.joining(","));
        String json = """
            {"eventPath": "/calendars/base/calendar/event.ics", "event": ["vcalendar", [], [%s]]}""".formatted(vevents);

        assertThat(EventFieldConverter.from(CalendarEventMessage.CreatedOrUpdated.deserialize(json.getBytes(StandardCharsets.UTF_8))).events())
            .extracting(EventFields::summary)
            .containsExactlyInAnyOrderElementsOf(summaries);
    }
}
