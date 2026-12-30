/********************************************************************
 *  As a subpart of Twake Mail, this file is edited by Linagora.    *
 *                                                                  *
 *  https://twake-mail.com/                                         *
 *                                                                  *
 *  This file is subject to The Affero Gnu Public License           *
 *  version 3.                                                      *
 *                                                                  *
 *  https://www.gnu.org/licenses/agpl-3.0.en.html                   *
 ********************************************************************/

package com.linagora.calendar.benchmark;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Random;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteQuery;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteService;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection;
import com.linagora.calendar.storage.opensearch.ContactAutocompleteOpenSearchConfiguration;
import com.linagora.calendar.storage.opensearch.OpenSearchContactAutocompleteService;

/** Runs A/B measurements against one provisioned index and one immutable manifest. */
public final class DirectAutocompleteSharedCampaign {
    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException("Usage: <opensearch-url> <output-directory> <manifest-path> with -Dbench.variant=A|B");
        }
        Path output = Path.of(args[1]);
        Path manifestPath = Path.of(args[2]);
        String variant = System.getProperty("bench.variant", "");
        if (!Set.of("A", "B").contains(variant)) {
            throw new IllegalArgumentException("Set -Dbench.variant=A or -Dbench.variant=B");
        }
        Files.createDirectories(output);
        int warmup = Integer.getInteger("bench.warmup", 120);
        int seconds = Integer.getInteger("bench.measure", 180);
        int repetitions = Integer.getInteger("bench.repetitions", 3);
        List<Integer> rates = DirectAutocompleteCampaign.rates(System.getProperty("bench.rates", "100,200,400,800"));
        List<Integer> fanouts = DirectAutocompleteCampaign.rates(System.getProperty("bench.fanouts", "1,32,33,128"));
        JsonNode manifest = BenchmarkJson.MAPPER.readTree(Files.readString(manifestPath));
        String index = manifest.path("index").asText();
        long physicalDocuments = manifest.path("physicalDocumentCount").asLong();
        List<ContactCollection> collections = collections(manifest.path("collections"));
        if (collections.isEmpty()) {
            throw new IllegalArgumentException("Manifest has no collections");
        }

        try (OpenSearchAccess access = new OpenSearchAccess(args[0])) {
            var configuration = new ContactAutocompleteOpenSearchConfiguration(
                new org.apache.james.backends.opensearch.IndexName(index),
                new org.apache.james.backends.opensearch.ReadAliasName(index + "-read"),
                new org.apache.james.backends.opensearch.WriteAliasName(index + "-write"), 5, 0, 32);
            long indexed = access.blocking("GET", "/" + index + "/_count", "").path("count").asLong();
            if (indexed != physicalDocuments) {
                throw new IllegalStateException("Manifest expects " + physicalDocuments + " documents, got " + indexed);
            }
            ContactAutocompleteService service = service(access, configuration, variant.equals("B"));
            for (int fanout : fanouts) {
                if (fanout > collections.size()) {
                    throw new IllegalArgumentException("Fanout " + fanout + " exceeds manifest collections " + collections.size());
                }
                List<ContactAutocompleteQuery> queries = queries(collections, fanout, manifest.path("seed").asLong());
                preflight(service, queries, variant.equals("B"));
                for (int rate : rates) {
                    for (int repetition = 1; repetition <= repetitions; repetition++) {
                        String stage = "fanout-" + fanout + "-rate-" + rate + "-r" + repetition;
                        Path file = output.resolve(stage + ".json");
                        if (Files.exists(file)) {
                            continue;
                        }
                        Path attempt = Path.of(System.getProperty("bench.attempt"));
                        System.setProperty("bench.histograms", attempt.resolve(stage).toString());
                        System.out.println("stage-start " + stage + " " + java.time.Instant.now());
                        var result = new DirectAutocompleteLoadRunner().run(service, queries, rate,
                            Duration.ofSeconds(warmup), Duration.ofSeconds(seconds), 128);
                        boolean valid = DirectAutocompleteCampaign.valid(result, rate, seconds);
                        boolean passing = valid && result.successful() > 0 && result.errors() <= result.attempted() * 0.001
                            && result.p95Micros() <= 100_000 && result.p99Micros() <= 250_000;
                        var report = new LinkedHashMap<String, Object>();
                        report.put("variant", variant);
                        report.put("index", index);
                        report.put("manifest", manifestPath.toString());
                        report.put("fanout", fanout);
                        report.put("documents", indexed);
                        report.put("rate", rate);
                        report.put("repetition", repetition);
                        report.put("warmupSeconds", warmup);
                        report.put("measureSeconds", seconds);
                        report.put("validArrivals", valid);
                        report.put("status", valid && passing ? "PASS" : valid ? "SLO_FAIL" : "INCONCLUSIVE_DRIVER");
                        report.put("passing", passing);
                        report.put("meanFill", result.successful() > 0 ? result.meanSuggestions() / 10 : null);
                        report.put("result", result);
                        report.put("attempt", attempt.toString());
                        Path temp = output.resolve(stage + ".json.tmp");
                        Files.writeString(temp, BenchmarkJson.json(report));
                        Files.move(temp, file);
                    }
                }
            }
            Files.writeString(output.resolve("complete"), "finished shared-index campaign\n");
        }
    }

    private static ContactAutocompleteService service(OpenSearchAccess access,
                                                      ContactAutocompleteOpenSearchConfiguration configuration,
                                                      boolean collapse) {
        if (collapse) {
            return new OpenSearchContactAutocompleteService(access.client, configuration);
        }
        return new OpenSearchContactAutocompleteService(access.client, configuration) {
            @Override
            protected boolean autocompleteCollapseEnabled() {
                return false;
            }
        };
    }

    private static List<ContactAutocompleteQuery> queries(List<ContactCollection> collections, int fanout, long seed) {
        List<ContactCollection> selected = new ArrayList<>(collections);
        Collections.shuffle(selected, new Random(seed + fanout));
        Set<ContactCollection> scope = Set.copyOf(selected.subList(0, fanout));
        return List.of("", "person").stream()
            .map(text -> new ContactAutocompleteQuery(text, scope, 10))
            .toList();
    }

    private static void preflight(ContactAutocompleteService service, List<ContactAutocompleteQuery> queries, boolean collapse) {
        for (ContactAutocompleteQuery query : queries) {
            var measurement = new MeasuredOpenSearchClient.Measurement(collapse);
            var result = service.autocomplete(query).collectList()
                .contextWrite(context -> context.put(MeasuredOpenSearchClient.CONTEXT_KEY, measurement))
                .block(Duration.ofSeconds(10));
            if (result == null || result.isEmpty() || measurement.searchCalls != 1
                || (measurement.request.collapse() != null) != collapse) {
                throw new IllegalStateException("Preflight failed: query=" + query.text()
                    + ", fanout=" + query.collections().size() + ", suggestions=" + (result == null ? null : result.size())
                    + ", searchCalls=" + measurement.searchCalls + ", expectedCollapse=" + collapse
                    + ", actualCollapse=" + (measurement.request == null ? null : measurement.request.collapse()));
            }
        }
    }

    private static List<ContactCollection> collections(JsonNode node) {
        List<ContactCollection> result = new ArrayList<>();
        node.forEach(spec -> result.add(new ContactCollection.AddressBookContactCollection(
            new OpenPaaSId("domain-" + spec.path("domain").asInt()),
            new AddressBookURL(new OpenPaaSId(spec.path("baseId").asText()), spec.path("addressBookId").asText()))));
        return List.copyOf(result);
    }

    private DirectAutocompleteSharedCampaign() {
    }
}
