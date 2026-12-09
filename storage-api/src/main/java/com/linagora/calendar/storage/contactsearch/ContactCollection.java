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

import java.util.Comparator;

import org.apache.commons.lang3.StringUtils;

import com.google.common.base.Preconditions;
import com.linagora.calendar.storage.AddressBookURL;

/**
 * Source collection holding a contact: its type and its id within that type, so that contacts not coming
 * from an address book can be indexed later on.
 *
 * @param type kind of collection
 * @param id collection id, for an {@link Type#ADDRESS_BOOK} the address book URI
 */
public record ContactCollection(Type type, String id) {

    public enum Type {
        ADDRESS_BOOK
    }

    public static final Comparator<ContactCollection> ORDER = Comparator
        .comparing((ContactCollection collection) -> collection.type().name())
        .thenComparing(ContactCollection::id);

    public static ContactCollection addressBook(AddressBookURL addressBookURL) {
        Preconditions.checkArgument(addressBookURL != null, "addressBookURL must not be null");
        return new ContactCollection(Type.ADDRESS_BOOK, addressBookURL.asUri().toString());
    }

    public ContactCollection {
        Preconditions.checkArgument(type != null, "type must not be null");
        Preconditions.checkArgument(StringUtils.isNotBlank(id), "id must not be blank");
    }
}
