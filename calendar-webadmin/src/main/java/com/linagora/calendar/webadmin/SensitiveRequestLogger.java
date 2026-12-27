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

package com.linagora.calendar.webadmin;

import java.util.regex.Pattern;

import org.apache.commons.lang3.StringUtils;
import org.apache.james.util.MDCBuilder;
import org.apache.james.util.MDCStructuredLogger;
import org.apache.james.webadmin.mdc.LoggingRequestFilter;
import org.apache.james.webadmin.mdc.RequestId;
import org.apache.james.webadmin.mdc.RequestLogger;
import org.slf4j.MDC;

import spark.Request;

/**
 * Logs the requests on booking links, unsent mails and imports without their body nor the public id of the booking link, which
 * is enough to book: the default logger of James writes both.
 */
public class SensitiveRequestLogger implements RequestLogger {
    private static final Pattern BOOKING_LINKS = Pattern.compile("^(/users/[^/]+/booking-links)(?:/[^/]+)?");
    private static final Pattern UNSENT_MAILS = Pattern.compile("^/unsentMails(?:/.*)?$");
    private static final String IMPORT_ACTION = "import";

    @Override
    public boolean applies(Request request) {
        return BOOKING_LINKS.matcher(request.uri()).find()
            || UNSENT_MAILS.matcher(request.uri()).matches()
            || IMPORT_ACTION.equalsIgnoreCase(StringUtils.trim(request.queryParams("action")));
    }

    @Override
    public void log(Request request, RequestId requestId) {
        String endpoint = redactedEndpoint(request.uri());
        // Set by the MDCFilter of James, which removes it once the request is over: every log line of the request holds it
        MDC.put(MDCBuilder.ACTION, endpoint);

        MDCStructuredLogger.forLogger(LoggingRequestFilter.LOGGER)
            .field(LoggingRequestFilter.REQUEST_ID, requestId.asString())
            .field(LoggingRequestFilter.IP, request.ip())
            .field(LoggingRequestFilter.ENDPOINT, endpoint)
            .field(LoggingRequestFilter.METHOD, request.requestMethod())
            .log(logger -> logger.info("WebAdmin request received"));
    }

    static String redactedEndpoint(String path) {
        return BOOKING_LINKS.matcher(path)
            .replaceFirst(match -> match.group().equals(match.group(1)) ? "$1" : "$1/***");
    }
}
