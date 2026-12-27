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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.apache.james.webadmin.mdc.RequestId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.MDC;

import spark.Request;

class SensitiveRequestLoggerTest {
    private final SensitiveRequestLogger testee = new SensitiveRequestLogger();

    @ParameterizedTest
    @CsvSource({
        "/users/bob@domain.tld/booking-links, , true",
        "/users/bob@domain.tld/booking-links/id/reset, , true",
        "/unsentMails, , true",
        "/unsentMails/id, resend, true",
        "/users/bob@domain.tld/calendars/home/id, import, true",
        "/domains/domain.tld/team-calendars/id, import, true",
        "/users/bob@domain.tld/calendars/home/id, Import, true",
        "/users/bob@domain.tld/calendars/home/id, ' import', true",
        "/users/bob@domain.tld/calendars/home/id, export, false",
        "/users/bob@domain.tld/calendars, , false",
        "/domains, , false"})
    void shouldApplyToTheRequestsHoldingPersonalData(String path, String action, boolean expected) {
        assertThat(testee.applies(request(path, action))).isEqualTo(expected);
    }

    @Test
    void shouldNotLogThePublicIdOfABookingLink() {
        assertThat(SensitiveRequestLogger.redactedEndpoint("/users/bob@domain.tld/booking-links/id/reset"))
            .isEqualTo("/users/bob@domain.tld/booking-links/***/reset");
        assertThat(SensitiveRequestLogger.redactedEndpoint("/users/bob@domain.tld/booking-links"))
            .isEqualTo("/users/bob@domain.tld/booking-links");
        assertThat(SensitiveRequestLogger.redactedEndpoint("/unsentMails/id")).isEqualTo("/unsentMails/id");
    }

    @Test
    void shouldNotLeaveThePublicIdOfABookingLinkInTheLoggingContext() {
        MDC.put("action", "/users/bob@domain.tld/booking-links/id");
        try {
            testee.log(request("/users/bob@domain.tld/booking-links/id", null), RequestId.random());

            assertThat(MDC.get("action")).isEqualTo("/users/bob@domain.tld/booking-links/***");
        } finally {
            MDC.remove("action");
        }
    }

    private static Request request(String path, String action) {
        Request request = mock(Request.class);
        when(request.uri()).thenReturn(path);
        when(request.queryParams("action")).thenReturn(action);
        return request;
    }
}
