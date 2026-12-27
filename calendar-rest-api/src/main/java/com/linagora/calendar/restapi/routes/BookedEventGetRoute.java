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

import java.util.List;
import java.util.Optional;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.apache.james.jmap.Endpoint;
import org.apache.james.metrics.api.MetricFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableMap;
import com.linagora.calendar.api.BookedEventTokenSigner;
import com.linagora.calendar.api.BookedEventTokenSigner.BookedEvent;
import com.linagora.calendar.api.BookedEventTokenSigner.BookedEventTokenClaimException;
import com.linagora.calendar.dav.CalDavClient;
import com.linagora.calendar.dav.dto.VCalendarDto;
import com.linagora.calendar.restapi.LoggableError;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.OpenPaaSUserDAO;

import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.QueryStringDecoder;
import reactor.core.publisher.Mono;
import reactor.netty.http.server.HttpServerRequest;
import reactor.netty.http.server.HttpServerResponse;

public class BookedEventGetRoute extends PublicRoute {

    static class EventNotFoundException extends RuntimeException {
        EventNotFoundException(String eventId) {
            super("Booked event not found: " + eventId);
        }
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(BookedEventGetRoute.class);
    private static final String BOOKING_CONFIRMATION_TOKEN_PARAM = "bookingConfirmationToken";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final BookedEventTokenSigner bookedEventTokenSigner;
    private final OpenPaaSUserDAO openPaaSUserDAO;
    private final CalDavClient calDavClient;

    @Inject
    public BookedEventGetRoute(MetricFactory metricFactory,
                               BookedEventTokenSigner bookedEventTokenSigner,
                               OpenPaaSUserDAO openPaaSUserDAO,
                               CalDavClient calDavClient) {
        super(metricFactory);
        this.bookedEventTokenSigner = bookedEventTokenSigner;
        this.openPaaSUserDAO = openPaaSUserDAO;
        this.calDavClient = calDavClient;
    }

    protected Endpoint endpoint() {
        return new Endpoint(HttpMethod.GET, "/api/booked-event");
    }

    protected Mono<Void> handleRequest(HttpServerRequest request, HttpServerResponse response) {
        return extractToken(request)
            .flatMap(bookedEventTokenSigner::validateAndExtract)
            .flatMap(this::fetchEvent)
            .flatMap(dto -> response.status(HttpResponseStatus.OK)
                .headers(JSON_HEADER)
                .sendByteArray(Mono.fromCallable(() -> MAPPER.writeValueAsBytes(ImmutableMap.of("eventJSON", dto.value()))))
                .then())
            .onErrorResume(Exception.class, exception -> handleError(response, exception));
    }

    private Mono<VCalendarDto> fetchEvent(BookedEvent bookedEvent) {
        return openPaaSUserDAO.retrieve(new OpenPaaSId(bookedEvent.ownerId()))
            .flatMap(owner -> calDavClient.calendarReportByUid(
                owner.username(),
                new OpenPaaSId(bookedEvent.calendarId()),
                bookedEvent.eventId()))
            .map(VCalendarDto::from)
            // Read from the calendar of the owner, which may hold occurrences the booker is not invited to.
            // A calendar client may have dropped who booked the event: nothing tells then that they were removed.
            .flatMap(dto -> Mono.justOrEmpty(dto.publicCreator()
                .map(dto::visibleTo)
                .orElseGet(() -> Optional.of(dto.withoutOwnerData()))))
            .filter(dto -> !dto.isCancelled())
            .switchIfEmpty(Mono.error(new EventNotFoundException(bookedEvent.eventId())));
    }

    private Mono<String> extractToken(HttpServerRequest request) {
        return Mono.justOrEmpty(getTokenParameter(request))
            .switchIfEmpty(Mono.error(new IllegalArgumentException("Missing " + BOOKING_CONFIRMATION_TOKEN_PARAM + " in request")));
    }

    private Optional<String> getTokenParameter(HttpServerRequest request) {
        return new QueryStringDecoder(request.uri()).parameters()
            .getOrDefault(BOOKING_CONFIRMATION_TOKEN_PARAM, List.of())
            .stream()
            .filter(StringUtils::isNotBlank)
            .findAny();
    }

    private Mono<Void> handleError(HttpServerResponse response, Exception exception) {
        return switch (exception) {
            case BookedEventTokenClaimException e -> {
                LOGGER.info("Invalid booked event token: {}", LoggableError.of(e));
                yield ErrorResponseHandler.handle(response, HttpResponseStatus.UNAUTHORIZED, "bookingConfirmationToken is invalid");
            }
            case IllegalArgumentException e -> {
                LOGGER.info("Bad request for booked event retrieval: {}", LoggableError.of(e));
                yield ErrorResponseHandler.handle(response, HttpResponseStatus.BAD_REQUEST, e.getMessage());
            }
            case EventNotFoundException e -> {
                LOGGER.warn("Booked event not found: {}", LoggableError.of(e));
                yield ErrorResponseHandler.handle(response, HttpResponseStatus.NOT_FOUND, "Booked event not found");
            }
            default -> {
                LOGGER.error("Unexpected error processing booked event retrieval", exception);
                yield ErrorResponseHandler.handle(response, HttpResponseStatus.INTERNAL_SERVER_ERROR, exception);
            }
        };
    }
}
