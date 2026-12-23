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

import java.util.regex.Pattern;

import reactor.netty.http.server.HttpServerRequest;

/**
 * The URI of a request, as sent (percent-encoded), without the tokens it carries: whoever reads the logs could use them.
 */
public class LoggableUri {
    private static final String REDACTED = "$1***";
    private static final Pattern TOKEN_QUERY_PARAMETER = Pattern.compile("([?&;](?:[^=&;]*token|jwt|ticket)=)[^&;]*", Pattern.CASE_INSENSITIVE);
    private static final Pattern EVENT_TOKEN_PATH = Pattern.compile("(/api/eventTokens/)[^/?]+");

    public static String of(HttpServerRequest request) {
        return redact(request.uri());
    }

    static String redact(String uri) {
        String withoutQueryTokens = TOKEN_QUERY_PARAMETER.matcher(uri).replaceAll(REDACTED);
        return EVENT_TOKEN_PATH.matcher(withoutQueryTokens).replaceAll(REDACTED);
    }

    private LoggableUri() {
    }
}
