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

import java.util.regex.Pattern;

import net.fortuna.ical4j.model.Content;
import net.fortuna.ical4j.model.Encodable;
import net.fortuna.ical4j.model.Parameter;
import net.fortuna.ical4j.model.ParameterFactory;
import net.fortuna.ical4j.model.parameter.FmtType;
import net.fortuna.ical4j.util.Strings;

/**
 * An FMTTYPE parameter kept as written when it is not a {@code type/subtype} media type.
 *
 * <p>ical4j's {@link FmtType} keeps the first two parts of the value split on {@code /}: {@code a/b/c} becomes
 * {@code a/b}, and {@code //x} becomes {@code /}, which the same constructor then fails to read back. Such a value is
 * held by a plain parameter instead, written back as read; a {@code type/subtype} value is still an {@link FmtType}.
 *
 * <p>Like {@link FmtType}, it is {@link Encodable}: ical4j quotes a value holding {@code ;}, {@code :} or {@code ,}
 * and writes a {@code "} as {@code ^'} (RFC 6868), so the value written is read back as the same single parameter.
 */
public final class LenientFmtType extends Parameter implements Encodable {

    public static class Factory extends Content.Factory implements ParameterFactory<Parameter> {
        private static final long serialVersionUID = 1L;

        public Factory() {
            super(FMTTYPE);
        }

        @Override
        public Parameter createParameter(String value) {
            // As FmtType reads it
            String unquoted = Strings.unquote(value);
            if (MEDIA_TYPE.matcher(unquoted).matches()) {
                return new FmtType(value);
            }
            return new LenientFmtType(unquoted);
        }
    }

    private static final long serialVersionUID = 1L;
    private static final Pattern MEDIA_TYPE = Pattern.compile("[^/]+/[^/]+");

    private final String value;

    private LenientFmtType(String value) {
        super(FMTTYPE);
        this.value = value;
    }

    @Override
    public String getValue() {
        return value;
    }
}
