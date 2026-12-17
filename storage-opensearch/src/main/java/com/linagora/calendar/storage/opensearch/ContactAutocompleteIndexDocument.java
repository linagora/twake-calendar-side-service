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

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.apache.james.core.MailAddress;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.github.fge.lambdas.Throwing;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Streams;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteDocument;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection.AddressBookContactCollection;
import com.linagora.calendar.storage.contactautocomplete.ContactId;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ContactAutocompleteIndexDocument(String domainId,
                                               String collectionType,
                                               String collectionId,
                                               String collectionKey,
                                               String contactId,
                                               String displayName,
                                               String firstname,
                                               String surname,
                                               IdentifierType identifierType,
                                               String identifierValue,
                                               Long syncToken,
                                               boolean deleted) {
    public enum IdentifierType {
        EMAIL, PHONE, MATRIX
    }

    public static List<ContactAutocompleteIndexDocument> from(ContactAutocompleteDocument document) {
        List<ContactAutocompleteIndexDocument> identifiers = Streams.concat(
                document.emails().stream().map(MailAddress::asString)
                    .map(email -> from(document, IdentifierType.EMAIL, email)),
                document.phones().stream().map(phone -> from(document, IdentifierType.PHONE, phone)),
                document.matrixIds().stream().map(matrixId -> from(document, IdentifierType.MATRIX, matrixId)))
            .toList();
        // Preserve contacts without identifiers for list/get; they never produce autocomplete suggestions.
        return identifiers.isEmpty() ? List.of(from(document, null, null)) : identifiers;
    }

    private static ContactAutocompleteIndexDocument from(ContactAutocompleteDocument document, IdentifierType identifierType, String identifierValue) {
        return new ContactAutocompleteIndexDocument(
            document.collection().domainId().value(),
            document.collection().type(),
            document.collection().collectionId(),
            collectionKey(document.collection()),
            document.contactId().value(),
            document.displayName().orElse(null),
            document.firstname().orElse(null),
            document.surname().orElse(null),
            identifierType,
            identifierValue,
            null,
            false);
    }

    public ContactAutocompleteIndexDocument withState(Optional<Long> syncToken, boolean deleted) {
        return new ContactAutocompleteIndexDocument(
            domainId,
            collectionType,
            collectionId,
            collectionKey,
            contactId,
            deleted ? null : displayName,
            deleted ? null : firstname,
            deleted ? null : surname,
            identifierType,
            identifierValue,
            syncToken.orElse(null),
            deleted);
    }

    public static String collectionKey(ContactCollection collection) {
        return String.join("\u0000", collection.domainId().value(), collection.type(), collection.collectionId());
    }

    private ContactCollection toCollection() {
        return switch (collectionType) {
            case AddressBookContactCollection.TYPE -> new AddressBookContactCollection(
                new OpenPaaSId(domainId),
                AddressBookURL.parse(collectionId));
            default -> throw new IllegalArgumentException("Unsupported contact collection type: " + collectionType);
        };
    }

    public static ContactAutocompleteDocument merge(Collection<ContactAutocompleteIndexDocument> identifiers) {
        ContactAutocompleteIndexDocument metadata = identifiers.iterator().next();
        Set<MailAddress> emails = identifiersOfType(identifiers, IdentifierType.EMAIL).stream()
            .map(Throwing.function(MailAddress::new))
            .collect(ImmutableSet.toImmutableSet());
        Set<String> phones = identifiersOfType(identifiers, IdentifierType.PHONE);
        Set<String> matrixIds = identifiersOfType(identifiers, IdentifierType.MATRIX);

        return new ContactAutocompleteDocument(
            metadata.toCollection(),
            new ContactId(metadata.contactId()),
            Optional.ofNullable(metadata.displayName()),
            Optional.ofNullable(metadata.firstname()),
            Optional.ofNullable(metadata.surname()),
            emails,
            phones,
            matrixIds);
    }

    private static Set<String> identifiersOfType(Collection<ContactAutocompleteIndexDocument> identifiers, IdentifierType type) {
        return identifiers.stream()
            .filter(identifier -> identifier.identifierType() == type)
            .map(ContactAutocompleteIndexDocument::identifierValue)
            .collect(ImmutableSet.toImmutableSet());
    }
}
