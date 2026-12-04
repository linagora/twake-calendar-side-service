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
import static com.linagora.calendar.restapi.RestApiConstants.OBJECT_MAPPER_DEFAULT;

import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import jakarta.inject.Inject;

import org.apache.james.jmap.Endpoint;
import org.apache.james.jmap.http.Authenticator;
import org.apache.james.mailbox.MailboxSession;
import org.apache.james.metrics.api.MetricFactory;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.google.common.base.Preconditions;
import com.linagora.calendar.storage.CalendarURL;
import com.linagora.calendar.storage.DavPathSegment;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.eventtoken.EventToken;
import com.linagora.calendar.storage.eventtoken.EventTokenDAO;
import com.linagora.calendar.storage.eventtoken.EventTokenId;
import com.linagora.calendar.storage.eventtoken.EventTokenRight;

import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpResponseStatus;
import reactor.core.publisher.Mono;
import reactor.netty.http.server.HttpServerRequest;
import reactor.netty.http.server.HttpServerResponse;

public class EventTokenCreateRoute extends CalendarRoute {

    public record CreateEventTokenRequestDTO(@JsonProperty("right") String right,
                                             @JsonProperty("expiration") Optional<String> expiration) {

        CreationRequest toCreationRequest(Instant now) {
            Preconditions.checkArgument(right != null, "'right' is required");
            Optional<Instant> expirationInstant = Optional.ofNullable(expiration).flatMap(value -> value)
                .map(CreateEventTokenRequestDTO::parseExpiration);
            expirationInstant.ifPresent(value -> Preconditions.checkArgument(value.isAfter(now), "'expiration' must be in the future"));
            return new CreationRequest(EventTokenRight.fromString(right), expirationInstant);
        }

        private static Instant parseExpiration(String value) {
            try {
                return Instant.parse(value).truncatedTo(ChronoUnit.SECONDS);
            } catch (DateTimeParseException e) {
                throw new IllegalArgumentException("'expiration' must be a UTC timestamp such as 2026-12-03T10:30:00Z", e);
            }
        }
    }

    record CreationRequest(EventTokenRight right, Optional<Instant> expiration) {
    }

    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    record CreatedEventTokenDTO(@JsonProperty("eventToken") String eventToken,
                                @JsonProperty("expiration") Optional<String> expiration) {

        static CreatedEventTokenDTO from(EventToken eventToken) {
            return new CreatedEventTokenDTO(eventToken.id().asString(), eventToken.expiration().map(Instant::toString));
        }
    }

    static final String CALENDAR_HOME_ID_PARAM = "calendarHomeId";
    static final String CALENDAR_ID_PARAM = "calendarId";
    static final String EVENT_ID_PARAM = "eventId";
    static final String EVENT_TOKENS_PATH = "/api/events/{" + CALENDAR_HOME_ID_PARAM + "}/{" + CALENDAR_ID_PARAM + "}/{" + EVENT_ID_PARAM + "}/eventTokens";

    private final EventTokenDAO eventTokenDAO;
    private final EventTokenSharing sharing;
    private final Clock clock;

    @Inject
    public EventTokenCreateRoute(Authenticator authenticator,
                                 MetricFactory metricFactory,
                                 EventTokenDAO eventTokenDAO,
                                 EventTokenSharing sharing,
                                 Clock clock) {
        super(authenticator, metricFactory);
        this.eventTokenDAO = eventTokenDAO;
        this.sharing = sharing;
        this.clock = clock;
    }

    @Override
    Endpoint endpoint() {
        return new Endpoint(HttpMethod.POST, EVENT_TOKENS_PATH);
    }

    @Override
    Mono<Void> handleRequest(HttpServerRequest request, HttpServerResponse response, MailboxSession session) {
        CalendarURL calendarURL = calendarURL(request);
        String eventId = eventId(request);

        return request.receive().aggregate().asByteArray()
            .switchIfEmpty(Mono.error(() -> new IllegalArgumentException("Request body must not be empty")))
            .map(this::parseRequest)
            .flatMap(creationRequest -> sharing.assertMayCreate(session.getUser(), calendarURL, eventId, creationRequest.right())
                .thenReturn(EventToken.builder()
                    .id(EventTokenId.generate())
                    .calendarURL(calendarURL)
                    .eventId(eventId)
                    .right(creationRequest.right())
                    .creator(session.getUser())
                    .expiration(creationRequest.expiration())
                    .build()))
            .flatMap(eventToken -> eventTokenDAO.insert(eventToken).thenReturn(eventToken))
            .flatMap(eventToken -> response.status(HttpResponseStatus.CREATED)
                .headers(JSON_HEADER)
                .sendByteArray(Mono.fromCallable(() -> OBJECT_MAPPER_DEFAULT.writeValueAsBytes(CreatedEventTokenDTO.from(eventToken))))
                .then());
    }

    static CalendarURL calendarURL(HttpServerRequest request) {
        return new CalendarURL(new OpenPaaSId(request.param(CALENDAR_HOME_ID_PARAM)), new OpenPaaSId(request.param(CALENDAR_ID_PARAM)));
    }

    static String eventId(HttpServerRequest request) {
        return DavPathSegment.validate(request.param(EVENT_ID_PARAM), EVENT_ID_PARAM);
    }

    private CreationRequest parseRequest(byte[] body) {
        CreateEventTokenRequestDTO dto;
        try {
            dto = OBJECT_MAPPER_DEFAULT.readValue(body, CreateEventTokenRequestDTO.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid request body", e);
        }
        Preconditions.checkArgument(dto != null, "Invalid request body");
        return dto.toCreationRequest(clock.instant());
    }
}
