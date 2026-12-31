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
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class LoggableUriTest {
    @ParameterizedTest
    @CsvSource({
        "/api/calendars/a/b/calendar.ics?token=secret,                /api/calendars/a/b/calendar.ics?token=***",
        "/api/calendars/a/b/calendar.ics?token=secret&token=other,    /api/calendars/a/b/calendar.ics?token=***&token=***",
        "/api/calendars/a/b/calendar.ics?a=1&TOKEN=secret&b=2,        /api/calendars/a/b/calendar.ics?a=1&TOKEN=***&b=2",
        "/calendar/api/calendars/event/participation?jwt=a.b.c,       /calendar/api/calendars/event/participation?jwt=***",
        "/api/booked-events?bookingConfirmationToken=a.b.c,           /api/booked-events?bookingConfirmationToken=***",
        "/api/events?eventToken=secret,                               /api/events?eventToken=***",
        "/ws?ticket=TICKET_v1_a,                                      /ws?ticket=***",
        "/x?a?token=secret,                                           /x?a?token=***",
        "/api/eventTokens/secret,                                     /api/eventTokens/***",
        "/api/eventTokens/secret?a=1,                                 /api/eventTokens/***?a=1",
        "/api/booking-links/secret/slots?from=a&to=b,                 /api/booking-links/***/slots?from=a&to=b",
        "/api/booking-links/secret/book,                              /api/booking-links/***/book",
        "/api/booking-links/secret,                                   /api/booking-links/***"})
    void shouldRedactTokens(String uri, String expected) {
        assertThat(LoggableUri.redact(uri)).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "/api/users?email=bob@linagora.com",
        "/api/calendars/a/b/calendar.ics",
        "/api/users?email=token",
        "/dav/calendars/a/b/token=c.ics"})
    void shouldKeepOtherUris(String uri) {
        assertThat(LoggableUri.redact(uri)).isEqualTo(uri);
    }

    @Test
    void shouldRedactManyQuestionMarksInLinearTime() {
        String uri = "/x" + "?".repeat(100_000);

        String redacted = assertTimeoutPreemptively(Duration.ofSeconds(5), () -> LoggableUri.redact(uri));

        assertThat(redacted).isEqualTo(uri);
    }
}
