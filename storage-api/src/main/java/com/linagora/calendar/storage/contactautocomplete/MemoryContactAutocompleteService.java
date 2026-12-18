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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.apache.james.core.MailAddress;

import com.google.common.collect.HashBasedTable;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Table;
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

    private enum IdentifierType {
        EMAIL, PHONE, MATRIX, NONE
    }

    private record Identifier(IdentifierType type, String value) {
    }

    private record Entry(ContactAutocompleteDocument document, Optional<Long> syncToken) {
        boolean canBeReplacedBy(Optional<Long> nextToken) {
            return nextToken.isEmpty() || syncToken.isEmpty() || nextToken.get() > syncToken.get();
        }
    }

    private final Table<ContactCollection, ContactId, Map<Identifier, Entry>> documents = HashBasedTable.create();

    @Override
    public Mono<Void> index(ContactAutocompleteDocument current,
                            Optional<ContactAutocompleteDocument> previous,
                            Optional<Long> syncToken) {
        return Mono.fromRunnable(() -> {
            Map<Identifier, ContactAutocompleteDocument> currentIdentifiers = identifiers(current);
            synchronized (documents) {
                previous.ifPresent(document -> removeIdentifiers(document, currentIdentifiers.keySet()));
                currentIdentifiers.forEach((identifier, row) -> write(identifier, row, syncToken));
            }
        });
    }

    @Override
    public Mono<Void> delete(ContactAutocompleteDocument previous) {
        return Mono.fromRunnable(() -> {
            synchronized (documents) {
                removeIdentifiers(previous, Set.of());
            }
        });
    }

    @Override
    public Mono<Void> reindex(ContactAutocompleteDocument document) {
        return index(document, Optional.empty(), Optional.empty());
    }

    @Override
    public Mono<Void> deleteAll(ContactCollection collection) {
        return Mono.fromRunnable(() -> {
            synchronized (documents) {
                documents.row(collection).clear();
            }
        });
    }

    @Override
    public Flux<ContactAutocompleteDocument> list(ContactCollection collection) {
        return Mono.fromSupplier(() -> {
            synchronized (documents) {
                return documents.row(collection).values().stream()
                    .map(this::merge)
                    .flatMap(Optional::stream)
                    .toList();
            }
        }).flatMapMany(Flux::fromIterable);
    }

    @Override
    public Mono<ContactAutocompleteDocument> get(ContactCollection collection, ContactId contactId) {
        return Mono.fromSupplier(() -> {
            synchronized (documents) {
                return Optional.ofNullable(documents.get(collection, contactId)).flatMap(this::merge).orElse(null);
            }
        });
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

    // Called under the documents lock.
    private void write(Identifier identifier, ContactAutocompleteDocument document, Optional<Long> syncToken) {
        Map<Identifier, Entry> rows = documents.row(document.collection())
            .computeIfAbsent(document.contactId(), ignored -> new LinkedHashMap<>());
        Entry stored = rows.get(identifier);
        if (stored == null || stored.canBeReplacedBy(syncToken)) {
            rows.put(identifier, new Entry(document, syncToken));
        }
    }

    private void removeIdentifiers(ContactAutocompleteDocument previous, Set<Identifier> retained) {
        Map<Identifier, Entry> rows = documents.get(previous.collection(), previous.contactId());
        if (rows != null) {
            identifiers(previous).keySet().stream()
                .filter(identifier -> !retained.contains(identifier))
                .forEach(rows::remove);
            if (rows.isEmpty()) {
                documents.remove(previous.collection(), previous.contactId());
            }
        }
    }

    private Map<Identifier, ContactAutocompleteDocument> identifiers(ContactAutocompleteDocument document) {
        Map<Identifier, ContactAutocompleteDocument> rows = new LinkedHashMap<>();
        document.emails().forEach(email -> rows.put(new Identifier(IdentifierType.EMAIL, email.asString()),
            withIdentifiers(document, Set.of(email), Set.of(), Set.of())));
        document.phones().forEach(phone -> rows.put(new Identifier(IdentifierType.PHONE, phone),
            withIdentifiers(document, Set.of(), Set.of(phone), Set.of())));
        document.matrixIds().forEach(matrixId -> rows.put(new Identifier(IdentifierType.MATRIX, matrixId),
            withIdentifiers(document, Set.of(), Set.of(), Set.of(matrixId))));
        if (rows.isEmpty()) {
            rows.put(new Identifier(IdentifierType.NONE, ""), document);
        }
        return rows;
    }

    private ContactAutocompleteDocument withIdentifiers(ContactAutocompleteDocument metadata, Set<MailAddress> emails,
                                                        Set<String> phones, Set<String> matrixIds) {
        return new ContactAutocompleteDocument(metadata.collection(), metadata.contactId(), metadata.displayName(),
            metadata.firstname(), metadata.surname(), emails, phones, matrixIds);
    }

    private Optional<ContactAutocompleteDocument> merge(Map<Identifier, Entry> rows) {
        List<ContactAutocompleteDocument> active = rows.values().stream()
            .map(Entry::document)
            .toList();
        return active.stream().findFirst().map(metadata -> withIdentifiers(metadata,
            active.stream().flatMap(document -> document.emails().stream()).collect(ImmutableSet.toImmutableSet()),
            active.stream().flatMap(document -> document.phones().stream()).collect(ImmutableSet.toImmutableSet()),
            active.stream().flatMap(document -> document.matrixIds().stream()).collect(ImmutableSet.toImmutableSet())));
    }

    private List<ContactAutocompleteDocument> snapshot(ContactAutocompleteQuery query) {
        synchronized (documents) {
            return query.collections().stream()
                .flatMap(collection -> documents.row(collection).values().stream())
                .flatMap(rows -> rows.values().stream())
                .map(Entry::document)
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
            .map(email -> new ContactAutocompleteSuggestion(email, document.displayName(), document.firstname(), document.surname()))
            .toList();
    }
}
