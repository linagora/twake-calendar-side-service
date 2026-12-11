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

package com.linagora.calendar.dav;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

import javax.net.ssl.SSLException;

import org.apache.commons.lang3.StringUtils;
import org.apache.http.HttpStatus;
import org.apache.james.core.Username;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.TechnicalTokenService;

import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpMethod;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;

/**
 * Cleans up the sync change logs (calendarchanges, addressbookchanges) Sabre keeps for its calendars and address books.
 */
public class SyncChangeLogClient extends DavClient {
    public record ChangeLogCleanup(long calendarChangesDeleted, long addressBookChangesDeleted) {
        public static final ChangeLogCleanup NONE = new ChangeLogCleanup(0, 0);
    }

    private static final String CHANGE_LOGS_PATH = "/changelogs";
    private static final String CONTENT_TYPE_JSON = "application/json";
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    // Pruning every collection outlasts the usual DAV response timeout; Sabre allows a request 120s (nginx, PHP).
    private static final Duration PRUNE_RESPONSE_TIMEOUT = Duration.ofMinutes(3);

    public SyncChangeLogClient(DavConfiguration config, TechnicalTokenService technicalTokenService) throws SSLException {
        super(config, technicalTokenService);
    }

    /**
     * Deletes the changes older than the retention configured on Sabre, of every calendar and address book.
     */
    public Mono<ChangeLogCleanup> prune() {
        return send(httpClientWithAdminCredentials().responseTimeout(PRUNE_RESPONSE_TIMEOUT), HttpMethod.POST, CHANGE_LOGS_PATH + "?action=prune",
            "pruning the sync change logs");
    }

    /**
     * Deletes every change of the calendars and address books the user owns, upon the deletion of the user data.
     */
    public Mono<ChangeLogCleanup> clear(Username username, OpenPaaSId userId) {
        return send(httpClientWithImpersonation(username), HttpMethod.DELETE, CHANGE_LOGS_PATH + "/" + userId.value(),
            "clearing the sync change logs of user '%s'".formatted(username.asString()));
    }

    private Mono<ChangeLogCleanup> send(HttpClient httpClient, HttpMethod method, String uri, String action) {
        return httpClient
            .headers(headers -> headers.add(HttpHeaderNames.ACCEPT, CONTENT_TYPE_JSON))
            .request(method)
            .uri(uri)
            .responseSingle((response, responseContent) -> responseContent.asString(StandardCharsets.UTF_8)
                .defaultIfEmpty(StringUtils.EMPTY)
                .flatMap(responseBody -> {
                    if (response.status().code() == HttpStatus.SC_OK) {
                        return Mono.fromCallable(() -> parse(responseBody));
                    }
                    return Mono.error(new DavResponseException(response.status().code(), action, responseBody));
                }));
    }

    private ChangeLogCleanup parse(String responseBody) throws Exception {
        JsonNode json = OBJECT_MAPPER.readTree(responseBody);
        return new ChangeLogCleanup(count(json, "calendarChangesDeleted", responseBody),
            count(json, "addressBookChangesDeleted", responseBody));
    }

    private long count(JsonNode json, String field, String responseBody) {
        JsonNode value = json == null ? null : json.get(field);
        if (value == null || !value.isIntegralNumber()) {
            // A contract mismatch must not read as "nothing to clean up"
            throw new DavClientException("Unexpected sync change log cleanup response, missing '%s': %s"
                .formatted(field, responseBody));
        }
        return value.asLong();
    }
}
