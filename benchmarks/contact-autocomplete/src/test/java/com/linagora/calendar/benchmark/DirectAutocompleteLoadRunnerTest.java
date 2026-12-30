package com.linagora.calendar.benchmark;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteDocument;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteQuery;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteService;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteSuggestion;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection;
import com.linagora.calendar.storage.contactautocomplete.ContactId;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

class DirectAutocompleteLoadRunnerTest {
    private static final ContactCollection COLLECTION = new ContactCollection.AddressBookContactCollection(
        new OpenPaaSId("domain"), AddressBookURL.parse("user/contacts"));

    @Test
    void shouldMeasureDirectServiceCallsAndProducePercentiles() throws Exception {
        ContactAutocompleteService service = new ContactAutocompleteService() {
            @Override
            public Flux<ContactAutocompleteSuggestion> autocomplete(ContactAutocompleteQuery query) {
                return Flux.just(new ContactAutocompleteSuggestion(
                    address("person@example.com"), Optional.of("Person"),
                    Optional.empty(), Optional.empty()));
            }

            @Override public Mono<Void> index(ContactAutocompleteDocument current, Optional<ContactAutocompleteDocument> previous, Optional<Long> syncToken) { return Mono.empty(); }
            @Override public Mono<Void> delete(ContactAutocompleteDocument previous) { return Mono.empty(); }
            @Override public Mono<Void> reindex(ContactAutocompleteDocument document) { return Mono.empty(); }
            @Override public Mono<Void> deleteAll(ContactCollection collection) { return Mono.empty(); }
            @Override public Flux<ContactAutocompleteDocument> list(ContactCollection collection) { return Flux.empty(); }
            @Override public Mono<ContactAutocompleteDocument> get(ContactCollection collection, ContactId contactId) { return Mono.empty(); }
            @Override public Flux<ContactAutocompleteDocument> findByEmail(ContactCollection collection, org.apache.james.core.MailAddress email) { return Flux.empty(); }
        };

        var result = new DirectAutocompleteLoadRunner().run(service,
            new ContactAutocompleteQuery("person", Set.of(COLLECTION), 10),
            20, Duration.ofMillis(100), Duration.ofMillis(500), 4);

        assertThat(result.successful()).isPositive();
        assertThat(result.p95Micros()).isPositive();
        assertThat(result.errors()).isZero();
    }

    @Test
    void shouldReportTailLatencyAndNonzeroThroughput() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        var service = new com.linagora.calendar.storage.contactautocomplete.MemoryContactAutocompleteService() {
            @Override
            public Flux<ContactAutocompleteSuggestion> autocomplete(ContactAutocompleteQuery query) {
                return Mono.delay(Duration.ofMillis(calls.incrementAndGet() % 5 == 0 ? 80 : 1))
                    .thenMany(Flux.empty());
            }
        };
        var result = new DirectAutocompleteLoadRunner().run(service,
            new ContactAutocompleteQuery("", Set.of(COLLECTION), 10),
            40, Duration.ZERO, Duration.ofSeconds(1), 8);

        assertThat(result.serviceP95Micros()).isGreaterThan(50_000);
        assertThat(result.achievedRequestsPerSecond()).isPositive();
    }

    @Test
    void shouldCountFailuresWithoutTreatingThemAsZeroLatencySuccesses() throws Exception {
        var service = new com.linagora.calendar.storage.contactautocomplete.MemoryContactAutocompleteService() {
            @Override
            public Flux<ContactAutocompleteSuggestion> autocomplete(ContactAutocompleteQuery query) {
                return Flux.error(new IllegalStateException("fixture failure"));
            }
        };
        var result = new DirectAutocompleteLoadRunner().run(service,
            new ContactAutocompleteQuery("", Set.of(COLLECTION), 10),
            20, Duration.ofMillis(100), Duration.ofMillis(200), 4);
        assertThat(result.errors()).isEqualTo(result.accepted());
        assertThat(result.warmupErrors()).isPositive();
        assertThat(result.successful()).isZero();
    }

    private static org.apache.james.core.MailAddress address(String value) {
        try {
            return new org.apache.james.core.MailAddress(value);
        } catch (Exception e) {
            throw new IllegalArgumentException(e);
        }
    }
}
