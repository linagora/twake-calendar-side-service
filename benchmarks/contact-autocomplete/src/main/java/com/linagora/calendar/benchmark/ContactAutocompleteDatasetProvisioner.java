/********************************************************************
 *  As a subpart of Twake Mail, this file is edited by Linagora.    *
 *                                                                  *
 *  https://twake-mail.com/                                         *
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

package com.linagora.calendar.benchmark;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;

import org.apache.james.backends.opensearch.IndexName;
import org.apache.james.backends.opensearch.ReadAliasName;
import org.apache.james.backends.opensearch.WriteAliasName;
import org.apache.james.core.MailAddress;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteDocument;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection;
import com.linagora.calendar.storage.contactautocomplete.ContactId;
import com.linagora.calendar.storage.opensearch.ContactAutocompleteIndexMappingFactory;
import com.linagora.calendar.storage.opensearch.ContactAutocompleteOpenSearchConfiguration;
import com.linagora.calendar.storage.opensearch.OpenSearchContactAutocompleteService;
import com.linagora.tmail.james.jmap.OpenSearchContactConfiguration;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Creates one reusable mixed contact dataset for paired A/B measurements.
 * The generated manifest is the provenance for the benchmark scenario.
 */
public final class ContactAutocompleteDatasetProvisioner {
    private static final int DEFAULT_DOMAINS = 35;
    private static final int DEFAULT_MIN_ADDRESS_BOOKS = 500;
    private static final int DEFAULT_MAX_ADDRESS_BOOKS = 2_000;
    private static final int DEFAULT_MIN_DOCUMENTS = 100;
    private static final int DEFAULT_MAX_DOCUMENTS = 2_000;
    private static final int DEFAULT_WRITE_CONCURRENCY = 8;

    public record CollectionSpec(int domain, String baseId, String addressBookId, int physicalDocuments,
                                 int logicalContacts) {
    }

    @JsonPropertyOrder({"seed", "domainCount", "addressBookCount", "addressBooksPerDomain", "documentsPerAddressBook",
        "physicalDocumentCount", "logicalContactCount", "duplicateRatio", "index", "createdAt", "collections"})
    public record Manifest(long seed,
                           int domainCount,
                           int addressBookCount,
                           String addressBooksPerDomain,
                           String documentsPerAddressBook,
                           long physicalDocumentCount,
                           long logicalContactCount,
                           double duplicateRatio,
                           String index,
                           String createdAt,
                           List<CollectionSpec> collections) {
    }

    record Config(long seed, int domains, int minAddressBooks, int maxAddressBooks,
                  int minDocuments, int maxDocuments, long maxPhysicalDocuments) {
        static Config fromSystemProperties() {
            return new Config(
                Long.getLong("bench.dataset.seed", 1783L),
                Integer.getInteger("bench.dataset.domains", DEFAULT_DOMAINS),
                Integer.getInteger("bench.dataset.minAddressBooks", DEFAULT_MIN_ADDRESS_BOOKS),
                Integer.getInteger("bench.dataset.maxAddressBooks", DEFAULT_MAX_ADDRESS_BOOKS),
                Integer.getInteger("bench.dataset.minDocuments", DEFAULT_MIN_DOCUMENTS),
                Integer.getInteger("bench.dataset.maxDocuments", DEFAULT_MAX_DOCUMENTS),
                Long.getLong("bench.dataset.maxPhysicalDocuments", 2_000_000L));
        }

        void validate() {
            if (seed < 0 || domains < 1 || minAddressBooks < 1 || minAddressBooks > maxAddressBooks
                || minDocuments < 1 || minDocuments > maxDocuments || maxPhysicalDocuments < 1) {
                throw new IllegalArgumentException("Invalid dataset provisioner profile");
            }
            long minimum = (long) domains * minAddressBooks * minDocuments;
            if (minimum > maxPhysicalDocuments) {
                throw new IllegalArgumentException("Minimum dataset size " + minimum
                    + " exceeds maxPhysicalDocuments " + maxPhysicalDocuments);
            }
        }
    }

    record CollectionPlan(int domain, int addressBook, int physicalDocuments, int logicalContacts,
                          ContactCollection collection) {
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException("Usage: <opensearch-url> <index-name> <manifest-path>");
        }
        Config config = Config.fromSystemProperties();
        config.validate();
        provision(args[0], args[1], Path.of(args[2]), config);
    }

    static Manifest provision(String openSearchUrl, String indexName, Path manifestPath, Config config) throws Exception {
        List<CollectionPlan> plan = createPlan(config);
        long physicalDocuments = plan.stream().mapToLong(CollectionPlan::physicalDocuments).sum();
        long logicalContacts = plan.stream().mapToLong(CollectionPlan::logicalContacts).sum();
        double duplicateRatio = 1d - (double) logicalContacts / physicalDocuments;

        ContactAutocompleteOpenSearchConfiguration configuration = new ContactAutocompleteOpenSearchConfiguration(
            new IndexName(indexName), new ReadAliasName(indexName + "-read"),
            new WriteAliasName(indexName + "-write"), 5, 0, 32);
        try (OpenSearchAccess access = new OpenSearchAccess(openSearchUrl)) {
            createIndex(access, configuration);
            var service = new OpenSearchContactAutocompleteService(access.client, configuration);
            System.out.println("seed-start " + Instant.now());
            seed(service, plan, Integer.getInteger("bench.dataset.writeConcurrency", DEFAULT_WRITE_CONCURRENCY));
            access.blocking("POST", "/" + indexName + "/_refresh", "");
            long indexed = access.blocking("GET", "/" + indexName + "/_count", "").path("count").asLong();
            if (indexed != physicalDocuments) {
                throw new IllegalStateException("Expected " + physicalDocuments + " documents, got " + indexed);
            }
            Manifest manifest = new Manifest(config.seed(), config.domains(), plan.size(),
                config.minAddressBooks() + "-" + config.maxAddressBooks(),
                config.minDocuments() + "-" + config.maxDocuments(), physicalDocuments,
                logicalContacts, duplicateRatio, indexName, Instant.now().toString(), plan.stream()
                    .map(collection -> new CollectionSpec(collection.domain(), "owner-" + collection.domain(),
                        "book-" + collection.addressBook(), collection.physicalDocuments(), collection.logicalContacts()))
                    .toList());
            Files.createDirectories(manifestPath.toAbsolutePath().getParent());
            Files.writeString(manifestPath, BenchmarkJson.json(manifest));
            System.out.println(BenchmarkJson.json(manifest));
            return manifest;
        }
    }

    static List<CollectionPlan> createPlan(Config config) {
        config.validate();
        Random random = new Random(config.seed());
        List<CollectionPlan> plan = new ArrayList<>();
        long physicalDocuments = 0;
        for (int domain = 0; domain < config.domains(); domain++) {
            int addressBooks = randomBetween(random, config.minAddressBooks(), config.maxAddressBooks());
            for (int book = 0; book < addressBooks; book++) {
                int documents = randomBetween(random, config.minDocuments(), config.maxDocuments());
                if (physicalDocuments + documents > config.maxPhysicalDocuments()) {
                    throw new IllegalArgumentException("Random dataset exceeds maxPhysicalDocuments at domain " + domain
                        + ", addressBook " + book + ". Increase the cap or lower the ranges.");
                }
                double duplicateRate = random.nextDouble() * .9;
                int logical = Math.max(1, (int) Math.round(documents * (1d - duplicateRate)));
                ContactCollection collection = new ContactCollection.AddressBookContactCollection(
                    new OpenPaaSId("domain-" + domain),
                    new AddressBookURL(new OpenPaaSId("owner-" + domain), "book-" + book));
                plan.add(new CollectionPlan(domain, book, documents, logical, collection));
                physicalDocuments += documents;
            }
        }
        return List.copyOf(plan);
    }

    private static void createIndex(OpenSearchAccess access, ContactAutocompleteOpenSearchConfiguration configuration) {
        var mapping = new ContactAutocompleteIndexMappingFactory(OpenSearchContactConfiguration.DEFAULT_CONFIGURATION);
        ObjectNode body = BenchmarkJson.MAPPER.createObjectNode();
        ObjectNode settings = BenchmarkJson.tree(mapping.indexSettings(configuration));
        settings.put("refresh_interval", "-1");
        body.set("settings", settings);
        body.set("mappings", BenchmarkJson.tree(mapping.createTypeMapping()));
        body.putObject("aliases").putObject(configuration.readAliasName().getValue());
        body.with("aliases").putObject(configuration.writeAliasName().getValue());
        access.blocking("PUT", "/" + configuration.indexName().getValue(), body);
    }

    private static void seed(OpenSearchContactAutocompleteService service, List<CollectionPlan> plan, int writeConcurrency) {
        if (writeConcurrency < 1 || writeConcurrency > 32) {
            throw new IllegalArgumentException("writeConcurrency must be between 1 and 32");
        }
        Flux.fromIterable(plan)
            .concatMap(collection -> Flux.range(0, collection.physicalDocuments())
                .flatMap(index -> {
                    try {
                        int logical = index % collection.logicalContacts();
                        ContactAutocompleteDocument document = new ContactAutocompleteDocument(
                            collection.collection(), new ContactId("card-" + collection.domain() + "-" + collection.addressBook() + "-" + index),
                            Optional.of("Person " + collection.domain() + "-" + collection.addressBook() + "-" + logical),
                            Set.of(new MailAddress("person" + collection.domain() + "-" + collection.addressBook() + "-" + logical + "@example.com")),
                            Set.of(), Set.of());
                        return service.index(document, Optional.empty(), Optional.of(1L));
                    } catch (Exception error) {
                        return Mono.error(error);
                    }
                }, writeConcurrency)
                .then())
            .then().block(Duration.ofHours(6));
    }

    private static int randomBetween(Random random, int min, int max) {
        return min + random.nextInt(max - min + 1);
    }

    private ContactAutocompleteDatasetProvisioner() {
    }
}
