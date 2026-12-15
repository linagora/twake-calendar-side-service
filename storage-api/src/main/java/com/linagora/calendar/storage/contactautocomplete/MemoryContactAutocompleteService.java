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

import org.apache.james.core.MailAddress;

import com.github.fge.lambdas.Throwing;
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
        .thenComparing(suggestion -> suggestion.email().asString(), KEYWORD_ORDER);

    private final Table<ContactCollection, String, ContactAutocompleteDocument> documents = Tables.synchronizedTable(HashBasedTable.create());

    @Override
    public Mono<Void> index(ContactAutocompleteDocument document) {
        return Mono.fromRunnable(() -> documents.put(document.collection(), document.contactId(), document));
    }

    @Override
    public Mono<Void> delete(ContactCollection collection, String contactId) {
        return Mono.fromRunnable(() -> documents.remove(collection, contactId));
    }

    @Override
    public Mono<Void> deleteAll(ContactCollection collection) {
        return Mono.fromRunnable(() -> documents.row(collection).clear());
    }

    @Override
    public Flux<ContactAutocompleteSuggestion> autocomplete(ContactAutocompleteQuery query) {
        return Flux.defer(() -> Flux.fromIterable(snapshot(query))
            .concatMapIterable(document -> suggestions(document, query.normalizedText()))
            .sort(SUGGESTION_ORDER)
            .distinct(ContactAutocompleteSuggestion::email)
            .take(query.limit()));
    }

    private List<ContactAutocompleteDocument> snapshot(ContactAutocompleteQuery query) {
        synchronized (documents) {
            return query.collections().stream()
                .flatMap(collection -> documents.row(collection).values().stream())
                .sorted(Comparator.comparing((ContactAutocompleteDocument document) -> document.collection().domainId().value(), KEYWORD_ORDER)
                    .thenComparing(document -> document.collection().type(), KEYWORD_ORDER)
                    .thenComparing(document -> document.collection().collectionId(), KEYWORD_ORDER)
                    .thenComparing(ContactAutocompleteDocument::contactId, KEYWORD_ORDER))
                .toList();
        }
    }

    private List<ContactAutocompleteSuggestion> suggestions(ContactAutocompleteDocument document, String text) {
        boolean nameMatches = document.displayName()
            .map(ContactAutocompleteText::normalize)
            .filter(name -> name.contains(text))
            .isPresent();
        return document.emails().stream()
            .map(MailAddress::asString)
            .map(ContactAutocompleteText::normalize)
            .filter(email -> nameMatches || email.contains(text))
            .distinct()
            .map(Throwing.function(email -> new ContactAutocompleteSuggestion(new MailAddress(email), document.displayName(),
                document.firstname(), document.surname())))
            .toList();
    }
}
