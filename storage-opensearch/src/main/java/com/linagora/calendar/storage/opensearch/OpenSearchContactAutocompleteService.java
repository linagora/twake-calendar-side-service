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
import org.apache.james.backends.opensearch.OpenSearchIndexer;
import org.apache.james.backends.opensearch.ReactorOpenSearchClient;
import org.apache.james.backends.opensearch.RoutingKey;
import org.apache.james.core.MailAddress;
import org.opensearch.client.json.JsonData;
import org.opensearch.client.opensearch._types.Conflicts;
import org.opensearch.client.opensearch._types.FieldValue;
import org.opensearch.client.opensearch._types.SortOrder;
import org.opensearch.client.opensearch._types.aggregations.Aggregation;
import org.opensearch.client.opensearch._types.aggregations.CompositeAggregate;
import org.opensearch.client.opensearch._types.aggregations.CompositeAggregation;
import org.opensearch.client.opensearch._types.aggregations.CompositeAggregationSource;
import org.opensearch.client.opensearch._types.aggregations.CompositeBucket;
import org.opensearch.client.opensearch._types.aggregations.MissingOrder;
import org.opensearch.client.opensearch._types.query_dsl.Query;
import org.opensearch.client.opensearch._types.query_dsl.QueryBuilders;
import org.opensearch.client.opensearch.core.DeleteByQueryRequest;
import org.opensearch.client.opensearch.core.DeleteByQueryResponse;
import org.opensearch.client.opensearch.core.SearchRequest;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.fge.lambdas.Throwing;
import com.google.common.hash.Hashing;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteDocument;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteQuery;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteService;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteSuggestion;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection;
import com.linagora.calendar.storage.opensearch.ContactAutocompleteIndexMappingFactory.ContactFields;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Experimental. Writes use the index's periodic refresh, like calendar search. */
public class OpenSearchContactAutocompleteService implements ContactAutocompleteService {
    private static final int MAX_DELETE_RETRIES = 3;
    private static final Duration INDEX_REFRESH_INTERVAL = Duration.ofSeconds(1);
    private static final String SUGGESTIONS = "suggestions";
    private static final String CONTACT = "contact";
    private static final String NAME = "name";
    private static final String EMAIL = "email";
    private static final String QUERY_TEXT = "q";
    private static final String MATCHING_EMAILS = """
        boolean nameMatch = doc['%1$s'].size() > 0 && doc['%1$s'].value.contains(params.q);
        def emails = new ArrayList();
        for (def email : doc['%2$s']) {
            if (nameMatch || email.contains(params.q)) {
                emails.add(email);
            }
        }
        return emails;
        """.formatted(ContactFields.DISPLAY_NAME, ContactFields.EMAILS);

    private final ReactorOpenSearchClient client;
    private final ContactAutocompleteOpenSearchConfiguration configuration;
    private final OpenSearchIndexer indexer;
    private final ObjectMapper mapper = new ObjectMapper();

    @Inject
    public OpenSearchContactAutocompleteService(ReactorOpenSearchClient client, ContactAutocompleteOpenSearchConfiguration configuration) {
        this.client = client;
        this.configuration = configuration;
        this.indexer = new OpenSearchIndexer(client, configuration.writeAliasName());
    }

    @Override
    public Mono<Void> index(ContactAutocompleteDocument document) {
        return Mono.fromCallable(() -> mapper.writeValueAsString(ContactAutocompleteIndexDocument.from(document)))
            .flatMap(content -> indexer.index(documentId(document.collection(), document.contactId()), content, routingKey(document.collection())))
            .then();
    }

    @Override
    public Mono<Void> delete(ContactCollection collection, String contactId) {
        return Mono.defer(() -> indexer.delete(List.of(documentId(collection, contactId)), routingKey(collection)).then());
    }

    @Override
    public Mono<Void> deleteAll(ContactCollection collection) {
        return deleteAll(collection, MAX_DELETE_RETRIES);
    }

    @Override
    public Flux<ContactAutocompleteSuggestion> autocomplete(ContactAutocompleteQuery query) {
        if (query.collections().isEmpty()) {
            return Flux.empty();
        }
        return page(query, Map.of())
            .expand(aggregate -> aggregate.buckets().array().isEmpty() || aggregate.afterKey().isEmpty()
                ? Mono.empty() : page(query, aggregate.afterKey()))
            .concatMapIterable(aggregate -> aggregate.buckets().array())
            .map(Throwing.function(this::suggestion))
            .distinct(ContactAutocompleteSuggestion::email)
            .take(query.limit());
    }

    private Mono<Void> deleteAll(ContactCollection collection, int remainingRetries) {
        DeleteByQueryRequest request = new DeleteByQueryRequest.Builder()
            .index(configuration.writeAliasName().getValue())
            .query(collectionQuery(collection))
            .routing(routingKey(collection).asString())
            .conflicts(Conflicts.Proceed)
            .build();
        return Mono.defer(Throwing.supplier(() -> client.deleteByQuery(request)))
            .flatMap(response -> handleDeleteResponse(response, collection, remainingRetries));
    }

    private Mono<Void> handleDeleteResponse(DeleteByQueryResponse response, ContactCollection collection, int remainingRetries) {
        if (Boolean.TRUE.equals(response.timedOut()) || !response.failures().isEmpty()) {
            return Mono.error(new IllegalStateException("Contact collection deletion did not complete: " + collection));
        }
        if (response.versionConflicts() == null || response.versionConflicts() == 0) {
            return Mono.empty();
        }
        if (remainingRetries == 0) {
            return Mono.error(new IllegalStateException("Contact collection deletion still has version conflicts: " + collection));
        }
        // Like calendar deletion, wait for a fresh snapshot without forcing an index refresh.
        return Mono.delay(INDEX_REFRESH_INTERVAL)
            .then(deleteAll(collection, remainingRetries - 1));
    }

    private Mono<CompositeAggregate> page(ContactAutocompleteQuery query, Map<String, FieldValue> after) {
        CompositeAggregation.Builder composite = new CompositeAggregation.Builder()
            .size(query.limit())
            .sources(List.of(
                Map.of(NAME, CompositeAggregationSource.of(source -> source.terms(terms -> terms
                    .field(ContactFields.DISPLAY_NAME).order(SortOrder.Asc).missingBucket(true).missingOrder(MissingOrder.Last)))),
                Map.of(EMAIL, CompositeAggregationSource.of(source -> source.terms(terms -> terms
                    .order(SortOrder.Asc)
                    .script(script -> script.inline(inline -> inline.source(MATCHING_EMAILS)
                        .params(QUERY_TEXT, JsonData.of(query.normalizedText())))))))));
        if (!after.isEmpty()) {
            composite.after(after);
        }
        SearchRequest request = new SearchRequest.Builder()
            .index(configuration.readAliasName().getValue())
            .size(0)
            .query(searchQuery(query))
            .aggregations(SUGGESTIONS, Aggregation.of(aggregation -> aggregation.composite(composite.build())
                .aggregations(CONTACT, representative())))
            .build();
        return Mono.defer(Throwing.supplier(() -> client.search(request)))
            .map(response -> response.aggregations().get(SUGGESTIONS).composite());
    }

    private Aggregation representative() {
        return Aggregation.of(aggregation -> aggregation.topHits(hits -> hits.size(1)
            .sort(sort -> sort.field(field -> field.field(ContactFields.DOMAIN_ID).order(SortOrder.Asc)))
            .sort(sort -> sort.field(field -> field.field(ContactFields.COLLECTION_TYPE).order(SortOrder.Asc)))
            .sort(sort -> sort.field(field -> field.field(ContactFields.COLLECTION_ID).order(SortOrder.Asc)))
            .sort(sort -> sort.field(field -> field.field(ContactFields.CONTACT_ID).order(SortOrder.Asc)))));
    }

    private ContactAutocompleteSuggestion suggestion(CompositeBucket bucket) throws Exception {
        ContactAutocompleteIndexDocument document = mapper.readValue(
            bucket.aggregations().get(CONTACT).topHits().hits().hits().getFirst().source().toJson().toString(),
            ContactAutocompleteIndexDocument.class);
        return new ContactAutocompleteSuggestion(new MailAddress(bucket.key().get(EMAIL).stringValue()),
            Optional.ofNullable(document.displayName()), Optional.ofNullable(document.firstname()),
            Optional.ofNullable(document.surname()));
    }

    private Query searchQuery(ContactAutocompleteQuery query) {
        if (query.normalizedText().isEmpty()) {
            return scope(query);
        }
        String pattern = "*" + query.normalizedText().replace("\\", "\\\\").replace("*", "\\*").replace("?", "\\?") + "*";
        return QueryBuilders.bool()
            .filter(scope(query))
            .must(QueryBuilders.bool()
                .should(QueryBuilders.wildcard().field(ContactFields.DISPLAY_NAME).value(pattern).build().toQuery())
                .should(QueryBuilders.wildcard().field(ContactFields.EMAILS).value(pattern).build().toQuery())
                .minimumShouldMatch("1").build().toQuery())
            .build().toQuery();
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

    private Query term(String field, String value) {
        return QueryBuilders.term().field(field).value(FieldValue.of(value)).build().toQuery();
    }

    private static DocumentId documentId(ContactCollection collection, String contactId) {
        // Encode the tuple, rather than concatenate path segments which may contain separators.
        String identity = String.join("\u0000", collection.domainId().value(), collection.type(), collection.collectionId(), contactId);
        return DocumentId.fromString(Hashing.sha256().hashString(identity, StandardCharsets.UTF_8).toString());
    }

    private static RoutingKey routingKey(ContactCollection collection) {
        return RoutingKey.fromString(collection.domainId().value() + ":" + collection.type() + ":" + collection.collectionId());
    }
}
