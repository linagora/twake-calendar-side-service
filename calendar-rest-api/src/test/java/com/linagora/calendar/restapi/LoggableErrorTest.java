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

import org.junit.jupiter.api.Test;

class LoggableErrorTest {
    @Test
    void shouldGiveTheMessagesOfTheErrorAndOfItsCauses() {
        assertThat(LoggableError.of(new IllegalArgumentException("Invalid é", new IllegalStateException("cause"))))
            .isEqualTo("java.lang.IllegalArgumentException: Invalid é, caused by java.lang.IllegalStateException: cause");
    }

    @Test
    void shouldHoldOnASingleLineWithoutTerminalEscapes() {
        assertThat(LoggableError.of(new IllegalArgumentException("a\r\nb\u001b[31m\u0085\u2028\u202ec", new RuntimeException("d\ne"))))
            .isEqualTo("java.lang.IllegalArgumentException: a??b?[31m???c, caused by java.lang.RuntimeException: d?e");
    }

    @Test
    void shouldBeBounded() {
        assertThat(LoggableError.of(new IllegalArgumentException("a".repeat(100_000)))).hasSizeLessThanOrEqualTo(1000);
    }
}
