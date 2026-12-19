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

import com.google.common.base.Preconditions;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSId;

/** A contact source belonging to a domain, independently of its contacts' email domains. */
public interface ContactCollection {

    OpenPaaSId domainId();

    String type();

    String collectionId();

    record AddressBookContactCollection(OpenPaaSId domainId,
                                        AddressBookURL addressBookURL) implements ContactCollection {
        public static final String TYPE = "ADDRESS_BOOK";

        public AddressBookContactCollection {
            Preconditions.checkNotNull(domainId, "domainId must not be null");
            Preconditions.checkNotNull(addressBookURL, "addressBookURL must not be null");
        }

        @Override
        public String type() {
            return TYPE;
        }

        @Override
        public String collectionId() {
            return addressBookURL.asUri().toASCIIString();
        }
    }
}
