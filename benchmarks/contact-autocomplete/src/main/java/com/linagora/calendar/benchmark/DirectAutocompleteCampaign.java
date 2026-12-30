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
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.apache.james.backends.opensearch.IndexName;
import org.apache.james.backends.opensearch.ReadAliasName;
import org.apache.james.backends.opensearch.WriteAliasName;
import org.apache.james.core.MailAddress;

import com.fasterxml.jackson.databind.node.ObjectNode;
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

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Explicitly launched direct-service campaign. No application REST or Sabre dependency. */
public final class DirectAutocompleteCampaign {
    static List<Integer> rates(String text) {
        List<Integer> result = new ArrayList<>();
        for (String part : text.split(",", -1)) {
            int rate = Integer.parseInt(part);
            if (rate < 1 || rate > 10_000 || !result.isEmpty() && rate <= result.getLast()) {
                throw new IllegalArgumentException("Rates must be positive, increasing and <=10000");
            }
            result.add(rate);
        }
        return List.copyOf(result);
    }

    static boolean valid(DirectAutocompleteLoadRunner.Result result, int rate, int seconds) {
        return result.attempted() == (long) rate * seconds && result.dropped() == 0
            && result.accepted() == result.successful() + result.errors()
            && result.driverCpuCores() < 3.6 && result.arrivalLagP99Micros() <= 10_000;
    }

    public static void main(String[] args) throws Exception {
        Path output = Path.of(args[1]);
        Path attempt = Path.of(System.getProperty("bench.attempt"));
        Files.createDirectories(output);
        int copies = Integer.parseInt(args[2]);
        String variant = args[3];
        int total = Integer.getInteger("bench.documents", 1_000_000);
        int visibleCount = total / 10;
        int warmup = Integer.getInteger("bench.warmup", 120);
        int seconds = Integer.getInteger("bench.measure", 180);
        int repetitions = Integer.getInteger("bench.repetitions", 3);
        List<Integer> rates = rates(System.getProperty("bench.rates", "100,200,400,800"));
        if (total < 2000 || total % 100 != 0 || warmup < 0 || seconds < 1 || repetitions < 1
            || !Set.of("A", "B").contains(variant) || copies != 1 && copies != 10) {
            throw new IllegalArgumentException("Invalid profile");
        }
        String profile = BenchmarkJson.json(List.of(variant, copies, total, warmup, seconds, repetitions, rates));
        Path profileFile = output.resolve("profile.json");
        if (Files.exists(profileFile) && !Files.readString(profileFile).equals(profile)) {
            throw new IllegalStateException("Stage profile drift");
        }
        Files.writeString(profileFile, profile);
        try (OpenSearchAccess access = new OpenSearchAccess(args[0])) {
            String index = "bench1783-campaign-" + UUID.randomUUID();
            Files.writeString(attempt.resolve("index.txt"), index);
            var config = new ContactAutocompleteOpenSearchConfiguration(new IndexName(index),
                new ReadAliasName(index + "-read"), new WriteAliasName(index + "-write"), 5, 0, 32);
            var mapping = new ContactAutocompleteIndexMappingFactory(OpenSearchContactConfiguration.DEFAULT_CONFIGURATION);
            ObjectNode body = BenchmarkJson.MAPPER.createObjectNode();
            ObjectNode settings = BenchmarkJson.tree(mapping.indexSettings(config));
            settings.put("refresh_interval", "-1");
            body.set("settings", settings);
            body.set("mappings", BenchmarkJson.tree(mapping.createTypeMapping()));
            body.putObject("aliases").putObject(index + "-read");
            ((ObjectNode) body.get("aliases")).putObject(index + "-write");
            access.blocking("PUT", "/" + index, body);
            Exception failure = null;
            try {
                var service = new OpenSearchContactAutocompleteService(access.client, config);
                ContactCollection visible = new ContactCollection.AddressBookContactCollection(new OpenPaaSId("visible"), AddressBookURL.parse("owner/contacts"));
                ContactCollection hidden = new ContactCollection.AddressBookContactCollection(new OpenPaaSId("hidden"), AddressBookURL.parse("other/contacts"));
                System.out.println("seed-start " + Instant.now());
                Flux.range(0, total).buffer(1000).concatMap(batch -> Flux.fromIterable(batch).flatMap(i -> {
                    try {
                        boolean allowed = i < visibleCount;
                        int logical = allowed ? i / copies : i;
                        var contact = new ContactAutocompleteDocument(allowed ? visible : hidden,
                            new ContactId("card-" + i), Optional.of("Person " + logical),
                            Set.of(new MailAddress("person" + logical + "@example.com")), Set.of(), Set.of());
                        return service.index(contact, Optional.empty(), Optional.of(1L)).timeout(Duration.ofSeconds(30));
                    } catch (Exception e) {
                        return Mono.error(e);
                    }
                }, 4).then(Mono.fromRunnable(() -> access.blocking("POST", "/" + index + "/_refresh", ""))))
                    .then().block(Duration.ofHours(3));
                access.blocking("PUT", "/" + index + "/_settings", "{\"index\":{\"refresh_interval\":\"1s\"}}");
                access.blocking("POST", "/" + index + "/_refresh", "");
                long documents = access.blocking("GET", "/" + index + "/_count", "").path("count").asLong();
                if (documents != total) {
                    throw new IllegalStateException("Unexpected count " + documents);
                }
                if (variant.equals("B")) {
                    long missing = access.blocking("POST", "/" + index + "/_count",
                        "{\"query\":{\"bool\":{\"must_not\":{\"exists\":{\"field\":\"suggestionKey\"}}}}}")
                        .path("count").asLong();
                    if (missing != 0) {
                        throw new IllegalStateException("Missing suggestionKey on " + missing + " documents");
                    }
                }
                var queries = List.of("", "person", "person1").stream()
                    .map(text -> new ContactAutocompleteQuery(text, Set.of(visible), 10)).toList();
                for (var query : queries) {
                    var measurement = new MeasuredOpenSearchClient.Measurement(variant.equals("B"));
                    var check = service.autocomplete(query).collectList()
                        .contextWrite(context -> context.put(MeasuredOpenSearchClient.CONTEXT_KEY, measurement))
                        .block(Duration.ofSeconds(10));
                    int expected = copies == 10 && variant.equals("A") ? 1 : 10;
                    if (check == null || check.size() != expected || measurement.searchCalls != 1
                        || (measurement.request.collapse() != null) != variant.equals("B")) {
                        throw new IllegalStateException("Unexpected preflight result for " + query);
                    }
                    for (var suggestion : check) {
                        int logical = Integer.parseInt(suggestion.email().getLocalPart().substring("person".length()));
                        if (logical >= visibleCount / copies) {
                            throw new IllegalStateException("Off-scope suggestion");
                        }
                    }
                }
                if (!service.autocomplete(new ContactAutocompleteQuery("zzmissing", Set.of(visible), 10))
                    .collectList().block(Duration.ofSeconds(10)).isEmpty()) {
                    throw new IllegalStateException("Unexpected no-hit result");
                }
                Files.writeString(attempt.resolve("preflight.json"), BenchmarkJson.json(
                    java.util.Map.of("documents", documents, "visible", visibleCount, "variant", variant,
                        "copies", copies, "index", index, "time", Instant.now().toString())));
                for (int rate : rates) {
                    boolean passing = true;
                    for (int repetition = 1; repetition <= repetitions; repetition++) {
                        Path file = output.resolve("rate-" + rate + "-r" + repetition + ".json");
                        if (Files.exists(file)) {
                            passing &= BenchmarkJson.parse(Files.readString(file)).path("passing").asBoolean();
                            continue;
                        }
                        String stage = "rate-" + rate + "-r" + repetition;
                        System.setProperty("bench.histograms", attempt.resolve(stage).toString());
                        long failuresBefore = access.client.partialFailures.sum();
                        Files.writeString(attempt.resolve(stage + "-before.json"), BenchmarkJson.json(access.blocking("GET", "/_nodes/stats", "")));
                        System.out.println("stage-start " + stage + " " + Instant.now());
                        var result = new DirectAutocompleteLoadRunner().run(service, queries, rate,
                            Duration.ofSeconds(warmup), Duration.ofSeconds(seconds), 128);
                        long partialFailures = access.client.partialFailures.sum() - failuresBefore;
                        boolean valid = valid(result, rate, seconds);
                        boolean slo = valid && result.successful() > 0 && result.errors() <= result.attempted() * 0.001
                            && partialFailures == 0 && result.p95Micros() <= 100_000 && result.p99Micros() <= 250_000;
                        passing &= slo;
                        var report = new LinkedHashMap<String, Object>();
                        report.put("variant", variant);
                        report.put("copies", copies);
                        report.put("documents", documents);
                        report.put("visible", visibleCount);
                        report.put("rate", rate);
                        report.put("repetition", repetition);
                        report.put("warmupSeconds", warmup);
                        report.put("measureSeconds", seconds);
                        report.put("validArrivals", valid);
                        report.put("status", !valid ? "INCONCLUSIVE_DRIVER" : slo ? "PASS" : "SLO_FAIL");
                        report.put("passing", slo);
                        report.put("meanFill", result.successful() > 0 ? result.meanSuggestions() / 10 : null);
                        report.put("result", result);
                        report.put("attempt", attempt.toString());
                        report.put("index", index);
                        report.put("partialFailures", partialFailures);
                        Files.writeString(attempt.resolve(stage + "-after.json"), BenchmarkJson.json(access.blocking("GET", "/_nodes/stats", "")));
                        Path temp = output.resolve(file.getFileName() + ".tmp");
                        Files.writeString(temp, BenchmarkJson.json(report));
                        Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE);
                        System.out.println(BenchmarkJson.json(report));
                    }
                    if (!passing) {
                        break;
                    }
                }
                Files.writeString(output.resolve("complete"), "finished including retained SLO outcomes\n");
            } catch (Exception error) {
                failure = error;
                throw error;
            } finally {
                try {
                    access.blocking("DELETE", "/" + index, "");
                } catch (Exception cleanupError) {
                    if (failure == null) {
                        throw cleanupError;
                    }
                    failure.addSuppressed(cleanupError);
                }
            }
        }
    }

    private DirectAutocompleteCampaign() {
    }
}
