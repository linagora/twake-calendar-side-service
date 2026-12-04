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

package com.linagora.calendar.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class IcsTextTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "'Bob\rX-INJECTED:1'|'Bob X-INJECTED:1'",
        "'Bob\r\nSmith'|'Bob  Smith'",
        "'Bob \"The Boss\"'|'Bob  The Boss '",
        "'Bob\\'|'Bob '",
        "'Bob^nSmith'|'Bob nSmith'",
        "'==Bob'|'Bob'",
        "'Nguyễn Văn A'|'Nguyễn Văn A'"
    })
    void sanitizeParameterShouldReplaceWhatWouldCorruptTheParameter(String value, String expected) {
        // Given a parameter value holding characters a parameter can not hold verbatim
        // When it is sanitized
        // Then they are replaced or dropped, the rest being kept
        assertThat(IcsText.sanitizeParameter(value)).contains(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\r\n", "=", "\""})
    void sanitizeParameterShouldBeEmptyWhenNothingButBlanksIsLeft(String value) {
        // Given a parameter value made only of blanks or forbidden characters
        // When it is sanitized
        // Then nothing is left to write
        assertThat(IcsText.sanitizeParameter(value)).isEmpty();
    }
}
