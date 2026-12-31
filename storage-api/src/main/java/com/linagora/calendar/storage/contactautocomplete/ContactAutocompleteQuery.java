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

import java.util.Set;

import com.google.common.base.Preconditions;
import com.google.common.collect.ImmutableSet;

public record ContactAutocompleteQuery(String text, Set<ContactCollection> collections, int limit) {
    public static final int MAX_LIMIT = 1000;

    public ContactAutocompleteQuery {
        Preconditions.checkNotNull(text, "text must not be null");
        collections = ImmutableSet.copyOf(collections);
        Preconditions.checkArgument(limit > 0 && limit <= MAX_LIMIT, "limit must be between 1 and %s", MAX_LIMIT);
    }

    public String normalizedText() {
        return ContactAutocompleteText.normalize(text.trim());
    }
}
