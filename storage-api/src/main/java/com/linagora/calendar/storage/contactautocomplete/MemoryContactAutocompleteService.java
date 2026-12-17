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

import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import org.apache.james.core.MailAddress;

import com.google.common.collect.HashBasedTable;
import com.google.common.collect.Table;
import com.google.common.collect.Tables;
import com.google.common.primitives.UnsignedBytes;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public class MemoryContactAutocompleteService implements ContactAutocompleteService {
    // OpenSearch keywords use unsigned UTF-8 byte ordering.
    private static final Comparator<String> KEYWORD_ORDER = Comparator.comparing(
        value -> value.getBytes(StandardCharsets.UTF_8), UnsignedBytes.lexicographicalComparator());

    private static final Comparator<ContactAutocompleteSuggestion> SUGGESTION_ORDER = Comparator
        .comparing((ContactAutocompleteSuggestion suggestion) -> suggestion.displayName()
                .map(ContactAutocompleteText::normalize).orElse(null), Comparator.nullsLast(KEYWORD_ORDER))
        .thenComparing(suggestion -> ContactAutocompleteText.normalize(suggestion.email().asString()), KEYWORD_ORDER);

    private final Table<ContactCollection, ContactId, ContactAutocompleteDocument> documents = Tables.synchronizedTable(HashBasedTable.create());

    @Override
    public Mono<Void> index(ContactAutocompleteDocument document) {
        return Mono.fromRunnable(() -> documents.put(document.collection(), document.contactId(), document));
    }

    @Override
    public Mono<Void> delete(ContactCollection collection, ContactId contactId) {
        return Mono.fromRunnable(() -> documents.remove(collection, contactId));
    }

    @Override
    public Mono<Void> deleteAll(ContactCollection collection) {
        return Mono.fromRunnable(() -> documents.row(collection).clear());
    }

    @Override
    public Flux<ContactAutocompleteDocument> list(ContactCollection collection) {
        return Flux.defer(() -> {
            synchronized (documents) {
                return Flux.fromIterable(List.copyOf(documents.row(collection).values()));
            }
        });
    }

    @Override
    public Mono<ContactAutocompleteDocument> get(ContactCollection collection, ContactId contactId) {
        return Mono.fromSupplier(() -> documents.get(collection, contactId));
    }

    @Override
    public Flux<ContactAutocompleteDocument> findByEmail(ContactCollection collection, MailAddress email) {
        String normalizedEmail = ContactAutocompleteText.normalize(email.asString());
        return list(collection)
            .filter(document -> document.emails().stream()
                .map(address -> ContactAutocompleteText.normalize(address.asString()))
                .anyMatch(normalizedEmail::equals));
    }

    @Override
    public Flux<ContactAutocompleteSuggestion> autocomplete(ContactAutocompleteQuery query) {
        return Flux.defer(() -> Flux.fromIterable(snapshot(query))
            .concatMapIterable(document -> suggestions(document, query.normalizedText()))
            .sort(SUGGESTION_ORDER)
            .take(query.limit())
            .distinct(suggestion -> Map.entry(ContactAutocompleteText.normalize(suggestion.email().asString()),
                suggestion.displayName().map(ContactAutocompleteText::normalize))));
    }

    private List<ContactAutocompleteDocument> snapshot(ContactAutocompleteQuery query) {
        synchronized (documents) {
            return query.collections().stream()
                .flatMap(collection -> documents.row(collection).values().stream())
                .sorted(Comparator.comparing((ContactAutocompleteDocument document) -> document.collection().domainId().value(), KEYWORD_ORDER)
                    .thenComparing(document -> document.collection().type(), KEYWORD_ORDER)
                    .thenComparing(document -> document.collection().collectionId(), KEYWORD_ORDER)
                    .thenComparing(document -> document.contactId().value(), KEYWORD_ORDER))
                .toList();
        }
    }

    private List<ContactAutocompleteSuggestion> suggestions(ContactAutocompleteDocument document, String text) {
        boolean nameMatches = document.displayName()
            .filter(name -> ContactAutocompleteText.normalize(name).contains(text)
                || ContactAutocompleteText.fold(name).contains(ContactAutocompleteText.fold(text)))
            .isPresent();
        return document.emails().stream()
            .filter(email -> nameMatches || ContactAutocompleteText.normalize(email.asString()).contains(text))
            .sorted(Comparator.comparing(MailAddress::asString))
            .map(email -> new ContactAutocompleteSuggestion(email, document.displayName(), document.firstname(), document.surname()))
            .toList();
    }
}
