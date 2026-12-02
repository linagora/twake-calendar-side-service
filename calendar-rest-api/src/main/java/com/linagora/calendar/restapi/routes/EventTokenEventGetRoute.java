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

import java.util.Map;

import jakarta.inject.Inject;

import org.apache.james.jmap.Endpoint;
import org.apache.james.metrics.api.MetricFactory;

import com.linagora.calendar.dav.CalDavClient;
import com.linagora.calendar.dav.DavResponseException;
import com.linagora.calendar.dav.dto.VCalendarDto;
import com.linagora.calendar.restapi.NotFoundException;
import com.linagora.calendar.storage.eventtoken.EventToken;
import com.linagora.calendar.storage.eventtoken.EventTokenDAO;

import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpResponseStatus;
import reactor.core.publisher.Mono;
import reactor.netty.http.server.HttpServerRequest;
import reactor.netty.http.server.HttpServerResponse;

/**
 * Returns the event an event token points to, read on behalf of the creator of the token.
 */
public class EventTokenEventGetRoute extends PublicRoute {

    private final EventTokenDAO eventTokenDAO;
    private final CalDavClient calDavClient;

    @Inject
    public EventTokenEventGetRoute(MetricFactory metricFactory,
                                   EventTokenDAO eventTokenDAO,
                                   CalDavClient calDavClient) {
        super(metricFactory);
        this.eventTokenDAO = eventTokenDAO;
        this.calDavClient = calDavClient;
    }

    @Override
    protected Endpoint endpoint() {
        return new Endpoint(HttpMethod.GET, "/api/events");
    }

    @Override
    protected Mono<Void> handleRequest(HttpServerRequest request, HttpServerResponse response) {
        return Mono.fromCallable(() -> EventTokenSharing.eventTokenFromQuery(request))
            .flatMap(eventTokenDAO::findById)
            .flatMap(this::fetchEvent)
            .switchIfEmpty(Mono.error(NotFoundException::new))
            .flatMap(event -> response.status(HttpResponseStatus.OK)
                .headers(JSON_HEADER)
                .sendByteArray(Mono.fromCallable(() -> OBJECT_MAPPER_DEFAULT.writeValueAsBytes(Map.of("eventJSON", event.value()))))
                .then());
    }

    private Mono<VCalendarDto> fetchEvent(EventToken eventToken) {
        return calDavClient.fetchCalendarEventAsJCal(eventToken.creator(),
                EventTokenSharing.eventHref(eventToken.calendarURL(), eventToken.eventId()))
            .onErrorMap(DavResponseException.class, EventTokenSharing::davRefusal)
            .map(VCalendarDto::new)
            .filter(event -> !event.isCancelled());
    }
}
