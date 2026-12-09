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
import java.util.Optional;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;
import org.apache.james.core.MailAddress;

import com.google.common.base.Preconditions;
import com.google.common.collect.ImmutableSet;
import com.linagora.calendar.storage.AddressBookURL;

public record ContactSearchDocument(AddressBookURL addressBookURL,
                                    String contactId,
                                    Optional<String> displayName,
                                    Set<MailAddress> emails) {

    public static final Comparator<ContactSearchDocument> SEARCH_ORDER = Comparator
        .comparing((ContactSearchDocument document) -> document.displayName().map(ContactSearchText::normalize).orElse(null),
            Comparator.nullsLast(Comparator.naturalOrder()))
        .thenComparing(document -> document.addressBookURL().asUri().toString())
        .thenComparing(ContactSearchDocument::contactId);

    public ContactSearchDocument {
        Preconditions.checkArgument(addressBookURL != null, "addressBookURL must not be null");
        Preconditions.checkArgument(StringUtils.isNotBlank(contactId), "contactId must not be blank");
        Preconditions.checkArgument(displayName != null, "displayName must not be null");
        Preconditions.checkArgument(emails != null, "emails must not be null");
        displayName = displayName.map(String::trim).filter(StringUtils::isNotEmpty);
        emails = ImmutableSet.copyOf(emails);
    }

    public ContactSearchDocument(AddressBookURL addressBookURL, String contactId, String displayName, Set<MailAddress> emails) {
        this(addressBookURL, contactId, Optional.ofNullable(displayName), emails);
    }
}
