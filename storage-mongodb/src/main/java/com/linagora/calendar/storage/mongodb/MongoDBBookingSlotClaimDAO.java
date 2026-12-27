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

package com.linagora.calendar.storage.mongodb;

import static com.linagora.calendar.storage.mongodb.MongoConstants.MONGO_DUPLICATE_KEY_CODE;
import static com.mongodb.client.model.Filters.and;
import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Filters.lte;
import static com.mongodb.client.model.Updates.combine;
import static com.mongodb.client.model.Updates.set;

import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.concurrent.TimeUnit;

import jakarta.inject.Inject;

import org.bson.Document;

import com.linagora.calendar.storage.booking.BookingLinkPublicId;
import com.linagora.calendar.storage.booking.BookingSlotClaimDAO;
import com.mongodb.MongoException;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.reactivestreams.client.MongoCollection;
import com.mongodb.reactivestreams.client.MongoDatabase;

import reactor.core.publisher.Mono;

public class MongoDBBookingSlotClaimDAO implements BookingSlotClaimDAO {
    public static final String COLLECTION = "twake_calendar_booking_slot_claims";

    private static final String FIELD_ID = "_id";
    private static final String FIELD_CLAIM_ID = "claimId";
    private static final String FIELD_EXPIRES_AT = "expiresAt";

    private final MongoCollection<Document> collection;
    private final Clock clock;

    @Inject
    public MongoDBBookingSlotClaimDAO(MongoDatabase database, Clock clock) {
        this.collection = database.getCollection(COLLECTION);
        this.clock = clock;
    }

    public static Mono<Void> declareIndex(MongoCollection<Document> collection) {
        return Mono.from(collection.createIndex(Indexes.ascending(FIELD_EXPIRES_AT),
                new IndexOptions().expireAfter(0L, TimeUnit.SECONDS)
                    .name("ttl_expiresAt")))
            .then();
    }

    /**
     * Takes over an expired claim, which MongoDB only deletes from time to time. A claim that still holds is not matched: the
     * upsert then inserts a second document of the same id, which MongoDB refuses.
     */
    @Override
    public Mono<SlotClaim> claim(BookingLinkPublicId publicId, Instant slotStart) {
        return Mono.defer(() -> {
            SlotClaim claim = SlotClaim.of(publicId, slotStart);
            Instant now = clock.instant();
            return Mono.from(collection.updateOne(
                    and(eq(FIELD_ID, slotId(claim)), lte(FIELD_EXPIRES_AT, Date.from(now))),
                    combine(set(FIELD_CLAIM_ID, claim.id().toString()), set(FIELD_EXPIRES_AT, Date.from(now.plus(EXPIRATION)))),
                    new UpdateOptions().upsert(true)))
                .thenReturn(claim)
                .onErrorResume(MongoException.class, e -> {
                    if (e.getCode() == MONGO_DUPLICATE_KEY_CODE) {
                        return Mono.empty();
                    }
                    return Mono.error(e);
                });
        });
    }

    @Override
    public Mono<Void> release(SlotClaim claim) {
        return Mono.from(collection.deleteOne(and(eq(FIELD_ID, slotId(claim)), eq(FIELD_CLAIM_ID, claim.id().toString()))))
            .then();
    }

    private static String slotId(SlotClaim claim) {
        return claim.publicId().value() + "/" + claim.slotStart();
    }
}
