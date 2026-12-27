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

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import reactor.core.publisher.Mono;

/**
 * Claims the slot of a booking link while it is being booked: checking that it is free and writing its event is no atomic
 * operation of the calendar.
 */
public interface BookingSlotClaimDAO {
    // Outlives any booking: only a claim that could not be released gets to expire
    Duration EXPIRATION = Duration.ofMinutes(2);

    record SlotClaim(BookingLinkPublicId publicId, Instant slotStart, UUID id) {
        public static SlotClaim of(BookingLinkPublicId publicId, Instant slotStart) {
            return new SlotClaim(publicId, slotStart, UUID.randomUUID());
        }
    }

    /**
     * @return the claim, or empty when the slot is already claimed
     */
    Mono<SlotClaim> claim(BookingLinkPublicId publicId, Instant slotStart);

    /**
     * Does nothing when the slot has been claimed again since then.
     */
    Mono<Void> release(SlotClaim claim);
}
