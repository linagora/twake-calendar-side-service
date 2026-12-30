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

package com.linagora.calendar.benchmark;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.apache.hc.client5.http.impl.nio.PoolingAsyncClientConnectionManagerBuilder;
import org.apache.hc.core5.http.HttpHost;
import org.opensearch.client.opensearch.OpenSearchAsyncClient;
import org.opensearch.client.transport.httpclient5.ApacheHttpClient5TransportBuilder;

import com.fasterxml.jackson.databind.JsonNode;

import io.netty.buffer.ByteBufAllocator;
import io.netty.handler.codec.http.HttpMethod;
import reactor.core.publisher.Mono;
import reactor.netty.ByteBufFlux;
import reactor.netty.http.client.HttpClient;
import reactor.netty.resources.ConnectionProvider;

final class OpenSearchAccess implements AutoCloseable {
    static final int CONNECTIONS = 100;
    final MeasuredOpenSearchClient client;
    private final URI endpoint;
    private final ConnectionProvider pool = ConnectionProvider.builder("benchmark-admin")
        .maxConnections(CONNECTIONS).pendingAcquireMaxCount(1000).build();
    private final HttpClient admin = HttpClient.create(pool).disableRetry(true).responseTimeout(Duration.ofMinutes(2));

    OpenSearchAccess(String url) {
        endpoint = URI.create(url);
        if (!"http".equals(endpoint.getScheme()) || endpoint.getHost() == null || endpoint.getRawUserInfo() != null
            || (endpoint.getPath() != null && !endpoint.getPath().isEmpty() && !endpoint.getPath().equals("/"))) {
            throw new IllegalArgumentException("Benchmark requires a dedicated plain HTTP OpenSearch endpoint (no credentials/path)");
        }
        var transport = ApacheHttpClient5TransportBuilder.builder(new HttpHost("http", endpoint.getHost(), port()))
            .setMapper(BenchmarkJson.JSONP)
            .setHttpClientConfigCallback(builder -> builder.disableAutomaticRetries().setConnectionManager(
                PoolingAsyncClientConnectionManagerBuilder.create().setMaxConnTotal(CONNECTIONS).setMaxConnPerRoute(CONNECTIONS).build()))
            .build();
        client = new MeasuredOpenSearchClient(new OpenSearchAsyncClient(transport));
    }

    private int port() {
        return endpoint.getPort() < 0 ? 80 : endpoint.getPort();
    }

    Mono<JsonNode> request(String method, String path, String body) {
        return admin.headers(headers -> headers.set("Content-Type", path.startsWith("/_bulk") ? "application/x-ndjson" : "application/json"))
            .request(HttpMethod.valueOf(method))
            .uri(endpoint.getScheme() + "://" + endpoint.getHost() + ":" + port() + path)
            .send(ByteBufFlux.fromString(Mono.just(body), StandardCharsets.UTF_8, ByteBufAllocator.DEFAULT))
            .responseSingle((response, bytes) -> bytes.asString(StandardCharsets.UTF_8).defaultIfEmpty("{}")
                .map(content -> {
                    if (response.status().code() >= 300) {
                        throw new HttpFailure(response.status().code(), "OpenSearch " + method + " " + path + " -> " + response.status() + ": " + content);
                    }
                    return BenchmarkJson.parse(content);
                }))
            .timeout(Duration.ofMinutes(3));
    }

    JsonNode blocking(String method, String path, Object body) {
        return request(method, path, body instanceof String string ? string : BenchmarkJson.json(body)).block(Duration.ofMinutes(4));
    }

    static final class HttpFailure extends IllegalStateException {
        private final int status;

        HttpFailure(int status, String message) {
            super(message);
            this.status = status;
        }

        int status() {
            return status;
        }
    }

    @Override
    public void close() throws Exception {
        client.close();
        pool.dispose();
    }
}
