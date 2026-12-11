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

import org.apache.commons.lang3.StringUtils;

import com.google.common.base.Preconditions;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSId;

/** A collection in the domain owning its data, independently of the contact's email domain. */
public record ContactCollection(OpenPaaSId domainId, Type type, String id) {
    public enum Type {
        ADDRESS_BOOK
    }

    public ContactCollection {
        Preconditions.checkNotNull(domainId, "domainId must not be null");
        Preconditions.checkNotNull(type, "type must not be null");
        Preconditions.checkArgument(StringUtils.isNotBlank(id), "collectionId must not be blank");
    }

    public static ContactCollection addressBook(OpenPaaSId domainId, AddressBookURL addressBook) {
        return new ContactCollection(domainId, Type.ADDRESS_BOOK, addressBook.asUri().toASCIIString());
    }
}
