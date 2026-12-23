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

import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import org.apache.james.core.MailAddress;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.common.base.Preconditions;
import com.google.common.collect.ImmutableSet;

@Singleton
public class ContactAutocompleteIdentifierLimiter {
    public static final String MAX_IDENTIFIERS_PROPERTY = "tcalendar.contact.autocomplete.max.indexed.identifiers";
    public static final int DEFAULT_MAX_IDENTIFIERS = 50;

    private static final Logger LOGGER = LoggerFactory.getLogger(ContactAutocompleteIdentifierLimiter.class);

    private final int maxIdentifiers;

    @Inject
    public ContactAutocompleteIdentifierLimiter() {
        this(Integer.parseInt(System.getProperty(MAX_IDENTIFIERS_PROPERTY, String.valueOf(DEFAULT_MAX_IDENTIFIERS))));
    }

    public ContactAutocompleteIdentifierLimiter(int maxIdentifiers) {
        Preconditions.checkArgument(maxIdentifiers > 0, "Contact autocomplete identifier limit must be positive");
        this.maxIdentifiers = maxIdentifiers;
    }

    public ContactAutocompleteDocument limit(ContactAutocompleteDocument current) {
        int count = current.emails().size() + current.phones().size() + current.matrixIds().size();
        if (count <= maxIdentifiers) {
            return current;
        }
        LOGGER.warn("Contact {} in collection {} has {} identifiers; indexing only the first {}",
            current.contactId().value(), current.collection().collectionId(), count, maxIdentifiers);
        Set<MailAddress> emails = current.emails().stream()
            .limit(maxIdentifiers)
            .collect(ImmutableSet.toImmutableSet());
        Set<String> phones = current.phones().stream()
            .limit(maxIdentifiers - emails.size())
            .collect(ImmutableSet.toImmutableSet());
        Set<String> matrixIds = current.matrixIds().stream()
            .limit(maxIdentifiers - emails.size() - phones.size())
            .collect(ImmutableSet.toImmutableSet());
        return new ContactAutocompleteDocument(current.collection(), current.contactId(), current.displayName(),
            current.firstname(), current.surname(), emails, phones, matrixIds);
    }
}
