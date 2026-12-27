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

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.inject.Inject;

import reactor.core.publisher.Mono;

public class MemoryBookingSlotClaimDAO implements BookingSlotClaimDAO {
    private record Slot(BookingLinkPublicId publicId, Instant start) {
    }

    private record StoredClaim(SlotClaim claim, Instant expiresAt) {
    }

    private final Map<Slot, StoredClaim> claims = new ConcurrentHashMap<>();
    private final Clock clock;

    @Inject
    public MemoryBookingSlotClaimDAO(Clock clock) {
        this.clock = clock;
    }

    @Override
    public Mono<SlotClaim> claim(BookingLinkPublicId publicId, Instant slotStart) {
        return Mono.defer(() -> {
            SlotClaim claim = SlotClaim.of(publicId, slotStart);
            Instant now = clock.instant();
            StoredClaim stored = claims.compute(new Slot(publicId, slotStart), (slot, current) -> {
                if (current != null && current.expiresAt().isAfter(now)) {
                    return current;
                }
                return new StoredClaim(claim, now.plus(EXPIRATION));
            });
            return Mono.just(claim)
                .filter(stored.claim()::equals);
        });
    }

    @Override
    public Mono<Void> release(SlotClaim claim) {
        return Mono.fromRunnable(() -> claims.computeIfPresent(new Slot(claim.publicId(), claim.slotStart()),
            (slot, current) -> current.claim().equals(claim) ? null : current));
    }
}
