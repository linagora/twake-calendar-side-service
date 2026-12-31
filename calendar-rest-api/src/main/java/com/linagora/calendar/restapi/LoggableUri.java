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

import java.util.List;
import java.util.regex.Pattern;

import reactor.netty.http.server.HttpServerRequest;

/**
 * The URI of a request, as sent (percent-encoded), without the tokens it carries, booking link public ids included:
 * whoever reads the logs could use them.
 */
public class LoggableUri {
    private static final String REDACTED = "$1***";
    private static final Pattern TOKEN_QUERY_PARAMETER = Pattern.compile("([?&;](?:[^?=&;]*token|jwt|ticket)=)[^&;]*", Pattern.CASE_INSENSITIVE);
    private static final Pattern EVENT_TOKEN_PATH = Pattern.compile("(/api/eventTokens/)[^/?]+");
    private static final Pattern BOOKING_LINK_PUBLIC_ID_PATH = Pattern.compile("(/api/booking-links/)[^/?]+");
    private static final List<Pattern> SECRETS = List.of(TOKEN_QUERY_PARAMETER, EVENT_TOKEN_PATH, BOOKING_LINK_PUBLIC_ID_PATH);

    public static String of(HttpServerRequest request) {
        return redact(request.uri());
    }

    static String redact(String uri) {
        return SECRETS.stream()
            .reduce(uri, (redacted, secret) -> secret.matcher(redacted).replaceAll(REDACTED), (left, right) -> right);
    }

    private LoggableUri() {
    }
}
