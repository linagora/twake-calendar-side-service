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

package com.linagora.calendar.restapi;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.james.jmap.Endpoint;
import org.apache.james.jmap.JMAPRoute;
import org.junit.jupiter.api.Test;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.Metrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.netty.handler.codec.http.HttpMethod;
import reactor.core.publisher.Flux;
import reactor.netty.DisposableServer;
import reactor.netty.http.client.HttpClient;
import reactor.netty.http.server.HttpServer;

class RouteTemplateUriTagTest {
    private static final List<JMAPRoute> ROUTES = List.of(
        route(Endpoint.ofFixedPath(HttpMethod.POST, "/api/configurations")),
        route(Endpoint.ofFixedPath(HttpMethod.PATCH, "/api/configurations")),
        route(new Endpoint(HttpMethod.GET, "/api/booking-links/{bookingLinkPublicId}")),
        route(new Endpoint(HttpMethod.POST, "/api/booking-links/{bookingLinkPublicId}/book")),
        route(Endpoint.ofFixedPath(HttpMethod.GET, "/api/booking-links/mine")));

    private final RouteTemplateUriTag testee = new RouteTemplateUriTag(ROUTES);

    private static JMAPRoute route(Endpoint endpoint) {
        return JMAPRoute.builder()
            .endpoint(endpoint)
            .action((request, response) -> response.send())
            .noCorsHeaders();
    }

    @Test
    void shouldTagAFixedPathWithItself() {
        assertThat(testee.apply("/api/configurations")).isEqualTo("/api/configurations");
    }

    @Test
    void shouldTagAPathWithTheTemplateItMatches() {
        assertThat(testee.apply("/api/booking-links/0b8f7c1e-2f0a-4d8e-9c55-3f1d2a6b7c90/book"))
            .isEqualTo("/api/booking-links/{bookingLinkPublicId}/book");
    }

    @Test
    void shouldPreferAFixedPathOverATemplateMatchingIt() {
        assertThat(testee.apply("/api/booking-links/mine")).isEqualTo("/api/booking-links/mine");
    }

    @Test
    void shouldTagAPathWithoutLeadingSlash() {
        assertThat(testee.apply("api/booking-links/123")).isEqualTo("/api/booking-links/{bookingLinkPublicId}");
    }

    @Test
    void shouldTagDavPathsTogether() {
        assertThat(List.of(testee.apply("/dav/calendars/bob/events/1.ics"), testee.apply("/dav")))
            .containsOnly(RouteTemplateUriTag.DAV);
    }

    @Test
    void shouldTagOtherPathsAsUnknown() {
        assertThat(List.of(testee.apply("/random"), testee.apply("/"), testee.apply(""), testee.apply("/api/configurations/x")))
            .containsOnly(RouteTemplateUriTag.UNKNOWN);
    }

    @Test
    void serverMetersShouldNotGrowWithTheRequestedPaths() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        Metrics.addRegistry(registry);
        DisposableServer server = HttpServer.create()
            .host("127.0.0.1")
            .port(0)
            .metrics(true, testee)
            .handle((request, response) -> response.status(404).send())
            .bindNow();
        try {
            HttpClient client = HttpClient.create().baseUrl("http://127.0.0.1:" + server.port());
            Flux.range(0, 50)
                .concatMap(index -> client.get().uri(index % 2 == 0 ? "/random-" + index : "/api/booking-links/" + index + "?x=" + index)
                    .responseSingle((response, body) -> body.then()))
                .blockLast();

            Set<String> uriTags = registry.getMeters().stream()
                .map(Meter::getId)
                .filter(id -> id.getName().startsWith("reactor.netty.http.server"))
                .map(id -> id.getTag("uri"))
                .filter(uri -> uri != null)
                .collect(Collectors.toSet());

            // "http" is the fixed uri of the connection meters
            assertThat(uriTags).containsOnly("http", RouteTemplateUriTag.UNKNOWN, "/api/booking-links/{bookingLinkPublicId}");
        } finally {
            server.disposeNow();
            Metrics.removeRegistry(registry);
            registry.close();
        }
    }
}
