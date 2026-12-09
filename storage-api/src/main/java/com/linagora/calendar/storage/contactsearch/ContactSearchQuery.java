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

package com.linagora.calendar.storage.contactsearch;

import java.util.Set;

import com.google.common.base.Preconditions;
import com.google.common.collect.ImmutableSet;
import com.linagora.calendar.storage.AddressBookURL;

/**
 * @param text text the display name or an email must contain, case-insensitively; blank matches every contact
 * @param addressBooks the only address books searched; none means no result
 * @param limit maximum number of contacts returned, applied after restricting to the address books
 */
public record ContactSearchQuery(String text, Set<AddressBookURL> addressBooks, int limit) {
    public static final int MAX_LIMIT = 256;

    public ContactSearchQuery {
        Preconditions.checkArgument(text != null, "text must not be null");
        Preconditions.checkArgument(addressBooks != null, "addressBooks must not be null");
        Preconditions.checkArgument(limit > 0, "limit must be positive");
        Preconditions.checkArgument(limit <= MAX_LIMIT, "limit must be less than or equal to %s", MAX_LIMIT);
        addressBooks = ImmutableSet.copyOf(addressBooks);
    }

    public String normalizedText() {
        return ContactSearchText.normalize(text);
    }

    public boolean matchesEverything() {
        return normalizedText().isEmpty();
    }
}
