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

import java.util.stream.Stream;

import jakarta.inject.Inject;

import org.apache.james.jmap.JMAPRoute;
import org.apache.james.jmap.http.AuthenticationChallenge;
import org.apache.james.jmap.http.AuthenticationScheme;
import org.apache.james.jmap.http.AuthenticationStrategy;
import org.apache.james.jmap.http.Authenticator;
import org.apache.james.mailbox.MailboxSession;
import org.apache.james.metrics.api.MetricFactory;

import com.google.common.collect.ImmutableMap;
import com.linagora.calendar.restapi.DomainNotProvisionedException;
import com.linagora.tmail.james.jmap.ticket.TicketManager;
import com.linagora.tmail.james.jmap.ticket.TicketRoutes;

import io.netty.handler.codec.http.HttpMethod;
import reactor.core.publisher.Mono;
import reactor.netty.http.server.HttpServerRequest;

/**
 * The inherited {@link TicketRoutes} answers any unexpected authentication failure with a 500 before the error reaches
 * the shared error handler of the REST API server. The request is therefore authenticated here first: a
 * {@link DomainNotProvisionedException} propagates to the server, which answers 403 {@code DomainNotProvisioned}, while
 * any other outcome is handed over to the inherited routes, which keep their own responses.
 */
public class CalendarTicketRoutes extends TicketRoutes {

    private record AuthenticationOutcome(Mono<MailboxSession> session) {
        static AuthenticationOutcome success(MailboxSession session) {
            return new AuthenticationOutcome(Mono.just(session));
        }

        static AuthenticationOutcome failure(Throwable error) {
            return new AuthenticationOutcome(Mono.error(error));
        }
    }

    /**
     * Replays, for the inherited routes, the authentication outcome computed by {@link CalendarTicketRoutes}.
     */
    private static class PreAuthenticatedStrategy implements AuthenticationStrategy {
        @Override
        public Mono<MailboxSession> createMailboxSession(HttpServerRequest httpRequest) {
            return Mono.deferContextual(context -> context.<AuthenticationOutcome>getOrEmpty(AuthenticationOutcome.class)
                .map(AuthenticationOutcome::session)
                .orElseGet(Mono::empty));
        }

        @Override
        public AuthenticationChallenge correspondingChallenge() {
            return AuthenticationChallenge.of(AuthenticationScheme.of("PreAuthenticated"), ImmutableMap.of());
        }
    }

    private final Authenticator calendarAuthenticator;

    @Inject
    public CalendarTicketRoutes(Authenticator authenticator,
                                TicketManager ticketManager,
                                MetricFactory metricFactory) {
        super(Authenticator.of(metricFactory, new PreAuthenticatedStrategy()), ticketManager);
        this.calendarAuthenticator = authenticator;
    }

    @Override
    public String baseEndpoint() {
        return "ws/ticket";
    }

    @Override
    public Stream<JMAPRoute> routes() {
        return super.routes()
            .map(this::authenticatingFirst);
    }

    private JMAPRoute authenticatingFirst(JMAPRoute route) {
        if (route.getEndpoint().getMethod().equals(HttpMethod.OPTIONS)) {
            return route;
        }
        return JMAPRoute.builder()
            .endpoint(route.getEndpoint())
            .action(authenticatingFirst(route.getAction()))
            .corsHeaders();
    }

    private JMAPRoute.Action authenticatingFirst(JMAPRoute.Action action) {
        return (request, response) -> authenticate(request)
            .flatMap(outcome -> Mono.from(action.handleRequest(request, response))
                .contextWrite(context -> context.put(AuthenticationOutcome.class, outcome)));
    }

    private Mono<AuthenticationOutcome> authenticate(HttpServerRequest request) {
        return calendarAuthenticator.authenticate(request)
            .map(AuthenticationOutcome::success)
            .onErrorResume(error -> !(error instanceof DomainNotProvisionedException),
                error -> Mono.just(AuthenticationOutcome.failure(error)));
    }
}
