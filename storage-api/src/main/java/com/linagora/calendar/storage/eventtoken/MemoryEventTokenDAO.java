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

package com.linagora.calendar.storage.eventtoken;

import java.time.Clock;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import jakarta.inject.Inject;

import org.apache.james.core.Username;

import com.linagora.calendar.storage.CalendarURL;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public class MemoryEventTokenDAO implements EventTokenDAO {

    private final Map<EventTokenId, EventToken> store;
    private final Map<EventTokenId, Integer> addedAttendeeCounts;
    private final Clock clock;

    @Inject
    public MemoryEventTokenDAO(Clock clock) {
        this.clock = clock;
        this.store = new ConcurrentHashMap<>();
        this.addedAttendeeCounts = new ConcurrentHashMap<>();
    }

    @Override
    public Mono<Void> insert(EventToken eventToken) {
        return Mono.fromRunnable(() -> store.put(eventToken.id(), eventToken));
    }

    @Override
    public Mono<EventToken> findById(EventTokenId id) {
        return Mono.justOrEmpty(store.get(id))
            .filter(eventToken -> !eventToken.isExpiredAt(clock.instant()));
    }

    @Override
    public Flux<EventToken> listByEvent(CalendarURL calendarURL, String eventId, Username creator) {
        return Flux.fromIterable(store.values())
            .filter(eventToken -> eventToken.calendarURL().equals(calendarURL) && eventToken.eventId().equals(eventId))
            .filter(eventToken -> eventToken.creator().equals(creator))
            .filter(eventToken -> !eventToken.isExpiredAt(clock.instant()));
    }

    @Override
    public Mono<Void> delete(EventTokenId id) {
        return Mono.fromRunnable(() -> {
            store.remove(id);
            addedAttendeeCounts.remove(id);
        });
    }

    @Override
    public Mono<Boolean> incrementAddedAttendeeCount(EventTokenId id, int limit) {
        return Mono.fromCallable(() -> {
            if (!store.containsKey(id)) {
                return false;
            }
            AtomicBoolean incremented = new AtomicBoolean(false);
            addedAttendeeCounts.compute(id, (key, count) -> {
                int current = Optional.ofNullable(count).orElse(0);
                if (current >= limit) {
                    return current;
                }
                incremented.set(true);
                return current + 1;
            });
            return incremented.get();
        });
    }

    @Override
    public Mono<Void> decrementAddedAttendeeCount(EventTokenId id) {
        return Mono.fromRunnable(() -> addedAttendeeCounts.computeIfPresent(id, (key, count) -> Math.max(count - 1, 0)));
    }
}
