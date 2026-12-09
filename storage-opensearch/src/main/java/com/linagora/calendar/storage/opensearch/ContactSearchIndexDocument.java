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
import java.util.Optional;

import org.apache.james.core.MailAddress;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.github.fge.lambdas.Throwing;
import com.google.common.collect.ImmutableSet;
import com.linagora.calendar.storage.contactsearch.ContactCollection;
import com.linagora.calendar.storage.contactsearch.ContactSearchDocument;

/**
 * JSON source of a contact in the contact search index. The collection is stored as its type name and id, which sort
 * as {@link ContactSearchDocument#SEARCH_ORDER} expects.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record ContactSearchIndexDocument(String collectionType,
                                  String collectionId,
                                  String contactId,
                                  String displayName,
                                  List<String> emails) {

    static ContactSearchIndexDocument from(ContactSearchDocument document) {
        return new ContactSearchIndexDocument(
            document.collection().type().name(),
            document.collection().id(),
            document.contactId(),
            document.displayName().orElse(null),
            document.emails().stream()
                .map(MailAddress::asString)
                .sorted()
                .toList());
    }

    ContactSearchDocument toContactSearchDocument() {
        return new ContactSearchDocument(
            new ContactCollection(ContactCollection.Type.valueOf(collectionType), collectionId),
            contactId,
            Optional.ofNullable(displayName),
            Optional.ofNullable(emails).orElse(List.of()).stream()
                .map(Throwing.<String, MailAddress>function(MailAddress::new).sneakyThrow())
                .collect(ImmutableSet.toImmutableSet()));
    }
}
