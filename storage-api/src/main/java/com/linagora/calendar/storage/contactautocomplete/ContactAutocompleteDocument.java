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

import java.util.Optional;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;
import org.apache.james.core.MailAddress;

import com.google.common.base.Preconditions;
import com.google.common.collect.ImmutableSet;

public record ContactAutocompleteDocument(ContactCollection collection,
                                          String contactId,
                                          Optional<String> displayName,
                                          Optional<String> firstname,
                                          Optional<String> surname,
                                          Set<MailAddress> emails,
                                          Set<String> phones,
                                          Set<String> matrixIds) {
    public ContactAutocompleteDocument {
        Preconditions.checkNotNull(collection, "collection must not be null");
        Preconditions.checkArgument(StringUtils.isNotBlank(contactId), "contactId must not be blank");
        Preconditions.checkNotNull(displayName, "displayName must not be null");
        Preconditions.checkNotNull(firstname, "firstname must not be null");
        Preconditions.checkNotNull(surname, "surname must not be null");
        displayName = displayName.map(String::trim).filter(StringUtils::isNotEmpty).map(ContactAutocompleteText::nfc);
        firstname = firstname.map(ContactAutocompleteText::nfc);
        surname = surname.map(ContactAutocompleteText::nfc);
        emails = emails.stream().map(ContactAutocompleteText::nfc).collect(ImmutableSet.toImmutableSet());
        phones = clean(phones);
        matrixIds = clean(matrixIds);
    }

    public ContactAutocompleteDocument(ContactCollection collection, String contactId, Optional<String> displayName,
                                       Set<MailAddress> emails, Set<String> phones, Set<String> matrixIds) {
        this(collection, contactId, displayName, Optional.empty(), Optional.empty(), emails, phones, matrixIds);
    }

    private static Set<String> clean(Set<String> values) {
        return Optional.ofNullable(values).orElseGet(Set::of).stream()
            .filter(StringUtils::isNotBlank)
            .map(String::trim)
            .collect(ImmutableSet.toImmutableSet());
    }
}
