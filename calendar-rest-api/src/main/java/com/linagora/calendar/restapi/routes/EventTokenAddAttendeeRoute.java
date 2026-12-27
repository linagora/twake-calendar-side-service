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

import static com.linagora.calendar.restapi.RestApiConstants.OBJECT_MAPPER_DEFAULT;

import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.inject.Inject;
import jakarta.mail.internet.AddressException;

import org.apache.james.core.MailAddress;
import org.apache.james.jmap.Endpoint;
import org.apache.james.metrics.api.MetricFactory;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.google.common.base.Preconditions;
import com.google.common.collect.ImmutableSet;
import com.linagora.calendar.restapi.routes.BoundedRequestBody.PayloadTooLargeException;

import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpResponseStatus;
import net.fortuna.ical4j.model.parameter.PartStat;
import reactor.core.publisher.Mono;
import reactor.netty.http.server.HttpServerRequest;
import reactor.netty.http.server.HttpServerResponse;

/**
 * Anyone holding the event token adds an attendee, as needing action unless the request gives the participation status
 * the attendee registers with. The address being unverified, the invitation is mailed to it whatever that status, and
 * an address of a domain hosted by the platform is always added as needing action (see {@link EventTokenAttendees}).
 */
public class EventTokenAddAttendeeRoute extends PublicRoute {

    public record AddAttendeeRequestDTO(@JsonProperty("mailAddress") String mailAddress,
                                        @JsonProperty("displayName") Optional<String> displayName,
                                        @JsonProperty("participationStatus") Optional<String> participationStatus) {

        private static final Set<PartStat> ALLOWED_PARTICIPATION_STATUSES = ImmutableSet.of(PartStat.NEEDS_ACTION, PartStat.ACCEPTED, PartStat.TENTATIVE, PartStat.DECLINED);

        MailAddress parsedMailAddress() {
            Preconditions.checkArgument(mailAddress != null, "'mailAddress' is required");
            try {
                return new MailAddress(mailAddress);
            } catch (AddressException e) {
                throw new IllegalArgumentException("'mailAddress' must be a mail address");
            }
        }

        PartStat parsedParticipationStatus() {
            return Optional.ofNullable(participationStatus).flatMap(value -> value)
                .map(value -> ALLOWED_PARTICIPATION_STATUSES.stream()
                    .filter(partStat -> partStat.getValue().equals(value))
                    .findAny()
                    .orElseThrow(() -> new IllegalArgumentException("'participationStatus' must be one of " + ALLOWED_PARTICIPATION_STATUSES.stream()
                        .map(PartStat::getValue)
                        .sorted()
                        .collect(Collectors.joining(", ")))))
                .orElse(PartStat.NEEDS_ACTION);
        }

        Optional<String> normalizedDisplayName() {
            return Optional.ofNullable(displayName).flatMap(value -> value)
                .map(String::trim)
                .filter(value -> !value.isEmpty());
        }
    }

    // The route is anonymous: its body, a mail address, a display name and a participation status, is read into memory only up to that size.
    private static final BoundedRequestBody REQUEST_BODY = new BoundedRequestBody(64 * 1024);

    private final EventTokenAttendees eventTokenAttendees;

    @Inject
    public EventTokenAddAttendeeRoute(MetricFactory metricFactory, EventTokenAttendees eventTokenAttendees) {
        super(metricFactory);
        this.eventTokenAttendees = eventTokenAttendees;
    }

    @Override
    protected Endpoint endpoint() {
        return new Endpoint(HttpMethod.POST, "/api/events/addAttendee");
    }

    @Override
    protected Mono<Void> handleRequest(HttpServerRequest request, HttpServerResponse response) {
        return Mono.fromCallable(() -> EventTokenSharing.eventTokenFromQuery(request))
            .flatMap(eventTokenId -> REQUEST_BODY.read(request)
                .filter(body -> body.length > 0)
                .switchIfEmpty(Mono.error(() -> new IllegalArgumentException("Request body must not be empty")))
                .map(this::parseRequest)
                .flatMap(dto -> eventTokenAttendees.add(eventTokenId, dto.parsedMailAddress(), dto.normalizedDisplayName(), dto.parsedParticipationStatus())))
            .then(response.status(HttpResponseStatus.NO_CONTENT).send())
            .onErrorResume(PayloadTooLargeException.class,
                exception -> ErrorResponseHandler.handle(response, HttpResponseStatus.REQUEST_ENTITY_TOO_LARGE, exception));
    }

    private AddAttendeeRequestDTO parseRequest(byte[] body) {
        AddAttendeeRequestDTO dto;
        try {
            dto = OBJECT_MAPPER_DEFAULT.readValue(body, AddAttendeeRequestDTO.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid request body", e);
        }
        Preconditions.checkArgument(dto != null, "Invalid request body");
        return dto;
    }
}
