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

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * Splits a body received in chunks into its lines, as soon as each line is complete. Not thread safe: fed by one
 * request at a time.
 */
class NdjsonLines {
    static class LineTooLargeException extends RuntimeException {
        LineTooLargeException(int maxLineBytes) {
            super("A line must not exceed " + maxLineBytes + " bytes");
        }
    }

    private final int maxLineBytes;
    private final ByteArrayOutputStream pending = new ByteArrayOutputStream();

    NdjsonLines(int maxLineBytes) {
        this.maxLineBytes = maxLineBytes;
    }

    /**
     * The lines completed by this chunk, without their line break. The rest of the chunk waits for the next ones.
     */
    List<byte[]> feed(byte[] chunk) {
        List<byte[]> lines = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < chunk.length; i++) {
            if (chunk[i] == '\n') {
                append(chunk, start, i - start);
                lines.add(takeLine());
                start = i + 1;
            }
        }
        append(chunk, start, chunk.length - start);
        return lines;
    }

    /**
     * The last line, when the body does not end with a line break.
     */
    Optional<byte[]> finish() {
        if (pending.size() == 0) {
            return Optional.empty();
        }
        return Optional.of(takeLine());
    }

    private void append(byte[] chunk, int offset, int length) {
        if ((long) pending.size() + length > maxLineBytes) {
            throw new LineTooLargeException(maxLineBytes);
        }
        pending.write(chunk, offset, length);
    }

    private byte[] takeLine() {
        byte[] line = pending.toByteArray();
        pending.reset();
        if (line.length > 0 && line[line.length - 1] == '\r') {
            return Arrays.copyOf(line, line.length - 1);
        }
        return line;
    }
}
