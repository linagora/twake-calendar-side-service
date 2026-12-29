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

package com.linagora.calendar.storage.eventsearch;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import org.apache.james.core.MailAddress;

import com.google.common.base.Preconditions;
import com.linagora.calendar.storage.CalendarURL;
import com.linagora.calendar.storage.booking.BookingLinkPublicId;

public record EventSearchQuery(String query,
                               Optional<List<CalendarURL>> calendars,
                               Optional<List<MailAddress>> organizers,
                               Optional<List<MailAddress>> attendees,
                               Optional<BookingLinkPublicId> bookingLink,
                               Set<CalendarURL> calendarsHidingPrivateEvents,
                               int limit,
                               int offset) {

    public static final int DEFAULT_LIMIT = 10;
    public static final int OFFSET_INITIAL = 0;
    public static final int MAX_LIMIT = 256;

    public static Builder builder() {
        return new Builder();
    }

    /**
     * As in esn-sabre ({@code Utils::isPrivateClassification}) and RFC 5545 section 3.8.1.3: every CLASS other than
     * PUBLIC is private, PRIVATE and CONFIDENTIAL as well as any experimental or IANA value such as X-PERSONAL. An
     * empty or missing CLASS is PUBLIC.
     */
    public static final String PUBLIC_CLASSIFICATION = "PUBLIC";

    public static boolean isPrivateClassification(String clazz) {
        return Optional.ofNullable(clazz)
            .map(String::trim)
            .filter(value -> !value.isEmpty())
            .map(value -> !PUBLIC_CLASSIFICATION.equals(value.toUpperCase(Locale.ROOT)))
            .orElse(false);
    }

    public EventSearchQuery(String query,
                            Optional<List<CalendarURL>> calendars,
                            Optional<List<MailAddress>> organizers,
                            Optional<List<MailAddress>> attendees,
                            Optional<BookingLinkPublicId> bookingLink,
                            int limit,
                            int offset) {
        this(query, calendars, organizers, attendees, bookingLink, Set.of(), limit, offset);
    }

    public EventSearchQuery {
        Preconditions.checkNotNull(query, "query must not be null");
        Preconditions.checkNotNull(calendars, "calendars must not be null");
        Preconditions.checkNotNull(organizers, "organizers must not be null");
        Preconditions.checkNotNull(attendees, "attendees must not be null");
        Preconditions.checkNotNull(bookingLink, "bookingLink must not be null");
        Preconditions.checkNotNull(calendarsHidingPrivateEvents, "calendarsHidingPrivateEvents must not be null");
        Preconditions.checkArgument(limit > 0, "limit must be positive");
        Preconditions.checkArgument(offset >= 0, "offset must be non-negative");
        Preconditions.checkArgument(limit <= MAX_LIMIT, "limit must be less than or equal to " + MAX_LIMIT);
    }

    public EventSearchQuery withNfcQuery() {
        return new EventSearchQuery(SearchTextNormalizer.nfc(query), calendars, organizers, attendees, bookingLink,
            calendarsHidingPrivateEvents, limit, offset);
    }

    public static class Builder {
        private String query;
        private Optional<List<CalendarURL>> calendars = Optional.empty();
        private Optional<List<MailAddress>> organizers = Optional.empty();
        private Optional<List<MailAddress>> attendees = Optional.empty();
        private Optional<BookingLinkPublicId> bookingLink = Optional.empty();
        private Set<CalendarURL> calendarsHidingPrivateEvents = Set.of();
        private int limit = DEFAULT_LIMIT;
        private int offset = OFFSET_INITIAL;

        public Builder query(String query) {
            this.query = query;
            return this;
        }

        public Builder calendars(CalendarURL... calendars) {
            this.calendars = Optional.of(Arrays.asList(calendars));
            return this;
        }

        public Builder calendars(List<CalendarURL> calendars) {
            this.calendars = Optional.of(calendars);
            return this;
        }

        public Builder organizers(List<MailAddress> organizers) {
            this.organizers = Optional.of(organizers);
            return this;
        }

        public Builder organizers(MailAddress... organizers) {
            this.organizers = Optional.of(Arrays.asList(organizers));
            return this;
        }

        public Builder attendees(List<MailAddress> attendees) {
            this.attendees = Optional.of(attendees);
            return this;
        }

        public Builder attendees(MailAddress... attendees) {
            this.attendees = Optional.of(Arrays.asList(attendees));
            return this;
        }

        public Builder bookingLink(BookingLinkPublicId bookingLink) {
            this.bookingLink = Optional.of(bookingLink);
            return this;
        }

        /**
         * Calendars whose private events (any CLASS but PUBLIC) are left out of the results, for a requester who only
         * sees them as busy blocks through DAV.
         */
        public Builder calendarsHidingPrivateEvents(Set<CalendarURL> calendarsHidingPrivateEvents) {
            this.calendarsHidingPrivateEvents = Set.copyOf(calendarsHidingPrivateEvents);
            return this;
        }

        public Builder limit(int limit) {
            this.limit = limit;
            return this;
        }

        public Builder offset(int offset) {
            this.offset = offset;
            return this;
        }

        public EventSearchQuery build() {
            return new EventSearchQuery(query, calendars, organizers, attendees, bookingLink, calendarsHidingPrivateEvents, limit, offset);
        }
    }
}
