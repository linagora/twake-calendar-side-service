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

package com.linagora.calendar.storage.model;

import java.time.Instant;

import org.apache.commons.lang3.StringUtils;

import com.google.common.base.Preconditions;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSId;

public record TeamAddressBook(OpenPaaSId id, OpenPaaSId domainId, String displayName, boolean deleted, Instant deletedAt) {
    public TeamAddressBook(OpenPaaSId id, OpenPaaSId domainId, String displayName) {
        this(id, domainId, displayName, false, null);
    }

    public TeamAddressBook {
        Preconditions.checkNotNull(id, "team address book id must not be null");
        Preconditions.checkNotNull(domainId, "domainId must not be null");
        Preconditions.checkArgument(StringUtils.isNotBlank(id.value()), "team address book id must not be blank");
        Preconditions.checkArgument(StringUtils.isNotBlank(domainId.value()), "domainId must not be blank");
        Preconditions.checkArgument(StringUtils.isNotBlank(displayName), "team address book displayName must not be blank");
        Preconditions.checkArgument(deleted || deletedAt == null, "active team address book must not have a deletion timestamp");
    }

    public AddressBookURL addressBookURL() {
        return new AddressBookURL(id, id.value());
    }
}
