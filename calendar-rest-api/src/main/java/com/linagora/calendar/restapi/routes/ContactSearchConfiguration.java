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
 */
public record ContactSearchConfiguration(int maxAddressBooks) {
    public static final String MAX_ADDRESS_BOOKS_PROPERTY = "contact.search.max.address.books";
    public static final int DEFAULT_MAX_ADDRESS_BOOKS = 256;
    public static final int UNLIMITED = -1;

    public static final ContactSearchConfiguration DEFAULT = new ContactSearchConfiguration(DEFAULT_MAX_ADDRESS_BOOKS);

    public ContactSearchConfiguration {
        Preconditions.checkArgument(maxAddressBooks > 0 || maxAddressBooks == UNLIMITED,
            "'%s' must be positive, or %s for no limit", MAX_ADDRESS_BOOKS_PROPERTY, UNLIMITED);
    }

    public static ContactSearchConfiguration parse(Configuration configuration) {
        return new ContactSearchConfiguration(Optional.ofNullable(configuration.getInteger(MAX_ADDRESS_BOOKS_PROPERTY, null))
            .orElse(DEFAULT_MAX_ADDRESS_BOOKS));
    }

    boolean accepts(int addressBookCount) {
        return maxAddressBooks == UNLIMITED || addressBookCount <= maxAddressBooks;
    }
}
