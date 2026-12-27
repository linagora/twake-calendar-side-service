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
import java.util.stream.Collectors;

import com.google.common.base.Throwables;

/**
 * The error a client caused, on a single line: its messages may quote what the client sent, whose line breaks and terminal
 * escapes would otherwise forge log lines. The stack trace is left out, as it holds these messages too.
 */
public class LoggableError {
    // Control and format characters (bidirectional overrides among them), line and paragraph separators
    private static final Pattern UNSAFE = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]");
    private static final int MAX_LENGTH = 1000;

    public static String of(Throwable error) {
        String causalChain = Throwables.getCausalChain(error).stream()
            .map(Throwable::toString)
            .collect(Collectors.joining(", caused by "));
        return UNSAFE.matcher(causalChain.substring(0, Math.min(causalChain.length(), MAX_LENGTH))).replaceAll("?");
    }

    private LoggableError() {
    }
}
