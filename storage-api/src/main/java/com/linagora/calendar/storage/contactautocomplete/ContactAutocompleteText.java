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

package com.linagora.calendar.storage.contactautocomplete;

import java.text.Normalizer;

import org.apache.commons.lang3.StringUtils;
import org.apache.james.core.MailAddress;

import com.github.fge.lambdas.Throwing;

public final class ContactAutocompleteText {
    public static String nfc(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFC);
    }

    public static MailAddress nfc(MailAddress email) {
        if (Normalizer.isNormalized(email.asString(), Normalizer.Form.NFC)) {
            return email;
        }
        return Throwing.supplier(() -> new MailAddress(nfc(email.asString()))).get();
    }

    /** Mirrors the code-point lowercase filter used by the OpenSearch keyword normalizer. */
    public static String normalize(String text) {
        return nfc(text).codePoints()
            .map(Character::toLowerCase)
            .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
            .toString();
    }

    public static String fold(String text) {
        return StringUtils.stripAccents(normalize(text));
    }

    private ContactAutocompleteText() {
    }
}
