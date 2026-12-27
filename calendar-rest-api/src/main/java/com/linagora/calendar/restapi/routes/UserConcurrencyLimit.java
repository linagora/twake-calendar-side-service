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

package com.linagora.calendar.restapi.routes;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntPredicate;

import org.apache.james.core.Username;

/**
 * Bounds what each user has running at once on this node.
 */
class UserConcurrencyLimit {
    interface Permit {
        /**
         * Only the first call releases the permit.
         */
        void release();
    }

    private final Map<Username, Integer> running = new ConcurrentHashMap<>();
    private final IntPredicate accepts;

    UserConcurrencyLimit(IntPredicate accepts) {
        this.accepts = accepts;
    }

    Optional<Permit> tryAcquire(Username username) {
        int count = running.merge(username, 1, Integer::sum);
        AtomicBoolean released = new AtomicBoolean();
        Permit permit = () -> {
            if (released.compareAndSet(false, true)) {
                running.computeIfPresent(username, (user, current) -> current == 1 ? null : current - 1);
            }
        };
        if (accepts.test(count)) {
            return Optional.of(permit);
        }
        permit.release();
        return Optional.empty();
    }
}
