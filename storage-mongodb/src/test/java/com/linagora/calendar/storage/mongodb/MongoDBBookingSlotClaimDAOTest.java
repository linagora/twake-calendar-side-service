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

import java.time.Clock;
import java.time.Instant;
import java.util.List;

import org.apache.james.utils.UpdatableTickingClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.linagora.calendar.storage.booking.BookingSlotClaimDAO;
import com.linagora.calendar.storage.booking.BookingSlotClaimDAOContract;

public class MongoDBBookingSlotClaimDAOTest implements BookingSlotClaimDAOContract {
    @RegisterExtension
    static DockerMongoDBExtension mongo = new DockerMongoDBExtension(List.of(MongoDBBookingSlotClaimDAO.COLLECTION));

    private UpdatableTickingClock clock;
    private MongoDBBookingSlotClaimDAO testee;

    @BeforeEach
    void setUp() {
        // The present, as MongoDB deletes the claims expired by its own clock
        clock = new UpdatableTickingClock(Instant.now(Clock.systemUTC()));
        testee = new MongoDBBookingSlotClaimDAO(mongo.getDb(), clock);
        MongoDBBookingSlotClaimDAO.declareIndex(mongo.getDb().getCollection(MongoDBBookingSlotClaimDAO.COLLECTION)).block();
    }

    @Override
    public BookingSlotClaimDAO testee() {
        return testee;
    }

    @Override
    public UpdatableTickingClock clock() {
        return clock;
    }
}
