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

package com.linagora.calendar.restapi.routes;

import java.util.Optional;

import org.apache.commons.configuration2.Configuration;

import com.google.common.base.Preconditions;

/**
 * @param maxAddressBooks how many distinct address books a contact search can request at most, {@link #UNLIMITED} for no limit
 * @param maxOffsetPlusLimit how far in the combined result a page can end, {@link #UNLIMITED} for no limit. Each address book is
 *                           asked for as many contacts, held in memory until they are merged
 */
public record ContactSearchConfiguration(int maxAddressBooks, int maxOffsetPlusLimit) {
    public static final String MAX_ADDRESS_BOOKS_PROPERTY = "contact.search.max.address.books";
    public static final String MAX_OFFSET_PLUS_LIMIT_PROPERTY = "contact.search.max.offset.plus.limit";
    public static final int DEFAULT_MAX_ADDRESS_BOOKS = 256;
    public static final int DEFAULT_MAX_OFFSET_PLUS_LIMIT = 1000;
    public static final int UNLIMITED = -1;

    public static final ContactSearchConfiguration DEFAULT = new ContactSearchConfiguration(DEFAULT_MAX_ADDRESS_BOOKS);

    public ContactSearchConfiguration {
        Preconditions.checkArgument(maxAddressBooks > 0 || maxAddressBooks == UNLIMITED,
            "'%s' must be positive, or %s for no limit", MAX_ADDRESS_BOOKS_PROPERTY, UNLIMITED);
        // Lower, it would refuse a search that does not ask for a page
        Preconditions.checkArgument(maxOffsetPlusLimit >= ContactSearchRoute.DEFAULT_LIMIT || maxOffsetPlusLimit == UNLIMITED,
            "'%s' must be at least %s, or %s for no limit", MAX_OFFSET_PLUS_LIMIT_PROPERTY, ContactSearchRoute.DEFAULT_LIMIT, UNLIMITED);
    }

    public ContactSearchConfiguration(int maxAddressBooks) {
        this(maxAddressBooks, DEFAULT_MAX_OFFSET_PLUS_LIMIT);
    }

    public static ContactSearchConfiguration parse(Configuration configuration) {
        return new ContactSearchConfiguration(Optional.ofNullable(configuration.getInteger(MAX_ADDRESS_BOOKS_PROPERTY, null))
            .orElse(DEFAULT_MAX_ADDRESS_BOOKS),
            Optional.ofNullable(configuration.getInteger(MAX_OFFSET_PLUS_LIMIT_PROPERTY, null))
                .orElse(DEFAULT_MAX_OFFSET_PLUS_LIMIT));
    }

    boolean accepts(int addressBookCount) {
        return maxAddressBooks == UNLIMITED || addressBookCount <= maxAddressBooks;
    }

    boolean acceptsPage(int offsetPlusLimit) {
        return maxOffsetPlusLimit == UNLIMITED || offsetPlusLimit <= maxOffsetPlusLimit;
    }
}
