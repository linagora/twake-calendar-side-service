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



package com.linagora.calendar.amqppublish;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.linagora.calendar.amqppublish.NdjsonLines.LineTooLargeException;

class NdjsonLinesTest {

    private static List<String> asStrings(List<byte[]> lines) {
        return lines.stream().map(line -> new String(line, StandardCharsets.UTF_8)).toList();
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void feedShouldReturnTheCompleteLines() {
        NdjsonLines lines = new NdjsonLines(100);

        assertThat(asStrings(lines.feed(bytes("{\"a\":1}\n{\"b\":2}\n")))).containsExactly("{\"a\":1}", "{\"b\":2}");
        assertThat(lines.finish()).isEmpty();
    }

    @Test
    void feedShouldJoinALineSplitAcrossChunks() {
        NdjsonLines lines = new NdjsonLines(100);

        assertThat(lines.feed(bytes("{\"a\""))).isEmpty();
        assertThat(lines.feed(bytes(":1"))).isEmpty();
        assertThat(asStrings(lines.feed(bytes("}\n{\"b\"")))).containsExactly("{\"a\":1}");
        assertThat(asStrings(lines.feed(bytes(":2}\n")))).containsExactly("{\"b\":2}");
    }

    @Test
    void feedShouldDropTheCarriageReturnOfALine() {
        NdjsonLines lines = new NdjsonLines(100);

        assertThat(asStrings(lines.feed(bytes("{\"a\":1}\r\n")))).containsExactly("{\"a\":1}");
    }

    @Test
    void feedShouldReturnEmptyLines() {
        NdjsonLines lines = new NdjsonLines(100);

        assertThat(asStrings(lines.feed(bytes("\n\n")))).containsExactly("", "");
    }

    @Test
    void finishShouldReturnALastLineWithoutLineBreak() {
        NdjsonLines lines = new NdjsonLines(100);
        lines.feed(bytes("{\"a\":1}\n{\"b\":2}"));

        assertThat(lines.finish()).map(line -> new String(line, StandardCharsets.UTF_8)).contains("{\"b\":2}");
    }

    @Test
    void feedShouldAcceptALineOfTheMaximumSize() {
        NdjsonLines lines = new NdjsonLines(5);

        assertThat(asStrings(lines.feed(bytes("12345\n")))).containsExactly("12345");
    }

    @Test
    void feedShouldRejectALineAboveTheMaximumSize() {
        NdjsonLines lines = new NdjsonLines(5);
        lines.feed(bytes("123"));

        assertThatThrownBy(() -> lines.feed(bytes("456\n")))
            .isInstanceOf(LineTooLargeException.class)
            .hasMessage("A line must not exceed 5 bytes");
    }
}
