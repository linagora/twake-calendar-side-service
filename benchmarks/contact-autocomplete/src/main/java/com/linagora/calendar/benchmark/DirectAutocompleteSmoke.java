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

package com.linagora.calendar.benchmark;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.apache.james.backends.opensearch.IndexName;
import org.apache.james.backends.opensearch.ReadAliasName;
import org.apache.james.backends.opensearch.WriteAliasName;
import org.apache.james.core.MailAddress;

import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteDocument;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteQuery;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection;
import com.linagora.calendar.storage.contactautocomplete.ContactId;
import com.linagora.calendar.storage.opensearch.ContactAutocompleteIndexMappingFactory;
import com.linagora.calendar.storage.opensearch.ContactAutocompleteOpenSearchConfiguration;
import com.linagora.calendar.storage.opensearch.OpenSearchContactAutocompleteService;
import com.linagora.tmail.james.jmap.OpenSearchContactConfiguration;

/** Small real-backend smoke only. Each scenario has its own fresh index. */
public final class DirectAutocompleteSmoke {
    public static void main(String[] args) throws Exception {
        Path output = Path.of(args[1]);
        Files.createDirectories(output);
        try (OpenSearchAccess access = new OpenSearchAccess(args[0])) {
            for (int copies : new int[]{1, 10}) {
                String index = "bench1783-smoke-" + UUID.randomUUID().toString();
                var config = new ContactAutocompleteOpenSearchConfiguration(new IndexName(index),
                    new ReadAliasName(index + "-read"), new WriteAliasName(index + "-write"), 5, 0, 32);
                var mapping = new ContactAutocompleteIndexMappingFactory(OpenSearchContactConfiguration.DEFAULT_CONFIGURATION);
                var body = BenchmarkJson.MAPPER.createObjectNode();
                body.set("settings", BenchmarkJson.tree(mapping.indexSettings(config)));
                body.set("mappings", BenchmarkJson.tree(mapping.createTypeMapping()));
                body.putObject("aliases").putObject(index + "-read");
                ((com.fasterxml.jackson.databind.node.ObjectNode) body.get("aliases")).putObject(index + "-write");
                access.blocking("PUT", "/" + index, body);
                try {
                    var service = new OpenSearchContactAutocompleteService(access.client, config);
                    ContactCollection visible = new ContactCollection.AddressBookContactCollection(new OpenPaaSId("visible"), AddressBookURL.parse("owner/contacts"));
                    ContactCollection hidden = new ContactCollection.AddressBookContactCollection(new OpenPaaSId("hidden"), AddressBookURL.parse("other/contacts"));
                    for (int i = 0; i < 2000; i++) {
                        boolean allowed = i < 200;
                        int logical = allowed ? i / copies : i;
                        var contact = new ContactAutocompleteDocument(allowed ? visible : hidden,
                            new ContactId("card-" + i), Optional.of("Person " + logical),
                            Set.of(new MailAddress("person" + logical + "@example.com")), Set.of(), Set.of());
                        service.index(contact, Optional.empty(), Optional.of(1L)).block(Duration.ofSeconds(10));
                    }
                    access.blocking("POST", "/" + index + "/_refresh", "");
                    long documents = access.blocking("GET", "/" + index + "/_count", "").path("count").asLong();
                    if (documents != 2000) {
                        throw new IllegalStateException("Unexpected count " + documents);
                    }
                    var query = new ContactAutocompleteQuery("", Set.of(visible), 10);
                    var check = service.autocomplete(query).collectList().block(Duration.ofSeconds(10));
                    if (check == null || check.size() != 10) {
                        throw new IllegalStateException("Expected ten distinct suggestions");
                    }
                    var result = new DirectAutocompleteLoadRunner().run(service, query, 100,
                        Duration.ofSeconds(10), Duration.ofSeconds(30), 32);
                    var report = new LinkedHashMap<String, Object>();
                    report.put("scenario", copies == 1 ? "S1" : "S2");
                    report.put("physicalDocuments", documents);
                    report.put("visibleDocuments", 200);
                    report.put("expectedDistinct", 200 / copies);
                    report.put("query", "empty text, visible collection only");
                    report.put("profile", "100 rps, 10s warmup, 30s measurement, max in-flight 32");
                    report.put("result", result);
                    report.put("partialFailures", access.client.partialFailures.sum());
                    Files.writeString(output.resolve("S" + copies + ".json"), BenchmarkJson.json(report));
                    System.out.println(BenchmarkJson.json(report));
                    if (result.errors() != 0 || result.dropped() != 0 || result.attempted() != 3000 || result.meanSuggestions() != 10) {
                        throw new IllegalStateException("Smoke validation failed");
                    }
                } finally {
                    access.blocking("DELETE", "/" + index, "");
                }
            }
        }
    }

    private DirectAutocompleteSmoke() {
    }
}
