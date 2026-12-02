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

import java.time.Instant;
import java.util.Optional;

import org.apache.james.core.Username;

import com.google.common.base.Preconditions;
import com.linagora.calendar.storage.CalendarURL;
import com.linagora.calendar.storage.DavPathSegment;

/**
 * Grants a right on one calendar object to whoever holds the token, until the token expires, if it
 * ever does. The token acts on behalf
 * of its creator, so that it never grants more than the rights the creator holds on the calendar object.
 *
 * @param calendarURL the calendar the creator reaches the calendar object through: its own calendar, or its instance
 *                    of a calendar delegated or subscribed to
 * @param eventId the name of the calendar object resource in its calendar, without the ".ics" extension
 */
public record EventToken(EventTokenId id,
                         CalendarURL calendarURL,
                         String eventId,
                         EventTokenRight right,
                         Username creator,
                         Optional<Instant> expiration) {

    public static class Builder {
        private EventTokenId id;
        private CalendarURL calendarURL;
        private String eventId;
        private EventTokenRight right;
        private Username creator;
        private Optional<Instant> expiration = Optional.empty();

        private Builder() {
        }

        public Builder id(EventTokenId id) {
            this.id = id;
            return this;
        }

        public Builder calendarURL(CalendarURL calendarURL) {
            this.calendarURL = calendarURL;
            return this;
        }

        public Builder eventId(String eventId) {
            this.eventId = eventId;
            return this;
        }

        public Builder right(EventTokenRight right) {
            this.right = right;
            return this;
        }

        public Builder creator(Username creator) {
            this.creator = creator;
            return this;
        }

        public Builder expiration(Instant expiration) {
            return expiration(Optional.of(expiration));
        }

        public Builder expiration(Optional<Instant> expiration) {
            this.expiration = expiration;
            return this;
        }

        public EventToken build() {
            return new EventToken(id, calendarURL, eventId, right, creator, expiration);
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    public EventToken {
        Preconditions.checkArgument(id != null, "'id' must not be null");
        Preconditions.checkArgument(calendarURL != null, "'calendarURL' must not be null");
        DavPathSegment.validate(eventId, "eventId");
        Preconditions.checkArgument(right != null, "'right' must not be null");
        Preconditions.checkArgument(creator != null, "'creator' must not be null");
        Preconditions.checkArgument(expiration != null, "'expiration' must not be null");
    }

    public boolean isExpiredAt(Instant now) {
        return expiration.map(instant -> !instant.isAfter(now)).orElse(false);
    }
}
