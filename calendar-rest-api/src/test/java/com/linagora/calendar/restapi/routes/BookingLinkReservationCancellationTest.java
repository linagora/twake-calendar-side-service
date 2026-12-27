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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.apache.james.core.Username;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.linagora.calendar.api.MeetingConferenceLinkGenerator;
import com.linagora.calendar.dav.CalDavClient;
import com.linagora.calendar.dav.CalDavClient.CalendarAccess;
import com.linagora.calendar.restapi.routes.BookingLinkReservationService.BookingRequest;
import com.linagora.calendar.storage.CalendarURL;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.OpenPaaSUserDAO;
import com.linagora.calendar.storage.booking.BookingLink;
import com.linagora.calendar.storage.booking.BookingLinkPublicId;
import com.linagora.calendar.storage.booking.MemoryBookingSlotClaimDAO;

import reactor.core.publisher.Mono;

class BookingLinkReservationCancellationTest {
    private static final BookingLinkPublicId LINK = BookingLinkPublicId.generate();
    private static final Instant SLOT = Instant.parse("2036-01-26T10:00:00Z");

    private MemoryBookingSlotClaimDAO claims;
    private BookingLinkReservationService testee;

    @BeforeEach
    void setUp() {
        BookingLink link = mock(BookingLink.class, RETURNS_DEEP_STUBS);
        when(link.publicId()).thenReturn(LINK);
        when(link.username()).thenReturn(Username.of("user@domain.tld"));
        when(link.duration()).thenReturn(Duration.ofMinutes(30));
        when(link.calendarUrl()).thenReturn(CalendarURL.from(new OpenPaaSId("user")));
        BookingLinkSlotsService slotsService = mock(BookingLinkSlotsService.class);
        when(slotsService.getBookingLink(LINK)).thenReturn(Mono.just(link));
        when(slotsService.computeSlots(any(BookingLink.class), any(), any())).thenReturn(Mono.never());
        CalDavClient calDavClient = mock(CalDavClient.class);
        when(calDavClient.resolveCalendarAccess(any(Username.class), any(CalendarURL.class))).thenReturn(Mono.just(CalendarAccess.WRITABLE));
        BookingLinkExtraAttendeeResolver attendeeResolver = mock(BookingLinkExtraAttendeeResolver.class, RETURNS_DEEP_STUBS);
        BookingLinkResourceResolver resourceResolver = mock(BookingLinkResourceResolver.class, RETURNS_DEEP_STUBS);
        OpenPaaSUserDAO userDAO = mock(OpenPaaSUserDAO.class);
        when(userDAO.retrieve(any(Username.class))).thenReturn(Mono.never());
        claims = new MemoryBookingSlotClaimDAO(Clock.systemUTC());
        testee = new BookingLinkReservationService(Clock.systemUTC(), slotsService, mock(MeetingConferenceLinkGenerator.class), calDavClient,
            userDAO, mock(PublicAgendaProposalNotifier.class), mock(BookingLinkRequestAcknowledgementNotifier.class), attendeeResolver,
            resourceResolver, claims);
    }

    @Test
    void shouldGiveTheSlotBackWhenTheClientLeavesBeforeTheEventIsWritten() throws Exception {
        BookingRequest request = new BookingRequest(SLOT, BookingRequest.BookingAttendee.from("Bob", "bob@domain.tld"), List.of(), "Title", false, "");

        testee.book(LINK, request).timeout(Duration.ofMillis(500), Mono.empty()).block();

        assertThat(claims.claim(LINK, SLOT).block()).isNotNull();
    }
}
