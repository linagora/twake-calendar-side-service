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
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.inject.Inject;

import org.apache.james.backends.opensearch.DocumentId;
import org.apache.james.backends.opensearch.ReactorOpenSearchClient;
import org.apache.james.backends.opensearch.RoutingKey;
import org.apache.james.backends.opensearch.search.ScrolledSearch;
import org.apache.james.core.MailAddress;
import org.opensearch.client.json.JsonData;
import org.opensearch.client.opensearch._types.BuiltinScriptLanguage;
import org.opensearch.client.opensearch._types.Conflicts;
import org.opensearch.client.opensearch._types.FieldValue;
import org.opensearch.client.opensearch._types.Script;
import org.opensearch.client.opensearch._types.SortOptions;
import org.opensearch.client.opensearch._types.SortOrder;
import org.opensearch.client.opensearch._types.Time;
import org.opensearch.client.opensearch._types.query_dsl.Query;
import org.opensearch.client.opensearch._types.query_dsl.QueryBuilders;
import org.opensearch.client.opensearch.core.BulkRequest;
import org.opensearch.client.opensearch.core.BulkResponse;
import org.opensearch.client.opensearch.core.DeleteByQueryRequest;
import org.opensearch.client.opensearch.core.DeleteByQueryResponse;
import org.opensearch.client.opensearch.core.SearchRequest;
import org.opensearch.client.opensearch.core.bulk.BulkOperation;
import org.opensearch.client.opensearch.core.search.Hit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.fge.lambdas.Throwing;
import com.google.common.collect.Streams;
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

public class OpenSearchContactAutocompleteService implements ContactAutocompleteService {
    private static final List<SortOptions> AUTOCOMPLETE_SORT = List.of(
        SortOptions.of(sort -> sort.score(score -> score.order(SortOrder.Desc))),
        SortOptions.of(sort -> sort.field(field -> field
            .field(ContactFields.DISPLAY_NAME)
            .order(SortOrder.Asc)
            .missing(FieldValue.of("_last")))),
        SortOptions.of(sort -> sort.field(field -> field
            .field(ContactFields.IDENTIFIER_VALUE)
            .order(SortOrder.Asc))));

    private static final Function<ObjectNode, Script> UPSERT_WITH_SYNC_TOKEN_SCRIPT =
        document -> new Script.Builder()
            .inline(inline -> inline
                .lang(language -> language.builtin(BuiltinScriptLanguage.Painless))
                .source("""
                    if (ctx._source.syncToken == null || params.document.syncToken > ctx._source.syncToken) {
                        ctx._source.clear();
                        ctx._source.putAll(params.document);
                    } else {
                        ctx.op = 'none';
                    }
                    """)
                .params("document", JsonData.of(document)))
            .build();

    private static final int MAX_RETRY_ON_CONFLICT = 3;
    private static final int MAX_BULK_ERROR_DETAILS = 5;
    private static final float NAME_MATCH_BOOST = 2.0f;
    private static final Duration INDEX_REFRESH_INTERVAL = Duration.ofSeconds(1);
    private static final Time SCROLL_TIMEOUT = new Time.Builder().time("1m").build();
    private static final int READ_PAGE_SIZE = 256;

    private final ReactorOpenSearchClient client;
    private final ContactAutocompleteOpenSearchConfiguration configuration;
    private final ObjectMapper mapper = new ObjectMapper();

    @Inject
    public OpenSearchContactAutocompleteService(
        ReactorOpenSearchClient client,
        ContactAutocompleteOpenSearchConfiguration configuration) {
        this.client = client;
        this.configuration = configuration;
    }

    @Override
    public Mono<Void> index(ContactAutocompleteDocument current,
                            Optional<ContactAutocompleteDocument> previous,
                            Optional<Long> syncToken) {
        return Mono.fromCallable(() -> identifierChanges(current, previous, syncToken))
            .flatMap(operations -> executeBulk(BulkRequest.of(builder -> builder.operations(operations)))
                .onErrorMap(error -> indexingFailure("index", current, error)));
    }

    @Override
    public Mono<Void> delete(ContactAutocompleteDocument previous) {
        BulkRequest request = BulkRequest.of(builder -> builder.operations(
            ContactAutocompleteIndexDocument.from(previous).stream()
                .map(identifier -> deleteOperation(previous.collection(), identifier))
                .toList()));
        return executeBulk(request)
            .onErrorMap(error -> indexingFailure("delete", previous, error));
    }

    @Override
    public Mono<Void> reindex(ContactAutocompleteDocument document) {
        BulkRequest request = BulkRequest.of(builder -> builder.operations(
            ContactAutocompleteIndexDocument.from(document).stream()
                .map(identifier -> indexOperation(document.collection(), identifier))
                .toList()));
        return executeBulk(request)
            .onErrorMap(error -> indexingFailure("reindex", document, error));
    }

    @Override
    public Mono<Void> deleteAll(ContactCollection collection) {
        return deleteMatching(collection, collectionQuery(collection), MAX_RETRY_ON_CONFLICT);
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
            .build()
            .toQuery();
        return searchIdentifiers(collection, query)
            .map(ContactAutocompleteIndexDocument::contactId)
            .distinct()
            .concatMap(contactId -> get(collection, new ContactId(contactId)));
    }

    @Override
    public Flux<ContactAutocompleteSuggestion> autocomplete(ContactAutocompleteQuery query) {
        if (query.collections().isEmpty()) {
            return Flux.empty();
        }
        SearchRequest.Builder requestBuilder = new SearchRequest.Builder()
            .index(configuration.readAliasName().getValue())
            .routing(autocompleteRouting(query))
            .size(query.limit())
            .query(searchQuery(query))
            .sort(AUTOCOMPLETE_SORT);
        if (autocompleteCollapseEnabled()) {
            requestBuilder.collapse(collapse -> collapse.field(ContactFields.SUGGESTION_KEY));
        }
        SearchRequest request = customizeAutocompleteRequest(requestBuilder).build();
        return Mono.defer(Throwing.supplier(() -> client.search(request)))
            .flatMapIterable(response -> response.hits().hits())
            .map(Throwing.function(hit -> toSuggestion(hit.source())))
            .distinct(suggestion -> Map.entry(
                ContactAutocompleteText.normalize(suggestion.email().asString()),
                suggestion.displayName().map(ContactAutocompleteText::normalize)));
    }

    private List<BulkOperation> identifierChanges(
        ContactAutocompleteDocument current,
        Optional<ContactAutocompleteDocument> previous,
        Optional<Long> syncToken) {
        List<ContactAutocompleteIndexDocument> currentIdentifiers = ContactAutocompleteIndexDocument.from(current);
        Set<DocumentId> currentDocumentIds = currentIdentifiers.stream()
            .map(OpenSearchContactAutocompleteService::documentId)
            .collect(Collectors.toSet());

        Stream<BulkOperation> removedIdentifiers = previous
            .map(ContactAutocompleteIndexDocument::from)
            .orElseGet(List::of)
            .stream()
            .filter(identifier -> !currentDocumentIds.contains(documentId(identifier)))
            .map(identifier -> deleteOperation(current.collection(), identifier));

        Stream<BulkOperation> activeIdentifiers = currentIdentifiers.stream()
            .map(identifier -> identifier.withSyncToken(syncToken))
            .map(identifier -> writeOperation(current.collection(), identifier));

        return Streams.concat(removedIdentifiers, activeIdentifiers)
            .toList();
    }

    private BulkOperation writeOperation(ContactCollection collection, ContactAutocompleteIndexDocument identifier) {
        if (identifier.syncToken() == null) {
            return indexOperation(collection, identifier);
        }
        ObjectNode source = indexSource(identifier);
        return BulkOperation.of(operation -> operation.update(update -> update
            .index(configuration.writeAliasName().getValue())
            .routing(routingKey(collection).asString())
            .id(documentId(identifier).asString())
            .script(UPSERT_WITH_SYNC_TOKEN_SCRIPT.apply(source))
            .scriptedUpsert(false)
            .upsert(source)
            .retryOnConflict(MAX_RETRY_ON_CONFLICT)));
    }

    private BulkOperation deleteOperation(ContactCollection collection, ContactAutocompleteIndexDocument identifier) {
        return BulkOperation.of(operation -> operation.delete(delete -> delete
            .index(configuration.writeAliasName().getValue())
            .routing(routingKey(collection).asString())
            .id(documentId(identifier).asString())));
    }

    private BulkOperation indexOperation(ContactCollection collection, ContactAutocompleteIndexDocument row) {
        return BulkOperation.of(operation -> operation.index(index -> index
            .index(configuration.writeAliasName().getValue())
            .routing(routingKey(collection).asString())
            .id(documentId(row).asString())
            .document(indexSource(row))));
    }

    protected SearchRequest.Builder customizeAutocompleteRequest(SearchRequest.Builder request) {
        return request;
    }

    protected boolean autocompleteCollapseEnabled() {
        return true;
    }

    protected ObjectNode indexSource(ContactAutocompleteIndexDocument identifier) {
        ObjectNode source = mapper.valueToTree(identifier);
        if (identifier.identifierType() == IdentifierType.EMAIL) {
            source.put(ContactFields.SUGGESTION_KEY, ContactAutocompleteSuggestionKey.of(
                identifier.identifierValue(),
                Optional.ofNullable(identifier.displayName())));
        }
        return source;
    }

    private Mono<Void> executeBulk(BulkRequest request) {
        return Mono.defer(Throwing.supplier(() -> client.bulk(request)))
            .flatMap(this::checkBulkResponse);
    }

    private Mono<Void> checkBulkResponse(BulkResponse response) {
        if (response.errors()) {
            long failureCount = response.items().stream()
                .filter(item -> item.error() != null)
                .count();
            String failures = response.items().stream()
                .filter(item -> item.error() != null)
                .limit(MAX_BULK_ERROR_DETAILS)
                .map(item -> "documentId=%s, status=%s, type=%s, reason=%s".formatted(
                    item.id(), item.status(), item.error().type(), item.error().reason()))
                .collect(Collectors.joining("; "));
            return Mono.error(new IllegalStateException(
                "Contact identifier bulk write failed: %s items failed; first %s errors: %s".formatted(
                    failureCount, Math.min(failureCount, MAX_BULK_ERROR_DETAILS), failures)));
        }
        return Mono.empty();
    }

    private IllegalStateException indexingFailure(String operation, ContactAutocompleteDocument document, Throwable cause) {
        ContactCollection collection = document.collection();
        String message = "Failed to %s contact %s in collection %s (domainId=%s, collectionType=%s): %s".formatted(
            operation,
            document.contactId().value(),
            collection.collectionId(),
            collection.domainId().value(),
            collection.type(),
            cause.getMessage());
        return new IllegalStateException(message, cause);
    }

    private Mono<Void> deleteMatching(ContactCollection collection, Query query, int remainingRetries) {
        DeleteByQueryRequest request = new DeleteByQueryRequest.Builder()
            .index(configuration.writeAliasName().getValue())
            .query(query)
            .routing(routingKey(collection).asString())
            .conflicts(Conflicts.Proceed)
            .build();
        return Mono.defer(Throwing.supplier(() -> client.deleteByQuery(request)))
            .flatMap(response -> handleDeleteResponse(response, collection, query, remainingRetries));
    }

    private Mono<Void> handleDeleteResponse(
        DeleteByQueryResponse response,
        ContactCollection collection,
        Query query,
        int remainingRetries) {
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

    private Flux<ContactAutocompleteDocument> read(ContactCollection collection, Query query) {
        return searchIdentifiers(collection, query)
            .collectMultimap(ContactAutocompleteIndexDocument::contactId)
            .flatMapMany(contacts -> Flux.fromIterable(contacts.values()))
            .map(ContactAutocompleteIndexDocument::merge);
    }

    private Flux<ContactAutocompleteIndexDocument> searchIdentifiers(ContactCollection collection, Query query) {
        SearchRequest request = new SearchRequest.Builder()
            .index(configuration.readAliasName().getValue())
            .routing(routingKey(collection).asString())
            .query(query)
            .size(READ_PAGE_SIZE)
            .scroll(SCROLL_TIMEOUT)
            .build();
        return new ScrolledSearch(client, request).searchHits()
            .mapNotNull(Hit::source)
            .map(Throwing.function(this::indexDocument));
    }

    private ContactAutocompleteIndexDocument indexDocument(JsonNode source) throws JsonProcessingException {
        return mapper.treeToValue(source, ContactAutocompleteIndexDocument.class);
    }

    private ContactAutocompleteSuggestion toSuggestion(JsonNode source) throws Exception {
        ContactAutocompleteIndexDocument document = indexDocument(source);
        return new ContactAutocompleteSuggestion(
            new MailAddress(document.identifierValue()),
            Optional.ofNullable(document.displayName()),
            Optional.ofNullable(document.firstname()),
            Optional.ofNullable(document.surname()));
    }

    private Query searchQuery(ContactAutocompleteQuery query) {
        String text = query.normalizedText();
        var builder = QueryBuilders.bool()
            .filter(scope(query))
            .filter(term(ContactFields.IDENTIFIER_TYPE, IdentifierType.EMAIL.name()));
        if (!text.isEmpty()) {
            builder.must(text.contains("@")
                ? QueryBuilders.match()
                    .field(ContactFields.AUTOCOMPLETE_IDENTIFIER_VALUE)
                    .query(FieldValue.of(text))
                    .build()
                    .toQuery()
                : nameOrEmailQuery(text));
        }
        return builder.build().toQuery();
    }

    private Query nameOrEmailQuery(String text) {
        Query original = QueryBuilders.multiMatch()
            .fields(List.of(
                ContactFields.AUTOCOMPLETE_DISPLAY_NAME + "^" + NAME_MATCH_BOOST,
                ContactFields.AUTOCOMPLETE_IDENTIFIER_VALUE))
            .query(text)
            .build()
            .toQuery();
        String folded = ContactAutocompleteText.fold(text);
        if (folded.equals(text)) {
            return original;
        }
        // Like TMail, keep the original query and fold only the name branch, never the email.
        return QueryBuilders.bool()
            .should(original)
            .should(QueryBuilders.match()
                .field(ContactFields.AUTOCOMPLETE_DISPLAY_NAME)
                .boost(NAME_MATCH_BOOST)
                .query(FieldValue.of(folded))
                .build()
                .toQuery())
            .minimumShouldMatch("1")
            .build()
            .toQuery();
    }

    private String autocompleteRouting(ContactAutocompleteQuery query) {
        if (query.collections().size() > configuration.maxRoutingKeys()) {
            return null;
        }
        return query.collections().stream()
            .map(OpenSearchContactAutocompleteService::routingKey)
            .map(RoutingKey::asString)
            .collect(Collectors.joining(","));
    }

    private Query scope(ContactAutocompleteQuery query) {
        return QueryBuilders.terms()
            .field(ContactFields.COLLECTION_KEY)
            .terms(terms -> terms.value(query.collections().stream()
                .map(ContactAutocompleteIndexDocument::collectionKey)
                .map(FieldValue::of)
                .toList()))
            .build()
            .toQuery();
    }

    private Query collectionQuery(ContactCollection collection) {
        return term(ContactFields.COLLECTION_KEY, ContactAutocompleteIndexDocument.collectionKey(collection));
    }

    private Query contactQuery(ContactCollection collection, ContactId contactId) {
        return QueryBuilders.bool()
            .filter(collectionQuery(collection))
            .filter(term(ContactFields.CONTACT_ID, contactId.value()))
            .build()
            .toQuery();
    }

    private Query term(String field, String value) {
        return QueryBuilders.term()
            .field(field)
            .value(FieldValue.of(value))
            .build()
            .toQuery();
    }

    private static DocumentId documentId(ContactAutocompleteIndexDocument document) {
        // Encode the tuple, rather than concatenate path segments which may contain separators.
        String identity = String.join("\u0000",
            document.domainId(),
            document.collectionType(),
            document.collectionId(),
            document.contactId(),
            document.identifierType() == null ? "" : document.identifierType().name(),
            document.identifierValue() == null ? "" : document.identifierValue());
        return DocumentId.fromString(Hashing.sha256().hashString(identity, StandardCharsets.UTF_8).toString());
    }

    private static RoutingKey routingKey(ContactCollection collection) {
        return RoutingKey.fromString(Hashing.sha256()
            .hashString(ContactAutocompleteIndexDocument.collectionKey(collection), StandardCharsets.UTF_8)
            .toString());
    }
}
