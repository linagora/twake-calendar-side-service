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

package com.linagora.calendar.storage.opensearch;

import java.util.List;

import org.apache.james.core.MailAddress;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteDocument;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ContactAutocompleteIndexDocument(String domainId,
                                               String collectionType,
                                               String collectionId,
                                               String contactId,
                                               String displayName,
                                               String firstname,
                                               String surname,
                                               List<String> emails,
                                               List<String> phones,
                                               List<String> matrixIds) {
    public static ContactAutocompleteIndexDocument from(ContactAutocompleteDocument document) {
        return new ContactAutocompleteIndexDocument(
            document.collection().domainId().value(),
            document.collection().type(),
            document.collection().collectionId(),
            document.contactId(),
            document.displayName().orElse(null),
            document.firstname().orElse(null),
            document.surname().orElse(null),
            document.emails().stream().map(MailAddress::asString).sorted().toList(),
            document.phones().stream().sorted().toList(),
            document.matrixIds().stream().sorted().toList());
    }
}
