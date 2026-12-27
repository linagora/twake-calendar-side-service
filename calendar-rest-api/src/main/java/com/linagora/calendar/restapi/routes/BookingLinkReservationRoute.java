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

import static com.linagora.calendar.restapi.RestApiConstants.JSON_HEADER;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.apache.james.jmap.Endpoint;
import org.apache.james.metrics.api.MetricFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.google.common.base.Preconditions;
import com.linagora.calendar.api.BookedEventTokenSigner;
import com.linagora.calendar.restapi.ErrorType;
import com.linagora.calendar.restapi.ForbiddenException;
import com.linagora.calendar.restapi.LoggableError;
import com.linagora.calendar.restapi.LoggableUri;
import com.linagora.calendar.restapi.routes.BookingLinkReservationException.SlotNotAvailableException;
import com.linagora.calendar.restapi.routes.BookingLinkReservationService.BookingRequest;
import com.linagora.calendar.restapi.routes.BookingLinkReservationService.BookingRequest.BookingAttendee;
import com.linagora.calendar.restapi.routes.BoundedRequestBody.PayloadTooLargeException;
import com.linagora.calendar.storage.booking.BookingLinkNotActiveException;
import com.linagora.calendar.storage.booking.BookingLinkNotFoundException;
import com.linagora.calendar.storage.booking.BookingLinkPublicId;

import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpResponseStatus;
import reactor.core.publisher.Mono;
import reactor.netty.http.server.HttpServerRequest;
import reactor.netty.http.server.HttpServerResponse;

public class BookingLinkReservationRoute extends PublicRoute {

    private static final Logger LOGGER = LoggerFactory.getLogger(BookingLinkReservationRoute.class);
    private static final String BOOKING_LINK_PUBLIC_ID_PARAM = "bookingLinkPublicId";
    // Anonymous route: a valid reservation (20 attendees, 255 characters title, 2000 characters notes) fits well below.
    private static final BoundedRequestBody REQUEST_BODY = new BoundedRequestBody(64 * 1024);

    private final BookingLinkReservationService bookingLinkReservationService;
    private final BookedEventTokenSigner bookedEventTokenSigner;

    @Inject
    public BookingLinkReservationRoute(MetricFactory metricFactory,
                                       BookingLinkReservationService bookingLinkReservationService,
                                       BookedEventTokenSigner bookedEventTokenSigner) {
        super(metricFactory);
        this.bookingLinkReservationService = bookingLinkReservationService;
        this.bookedEventTokenSigner = bookedEventTokenSigner;
    }

    protected Endpoint endpoint() {
        return new Endpoint(HttpMethod.POST, "/api/booking-links/{%s}/book".formatted(BOOKING_LINK_PUBLIC_ID_PARAM));
    }

    protected Mono<Void> handleRequest(HttpServerRequest request, HttpServerResponse response) {
        return REQUEST_BODY.read(request)
            .flatMap(bytes -> Mono.fromCallable(() -> ReservationRequestDTO.parse(bytes).toBookingRequest()))
            .flatMap(bookingRequest -> bookingLinkReservationService.book(BookingLinkPublicId.from(request.param(BOOKING_LINK_PUBLIC_ID_PARAM)), bookingRequest))
            .flatMap(bookedEventTokenSigner::signAsJwt)
            .flatMap(jwt -> response.status(HttpResponseStatus.CREATED)
                .headers(JSON_HEADER)
                .sendString(Mono.just("{\"bookingConfirmationToken\":\"%s\"}".formatted(jwt)))
                .then())
            .onErrorResume(Exception.class, exception -> handleError(request, response, exception));
    }

    private Mono<Void> handleError(HttpServerRequest request, HttpServerResponse response, Exception exception) {
        return switch (exception) {
            case BookingLinkNotFoundException notFound -> {
                LOGGER.warn("Booking link not found for [{}]", LoggableUri.of(request));
                yield ErrorResponseHandler.handle(response, HttpResponseStatus.NOT_FOUND, notFound);
            }
            case BookingLinkNotActiveException notActive -> {
                LOGGER.warn("Booking link is not active for [{}]", LoggableUri.of(request));
                yield ErrorResponseHandler.handle(response, HttpResponseStatus.BAD_REQUEST, ErrorType.INACTIVE_BOOKING_LINK, notActive);
            }
            case SlotNotAvailableException slotNotAvailableException -> {
                LOGGER.warn("Requested slot is unavailable (likely busy) for [{}]", LoggableUri.of(request));
                yield ErrorResponseHandler.handle(response, HttpResponseStatus.UNPROCESSABLE_ENTITY, ErrorType.UNAVAILABLE_BOOKING_SLOT, slotNotAvailableException);
            }
            case ForbiddenException forbiddenException -> {
                LOGGER.warn("Booking rejected, owner lacks write access for [{}]: {}", LoggableUri.of(request), LoggableError.of(forbiddenException));
                yield ErrorResponseHandler.handle(response, HttpResponseStatus.FORBIDDEN, forbiddenException);
            }
            case BookingLinkReservationException bookingLinkReservationException -> {
                LOGGER.error("Booking operation failed for [{}]", LoggableUri.of(request), bookingLinkReservationException);
                yield ErrorResponseHandler.handle(response, HttpResponseStatus.INTERNAL_SERVER_ERROR, bookingLinkReservationException);
            }
            case PayloadTooLargeException payloadTooLargeException -> {
                LOGGER.warn("Booking request body too large for [{}]", LoggableUri.of(request));
                yield ErrorResponseHandler.handle(response, HttpResponseStatus.REQUEST_ENTITY_TOO_LARGE, payloadTooLargeException);
            }
            case IllegalArgumentException illegalArgumentException -> {
                LOGGER.warn("Bad request for [{}]: {}", LoggableUri.of(request), LoggableError.of(illegalArgumentException));
                yield ErrorResponseHandler.handle(response, HttpResponseStatus.BAD_REQUEST, illegalArgumentException);
            }
            default -> {
                LOGGER.error("Unexpected error for [{}]", LoggableUri.of(request), exception);
                yield ErrorResponseHandler.handle(response, HttpResponseStatus.INTERNAL_SERVER_ERROR, exception);
            }
        };
    }

    public record ReservationRequestDTO(@JsonProperty(value = "startUtc", required = true)
                                        @JsonFormat(shape = JsonFormat.Shape.STRING) Instant startUtc,
                                        @JsonProperty(value = "creator", required = true) AttendeeDTO creator,
                                        @JsonProperty("additional_attendees") Set<AttendeeDTO> additionalAttendees,
                                        @JsonProperty(value = "eventTitle", required = true) String title,
                                        @JsonProperty("visioLink") Boolean visioLink,
                                        @JsonProperty("notes") String notes) {
        private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule());

        public record AttendeeDTO(@JsonProperty(value = "name") String name,
                                  @JsonProperty(value = "email", required = true) String email) {
            BookingAttendee toAttendee() {
                return BookingAttendee.from(name, email);
            }

            static List<BookingAttendee> toAttendees(Set<AttendeeDTO> attendees) {
                return Optional.ofNullable(attendees)
                    .orElse(Set.of())
                    .stream()
                    .map(AttendeeDTO::toAttendee)
                    .toList();
            }
        }

        private static final int MAX_ADDITIONAL_ATTENDEES = 20;
        private static final int MAX_TITLE_LENGTH = 255;
        private static final int MAX_NOTES_LENGTH = 2000;

        public static ReservationRequestDTO parse(byte[] bytes) {
            ReservationRequestDTO dto;
            try {
                dto = OBJECT_MAPPER.readValue(bytes, ReservationRequestDTO.class);
            } catch (Exception e) {
                throw new IllegalArgumentException("Missing or invalid request body", e);
            }
            Preconditions.checkArgument(dto != null, "Missing or invalid request body");
            return dto;
        }

        void validate() {
            Preconditions.checkArgument(startUtc != null, "'startUtc' must not be null");
            Preconditions.checkArgument(creator != null, "'creator' must not be null");
            Preconditions.checkArgument(StringUtils.isNotBlank(creator.email()), "'creator.email' must not be blank");
            Preconditions.checkArgument(BookingLinkEventIcsBuilder.sanitizeText(title).filter(StringUtils::isNotBlank).isPresent(), "'eventTitle' must not be blank");
            Preconditions.checkArgument(title.length() <= MAX_TITLE_LENGTH, "'eventTitle' must not exceed " + MAX_TITLE_LENGTH + " characters");
            Preconditions.checkArgument(additionalAttendees == null || additionalAttendees.size() <= MAX_ADDITIONAL_ATTENDEES,
                "'additional_attendees' must not exceed " + MAX_ADDITIONAL_ATTENDEES + " items");
            Preconditions.checkArgument(notes == null || notes.length() <= MAX_NOTES_LENGTH,
                "'notes' must not exceed " + MAX_NOTES_LENGTH + " characters");
            validateAdditionalAttendees();
        }

        private void validateAdditionalAttendees() {
            for (AttendeeDTO attendeeDTO : Optional.ofNullable(additionalAttendees).orElse(Set.of())) {
                Preconditions.checkArgument(attendeeDTO != null, "'additional_attendees' must not contain null items");
                Preconditions.checkArgument(StringUtils.isNotBlank(attendeeDTO.email()), "'additional_attendees[].email' must not be blank");
            }
        }

        /**
         * Compares parsed addresses: {@link org.apache.james.core.MailAddress} trims surrounding whitespace, so two
         * different raw strings can denote the same attendee.
         */
        private static void validateDistinctAttendees(BookingAttendee bookingCreator, List<BookingAttendee> attendees) {
            String creatorEmail = normalizedEmail(bookingCreator);
            Preconditions.checkArgument(attendees.stream().map(ReservationRequestDTO::normalizedEmail).noneMatch(creatorEmail::equals),
                "'additional_attendees' must not contain creator email");
            Set<String> seenEmails = new HashSet<>();
            attendees.forEach(attendee -> Preconditions.checkArgument(seenEmails.add(normalizedEmail(attendee)),
                "'additional_attendees' contains duplicate email: " + attendee.email().asString()));
        }

        private static String normalizedEmail(BookingAttendee attendee) {
            return attendee.email().asString().toLowerCase(Locale.US);
        }

        BookingRequest toBookingRequest() {
            validate();
            BookingAttendee bookingCreator = creator.toAttendee();
            List<BookingAttendee> validatedAdditionalAttendees = AttendeeDTO.toAttendees(additionalAttendees);
            validateDistinctAttendees(bookingCreator, validatedAdditionalAttendees);
            return new BookingRequest(startUtc, bookingCreator, validatedAdditionalAttendees,
                title, Boolean.TRUE.equals(visioLink), notes);
        }
    }
}
