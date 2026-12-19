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

package com.linagora.calendar.storage;

import java.util.Comparator;

import org.apache.james.core.MailAddress;
import org.apache.james.core.Username;

/**
 * Orders consistent with {@code equals} for the James addresses, which are not {@link Comparable}: they let sorted
 * collections index them.
 */
public class AddressComparators {
    /**
     * The local part is compared ignoring case, as {@link MailAddress#equals(Object)} does.
     */
    public static final Comparator<MailAddress> MAIL_ADDRESS = Comparator.comparing(MailAddress::getLocalPart, String.CASE_INSENSITIVE_ORDER)
        .thenComparing(mailAddress -> mailAddress.getDomain().asString());

    public static final Comparator<Username> USERNAME = Comparator.comparing(Username::asString);

    private AddressComparators() {
    }
}
