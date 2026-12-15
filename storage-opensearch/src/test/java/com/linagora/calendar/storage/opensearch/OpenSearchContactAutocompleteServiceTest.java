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

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;

import org.apache.commons.configuration2.BaseConfiguration;
import org.apache.james.backends.opensearch.DockerOpenSearchExtension;
import org.apache.james.backends.opensearch.OpenSearchConfiguration;
import org.apache.james.backends.opensearch.ReactorOpenSearchClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.opensearch.client.opensearch.core.SearchRequest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteDocument;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteQuery;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteService;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteServiceContract;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection.AddressBookContactCollection;

class OpenSearchContactAutocompleteServiceTest implements ContactAutocompleteServiceContract {
    // A single shard ensures isolation tests exercise collection filters rather than physical routing.
    private static final ContactAutocompleteOpenSearchConfiguration CONFIGURATION = new ContactAutocompleteOpenSearchConfiguration(
        ContactAutocompleteOpenSearchConfiguration.DEFAULT_INDEX_NAME,
        ContactAutocompleteOpenSearchConfiguration.DEFAULT_READ_ALIAS_NAME,
        ContactAutocompleteOpenSearchConfiguration.DEFAULT_WRITE_ALIAS_NAME,
        1, 0);

    @RegisterExtension
    final DockerOpenSearchExtension openSearch = new DockerOpenSearchExtension();

    private ReactorOpenSearchClient client;
    private ContactAutocompleteService testee;

    @BeforeEach
    void setUp() {
        client = openSearch.getDockerOpenSearch().clientProvider().get();
        new ContactAutocompleteIndexMappingFactory.IndexCreator(CONFIGURATION,
            OpenSearchConfiguration.DEFAULT_CONFIGURATION, client).createIndexMapping();
        testee = new OpenSearchContactAutocompleteService(client, CONFIGURATION);
    }

    @Override
    public void awaitIndexing() throws Exception {
        // Test-only barrier: assertions must observe writes and deletions made before this refresh.
        HttpRequest request = HttpRequest.newBuilder()
            .uri(openSearch.getDockerOpenSearch().getUrl().toURI()
                .resolve("/" + CONFIGURATION.indexName().getValue() + "/_refresh"))
            .timeout(Duration.ofSeconds(15))
            .POST(HttpRequest.BodyPublishers.noBody())
            .build();
        try (HttpClient httpClient = HttpClient.newHttpClient()) {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(new ObjectMapper().readTree(response.body()).path("_shards").path("failed").asInt()).isZero();
        }
    }

    @Override
    public ContactAutocompleteService testee() {
        return testee;
    }

    @Test
    void shouldPersistTheProposedMappingAndReplaceOptionalIdentifiers() throws Exception {
        testee.index(new ContactAutocompleteDocument(PERSONAL, "carol.vcf", Optional.of("Carol"),
            Optional.of("Carol"), Optional.of("Smith"),
            document(PERSONAL, "carol.vcf", "Carol", "carol@other.test").emails(),
            Set.of("+84901234567"), Set.of("@carol:example.com"))).block();
        SearchRequest request = new SearchRequest.Builder().index(CONFIGURATION.readAliasName().getValue()).build();

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            var hits = client.search(request).block().hits().hits();
            assertThat(hits).hasSize(1);
            JsonNode source = hits.getFirst().source();
            assertThat(source.path("domainId").asText()).isEqualTo(DOMAIN.value());
            assertThat(source.path("collectionType").asText()).isEqualTo(AddressBookContactCollection.TYPE);
            assertThat(source.path("collectionId").asText()).isEqualTo(PERSONAL.addressBookURL().asUri().toASCIIString());
            assertThat(source.path("firstname").asText()).isEqualTo("Carol");
            assertThat(source.path("surname").asText()).isEqualTo("Smith");
            assertThat(source.has("fullName")).isFalse();
            assertThat(source.path("displayName").asText()).isEqualTo("Carol");
            assertThat(source.path("phones").toString()).isEqualTo("[\"+84901234567\"]");
            assertThat(source.path("matrixIds").toString()).isEqualTo("[\"@carol:example.com\"]");
        });

        testee.index(document(PERSONAL, "carol.vcf", "Carol", "carol@other.test")).block();

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            var hits = client.search(request).block().hits().hits();
            assertThat(hits).hasSize(1);
            JsonNode source = hits.getFirst().source();
            assertThat(source.has("firstname")).isFalse();
            assertThat(source.has("surname")).isFalse();
            assertThat(source.has("fullName")).isFalse();
            assertThat(source.path("phones").isEmpty()).isTrue();
            assertThat(source.path("matrixIds").isEmpty()).isTrue();
        });
    }

    @Test
    void deleteAllShouldRemoveContactsWithoutEmail() throws Exception {
        // Given a stored contact that never produces an email suggestion.
        testee.index(new ContactAutocompleteDocument(PERSONAL, "phone.vcf", Optional.of("Carol"),
            Set.of(), Set.of("+84901234567"), Set.of("@carol:example.com"))).block();
        SearchRequest request = new SearchRequest.Builder()
            .index(CONFIGURATION.readAliasName().getValue()).build();
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(client.search(request).block().hits().hits()).hasSize(1));

        // When deleting the collection, filtering must not depend on the emails field.
        testee.deleteAll(PERSONAL).block();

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
            OpenSearchConfiguration.DEFAULT_CONFIGURATION, client).createIndexMapping();
        ContactAutocompleteService custom = new OpenSearchContactAutocompleteService(client, configuration);

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("carol", Set.of(PERSONAL), 1);
        custom.index(document(PERSONAL, "carol.vcf", "Carol", "carol@other.test")).block();

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(custom.autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString()).containsExactly("carol@other.test"));
        assertThat(testee.autocomplete(query).collectList().block()).isEmpty();

        index(PERSONAL, "carol.vcf", "Carol", "default@other.test");
        awaitIndexing();

        custom.deleteAll(PERSONAL).block();

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(custom.autocomplete(query).collectList().block()).isEmpty());
        assertThat(testee.autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("default@other.test");
    }
}
