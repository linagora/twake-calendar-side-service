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

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import jakarta.inject.Inject;

import org.apache.james.backends.opensearch.DocumentId;
import org.apache.james.backends.opensearch.ReactorOpenSearchClient;
import org.apache.james.backends.opensearch.RoutingKey;
import org.apache.james.backends.opensearch.search.ScrolledSearch;
import org.apache.james.core.MailAddress;
import org.opensearch.client.opensearch._types.Conflicts;
import org.opensearch.client.opensearch._types.FieldValue;
import org.opensearch.client.opensearch._types.Refresh;
import org.opensearch.client.opensearch._types.SortOrder;
import org.opensearch.client.opensearch._types.Time;
import org.opensearch.client.opensearch._types.query_dsl.Query;
import org.opensearch.client.opensearch._types.query_dsl.QueryBuilders;
import org.opensearch.client.opensearch.core.BulkRequest;
import org.opensearch.client.opensearch.core.BulkResponse;
import org.opensearch.client.opensearch.core.DeleteByQueryRequest;
import org.opensearch.client.opensearch.core.DeleteByQueryResponse;
import org.opensearch.client.opensearch.core.SearchRequest;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.fge.lambdas.Throwing;
import com.google.common.hash.Hashing;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteDocument;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteQuery;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteService;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteSuggestion;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteText;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection;
import com.linagora.calendar.storage.contactautocomplete.ContactId;
import com.linagora.calendar.storage.opensearch.ContactAutocompleteIndexDocument.IdentifierType;
import com.linagora.calendar.storage.opensearch.ContactAutocompleteIndexMappingFactory.ContactFields;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Experimental. Contact replacements remove all previous identifier documents before writing their replacements. */
public class OpenSearchContactAutocompleteService implements ContactAutocompleteService {
    private static final int MAX_DELETE_RETRIES = 3;
    private static final float NAME_MATCH_BOOST = 2.0f;
    private static final Duration INDEX_REFRESH_INTERVAL = Duration.ofSeconds(1);
    private static final Time SCROLL_TIMEOUT = new Time.Builder().time("1m").build();
    private static final int READ_PAGE_SIZE = 256;

    private final ReactorOpenSearchClient client;
    private final ContactAutocompleteOpenSearchConfiguration configuration;
    private final ObjectMapper mapper = new ObjectMapper();

    @Inject
    public OpenSearchContactAutocompleteService(ReactorOpenSearchClient client, ContactAutocompleteOpenSearchConfiguration configuration) {
        this.client = client;
        this.configuration = configuration;
    }

    @Override
    public Mono<Void> index(ContactAutocompleteDocument document) {
        return Mono.defer(() -> {
            BulkRequest.Builder request = new BulkRequest.Builder().refresh(Refresh.True);
            ContactAutocompleteIndexDocument.from(document).forEach(row -> request.operations(operation -> operation.index(index -> index
                .index(configuration.writeAliasName().getValue())
                .routing(routingKey(document.collection()).asString())
                .id(documentId(row).asString())
                .document(mapper.valueToTree(row)))));
            // Publish each completed write so the next replacement/delete cannot miss unrefreshed identifier rows.
            return delete(document.collection(), document.contactId())
                .then(Mono.defer(Throwing.supplier(() -> client.bulk(request.build()))))
                .flatMap(this::checkBulkResponse);
        });
    }

    private Mono<Void> checkBulkResponse(BulkResponse response) {
        if (response.errors()) {
            return Mono.error(new IllegalStateException("Contact identifier indexing failed: " + response.items().stream()
                .filter(item -> item.error() != null)
                .map(item -> item.error().type() + ": " + item.error().reason())
                .toList()));
        }
        return Mono.empty();
    }

    @Override
    public Mono<Void> delete(ContactCollection collection, ContactId contactId) {
        return deleteMatching(collection, contactQuery(collection, contactId), MAX_DELETE_RETRIES);
    }

    @Override
    public Mono<Void> deleteAll(ContactCollection collection) {
        return deleteMatching(collection, collectionQuery(collection), MAX_DELETE_RETRIES);
    }

    @Override
    public Flux<ContactAutocompleteDocument> list(ContactCollection collection) {
        return read(collection, collectionQuery(collection));
    }

    @Override
    public Mono<ContactAutocompleteDocument> get(ContactCollection collection, ContactId contactId) {
        return read(collection, contactQuery(collection, contactId)).singleOrEmpty();
    }

    @Override
    public Flux<ContactAutocompleteDocument> findByEmail(ContactCollection collection, MailAddress email) {
        Query query = QueryBuilders.bool()
            .filter(collectionQuery(collection))
            .filter(term(ContactFields.IDENTIFIER_TYPE, IdentifierType.EMAIL.name()))
            .filter(term(ContactFields.IDENTIFIER_VALUE, ContactAutocompleteText.normalize(email.asString())))
            .build().toQuery();
        return searchDocuments(collection, query)
            .map(ContactAutocompleteIndexDocument::contactId)
            .distinct()
            .concatMap(contactId -> get(collection, new ContactId(contactId)));
    }

    private Flux<ContactAutocompleteDocument> read(ContactCollection collection, Query query) {
        return searchDocuments(collection, query)
            .collectMultimap(ContactAutocompleteIndexDocument::contactId)
            .flatMapMany(contacts -> Flux.fromIterable(contacts.values()))
            .map(ContactAutocompleteIndexDocument::merge);
    }

    private Flux<ContactAutocompleteIndexDocument> searchDocuments(ContactCollection collection, Query query) {
        SearchRequest request = new SearchRequest.Builder()
            .index(configuration.readAliasName().getValue())
            .routing(routingKey(collection).asString())
            .query(query)
            .size(READ_PAGE_SIZE)
            .scroll(SCROLL_TIMEOUT)
            .build();
        return Flux.defer(() -> new ScrolledSearch(client, request).searchHits()
            .mapNotNull(hit -> hit.source())
            .map(Throwing.function(this::indexDocument)));
    }

    private ContactAutocompleteIndexDocument indexDocument(JsonNode source) throws JsonProcessingException {
        return mapper.treeToValue(source, ContactAutocompleteIndexDocument.class);
    }

    @Override
    public Flux<ContactAutocompleteSuggestion> autocomplete(ContactAutocompleteQuery query) {
        if (query.collections().isEmpty()) {
            return Flux.empty();
        }
        SearchRequest request = new SearchRequest.Builder()
            .index(configuration.readAliasName().getValue())
            .size(query.limit())
            .query(searchQuery(query))
            .sort(sort -> sort.score(score -> score.order(SortOrder.Desc)))
            .sort(sort -> sort.field(field -> field.field(ContactFields.DISPLAY_NAME).order(SortOrder.Asc).missing(FieldValue.of("_last"))))
            .sort(sort -> sort.field(field -> field.field(ContactFields.IDENTIFIER_VALUE).order(SortOrder.Asc)))
            .sort(sort -> sort.field(field -> field.field(ContactFields.DOMAIN_ID).order(SortOrder.Asc)))
            .sort(sort -> sort.field(field -> field.field(ContactFields.COLLECTION_TYPE).order(SortOrder.Asc)))
            .sort(sort -> sort.field(field -> field.field(ContactFields.COLLECTION_ID).order(SortOrder.Asc)))
            .sort(sort -> sort.field(field -> field.field(ContactFields.CONTACT_ID).order(SortOrder.Asc)))
            .sort(sort -> sort.field(field -> field.field(ContactFields.ORIGINAL_IDENTIFIER_VALUE).order(SortOrder.Asc)))
            .build();
        return Mono.defer(Throwing.supplier(() -> client.search(request)))
            .flatMapIterable(response -> response.hits().hits())
            .map(Throwing.function(hit -> suggestion(hit.source())))
            .distinct(suggestion -> Map.entry(ContactAutocompleteText.normalize(suggestion.email().asString()),
                suggestion.displayName().map(ContactAutocompleteText::normalize)));
    }

    private Mono<Void> deleteMatching(ContactCollection collection, Query query, int remainingRetries) {
        DeleteByQueryRequest request = new DeleteByQueryRequest.Builder()
            .index(configuration.writeAliasName().getValue())
            .query(query)
            .routing(routingKey(collection).asString())
            .refresh(Refresh.True)
            .conflicts(Conflicts.Proceed)
            .build();
        return Mono.defer(Throwing.supplier(() -> client.deleteByQuery(request)))
            .flatMap(response -> handleDeleteResponse(response, collection, query, remainingRetries));
    }

    private Mono<Void> handleDeleteResponse(DeleteByQueryResponse response, ContactCollection collection, Query query, int remainingRetries) {
        if (Boolean.TRUE.equals(response.timedOut()) || !response.failures().isEmpty()) {
            return Mono.error(new IllegalStateException("Contact collection deletion did not complete: " + collection));
        }
        if (response.versionConflicts() == null || response.versionConflicts() == 0) {
            return Mono.empty();
        }
        if (remainingRetries == 0) {
            return Mono.error(new IllegalStateException("Contact collection deletion still has version conflicts: " + collection));
        }
        // Wait for a fresh snapshot before retrying conflicting deletions.
        return Mono.delay(INDEX_REFRESH_INTERVAL)
            .then(deleteMatching(collection, query, remainingRetries - 1));
    }

    private ContactAutocompleteSuggestion suggestion(JsonNode source) throws Exception {
        ContactAutocompleteIndexDocument document = indexDocument(source);
        return new ContactAutocompleteSuggestion(new MailAddress(document.identifierValue()),
            Optional.ofNullable(document.displayName()), Optional.ofNullable(document.firstname()),
            Optional.ofNullable(document.surname()));
    }

    private Query searchQuery(ContactAutocompleteQuery query) {
        String text = query.normalizedText();
        var builder = QueryBuilders.bool()
            .filter(scope(query))
            .filter(term(ContactFields.IDENTIFIER_TYPE, IdentifierType.EMAIL.name()));
        if (!text.isEmpty()) {
            builder.must(text.contains("@")
                ? QueryBuilders.match().field(ContactFields.AUTOCOMPLETE_IDENTIFIER_VALUE).query(FieldValue.of(text)).build().toQuery()
                : nameOrEmailQuery(text));
        }
        return builder.build().toQuery();
    }

    private Query nameOrEmailQuery(String text) {
        Query original = QueryBuilders.multiMatch()
            .fields(List.of(ContactFields.AUTOCOMPLETE_DISPLAY_NAME + "^" + NAME_MATCH_BOOST, ContactFields.AUTOCOMPLETE_IDENTIFIER_VALUE))
            .query(text).build().toQuery();
        String folded = ContactAutocompleteText.fold(text);
        if (folded.equals(text)) {
            return original;
        }
        // Like TMail, keep the original query and fold only the name branch, never the email.
        return QueryBuilders.bool()
            .should(original)
            .should(QueryBuilders.match().field(ContactFields.AUTOCOMPLETE_DISPLAY_NAME).boost(NAME_MATCH_BOOST)
                .query(FieldValue.of(folded)).build().toQuery())
            .minimumShouldMatch("1").build().toQuery();
    }

    private Query scope(ContactAutocompleteQuery query) {
        return QueryBuilders.bool()
            .should(query.collections().stream()
                .map(this::collectionQuery)
                .toList())
            .minimumShouldMatch("1")
            .build().toQuery();
    }

    private Query collectionQuery(ContactCollection collection) {
        return QueryBuilders.bool()
            .filter(term(ContactFields.DOMAIN_ID, collection.domainId().value()))
            .filter(term(ContactFields.COLLECTION_TYPE, collection.type()))
            .filter(term(ContactFields.COLLECTION_ID, collection.collectionId()))
            .build().toQuery();
    }

    private Query contactQuery(ContactCollection collection, ContactId contactId) {
        return QueryBuilders.bool().filter(collectionQuery(collection))
            .filter(term(ContactFields.CONTACT_ID, contactId.value())).build().toQuery();
    }

    private Query term(String field, String value) {
        return QueryBuilders.term().field(field).value(FieldValue.of(value)).build().toQuery();
    }

    private static DocumentId documentId(ContactAutocompleteIndexDocument document) {
        // Encode the tuple, rather than concatenate path segments which may contain separators.
        String identity = String.join("\u0000", document.domainId(), document.collectionType(), document.collectionId(), document.contactId(),
            document.identifierType() == null ? "" : document.identifierType().name(), document.identifierValue() == null ? "" : document.identifierValue());
        return DocumentId.fromString(Hashing.sha256().hashString(identity, StandardCharsets.UTF_8).toString());
    }

    private static RoutingKey routingKey(ContactCollection collection) {
        return RoutingKey.fromString(collection.domainId().value() + ":" + collection.type() + ":" + collection.collectionId());
    }
}
