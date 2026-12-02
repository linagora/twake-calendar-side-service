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

import java.time.Duration;
import java.time.Instant;

import org.apache.james.core.Username;
import org.apache.james.utils.UpdatableTickingClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.linagora.calendar.storage.CalendarURL;
import com.linagora.calendar.storage.OpenPaaSId;

class BookingLinkDeletionTaskStepTest {
    private static final Username USERNAME = Username.of("user@domain.tld");
    private static final Username OTHER_USERNAME = Username.of("other@domain.tld");
    private static final BookingLinkInsertRequest INSERT_REQUEST = BookingLinkInsertRequest.builder()
        .calendarUrl(new CalendarURL(new OpenPaaSId("659387b9d486dc0046aeff91"), new OpenPaaSId("659387b9d486dc0046aeff92")))
        .eventDuration(Duration.ofMinutes(30))
        .build();

    private MemoryBookingLinkDAO bookingLinkDAO;
    private BookingLinkDeletionTaskStep testee;

    @BeforeEach
    void setup() {
        bookingLinkDAO = new MemoryBookingLinkDAO(new UpdatableTickingClock(Instant.parse("2026-01-01T00:00:00Z")));
        testee = new BookingLinkDeletionTaskStep(bookingLinkDAO);
    }

    @Test
    void deleteUserDataShouldDeleteEveryBookingLinkOfTheUser() {
        bookingLinkDAO.insert(USERNAME, INSERT_REQUEST).block();
        bookingLinkDAO.insert(USERNAME, INSERT_REQUEST).block();

        testee.deleteUserData(USERNAME).block();

        assertThat(bookingLinkDAO.findByUsername(USERNAME).collectList().block()).isEmpty();
    }

    @Test
    void deleteUserDataShouldNotAffectOtherUsers() {
        bookingLinkDAO.insert(USERNAME, INSERT_REQUEST).block();
        BookingLink otherUserLink = bookingLinkDAO.insert(OTHER_USERNAME, INSERT_REQUEST).block();

        testee.deleteUserData(USERNAME).block();

        assertThat(bookingLinkDAO.findByUsername(OTHER_USERNAME).collectList().block())
            .containsExactly(otherUserLink);
    }
}
