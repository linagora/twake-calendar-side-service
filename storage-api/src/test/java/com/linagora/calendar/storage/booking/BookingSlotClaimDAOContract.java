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

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;

import org.apache.james.utils.UpdatableTickingClock;
import org.junit.jupiter.api.Test;

import com.linagora.calendar.storage.booking.BookingSlotClaimDAO.SlotClaim;

import reactor.core.publisher.Flux;

public interface BookingSlotClaimDAOContract {
    BookingLinkPublicId LINK = BookingLinkPublicId.generate();
    Instant SLOT = Instant.parse("2026-01-05T09:00:00Z");

    BookingSlotClaimDAO testee();

    UpdatableTickingClock clock();

    @Test
    default void aSlotShouldBeClaimedOnceByConcurrentRequests() {
        List<SlotClaim> claims = Flux.range(0, 50)
            .flatMap(i -> testee().claim(LINK, SLOT), 50)
            .collectList()
            .block();

        assertThat(claims).hasSize(1);
    }

    @Test
    default void slotsShouldBeClaimedIndependently() {
        testee().claim(LINK, SLOT).block();

        assertThat(testee().claim(LINK, SLOT.plusSeconds(900)).blockOptional()).isPresent();
        assertThat(testee().claim(BookingLinkPublicId.generate(), SLOT).blockOptional()).isPresent();
    }

    @Test
    default void aReleasedSlotShouldBeClaimedAgain() {
        testee().release(testee().claim(LINK, SLOT).block()).block();

        assertThat(testee().claim(LINK, SLOT).blockOptional()).isPresent();
    }

    @Test
    default void anExpiredClaimShouldBeTakenOverAndNoLongerRelease() {
        SlotClaim expired = testee().claim(LINK, SLOT).block();
        clock().setInstant(clock().instant().plus(BookingSlotClaimDAO.EXPIRATION).plusSeconds(1));

        assertThat(testee().claim(LINK, SLOT).blockOptional()).isPresent();
        testee().release(expired).block();
        assertThat(testee().claim(LINK, SLOT).blockOptional()).isEmpty();
    }
}
