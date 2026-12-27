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

package com.linagora.calendar.storage.booking;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalTime;
import java.util.Collections;

import org.apache.james.util.ValuePatch;
import org.junit.jupiter.api.Test;

import com.linagora.calendar.api.booking.AvailabilityRule.WeeklyAvailabilityRule;
import com.linagora.calendar.api.booking.AvailabilityRules;
import com.linagora.calendar.storage.CalendarURL;
import com.linagora.calendar.storage.OpenPaaSId;

class BookingLinkLimitsTest {
    private static final CalendarURL CALENDAR = CalendarURL.from(new OpenPaaSId("659387b9d486dc0046aeff21"));

    @Test
    void linksShouldHaveABoundedCountOfRules() {
        assertThatCode(() -> insert(Duration.ofMinutes(5), rules(100))).doesNotThrowAnyException();
        assertThatCode(() -> patchRules(rules(100))).doesNotThrowAnyException();

        assertThatThrownBy(() -> insert(Duration.ofMinutes(5), rules(101)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("'availabilityRules' must not exceed 100 rules");
        assertThatThrownBy(() -> patchRules(rules(101)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("'availabilityRules' must not exceed 100 rules");
    }

    @Test
    void linksShouldHaveAMinimumDuration() {
        assertThatThrownBy(() -> insert(Duration.ofMinutes(4), rules(1)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("'durationMinutes' must be at least 5 minutes");
        assertThatThrownBy(() -> BookingLinkPatchRequest.builder().duration(ValuePatch.modifyTo(Duration.ofMinutes(4))).build())
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("'durationMinutes' must be at least 5 minutes");
    }

    private static BookingLinkInsertRequest insert(Duration duration, AvailabilityRules rules) {
        return BookingLinkInsertRequest.builder().calendarUrl(CALENDAR).eventDuration(duration).availabilityRules(rules).build();
    }

    private static BookingLinkPatchRequest patchRules(AvailabilityRules rules) {
        return BookingLinkPatchRequest.builder().availabilityRules(ValuePatch.modifyTo(rules)).build();
    }

    private static AvailabilityRules rules(int count) {
        return new AvailabilityRules(Collections.nCopies(count, new WeeklyAvailabilityRule(DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(17, 0))));
    }
}
