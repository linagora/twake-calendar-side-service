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

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.LongAdder;

import org.apache.james.backends.opensearch.ReactorOpenSearchClient;
import org.opensearch.client.opensearch.OpenSearchAsyncClient;
import org.opensearch.client.opensearch.core.SearchRequest;
import org.opensearch.client.opensearch.core.SearchResponse;

import com.fasterxml.jackson.databind.node.ObjectNode;

import reactor.core.publisher.Mono;

/** Per-subscription context, not thread-local or global delta counters: concurrent HTTP calls cannot mix metrics. */
final class MeasuredOpenSearchClient extends ReactorOpenSearchClient {
    static final Object CONTEXT_KEY = new Object();

    static final class Measurement {
        int searchCalls;
        SearchRequest request;
        int rawHits;
        int rawUniqueKeys;
        int failedShards;
        boolean timedOut;
        final boolean collapsed;

        Measurement(boolean collapsed) {
            this.collapsed = collapsed;
        }
    }

    final LongAdder searchCalls = new LongAdder();
    final LongAdder failedShards = new LongAdder();
    final LongAdder partialFailures = new LongAdder();

    MeasuredOpenSearchClient(OpenSearchAsyncClient client) {
        super(client);
    }

    @Override
    public Mono<SearchResponse<ObjectNode>> search(SearchRequest request) {
        return Mono.deferContextual(context -> {
            Measurement measurement = context.getOrDefault(CONTEXT_KEY, null);
            searchCalls.increment();
            if (measurement != null) {
                measurement.searchCalls++;
                measurement.request = request;
            }
            try {
                return super.search(request).doOnNext(response -> inspect(response, measurement));
            } catch (IOException e) {
                return Mono.error(e);
            }
        });
    }

    private void inspect(SearchResponse<ObjectNode> response, Measurement measurement) {
        int failed = response.shards().failed();
        failedShards.add(failed);
        if (measurement != null) {
            measurement.failedShards += failed;
            measurement.timedOut |= response.timedOut();
            measurement.rawHits += response.hits().hits().size();
            if (measurement.collapsed) {
                Set<String> keys = new HashSet<>();
                response.hits().hits().forEach(hit -> {
                    String key = hit.source().path("suggestionKey").asText("");
                    if (key.length() != 64 || !keys.add(key)) {
                        throw new IllegalStateException("Missing/duplicate raw collapsed key: " + key);
                    }
                });
                measurement.rawUniqueKeys += keys.size();
            }
        }
        if (failed > 0 || response.timedOut()) {
            partialFailures.increment();
            throw new IllegalStateException("Partial OpenSearch result: failedShards=" + failed + ", timedOut=" + response.timedOut());
        }
    }
}
