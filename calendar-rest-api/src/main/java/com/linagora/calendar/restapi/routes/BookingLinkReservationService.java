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

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import jakarta.inject.Inject;
import jakarta.mail.internet.AddressException;

import org.apache.commons.lang3.StringUtils;
import org.apache.james.core.MailAddress;
import org.apache.james.mime4j.dom.address.Mailbox;
import org.apache.james.mime4j.field.address.DefaultAddressParser;
import org.apache.james.mime4j.field.address.ParseException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.common.base.Preconditions;
import com.linagora.calendar.api.BookedEventTokenSigner.BookedEvent;
import com.linagora.calendar.api.MeetingConferenceLinkGenerator;
import com.linagora.calendar.api.booking.AvailableSlotsCalculator.AvailabilitySlot;
import com.linagora.calendar.dav.CalDavClient;
import com.linagora.calendar.dav.CalDavClient.CalendarAccess;
import com.linagora.calendar.restapi.ForbiddenException;
import com.linagora.calendar.restapi.routes.BookingLinkEventIcsBuilder.BookingEventOptions;
import com.linagora.calendar.restapi.routes.BookingLinkEventIcsBuilder.BuildResult;
import com.linagora.calendar.restapi.routes.BookingLinkReservationService.BookingRequest.BookingAttendee;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.OpenPaaSUserDAO;
import com.linagora.calendar.storage.booking.BookingLink;
import com.linagora.calendar.storage.booking.BookingLinkPublicId;
import com.linagora.calendar.storage.booking.BookingSlotClaimDAO;
import com.linagora.calendar.storage.booking.BookingSlotClaimDAO.SlotClaim;

import reactor.core.publisher.Mono;

public class BookingLinkReservationService {
    private static final Logger LOGGER = LoggerFactory.getLogger(BookingLinkReservationService.class);

    private final BookingLinkSlotsService bookingLinkSlotsService;
    private final BookingLinkEventIcsBuilder bookingLinkEventIcsBuilder;
    private final CalDavClient calDavClient;
    private final OpenPaaSUserDAO openPaaSUserDAO;
    private final PublicAgendaProposalNotifier publicAgendaProposalNotifier;
    private final BookingLinkRequestAcknowledgementNotifier bookingLinkRequestAcknowledgementNotifier;
    private final BookingLinkExtraAttendeeResolver extraAttendeeResolver;
    private final BookingLinkResourceResolver resourceResolver;
    private final BookingSlotClaimDAO slotClaimDAO;

    @Inject
    public BookingLinkReservationService(Clock clock,
                                         BookingLinkSlotsService bookingLinkSlotsService,
                                         MeetingConferenceLinkGenerator meetingLinkGenerator,
                                         CalDavClient calDavClient,
                                         OpenPaaSUserDAO openPaaSUserDAO,
                                         PublicAgendaProposalNotifier publicAgendaProposalNotifier,
                                         BookingLinkRequestAcknowledgementNotifier bookingLinkRequestAcknowledgementNotifier,
                                         BookingLinkExtraAttendeeResolver extraAttendeeResolver,
                                         BookingLinkResourceResolver resourceResolver,
                                         BookingSlotClaimDAO slotClaimDAO) {
        this.calDavClient = calDavClient;
        this.bookingLinkSlotsService = bookingLinkSlotsService;
        this.openPaaSUserDAO = openPaaSUserDAO;
        this.extraAttendeeResolver = extraAttendeeResolver;
        this.resourceResolver = resourceResolver;
        this.slotClaimDAO = slotClaimDAO;
        this.publicAgendaProposalNotifier = publicAgendaProposalNotifier;
        this.bookingLinkRequestAcknowledgementNotifier = bookingLinkRequestAcknowledgementNotifier;
        this.bookingLinkEventIcsBuilder = new BookingLinkEventIcsBuilder(clock, meetingLinkGenerator);
    }

    public Mono<BookedEvent> book(BookingLinkPublicId publicId, BookingRequest request) {
        return bookingLinkSlotsService.getBookingLink(publicId)
            .flatMap(bookingLink -> validateCalendarWriteAccess(bookingLink)
                .then(bookClaimedSlot(bookingLink, request)));
    }

    /**
     * Once released, a booked slot is refused for being busy. When a request is cancelled by its client while its event is
     * being written, the claim is left to expire, as the event may still get written.
     */
    private Mono<BookedEvent> bookClaimedSlot(BookingLink bookingLink, BookingRequest request) {
        return Mono.defer(() -> {
            AtomicBoolean writing = new AtomicBoolean();
            return Mono.usingWhen(slotClaimDAO.claim(bookingLink.publicId(), request.slotStartUtc())
                    .switchIfEmpty(Mono.error(() -> BookingLinkReservationException.notAvailable(bookingLink.publicId(), request.slotStartUtc()))),
                claim -> validateSlotAvailability(bookingLink, request.slotStartUtc())
                    .then(createBooking(bookingLink, request, writing)),
                this::release,
                (claim, error) -> release(claim),
                claim -> writing.get() ? Mono.empty() : release(claim));
        });
    }

    private Mono<Void> release(SlotClaim claim) {
        return slotClaimDAO.release(claim)
            .onErrorResume(error -> {
                LOGGER.warn("Could not release the slot {} of a booking link, left to expire", claim.slotStart(), error);
                return Mono.empty();
            });
    }

    private Mono<Void> validateCalendarWriteAccess(BookingLink bookingLink) {
        return calDavClient.resolveCalendarAccess(bookingLink.username(), bookingLink.calendarUrl())
            .flatMap(access -> {
                if (access == CalendarAccess.WRITABLE) {
                    return Mono.empty();
                }
                return Mono.error(new ForbiddenException("Booking link owner no longer has write access to calendar: "
                    + bookingLink.calendarUrl().asUri()));
            });
    }

    private Mono<Void> validateSlotAvailability(BookingLink bookingLink, Instant startUtc) {
        Instant queryStart = startUtc.minus(bookingLink.duration());
        Instant queryEnd = startUtc.plus(bookingLink.duration());

        return bookingLinkSlotsService.computeSlots(bookingLink, queryStart, queryEnd)
            .onErrorMap(throwable -> BookingLinkReservationException.computationFailed(bookingLink.username(), throwable))
            .filter(availabilitySlots -> availabilitySlots.contains(new AvailabilitySlot(startUtc, bookingLink.duration())))
            .switchIfEmpty(Mono.error(() -> BookingLinkReservationException.notAvailable(bookingLink.publicId(), startUtc)))
            .then();
    }

    private Mono<BookedEvent> createBooking(BookingLink bookingLink, BookingRequest request, AtomicBoolean writing) {
        return Mono.zip(openPaaSUserDAO.retrieve(bookingLink.username()), resolveExtraAttendees(bookingLink), resolveResources(bookingLink))
            .flatMap(tuple -> {
                OpenPaaSUser organizer = tuple.getT1();
                BookingEventOptions options = new BookingEventOptions(bookingLink.location(),
                    bookingLink.visibility(), bookingLink.transparency(), tuple.getT3(), bookingLink.alarm());
                return bookingLinkEventIcsBuilder.build(request,
                        BookingAttendee.from(organizer.fullName(), organizer.username().asString()), tuple.getT2(),
                        bookingLink.duration(), bookingLink.publicId(), bookingLink.autoAccept(), options)
                    .flatMap(eventIcsResult -> {
                        BookedEvent bookedEvent = new BookedEvent(
                            bookingLink.publicId().value(),
                            bookingLink.calendarUrl().calendarId().value(),
                            bookingLink.calendarUrl().base().value(),
                            eventIcsResult.eventIdAsString());

                        writing.set(true);
                        return writeEvent(bookingLink, eventIcsResult)
                            .onErrorMap(throwable -> BookingLinkReservationException.createEventFailed(bookingLink.username(), eventIcsResult.eventIdAsString(), throwable))
                            .then(notifyBookingCreated(new BookingCreated(bookingLink, request, organizer, eventIcsResult, bookedEvent)))
                            .thenReturn(bookedEvent);
                    });
            });
    }

    /**
     * An auto-accepted booking is written as the organizer's client would, so that sabre schedules it and the
     * regular iMIP flow invites the attendees. Any other booking is imported: sabre does not schedule an import,
     * attendees are invited once the organizer accepts the proposal.
     */
    private Mono<Void> writeEvent(BookingLink bookingLink, BuildResult eventIcsResult) {
        String eventId = eventIcsResult.eventIdAsString();
        if (bookingLink.autoAccept()) {
            return calDavClient.createCalendarEvent(bookingLink.username(), bookingLink.calendarUrl(), eventId, eventIcsResult.icsBytes())
                .filter(created -> created)
                .switchIfEmpty(Mono.error(() -> new IllegalStateException("Calendar object '" + eventId + "' already exists")))
                .then();
        }
        return calDavClient.importCalendar(bookingLink.calendarUrl(), eventId, bookingLink.username(), eventIcsResult.icsBytes());
    }

    private Mono<List<BookingAttendee>> resolveExtraAttendees(BookingLink bookingLink) {
        return extraAttendeeResolver.resolveExisting(bookingLink.username(), bookingLink.extraAttendees().participants())
            .map(user -> BookingAttendee.from(user.fullName(), user.username().asString()))
            .collectList();
    }

    private Mono<List<BookingAttendee>> resolveResources(BookingLink bookingLink) {
        return resourceResolver.resolveExisting(bookingLink.username(), bookingLink.resources())
            .map(resource -> BookingAttendee.from(resource.name(), resource.mailAddress().asString()))
            .collectList();
    }

    private Mono<Void> notifyBookingCreated(BookingCreated bookingCreated) {
        if (bookingCreated.bookingLink().autoAccept()) {
            // The organizer auto-accepts upon event creation: no validation proposal is sent to the organizer
            // and no acknowledgement is sent to the booker: sabre schedules the event, the booker gets the iMIP REQUEST.
            return Mono.empty();
        }
        return Mono.when(notifyOrganizer(bookingCreated), notifyRequester(bookingCreated));
    }

    private Mono<Void> notifyOrganizer(BookingCreated bookingCreated) {
        return publicAgendaProposalNotifier.notify(bookingCreated)
            .onErrorResume(error -> {
                LOGGER.warn("Failed to send proposal notification for booking {}: {}",
                    bookingCreated.eventIcsResult().eventIdAsString(), error.getMessage(), error);
                return Mono.empty();
            });
    }

    private Mono<Void> notifyRequester(BookingCreated bookingCreated) {
        return bookingLinkRequestAcknowledgementNotifier.notify(bookingCreated)
            .onErrorResume(error -> {
                LOGGER.warn("Failed to send request acknowledgement notification for booking {} to {}: {}",
                    bookingCreated.eventIcsResult().eventIdAsString(),
                    bookingCreated.request().creator().email().asString(),
                    error.getMessage(), error);
                return Mono.empty();
            });
    }

    public record BookingRequest(Instant slotStartUtc,
                                 BookingAttendee creator,
                                 List<BookingAttendee> additionalAttendees,
                                 String title,
                                 boolean visioLink,
                                 String notes) {
        public record BookingAttendee(String name, MailAddress email) {
            /**
             * The address is written in mail headers (Reply-To of the proposal mail, To of the acknowledgement): it must
             * also be a valid RFC 5322 mailbox. {@link MailAddress} is more lenient, e.g. it accepts an unquoted backslash
             * escaping a line break or a ':' in the local part.
             */
            public static BookingAttendee from(String name, String email) {
                Preconditions.checkArgument(StringUtils.isNotBlank(email), "'email' must not be blank");
                Preconditions.checkArgument(email.chars().noneMatch(Character::isISOControl), "'email' must not contain control characters");
                try {
                    MailAddress mailAddress = new MailAddress(email);
                    DefaultAddressParser.DEFAULT.parseMailbox(mailAddress.asString());
                    return new BookingAttendee(name, mailAddress);
                } catch (AddressException | ParseException e) {
                    throw new IllegalArgumentException("'email' has invalid format: " + email, e);
                }
            }

            public Mailbox asMailbox() {
                try {
                    return DefaultAddressParser.DEFAULT.parseMailbox(email.asString());
                } catch (ParseException e) {
                    throw new IllegalStateException("'email' can not be written as a mailbox: " + email.asString(), e);
                }
            }
        }

        public BookingRequest {
            Preconditions.checkNotNull(slotStartUtc, "'slotStartUtc' must not be null");
            Preconditions.checkNotNull(creator, "'creator' must not be null");
            Preconditions.checkNotNull(additionalAttendees, "'additionalAttendees' must not be null");
            Preconditions.checkArgument(StringUtils.isNotBlank(title), "'eventTitle' must not be blank");
        }
    }

    public record BookingCreated(BookingLink bookingLink,
                                 BookingRequest request,
                                 OpenPaaSUser organizer,
                                 BuildResult eventIcsResult,
                                 BookedEvent bookedEvent) {
    }

}
