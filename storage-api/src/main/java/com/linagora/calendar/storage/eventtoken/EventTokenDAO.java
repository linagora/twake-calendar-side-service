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

import org.apache.james.core.Username;

import com.linagora.calendar.storage.CalendarURL;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Stores event tokens. Expired tokens are never returned.
 */
public interface EventTokenDAO {

    Mono<Void> insert(EventToken eventToken);

    Mono<EventToken> findById(EventTokenId id);

    /**
     * @return the tokens the creator created for the calendar object, reached through the given calendar
     */
    Flux<EventToken> listByEvent(CalendarURL calendarURL, String eventId, Username creator);

    Mono<Void> delete(EventTokenId id);

    /**
     * Increments the count of attendees added through the token, unless it already reached the limit.
     *
     * @return whether the count was incremented, false once the limit is reached or when the token is unknown
     */
    Mono<Boolean> incrementAddedAttendeeCount(EventTokenId id, int limit);

    /**
     * Decrements the count of attendees added through the token, for an attendee which ended up not being added after
     * {@link #incrementAddedAttendeeCount}. The count never goes below zero.
     */
    Mono<Void> decrementAddedAttendeeCount(EventTokenId id);
}
