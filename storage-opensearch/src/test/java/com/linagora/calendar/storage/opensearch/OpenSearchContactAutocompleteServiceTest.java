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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

import org.apache.commons.configuration2.BaseConfiguration;
import org.apache.commons.lang3.StringUtils;
import org.apache.james.backends.opensearch.DockerOpenSearchExtension;
import org.apache.james.backends.opensearch.OpenSearchConfiguration;
import org.apache.james.backends.opensearch.ReactorOpenSearchClient;
import org.apache.james.core.MailAddress;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.opensearch.client.opensearch._types.Refresh;
import org.opensearch.client.opensearch._types.query_dsl.Query;
import org.opensearch.client.opensearch._types.query_dsl.QueryBuilders;
import org.opensearch.client.opensearch.core.IndexRequest;
import org.opensearch.client.opensearch.core.SearchRequest;
import org.opensearch.client.opensearch.core.search.Hit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.common.collect.ImmutableSet;
import com.google.common.hash.Hashing;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteDocument;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteQuery;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteService;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteServiceContract;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteText;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection.AddressBookContactCollection;
import com.linagora.calendar.storage.contactautocomplete.ContactId;
import com.linagora.calendar.storage.contactautocomplete.TmailContactAutocompleteAdapter;
import com.linagora.calendar.storage.opensearch.ContactAutocompleteIndexMappingFactory.ContactFields;
import com.linagora.tmail.james.jmap.OpenSearchContactConfiguration;
import com.linagora.tmail.james.jmap.contact.MatchAllQuery;
import com.linagora.tmail.james.jmap.contact.MatchQuery;
import com.linagora.tmail.james.jmap.contact.QueryType;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

class OpenSearchContactAutocompleteServiceTest extends ContactAutocompleteServiceContract {
    // A single shard ensures isolation tests exercise collection filters rather than physical routing.
    private static final ContactAutocompleteOpenSearchConfiguration CONFIGURATION = new ContactAutocompleteOpenSearchConfiguration(
        ContactAutocompleteOpenSearchConfiguration.DEFAULT_INDEX_NAME,
        ContactAutocompleteOpenSearchConfiguration.DEFAULT_READ_ALIAS_NAME,
        ContactAutocompleteOpenSearchConfiguration.DEFAULT_WRITE_ALIAS_NAME,
        1, 0, ContactAutocompleteOpenSearchConfiguration.DEFAULT_MAX_ROUTING_KEYS);

    @RegisterExtension
    final DockerOpenSearchExtension openSearch = new DockerOpenSearchExtension();

    private ReactorOpenSearchClient client;
    private ContactAutocompleteService service;
    private TmailContactAutocompleteAdapter adapter;

    @BeforeEach
    void setUp() {
        client = openSearch.getDockerOpenSearch().clientProvider().get();
        new ContactAutocompleteIndexMappingFactory.IndexCreator(CONFIGURATION,
            OpenSearchConfiguration.DEFAULT_CONFIGURATION, OpenSearchContactConfiguration.DEFAULT_CONFIGURATION, client).createIndexMapping();
        service = new OpenSearchContactAutocompleteService(client, CONFIGURATION);
        adapter = new TmailContactAutocompleteAdapter(service, this::refresh);
    }

    @Override
    protected ContactAutocompleteService service() {
        return service;
    }

    @Override
    protected TmailContactAutocompleteAdapter adapter() {
        return adapter;
    }

    @Override
    protected void refresh() {
        sendRequest(HttpRequest.newBuilder(openSearchUri("/_refresh"))
            .POST(HttpRequest.BodyPublishers.noBody()).build());
    }

    @Override
    protected void assertIndexedEmailValues(String... expectedEmails) {
        super.assertIndexedEmailValues(expectedEmails);
        // Check raw documents as well: merging contacts or deduplicating suggestions can hide stale identifiers.
        try {
            assertThat(indexedIdentifierSources())
                .extracting(source -> source.path(ContactFields.IDENTIFIER_VALUE).asText())
                .containsExactlyInAnyOrder(expectedEmails);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void disableAutomaticRefresh() {
        sendRequest(HttpRequest.newBuilder(openSearchUri("/" + CONFIGURATION.indexName().getValue() + "/_settings"))
            .header("Content-Type", "application/json")
            .PUT(HttpRequest.BodyPublishers.ofString("{\"index\":{\"refresh_interval\":\"-1\"}}"))
            .build());
    }

    private URI openSearchUri(String path) {
        var docker = openSearch.getDockerOpenSearch();
        return URI.create("http://" + docker.getIp() + ":" + docker.getHttpPort() + path);
    }

    private void sendRequest(HttpRequest request) {
        try (var http = HttpClient.newHttpClient()) {
            assertThat(http.send(request, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(200);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private List<ObjectNode> indexedIdentifierSources() throws IOException {
        SearchRequest request = new SearchRequest.Builder()
            .index(CONFIGURATION.readAliasName().getValue())
            .size(100)
            .build();
        return client.search(request).block().hits().hits().stream()
            .map(Hit::source)
            .toList();
    }

    @Override
    public void awaitDocumentsIndexed(QueryType query, long documentCount) {
        assertThat(query).isInstanceOfAny(MatchAllQuery.class, MatchQuery.class);
        Query indexQuery = query instanceof MatchQuery match
            ? QueryBuilders.bool()
                .filter(QueryBuilders.term().field(ContactFields.IDENTIFIER_TYPE).value(value -> value.stringValue("EMAIL")).build().toQuery())
                .filter(QueryBuilders.term().field(match.field().equals("email") ? ContactFields.IDENTIFIER_VALUE : match.field())
                    .value(value -> value.stringValue(ContactAutocompleteText.normalize(match.value()))).build().toQuery())
                .build().toQuery()
            : QueryBuilders.matchAll().build().toQuery();
        SearchRequest request = new SearchRequest.Builder()
            .index(CONFIGURATION.readAliasName().getValue())
            .size(0)
            .query(indexQuery)
            .build();
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(client.search(request).block().hits().total().value())
            .isEqualTo(documentCount));
    }

    @ParameterizedTest
    @CsvSource({"index, 2", "index, 5", "index, 6", "delete, 2", "delete, 5", "delete, 6", "reindex, 2", "reindex, 5", "reindex, 6"})
    void writesShouldReportContactContextAndBoundBulkFailureDetails(String operation, int identifierCount) {
        ContactAutocompleteDocument contact = document(PERSONAL, "carol.vcf", "Carol",
            IntStream.range(0, identifierCount).mapToObj(index -> "carol" + index + "@other.test").toArray(String[]::new));
        // OpenSearch accepts the bulk request but rejects each write with a real item-level error.
        sendRequest(HttpRequest.newBuilder(openSearchUri("/" + CONFIGURATION.indexName().getValue() + "/_settings"))
            .header("Content-Type", "application/json")
            .PUT(HttpRequest.BodyPublishers.ofString("{\"index\":{\"blocks.write\":true}}"))
            .build());
        Mono<Void> write = switch (operation) {
            case "index" -> service.index(contact, Optional.empty(), Optional.of(42L));
            case "delete" -> service.delete(contact);
            case "reindex" -> service.reindex(contact);
            default -> throw new IllegalArgumentException("Unexpected operation: " + operation);
        };

        assertThatThrownBy(write::block)
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("Failed to " + operation + " contact carol.vcf")
            .hasMessageContaining(PERSONAL.collectionId())
            .hasMessageContaining(DOMAIN.value())
            .hasMessageContaining(PERSONAL.type())
            .hasMessageContaining("documentId=")
            .hasMessageContaining("status=403")
            .hasMessageContaining("cluster_block_exception")
            .hasMessageContaining(identifierCount + " items failed")
            .hasCauseInstanceOf(IllegalStateException.class)
            .satisfies(error -> assertThat(StringUtils.countMatches(error.getMessage(), "documentId="))
                .isEqualTo(Math.min(identifierCount, 5)));
    }

    @Test
    void indexShouldKeepTheNewestContactWhenChangesRunConcurrently() {
        ContactAutocompleteDocument original = document(PERSONAL, "carol.vcf", "Original", "carol@other.test");
        service.index(original, Optional.empty(), Optional.of(1L)).block();

        Flux.range(2, 12)
            .flatMap(token -> service.index(document(PERSONAL, "carol.vcf", "Version " + token, "carol@other.test"),
                Optional.of(original),
                Optional.of(token.longValue())), 4)
            .then().block();

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
            assertThat(service.get(PERSONAL, original.contactId()).block())
                .isEqualTo(document(PERSONAL, "carol.vcf", "Version 13", "carol@other.test")));
    }

    @Test
    void indexShouldReplaceUnrefreshedIdentifiersUsingThePreviousContact() {
        disableAutomaticRefresh();
        ContactAutocompleteDocument before = document(PERSONAL, "carol.vcf", "Before", "old@other.test");
        ContactAutocompleteDocument after = document(PERSONAL, "carol.vcf", "After", "new@other.test");
        service.index(before, Optional.empty(), Optional.of(41L)).block();

        service.index(after, Optional.of(before), Optional.of(42L)).block();
        refresh();

        assertThat(service.get(PERSONAL, before.contactId()).block()).isEqualTo(after);
    }

    @Test
    void deleteShouldRemoveUnrefreshedIdentifiersUsingThePreviousContact() throws Exception {
        disableAutomaticRefresh();
        ContactAutocompleteDocument before = document(PERSONAL, "carol.vcf", "Before", "old@other.test");
        service.index(before, Optional.empty(), Optional.of(41L)).block();

        service.delete(before).block();
        refresh();

        assertThat(indexedIdentifierSources()).isEmpty();
    }

    @Test
    void deleteAllShouldRemoveAllIdentifierTypesAndPreserveOtherCollections() throws Exception {
        ContactAutocompleteDocument shared = document(SHARED, "carol.vcf", "Carol", "carol@other.test");
        index(PERSONAL, "carol.vcf", "Carol", "carol@other.test");
        index(new ContactAutocompleteDocument(PERSONAL, new ContactId("phone.vcf"), Optional.of("Carol"),
            Set.of(), Set.of("+84901234567"), Set.of("@carol:example.com")));
        index(PERSONAL, "empty.vcf", "No identifiers");
        index(shared);
        assertThat(indexedIdentifierSources()).hasSize(5);

        service.deleteAll(PERSONAL).block();
        refresh();

        assertThat(indexedIdentifierSources())
            .extracting(source -> source.path("collectionId").asText())
            .containsExactly(SHARED.collectionId());
    }

    @Test
    void autocompleteShouldRankByRelevanceBeforeApplyingLimit() {
        // Given a name prefix and an alphabetically earlier contact matching only through its email.
        index(PERSONAL, "benoit.vcf", "Benoit TELLIER", "first@other.test");
        index(PERSONAL, "abenard.vcf", "Abenard", "abenard@other.test");

        assertThat(service.autocomplete(new ContactAutocompleteQuery("ben", Set.of(PERSONAL), 1)).collectList().block())
            .extracting(suggestion -> suggestion.displayName().orElseThrow())
            .containsExactly("Benoit TELLIER");
    }

    @Override
    @ParameterizedTest
    @ValueSource(ints = {1, 2, 7})
    public void autocompleteShouldDeduplicateAfterApplyingDocumentLimit(int limit) {
        IntStream.range(0, 6)
            .forEach(i -> index(PERSONAL, "duplicate" + i + ".vcf", "Name", i % 2 == 0 ? "shared@other.test" : "SHARED@other.test"));
        index(SHARED, "last.vcf", "Zed", "last@other.test");
        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL, SHARED), limit);

        List<String> expected = limit == 1
            ? List.of("shared@other.test")
            : List.of("shared@other.test", "last@other.test");
        assertThat(service.autocomplete(query).collectList().block())
            .extracting(suggestion -> ContactAutocompleteText.normalize(suggestion.email().asString()))
            .containsExactlyElementsOf(expected);
    }

    @Test
    void autocompleteShouldApplyLimitToDistinctCollapsedSuggestions() {
        // Empty-text results have equal scores and sort by name. The first two raw hits are both Benoit.
        IntStream.range(0, 5)
            .forEach(i -> index(PERSONAL, "benoit-" + i + ".vcf", "Benoit TELLIER", "first@other.test"));
        index(PERSONAL, "zed.vcf", "Zed", "ben@other.test");

        assertThat(service.autocomplete(new ContactAutocompleteQuery("", Set.of(PERSONAL), 2)).collectList().block())
            .extracting(suggestion -> tuple(suggestion.displayName().orElseThrow(), suggestion.email().asString()))
            .containsExactly(
                tuple("Benoit TELLIER", "first@other.test"),
                tuple("Zed", "ben@other.test"));
    }

    @Test
    void autocompleteShouldCollapseEquivalentCaseAndUnicodeForms() {
        index(PERSONAL, "elodie-composed.vcf", "Élodie", "Same@other.test");
        index(PERSONAL, "elodie-decomposed.vcf", "E\u0301LODIE", "same@other.test");

        assertThat(service.autocomplete(new ContactAutocompleteQuery("elodie", Set.of(PERSONAL), 10)).collectList().block())
            .extracting(suggestion -> ContactAutocompleteText.normalize(suggestion.email().asString()))
            .containsExactly("same@other.test");
    }

    @Test
    void autocompleteShouldKeepSameEmailWithDifferentDisplayNamesAsDistinctCollapsedSuggestions() {
        index(PERSONAL, "personal.vcf", "John (personal)", "john@example.com");
        index(PERSONAL, "work.vcf", "John (work)", "john@example.com");

        assertThat(service.autocomplete(new ContactAutocompleteQuery("john@", Set.of(PERSONAL), 2)).collectList().block())
            .extracting(suggestion -> suggestion.displayName().orElseThrow())
            .containsExactly("John (personal)", "John (work)");
    }

    @Test
    void autocompleteShouldApplyCollectionAndDomainIsolationBeforeCollapse() {
        ContactCollection foreignDomain = new AddressBookContactCollection(new OpenPaaSId("domain-two"), PERSONAL.addressBookURL());
        ContactCollection otherBook = new AddressBookContactCollection(DOMAIN, SHARED.addressBookURL());
        index(PERSONAL, "local.vcf", "Carol", "local@example.com");
        index(otherBook, "other-book.vcf", "Carol", "other-book@example.com");
        index(foreignDomain, "foreign.vcf", "Carol", "foreign@example.com");

        assertThat(service.autocomplete(new ContactAutocompleteQuery("carol", Set.of(PERSONAL, otherBook), 10)).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactlyInAnyOrder("local@example.com", "other-book@example.com");
    }

    @Test
    void autocompleteShouldMatchNameWordPrefixesRatherThanInfixes() {
        index(PERSONAL, "benoit.vcf", "Benoit TELLIER", "first@other.test");
        index(PERSONAL, "abenard.vcf", "Abenard", "second@other.test");

        assertThat(service.autocomplete(new ContactAutocompleteQuery("ben", Set.of(PERSONAL), 10)).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("first@other.test");
        assertThat(service.autocomplete(new ContactAutocompleteQuery("tell", Set.of(PERSONAL), 10)).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("first@other.test");
    }

    @ParameterizedTest
    @CsvSource({"Søren, soren", "Ægir, aegir", "Straße, strasse", "Œdipe, oedipe", "Łukasz, lukasz"})
    void autocompleteShouldUseAsciiFoldingForLatinNames(String name, String text) {
        index(PERSONAL, "contact.vcf", name, "hidden@other.test");

        assertThat(service().autocomplete(new ContactAutocompleteQuery(text, Set.of(PERSONAL), 10)).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("hidden@other.test");
    }

    @ParameterizedTest
    @CsvSource({"Ελένη, ελενη", "Йорданова, иорданова"})
    void autocompleteShouldPreserveNonLatinAccents(String name, String text) {
        index(PERSONAL, "contact.vcf", name, "hidden@other.test");

        assertThat(service().autocomplete(new ContactAutocompleteQuery(text, Set.of(PERSONAL), 10)).collectList().block())
            .isEmpty();
    }

    @Test
    void autocompleteShouldMatchEmailInfixesUsingNgrams() {
        index(PERSONAL, "carol.vcf", "Carol", "carol@example.com");

        assertThat(service.autocomplete(new ContactAutocompleteQuery("rol@example", Set.of(PERSONAL), 10)).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("carol@example.com");
    }

    @ParameterizedTest
    @ValueSource(strings = {"b", "benjaminbenjaminbenjaminbenjamin"})
    void autocompleteShouldRespectTmailNgramBounds(String text) {
        index(PERSONAL, "benjamin.vcf", "BenjaminBenjaminBenjaminBenjamin", "benjaminbenjaminbenjaminbenjamin@other.test");

        assertThat(service.autocomplete(new ContactAutocompleteQuery(text, Set.of(PERSONAL), 10)).collectList().block()).isEmpty();
    }

    @Test
    void autocompleteShouldUseConfiguredTmailNgramBounds() {
        BaseConfiguration properties = new BaseConfiguration();
        properties.setProperty("opensearch.index.contact.autocomplete.name", "configured-ngram-index");
        properties.setProperty("opensearch.alias.read.contact.autocomplete.name", "configured-ngram-read");
        properties.setProperty("opensearch.alias.write.contact.autocomplete.name", "configured-ngram-write");
        properties.setProperty("opensearch.index.contact.min.ngram", 3);
        properties.setProperty("opensearch.index.contact.max.ngram.diff", 4);
        ContactAutocompleteOpenSearchConfiguration configuration = ContactAutocompleteOpenSearchConfiguration.fromProperties(properties);
        new ContactAutocompleteIndexMappingFactory.IndexCreator(configuration, OpenSearchConfiguration.DEFAULT_CONFIGURATION,
            OpenSearchContactConfiguration.fromProperties(properties), client).createIndexMapping();
        ContactAutocompleteService custom = new OpenSearchContactAutocompleteService(client, configuration);
        custom.index(document(PERSONAL, "benjamin.vcf", "Benjamin", "benjamin@other.test"), Optional.empty(), Optional.empty()).block();
        refresh();

        assertThat(custom.autocomplete(new ContactAutocompleteQuery("be", Set.of(PERSONAL), 10)).collectList().block()).isEmpty();
        assertThat(custom.autocomplete(new ContactAutocompleteQuery("ben", Set.of(PERSONAL), 10)).collectList().block())
            .extracting(suggestion -> suggestion.email().asString()).containsExactly("benjamin@other.test");
        assertThat(custom.autocomplete(new ContactAutocompleteQuery("benjamin", Set.of(PERSONAL), 10)).collectList().block()).isEmpty();
    }

    @Test
    void autocompleteShouldReturnMatchingContactsWhenManyCollectionsAreRequested() {
        Set<ContactCollection> collections = ImmutableSet.<ContactCollection>builder()
            .addAll(IntStream.range(0, 1100)
                .mapToObj(i -> new AddressBookContactCollection(new OpenPaaSId("domain-" + i), PERSONAL.addressBookURL()))
                .toList())
            .add(PERSONAL)
            .build();
        index(PERSONAL, "carol.vcf", "Carol", "carol@other.test");
        index(SHARED, "secret.vcf", "Carol", "secret@other.test");

        assertThat(service.autocomplete(new ContactAutocompleteQuery("carol", collections, 10)).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("carol@other.test");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2})
    void autocompleteShouldOnlyReturnRequestedCollectionsWithMultipleShards(int maxRoutingKeys) {
        BaseConfiguration properties = new BaseConfiguration();
        properties.setProperty("opensearch.index.contact.autocomplete.name", "routed-contacts");
        properties.setProperty("opensearch.alias.read.contact.autocomplete.name", "routed-contacts-read");
        properties.setProperty("opensearch.alias.write.contact.autocomplete.name", "routed-contacts-write");
        properties.setProperty("opensearch.nb.shards", 5);
        properties.setProperty("opensearch.nb.replica", 0);
        properties.setProperty("opensearch.contact.autocomplete.max.routing.keys", maxRoutingKeys);
        ContactAutocompleteOpenSearchConfiguration configuration = ContactAutocompleteOpenSearchConfiguration.fromProperties(properties);
        new ContactAutocompleteIndexMappingFactory.IndexCreator(configuration,
            OpenSearchConfiguration.DEFAULT_CONFIGURATION, OpenSearchContactConfiguration.DEFAULT_CONFIGURATION, client).createIndexMapping();
        ContactAutocompleteService routed = new OpenSearchContactAutocompleteService(client, configuration);

        // Given readable books with comma and long IDs, plus another book outside the requested scope.
        ContactCollection first = new AddressBookContactCollection(DOMAIN, new AddressBookURL(new OpenPaaSId("alice"), "contacts,personal"));
        ContactCollection second = new AddressBookContactCollection(DOMAIN, new AddressBookURL(new OpenPaaSId("alice"), "contacts".repeat(400)));
        routed.index(document(first, "carol.vcf", "Carol", "carol@example.com"), Optional.empty(), Optional.empty()).block();
        routed.index(document(second, "carol.vcf", "Carol", "carol@work.example.com"), Optional.empty(), Optional.empty()).block();
        routed.index(document(SHARED, "secret.vcf", "Carol", "secret@example.com"), Optional.empty(), Optional.empty()).block();
        refresh();

        // Then only contacts from the requested books are returned, with routing enabled or bypassed.
        assertThat(routed.autocomplete(new ContactAutocompleteQuery("carol", Set.of(first, second), 10)).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactlyInAnyOrder("carol@example.com", "carol@work.example.com");
    }

    @Test
    void indexShouldUpdateStoredIdentifiersWithoutVersionFields() throws Exception {
        ContactAutocompleteDocument previous = document(PERSONAL, "carol.vcf", "Before", "carol@other.test");
        index(previous);
        var stored = client.search(new SearchRequest.Builder().index(CONFIGURATION.readAliasName().getValue()).build())
            .block().hits().hits().getFirst();
        ObjectNode source = stored.source().deepCopy();
        source.remove(ContactFields.SYNC_TOKEN);
        client.index(new IndexRequest.Builder<JsonNode>()
            .refresh(Refresh.True)
            .index(CONFIGURATION.writeAliasName().getValue())
            .routing(Hashing.sha256()
                .hashString(ContactAutocompleteIndexDocument.collectionKey(PERSONAL), StandardCharsets.UTF_8).toString())
            .id(stored.id())
            .document(source)
            .build()).block();
        assertThat(service.get(PERSONAL, previous.contactId()).block()).isEqualTo(previous);
        ContactAutocompleteDocument current = document(PERSONAL, "carol.vcf", "After", "carol@other.test");

        service.index(current, Optional.of(previous), Optional.of(41L)).block();
        refresh();

        assertThat(service.get(PERSONAL, current.contactId()).block()).isEqualTo(current);
        assertThat(indexedIdentifierSources()).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "界", "😀"})
    void indexShouldKeepNamesExceedingKeywordLimitInSourceButNotInKeywordIndex(String character) throws Exception {
        String oversizedName = "Alice " + character.repeat(32767);
        ContactAutocompleteDocument contact = new ContactAutocompleteDocument(PERSONAL, new ContactId("alice.vcf"),
            Optional.of(oversizedName), Optional.of(oversizedName), Optional.of(oversizedName),
            emails("hidden@other.test"), Set.of(), Set.of());

        index(contact);

        assertThat(service.get(PERSONAL, contact.contactId()).block()).isEqualTo(contact);
        for (String field : List.of(ContactFields.DISPLAY_NAME, ContactFields.FIRSTNAME, ContactFields.SURNAME)) {
            SearchRequest request = new SearchRequest.Builder()
                .index(CONFIGURATION.readAliasName().getValue())
                .query(QueryBuilders.exists().field(field).build().toQuery())
                .size(0)
                .build();
            assertThat(client.search(request).block().hits().total().value()).as(field).isZero();
        }
        assertThat(service.autocomplete(new ContactAutocompleteQuery("alice", Set.of(PERSONAL), 10)).collectList().block())
            .extracting(suggestion -> suggestion.displayName().orElseThrow())
            .containsExactly(oversizedName);
    }

    @Test
    void indexShouldStoreOneDocumentPerIdentifier() throws Exception {
        ContactAutocompleteDocument contact = new ContactAutocompleteDocument(PERSONAL, new ContactId("carol.vcf"), Optional.of("C. Smith"),
            Optional.of("Carol"), Optional.of("Smith"), emails("Home@other.test", "work@other.test"),
            Set.of("+84901234567", "+33123456789"), Set.of("@carol:example.com", "@carol:work.example"));

        index(contact);

        List<ObjectNode> identifiers = indexedIdentifierSources();
        assertThat(identifiers)
            .extracting(source -> tuple(source.path("identifierType").asText(), source.path("identifierValue").asText()))
            .containsExactlyInAnyOrder(
                tuple("EMAIL", "Home@other.test"), tuple("EMAIL", "work@other.test"),
                tuple("PHONE", "+84901234567"), tuple("PHONE", "+33123456789"),
                tuple("MATRIX", "@carol:example.com"), tuple("MATRIX", "@carol:work.example"));
        assertThat(identifiers).allSatisfy(source -> {
            assertThat(source.path("domainId").asText()).isEqualTo(DOMAIN.value());
            assertThat(source.path("collectionType").asText()).isEqualTo(PERSONAL.type());
            assertThat(source.path("collectionId").asText()).isEqualTo(PERSONAL.collectionId());
            assertThat(source.path("contactId").asText()).isEqualTo("carol.vcf");
            assertThat(source.path("displayName").asText()).isEqualTo("C. Smith");
            assertThat(source.path("firstname").asText()).isEqualTo("Carol");
            assertThat(source.path("surname").asText()).isEqualTo("Smith");
        });
    }

    @Test
    void indexShouldStorePhoneAndMatrixWithoutAnEmailPlaceholder() throws Exception {
        index(new ContactAutocompleteDocument(PERSONAL, new ContactId("phone.vcf"), Optional.of("Carol"),
            Set.of(), Set.of("+84901234567"), Set.of("@carol:example.com")));

        assertThat(indexedIdentifierSources())
            .extracting(source -> tuple(source.path("identifierType").asText(), source.path("identifierValue").asText()))
            .containsExactlyInAnyOrder(tuple("PHONE", "+84901234567"), tuple("MATRIX", "@carol:example.com"));
    }

    @Test
    void shouldUseConfiguredIndexAndAliases() throws Exception {
        BaseConfiguration properties = new BaseConfiguration();
        properties.setProperty("opensearch.index.contact.autocomplete.name", "custom-contact-index");
        properties.setProperty("opensearch.alias.read.contact.autocomplete.name", "custom-contact-read");
        properties.setProperty("opensearch.alias.write.contact.autocomplete.name", "custom-contact-write");
        ContactAutocompleteOpenSearchConfiguration configuration = ContactAutocompleteOpenSearchConfiguration.fromProperties(properties);
        new ContactAutocompleteIndexMappingFactory.IndexCreator(configuration,
            OpenSearchConfiguration.DEFAULT_CONFIGURATION, OpenSearchContactConfiguration.DEFAULT_CONFIGURATION, client).createIndexMapping();
        ContactAutocompleteService custom = new OpenSearchContactAutocompleteService(client, configuration);

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("carol", Set.of(PERSONAL), 1);
        custom.index(document(PERSONAL, "carol.vcf", "Carol", "carol@other.test"), Optional.empty(), Optional.empty()).block();

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(custom.autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString()).containsExactly("carol@other.test"));
        assertThat(service.autocomplete(query).collectList().block()).isEmpty();
        ContactAutocompleteDocument expected = document(PERSONAL, "carol.vcf", "Carol", "carol@other.test");
        assertThat(custom.get(PERSONAL, new ContactId("carol.vcf")).block()).isEqualTo(expected);
        assertThat(custom.list(PERSONAL).collectList().block()).containsExactly(expected);
        assertThat(custom.findByEmail(PERSONAL, new MailAddress("carol@other.test")).collectList().block()).containsExactly(expected);

        index(PERSONAL, "carol.vcf", "Carol", "default@other.test");

        custom.deleteAll(PERSONAL).block();
        refresh();

        assertThat(custom.autocomplete(query).collectList().block()).isEmpty();
        assertThat(service.autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("default@other.test");
    }
}
