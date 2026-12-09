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
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.apache.james.backends.opensearch.DocumentId;
import org.apache.james.backends.opensearch.OpenSearchIndexer;
import org.apache.james.backends.opensearch.ReactorOpenSearchClient;
import org.apache.james.backends.opensearch.RoutingKey;
import org.opensearch.client.opensearch._types.Conflicts;
import org.opensearch.client.opensearch._types.FieldValue;
import org.opensearch.client.opensearch._types.SortOptions;
import org.opensearch.client.opensearch._types.SortOrder;
import org.opensearch.client.opensearch._types.query_dsl.BoolQuery;
import org.opensearch.client.opensearch._types.query_dsl.Query;
import org.opensearch.client.opensearch._types.query_dsl.QueryBuilders;
import org.opensearch.client.opensearch._types.query_dsl.TermsQueryField;
import org.opensearch.client.opensearch.core.DeleteByQueryRequest;
import org.opensearch.client.opensearch.core.SearchRequest;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.fge.lambdas.Throwing;
import com.google.common.base.Preconditions;
import com.google.common.collect.ImmutableList;
import com.linagora.calendar.storage.contactsearch.ContactCollection;
import com.linagora.calendar.storage.contactsearch.ContactSearchDocument;
import com.linagora.calendar.storage.contactsearch.ContactSearchQuery;
import com.linagora.calendar.storage.contactsearch.ContactSearchService;
import com.linagora.calendar.storage.opensearch.ContactSearchIndexMappingFactory.ContactFields;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Like the calendar search index, writes never force a refresh: the periodic refresh makes them visible.
 * Documents are routed by their collection, so that deleting a whole collection hits a single shard.
 */
public class OpenSearchContactSearchService implements ContactSearchService {
    private static final String WILDCARD = "*";

    private final ReactorOpenSearchClient client;
    private final ContactSearchOpensearchConfiguration configuration;
    private final OpenSearchIndexer indexer;
    private final ObjectMapper mapper;

    @Inject
    public OpenSearchContactSearchService(ReactorOpenSearchClient client,
                                          ContactSearchOpensearchConfiguration configuration) {
        this.client = client;
        this.configuration = configuration;
        this.indexer = new OpenSearchIndexer(client, configuration.writeAliasName());
        this.mapper = new ObjectMapper();
    }

    @Override
    public Mono<Void> index(ContactSearchDocument document) {
        Preconditions.checkArgument(document != null, "document must not be null");

        return Mono.fromCallable(() -> mapper.writeValueAsString(ContactSearchIndexDocument.from(document)))
            .flatMap(content -> indexer.index(documentId(document.collection(), document.contactId()), content,
                routingKey(document.collection())))
            .then();
    }

    @Override
    public Mono<Void> delete(ContactCollection collection, String contactId) {
        Preconditions.checkArgument(collection != null, "collection must not be null");
        Preconditions.checkArgument(contactId != null, "contactId must not be null");

        return indexer.delete(List.of(documentId(collection, contactId)), routingKey(collection))
            .then();
    }

    @Override
    public Mono<Void> deleteAll(ContactCollection collection) {
        Preconditions.checkArgument(collection != null, "collection must not be null");

        DeleteByQueryRequest request = new DeleteByQueryRequest.Builder()
            .index(configuration.writeAliasName().getValue())
            .query(collectionsFilter(List.of(collection)))
            .routing(routingKey(collection).asString())
            .conflicts(Conflicts.Proceed)
            .build();

        return Mono.defer(Throwing.supplier(() -> client.deleteByQuery(request)))
            .then();
    }

    @Override
    public Flux<ContactSearchDocument> search(ContactSearchQuery query) {
        Preconditions.checkArgument(query != null, "query must not be null");
        if (query.collections().isEmpty()) {
            return Flux.empty();
        }

        SearchRequest request = new SearchRequest.Builder()
            .index(configuration.readAliasName().getValue())
            .query(searchQuery(query))
            .size(query.limit())
            .sort(ascending(ContactFields.DISPLAY_NAME), ascending(ContactFields.COLLECTION_TYPE),
                ascending(ContactFields.COLLECTION_ID), ascending(ContactFields.CONTACT_ID))
            .build();

        return Mono.defer(Throwing.supplier(() -> client.search(request)))
            .flatMapIterable(response -> ImmutableList.copyOf(response.hits().hits()))
            .mapNotNull(hit -> hit.source())
            .map(source -> mapper.convertValue(source, ContactSearchIndexDocument.class))
            .map(ContactSearchIndexDocument::toContactSearchDocument);
    }

    // The collection scope is a filter of the query itself, so the limit applies to the scoped hits only.
    private Query searchQuery(ContactSearchQuery query) {
        BoolQuery.Builder bool = QueryBuilders.bool()
            .filter(collectionsFilter(query.collections()));
        textQuery(query).ifPresent(bool::must);
        return bool.build().toQuery();
    }

    private Optional<Query> textQuery(ContactSearchQuery query) {
        if (query.matchesEverything()) {
            return Optional.empty();
        }
        String pattern = WILDCARD + escapeWildcard(query.normalizedText()) + WILDCARD;
        return Optional.of(QueryBuilders.bool()
            .should(contains(ContactFields.DISPLAY_NAME, pattern))
            .should(contains(ContactFields.EMAILS, pattern))
            .minimumShouldMatch("1")
            .build()
            .toQuery());
    }

    private Query contains(String field, String pattern) {
        return QueryBuilders.wildcard()
            .field(field)
            .value(pattern)
            .build()
            .toQuery();
    }

    // The query text is taken literally: Lucene wildcard metacharacters and the escape character are escaped.
    static String escapeWildcard(String text) {
        return text.replace("\\", "\\\\")
            .replace("*", "\\*")
            .replace("?", "\\?");
    }

    // A contact belongs to the scope when one of the requested ids of its collection type is its collection id.
    private Query collectionsFilter(Collection<ContactCollection> collections) {
        return QueryBuilders.bool()
            .should(collections.stream()
                .collect(Collectors.groupingBy(ContactCollection::type,
                    Collectors.mapping(ContactCollection::id, Collectors.toList())))
                .entrySet().stream()
                .map(this::collectionsOfType)
                .toList())
            .minimumShouldMatch("1")
            .build()
            .toQuery();
    }

    private Query collectionsOfType(Map.Entry<ContactCollection.Type, List<String>> idsByType) {
        return QueryBuilders.bool()
            .filter(QueryBuilders.term()
                .field(ContactFields.COLLECTION_TYPE)
                .value(FieldValue.of(idsByType.getKey().name()))
                .build()
                .toQuery())
            .filter(QueryBuilders.terms()
                .field(ContactFields.COLLECTION_ID)
                .terms(new TermsQueryField.Builder()
                    .value(idsByType.getValue().stream()
                        .map(FieldValue::of)
                        .toList())
                    .build())
                .build()
                .toQuery())
            .build()
            .toQuery();
    }

    private SortOptions ascending(String field) {
        return new SortOptions.Builder()
            .field(sort -> sort
                .field(field)
                .order(SortOrder.Asc)
                .missing(FieldValue.of("_last")))
            .build();
    }

    private static DocumentId documentId(ContactCollection collection, String contactId) {
        return DocumentId.fromString(collectionKey(collection) + "/" + contactId);
    }

    private static RoutingKey routingKey(ContactCollection collection) {
        return RoutingKey.fromString(collectionKey(collection));
    }

    private static String collectionKey(ContactCollection collection) {
        return collection.type().name() + ":" + collection.id();
    }
}
