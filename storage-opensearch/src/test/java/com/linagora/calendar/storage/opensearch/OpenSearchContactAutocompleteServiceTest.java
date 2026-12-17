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
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

import org.apache.commons.configuration2.BaseConfiguration;
import org.apache.james.backends.opensearch.DockerOpenSearchExtension;
import org.apache.james.backends.opensearch.OpenSearchConfiguration;
import org.apache.james.backends.opensearch.ReactorOpenSearchClient;
import org.apache.james.core.MailAddress;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.opensearch.client.opensearch._types.Refresh;
import org.opensearch.client.opensearch._types.query_dsl.Query;
import org.opensearch.client.opensearch._types.query_dsl.QueryBuilders;
import org.opensearch.client.opensearch.core.IndexRequest;
import org.opensearch.client.opensearch.core.SearchRequest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableSet;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteDocument;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteQuery;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteService;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteServiceContract;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteText;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection.AddressBookContactCollection;
import com.linagora.calendar.storage.contactautocomplete.ContactId;
import com.linagora.calendar.storage.contactautocomplete.TmailContactAutocompleteAdapter;
import com.linagora.calendar.storage.opensearch.ContactAutocompleteIndexMappingFactory.ContactFields;
import com.linagora.tmail.james.jmap.OpenSearchContactConfiguration;
import com.linagora.tmail.james.jmap.contact.MatchAllQuery;
import com.linagora.tmail.james.jmap.contact.MatchQuery;
import com.linagora.tmail.james.jmap.contact.QueryType;

class OpenSearchContactAutocompleteServiceTest extends ContactAutocompleteServiceContract {
    // A single shard ensures isolation tests exercise collection filters rather than physical routing.
    private static final ContactAutocompleteOpenSearchConfiguration CONFIGURATION = new ContactAutocompleteOpenSearchConfiguration(
        ContactAutocompleteOpenSearchConfiguration.DEFAULT_INDEX_NAME,
        ContactAutocompleteOpenSearchConfiguration.DEFAULT_READ_ALIAS_NAME,
        ContactAutocompleteOpenSearchConfiguration.DEFAULT_WRITE_ALIAS_NAME,
        1, 0);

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
        adapter = new TmailContactAutocompleteAdapter(service);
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

    @Test
    void autocompleteShouldRankByRelevanceBeforeApplyingLimit() {
        // Given a name prefix and an alphabetically earlier contact matching only through its email.
        index(PERSONAL, "benoit.vcf", "Benoit TELLIER", "first@other.test");
        index(PERSONAL, "abenard.vcf", "Abenard", "abenard@other.test");

        assertThat(service.autocomplete(new ContactAutocompleteQuery("ben", Set.of(PERSONAL), 1)).collectList().block())
            .extracting(suggestion -> suggestion.displayName().orElseThrow())
            .containsExactly("Benoit TELLIER");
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

    @Test
    void autocompleteShouldMatchEmailInfixesUsingNgrams() {
        index(PERSONAL, "carol.vcf", "Carol", "carol@other.test");

        assertThat(service.autocomplete(new ContactAutocompleteQuery("rol@other", Set.of(PERSONAL), 10)).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("carol@other.test");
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
        custom.index(document(PERSONAL, "benjamin.vcf", "Benjamin", "benjamin@other.test")).block();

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

    @Test
    void autocompleteShouldOnlyReturnContactsFromRequestedDomainAndCollectionPairs() {
        OpenPaaSId otherDomain = new OpenPaaSId("domain-two");
        ContactCollection allowed = new AddressBookContactCollection(otherDomain, SHARED.addressBookURL());
        ContactCollection wrongDomain = new AddressBookContactCollection(otherDomain, PERSONAL.addressBookURL());
        index(PERSONAL, "same.vcf", "Carol", "personal@other.test");
        index(allowed, "same.vcf", "Carol", "allowed@other.test");
        index(SHARED, "same.vcf", "Carol", "wrong-book@other.test");
        index(wrongDomain, "same.vcf", "Carol", "wrong-domain@other.test");

        assertThat(service.autocomplete(new ContactAutocompleteQuery("carol", Set.of(PERSONAL, allowed), 10)).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactlyInAnyOrder("personal@other.test", "allowed@other.test");
    }

    @Test
    void shouldPersistTheProposedMappingAndReplaceOptionalIdentifiers() throws Exception {
        service.index(new ContactAutocompleteDocument(PERSONAL, new ContactId("carol.vcf"), Optional.of("Carol"),
            Optional.of("Carol"), Optional.of("Smith"),
            document(PERSONAL, "carol.vcf", "Carol", "carol@other.test").emails(),
            Set.of("+84901234567"), Set.of("@carol:example.com"))).block();
        SearchRequest request = new SearchRequest.Builder().index(CONFIGURATION.readAliasName().getValue()).build();

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            var hits = client.search(request).block().hits().hits();
            assertThat(hits).hasSize(3);
            assertThat(hits).extracting(hit -> hit.source().path("identifierType").asText())
                .containsExactlyInAnyOrder("EMAIL", "PHONE", "MATRIX");
            assertThat(hits).extracting(hit -> hit.source().path("identifierValue").asText())
                .containsExactlyInAnyOrder("carol@other.test", "+84901234567", "@carol:example.com");
            JsonNode source = hits.getFirst().source();
            assertThat(source.path("domainId").asText()).isEqualTo(DOMAIN.value());
            assertThat(source.path("collectionType").asText()).isEqualTo(AddressBookContactCollection.TYPE);
            assertThat(source.path("collectionId").asText()).isEqualTo(PERSONAL.addressBookURL().asUri().toASCIIString());
            assertThat(source.path("firstname").asText()).isEqualTo("Carol");
            assertThat(source.path("surname").asText()).isEqualTo("Smith");
            assertThat(source.has("fullName")).isFalse();
            assertThat(source.path("displayName").asText()).isEqualTo("Carol");
            assertThat(hits).allSatisfy(hit -> {
                assertThat(hit.source().has("email")).isFalse();
                assertThat(hit.source().has("phones")).isFalse();
                assertThat(hit.source().has("matrixIds")).isFalse();
            });
        });

        service.index(document(PERSONAL, "carol.vcf", "Carol", "carol@other.test")).block();

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            var hits = client.search(request).block().hits().hits();
            assertThat(hits).hasSize(1);
            JsonNode source = hits.getFirst().source();
            assertThat(source.has("firstname")).isFalse();
            assertThat(source.has("surname")).isFalse();
            assertThat(source.has("fullName")).isFalse();
            assertThat(source.path("identifierType").asText()).isEqualTo("EMAIL");
            assertThat(source.path("identifierValue").asText()).isEqualTo("carol@other.test");
        });
    }

    @Test
    void shouldReadAndReplaceStoredIdentifierDocuments() throws Exception {
        // Given a stored email identifier under its deterministic document identity.
        JsonNode stored = new ObjectMapper().readTree("""
            {
                "domainId": "domain-one",
                "collectionType": "ADDRESS_BOOK",
                "collectionId": "/addressbooks/alice/contacts",
                "collectionKey": "domain-one\\u0000ADDRESS_BOOK\\u0000/addressbooks/alice/contacts",
                "contactId": "carol.vcf",
                "displayName": "Carol",
                "identifierType": "EMAIL",
                "identifierValue": "carol@other.test"
            }
            """);
        String documentId = "66c23b9515d76b66771075dd8ea0645222bef52761cb992120dbc1b867318ca4";
        client.index(new IndexRequest.Builder<JsonNode>()
            .refresh(Refresh.True)
            .index(CONFIGURATION.writeAliasName().getValue())
            .routing("domain-one:ADDRESS_BOOK:/addressbooks/alice/contacts")
            .id(documentId)
            .document(stored)
            .build()).block();

        ContactAutocompleteDocument expected = document(PERSONAL, "carol.vcf", "Carol", "carol@other.test");
        assertThat(service.get(PERSONAL, new ContactId("carol.vcf")).block()).isEqualTo(expected);

        // When reindexing the same identifier, its persisted identity remains the same.
        service.index(expected).block();

        var hits = client.search(new SearchRequest.Builder().index(CONFIGURATION.readAliasName().getValue()).build()).block().hits().hits();
        assertThat(hits).extracting(hit -> hit.id()).containsExactly(documentId);
    }

    @Test
    void indexShouldStoreOneDocumentPerIdentifier() throws Exception {
        ContactAutocompleteDocument contact = new ContactAutocompleteDocument(PERSONAL, new ContactId("carol.vcf"), Optional.of("Carol"),
            document(PERSONAL, "carol.vcf", "Carol", "Home@other.test", "work@other.test").emails(),
            Set.of("+84901234567", "+33123456789"), Set.of("@carol:example.com", "@carol:work.example"));
        service.index(contact).block();

        var hits = client.search(new SearchRequest.Builder().index(CONFIGURATION.readAliasName().getValue()).build()).block().hits().hits();
        assertThat(hits).hasSize(6);
        assertThat(hits).extracting(hit -> hit.source().path("identifierType").asText())
            .containsExactlyInAnyOrder("EMAIL", "EMAIL", "PHONE", "PHONE", "MATRIX", "MATRIX");
        assertThat(hits).extracting(hit -> hit.source().path("identifierValue").asText())
            .containsExactlyInAnyOrder("Home@other.test", "work@other.test", "+84901234567", "+33123456789",
                "@carol:example.com", "@carol:work.example");
        assertThat(service.get(PERSONAL, new ContactId("carol.vcf")).block()).isEqualTo(contact);
        assertThat(hits).allSatisfy(hit -> {
            assertThat(hit.source().has("emails")).isFalse();
            assertThat(hit.source().has("phones")).isFalse();
            assertThat(hit.source().has("matrixIds")).isFalse();
            assertThat(hit.source().path("contactId").asText()).isEqualTo("carol.vcf");
        });
    }

    @Test
    void indexShouldStorePhoneAndMatrixWithoutAnEmailPlaceholder() throws Exception {
        ContactAutocompleteDocument contact = new ContactAutocompleteDocument(PERSONAL, new ContactId("phone.vcf"), Optional.of("Carol"),
            Set.of(), Set.of("+84901234567"), Set.of("@carol:example.com"));
        service.index(contact).block();

        var hits = client.search(new SearchRequest.Builder().index(CONFIGURATION.readAliasName().getValue()).build()).block().hits().hits();
        assertThat(hits).hasSize(2);
        assertThat(hits).extracting(hit -> hit.source().path("identifierType").asText())
            .containsExactlyInAnyOrder("PHONE", "MATRIX");
        assertThat(hits).extracting(hit -> hit.source().path("identifierValue").asText())
            .containsExactlyInAnyOrder("+84901234567", "@carol:example.com");
        assertThat(service.get(PERSONAL, new ContactId("phone.vcf")).block()).isEqualTo(contact);
    }

    @Test
    void indexShouldReplaceAllIdentifierDocumentsWithoutAnExternalRefresh() throws Exception {
        // Given a contact with all identifier types followed immediately by an email-only replacement.
        service.index(new ContactAutocompleteDocument(PERSONAL, new ContactId("carol.vcf"), Optional.of("Before"),
            document(PERSONAL, "carol.vcf", "Before", "old@other.test", "keep@other.test").emails(),
            Set.of("+84901234567"), Set.of("@carol:example.com"))).block();
        ContactAutocompleteDocument replacement = document(PERSONAL, "carol.vcf", "After", "keep@other.test", "new@other.test");
        service.index(replacement).block();

        assertThat(service.get(PERSONAL, new ContactId("carol.vcf")).block()).isEqualTo(replacement);
        var hits = client.search(new SearchRequest.Builder().index(CONFIGURATION.readAliasName().getValue()).build()).block().hits().hits();
        assertThat(hits).hasSize(2);
    }

    @Test
    void indexShouldReplaceMetadataAndIdentifierDocumentsInBothDirections() throws Exception {
        ContactAutocompleteDocument empty = document(PERSONAL, "carol.vcf", "Carol");
        service.index(empty).block();
        ContactAutocompleteDocument withEmails = document(PERSONAL, "carol.vcf", "Carol", "home@other.test", "work@other.test");
        service.index(withEmails).block();
        assertThat(service.get(PERSONAL, new ContactId("carol.vcf")).block()).isEqualTo(withEmails);

        service.index(empty).block();

        var hits = client.search(new SearchRequest.Builder().index(CONFIGURATION.readAliasName().getValue()).build()).block().hits().hits();
        assertThat(hits).hasSize(1);
        assertThat(hits.getFirst().source().has("identifierType")).isFalse();
        assertThat(hits.getFirst().source().has("identifierValue")).isFalse();
        assertThat(service.get(PERSONAL, new ContactId("carol.vcf")).block()).isEqualTo(empty);
    }

    @Test
    void deleteShouldRemoveAllIdentifierDocumentsWithoutAnExternalRefresh() throws Exception {
        service.index(new ContactAutocompleteDocument(PERSONAL, new ContactId("carol.vcf"), Optional.of("Carol"),
            document(PERSONAL, "carol.vcf", "Carol", "home@other.test", "work@other.test").emails(),
            Set.of("+84901234567"), Set.of("@carol:example.com"))).block();
        service.delete(PERSONAL, new ContactId("carol.vcf")).block();

        assertThat(client.search(new SearchRequest.Builder().index(CONFIGURATION.readAliasName().getValue()).build()).block().hits().hits()).isEmpty();
    }

    @Test
    void deleteAllShouldRemoveContactsWithoutEmail() throws Exception {
        // Given a stored contact that never produces an email suggestion.
        service.index(new ContactAutocompleteDocument(PERSONAL, new ContactId("phone.vcf"), Optional.of("Carol"),
            Set.of(), Set.of("+84901234567"), Set.of("@carol:example.com"))).block();
        SearchRequest request = new SearchRequest.Builder()
            .index(CONFIGURATION.readAliasName().getValue()).build();
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(client.search(request).block().hits().hits()).hasSize(2));

        // When deleting the collection, filtering must not depend on the identifier type.
        service.deleteAll(PERSONAL).block();

        // Then the document itself is removed, not just its suggestions.
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(client.search(request).block().hits().hits()).isEmpty());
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
        custom.index(document(PERSONAL, "carol.vcf", "Carol", "carol@other.test")).block();

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(custom.autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString()).containsExactly("carol@other.test"));
        assertThat(service.autocomplete(query).collectList().block()).isEmpty();
        ContactAutocompleteDocument expected = document(PERSONAL, "carol.vcf", "Carol", "carol@other.test");
        assertThat(custom.get(PERSONAL, new ContactId("carol.vcf")).block()).isEqualTo(expected);
        assertThat(custom.list(PERSONAL).collectList().block()).containsExactly(expected);
        assertThat(custom.findByEmail(PERSONAL, new MailAddress("carol@other.test")).collectList().block()).containsExactly(expected);

        index(PERSONAL, "carol.vcf", "Carol", "default@other.test");

        custom.deleteAll(PERSONAL).block();

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(custom.autocomplete(query).collectList().block()).isEmpty());
        assertThat(service.autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("default@other.test");
    }
}
