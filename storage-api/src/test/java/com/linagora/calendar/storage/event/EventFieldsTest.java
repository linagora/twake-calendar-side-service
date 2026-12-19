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
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import java.time.Instant;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import com.github.fge.lambdas.Throwing;
import com.linagora.calendar.storage.CalendarURL;
import com.linagora.calendar.storage.OpenPaaSId;

import net.fortuna.ical4j.model.parameter.PartStat;

class EventFieldsTest {
    private static final EventFields.Person ALICE = Throwing.supplier(() -> EventFields.Person.of("Alice", "alice@example.com")).get();
    private static final EventFields.Person BOB = Throwing.supplier(() -> EventFields.Person.of("Bob", "bob@example.com")).get();
    private static final EventFields.Person ANSWERED = new EventFields.Person(BOB.cn(), BOB.email(), java.util.Optional.of(PartStat.ACCEPTED));

    private static EventFields event(UnaryOperator<EventFields.Builder> customization) {
        return customization.apply(EventFields.builder()
                .uid("event-1")
                .calendarURL(new CalendarURL(new OpenPaaSId("base"), new OpenPaaSId("calendar"))))
            .build();
    }

    private static List<EventFields> events() {
        return Stream.<UnaryOperator<EventFields.Builder>>of(
                builder -> builder,
                builder -> builder.uid("event-2"),
                builder -> builder.summary("a"),
                builder -> builder.summary("b"),
                builder -> builder.location("a"),
                builder -> builder.description("a"),
                builder -> builder.clazz("PUBLIC"),
                builder -> builder.start(Instant.EPOCH),
                builder -> builder.end(Instant.EPOCH),
                builder -> builder.start(Instant.EPOCH).end(Instant.EPOCH.plusSeconds(200_000)),
                builder -> builder.dtStamp(Instant.EPOCH),
                builder -> builder.allDay(true),
                builder -> builder.isRecurrentMaster(true),
                builder -> builder.isRecurrentMaster(false),
                builder -> builder.organizer(ALICE),
                builder -> builder.organizer(BOB),
                builder -> builder.addAttendee(ALICE),
                builder -> builder.addAttendee(BOB),
                builder -> builder.addAttendee(ANSWERED),
                builder -> builder.addAttendee(ALICE).addAttendee(BOB),
                builder -> builder.addAttendee(BOB).addAttendee(ALICE),
                builder -> builder.addResource(ALICE),
                builder -> builder.videoconferenceUrl("https://example.com"),
                builder -> builder.bookingLinkId("link"),
                builder -> builder.sequence(1),
                builder -> builder.recurrenceId("20350926T090000Z"),
                builder -> builder.resourceName("event.ics"),
                builder -> builder.calendarURL(new CalendarURL(new OpenPaaSId("base"), new OpenPaaSId("other"))),
                builder -> builder.calendarURL(new CalendarURL(new OpenPaaSId("other"), new OpenPaaSId("calendar"))))
            .map(EventFieldsTest::event)
            .toList();
    }

    @Test
    void orderShouldBeConsistentWithEquals() {
        List<EventFields> events = events();

        assertSoftly(softly -> {
            for (EventFields first : events) {
                for (EventFields second : events()) {
                    softly.assertThat(first.compareTo(second) == 0).as("%s and %s", first, second).isEqualTo(first.equals(second));
                    softly.assertThat(Integer.signum(first.compareTo(second))).as("%s and %s", first, second)
                        .isEqualTo(-Integer.signum(second.compareTo(first)));
                }
            }
        });
        assertThat(events).doesNotHaveDuplicates();
    }
}
