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

import java.time.Instant;
import java.util.Optional;

import jakarta.inject.Inject;

import org.apache.james.jmap.Endpoint;
import org.apache.james.jmap.http.Authenticator;
import org.apache.james.mailbox.MailboxSession;
import org.apache.james.metrics.api.MetricFactory;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.linagora.calendar.storage.CalendarURL;
import com.linagora.calendar.storage.eventtoken.EventToken;
import com.linagora.calendar.storage.eventtoken.EventTokenDAO;

import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpResponseStatus;
import reactor.core.publisher.Mono;
import reactor.netty.http.server.HttpServerRequest;
import reactor.netty.http.server.HttpServerResponse;

public class EventTokenListRoute extends CalendarRoute {

    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    record EventTokenDTO(@JsonProperty("eventToken") String eventToken,
                         @JsonProperty("right") String right,
                         @JsonProperty("expiration") Optional<String> expiration) {

        static EventTokenDTO from(EventToken eventToken) {
            return new EventTokenDTO(eventToken.id().asString(), eventToken.right().name(), eventToken.expiration().map(Instant::toString));
        }
    }

    private final EventTokenDAO eventTokenDAO;

    @Inject
    public EventTokenListRoute(Authenticator authenticator,
                               MetricFactory metricFactory,
                               EventTokenDAO eventTokenDAO) {
        super(authenticator, metricFactory);
        this.eventTokenDAO = eventTokenDAO;
    }

    @Override
    Endpoint endpoint() {
        return new Endpoint(HttpMethod.GET, EventTokenCreateRoute.EVENT_TOKENS_PATH);
    }

    @Override
    Mono<Void> handleRequest(HttpServerRequest request, HttpServerResponse response, MailboxSession session) {
        CalendarURL calendarURL = EventTokenCreateRoute.calendarURL(request);
        String eventId = EventTokenCreateRoute.eventId(request);

        return eventTokenDAO.listByEvent(calendarURL, eventId, session.getUser())
            .map(EventTokenDTO::from)
            .collectList()
            .flatMap(eventTokens -> response.status(HttpResponseStatus.OK)
                .headers(JSON_HEADER)
                .sendByteArray(Mono.fromCallable(() -> OBJECT_MAPPER_DEFAULT.writeValueAsBytes(eventTokens)))
                .then());
    }
}
