/********************************************************************
 *  As a subpart of Twake Mail, this file is edited by Linagora.    *
 *                                                                  *
 *  This file is subject to the Affero Gnu Public License           *
 *  version 3.                                                      *
 ********************************************************************/

package com.linagora.calendar.amqp;

import static com.linagora.calendar.storage.TestFixture.TECHNICAL_TOKEN_SERVICE_TESTING;
import static org.apache.james.backends.rabbitmq.Constants.EMPTY_ROUTING_KEY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.apache.james.backends.rabbitmq.QueueArguments;
import org.apache.james.backends.rabbitmq.RabbitMQConfiguration;
import org.apache.james.backends.rabbitmq.RabbitMQConnectionFactory;
import org.apache.james.backends.rabbitmq.ReactorRabbitMQChannelPool;
import org.apache.james.backends.rabbitmq.SimpleConnectionPool;
import org.apache.james.core.MailAddress;
import org.apache.james.metrics.api.NoopGaugeRegistry;
import org.apache.james.metrics.tests.RecordingMetricFactory;
import org.awaitility.Awaitility;
import org.awaitility.core.ConditionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.github.fge.lambdas.Throwing;
import com.google.common.net.UrlEscapers;
import com.linagora.calendar.dav.CardDavClient;
import com.linagora.calendar.dav.ContactCollectionResolver;
import com.linagora.calendar.dav.DockerSabreDavSetup;
import com.linagora.calendar.dav.SabreDavExtension;
import com.linagora.calendar.dav.TeamAddressBookService;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSDomain;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteDocument;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteIdentifierLimiter;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteQuery;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteService;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection.AddressBookContactCollection;
import com.linagora.calendar.storage.contactautocomplete.ContactId;
import com.linagora.calendar.storage.model.TeamAddressBook;
import com.linagora.calendar.storage.mongodb.MongoDBOpenPaaSDomainDAO;
import com.linagora.calendar.storage.mongodb.MongoDBOpenPaaSUserDAO;
import com.linagora.calendar.storage.mongodb.MongoDBTeamAddressBookRepository;
import com.linagora.calendar.storage.mongodb.MongoDBTombstoneRepository;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.GetResponse;

import reactor.core.publisher.Mono;

abstract class ContactIndexerConsumerContract {
    static final ConditionFactory AWAIT = Awaitility.with().pollInterval(Duration.ofMillis(100))
        .await().atMost(30, TimeUnit.SECONDS);

    @RegisterExtension
    static SabreDavExtension sabreDavExtension = SabreDavExtension.shared();

    private static SimpleConnectionPool connectionPool;
    private static ReactorRabbitMQChannelPool channelPool;
    private static Channel channel;

    private final Map<ContactIndexerConsumer.Queue, String> publishedMessages = new EnumMap<>(ContactIndexerConsumer.Queue.class);
    private ContactIndexerConsumer consumer;
    private ContactAutocompleteService service;
    private CardDavClient cardDavClient;
    private OpenPaaSDomain domain;
    private OpenPaaSUser user;
    private TeamAddressBookService teamAddressBookService;
    private TeamAddressBook teamBook;

    @BeforeAll
    static void setUpRabbitMQ(DockerSabreDavSetup dockerSabreDavSetup) throws Exception {
        RabbitMQConfiguration configuration = dockerSabreDavSetup.rabbitMQConfiguration();
        connectionPool = new SimpleConnectionPool(new RabbitMQConnectionFactory(configuration),
            SimpleConnectionPool.Configuration.builder().retries(2).initialDelay(Duration.ofMillis(5)));
        channelPool = new ReactorRabbitMQChannelPool(connectionPool.getResilientConnection(),
            ReactorRabbitMQChannelPool.Configuration.builder().retries(2).maxBorrowDelay(Duration.ofMillis(250)).maxChannel(10),
            new RecordingMetricFactory(), new NoopGaugeRegistry());
        channelPool.start();
        channel = connectionPool.getResilientConnection().block().createChannel();
    }

    @AfterAll
    static void tearDownRabbitMQ() throws Exception {
        channel.close();
        channelPool.close();
        connectionPool.close();
    }

    void startConsumer(ContactAutocompleteService service) throws IOException {
        this.service = spy(service);
        DockerSabreDavSetup setup = sabreDavExtension.dockerSabreDavSetup();
        cardDavClient = new CardDavClient(setup.davConfiguration(), TECHNICAL_TOKEN_SERVICE_TESTING);
        user = sabreDavExtension.newTestUser();
        domain = setup.getOpenPaaSProvisioningService().getDomain().block();
        MongoDBOpenPaaSDomainDAO domains = new MongoDBOpenPaaSDomainDAO(setup.getMongoDB());
        MongoDBOpenPaaSUserDAO users = new MongoDBOpenPaaSUserDAO(setup.getMongoDB(), domains);
        MongoDBTeamAddressBookRepository teams = new MongoDBTeamAddressBookRepository(setup.getMongoDB());
        var tombstones = new MongoDBTombstoneRepository(setup.getMongoDB());
        teamAddressBookService = new TeamAddressBookService(domains, teams, cardDavClient, tombstones);
        consumer = new ContactIndexerConsumer(channelPool, this.service, new ContactCollectionResolver(users, domains, teams, tombstones),
            new ContactAutocompleteIdentifierLimiter(), QueueArguments.Builder::new, new RecordingMetricFactory());
        consumer.init();
        for (ContactIndexerConsumer.Queue queue : ContactIndexerConsumer.Queue.values()) {
            channel.queuePurge(queue.queueName());
            channel.queuePurge(queue.deadLetter());
            String tap = channel.queueDeclare().getQueue();
            channel.queueBind(tap, queue.exchangeName(), EMPTY_ROUTING_KEY);
            publishedMessages.put(queue, tap);
        }
    }

    @AfterEach
    void stopConsumer() throws IOException {
        if (consumer != null) {
            consumer.close();
        }
        if (teamBook != null) {
            teamAddressBookService.delete(domain.domain(), teamBook.id()).block();
        }
        for (String tap : publishedMessages.values()) {
            channel.queueDelete(tap);
        }
        for (ContactIndexerConsumer.Queue queue : ContactIndexerConsumer.Queue.values()) {
            channel.queueDelete(queue.queueName());
            channel.queueDelete(queue.deadLetter());
        }
    }

    @Test
    void shouldApplyCreateUpdateDeleteAndDeduplicateRedelivery() throws Exception {
        AddressBookURL book = addressBook("contacts");
        String original = vCard("contact-uid", "Original", "first@external.example");
        String updated = vCard("contact-uid", "Updated", "first@external.example", "second@external.example");
        upsertContact(book, "file", original);
        byte[] createdEvent = awaitPublished(ContactIndexerConsumer.Queue.CREATE, message -> message.addressBookURL().equals(book));
        AWAIT.untilAsserted(() -> assertThat(contactsOf(book)).containsExactly(document(book, "file", "Original", "first@external.example")));

        // Redeliver Sabre's actual payload, including its original syncToken, rather than inventing a message.
        channel.basicPublish(ContactIndexerConsumer.Queue.CREATE.exchangeName(), EMPTY_ROUTING_KEY, null, createdEvent);
        AWAIT.untilAsserted(() -> verify(service, times(2)).index(any(), any(), any()));
        AWAIT.during(Duration.ofSeconds(2)).untilAsserted(() ->
            assertThat(contactsOf(book)).containsExactly(document(book, "file", "Original", "first@external.example")));

        upsertContact(book, "file", updated);
        AWAIT.untilAsserted(() -> assertThat(contactsOf(book)).containsExactly(document(book, "file", "Updated", "first@external.example", "second@external.example")));
        deleteContact(book, "file");
        AWAIT.untilAsserted(() -> assertThat(contactsOf(book)).isEmpty());
    }

    @Test
    void shouldLimitIdentifiersAcrossCreateUpdateAndDelete() {
        AddressBookURL book = addressBook("contacts");
        String[] emails = IntStream.range(0, 51).mapToObj(index -> "person" + index + "@external.example").toArray(String[]::new);
        String many = withIdentifiers(vCard("contact-uid", "Many", emails), "+331", "@many:matrix.example");
        ContactAutocompleteDocument limited = document(book, "limited", "Many", Arrays.copyOf(emails, 50));
        upsertContact(book, "limited", many);
        AWAIT.untilAsserted(() -> assertThat(contactsOf(book)).containsExactly(limited));

        String few = vCard("contact-uid", "Few", "few@external.example");
        upsertContact(book, "limited", few);
        AWAIT.untilAsserted(() -> assertThat(contactsOf(book))
            .containsExactly(document(book, "limited", "Few", "few@external.example")));

        upsertContact(book, "limited", many);
        AWAIT.untilAsserted(() -> assertThat(contactsOf(book)).containsExactly(limited));
        deleteContact(book, "limited");
        AWAIT.untilAsserted(() -> assertThat(contactsOf(book)).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldCleanAllLegacyIdentifiersOnUpdateOrDelete(boolean delete) throws Exception {
        AddressBookURL book = addressBook("contacts");
        String[] emails = IntStream.range(0, 51).mapToObj(index -> "person" + index + "@external.example").toArray(String[]::new);
        String original = withIdentifiers(vCard("contact-uid", "Original", emails), "+331", "@old:matrix.example");
        upsertContact(book, "legacy", original);
        AWAIT.untilAsserted(() -> assertThat(contactsOf(book))
            .containsExactly(document(book, "legacy", "Original", Arrays.copyOf(emails, 50))));

        // Seed rows written before the cap existed; creating through the capped consumer cannot exercise cleanup.
        ContactAutocompleteDocument legacy = new ContactAutocompleteDocument(collection(book), new ContactId("legacy.vcf"),
            Optional.of("Original"), document(book, "legacy", "Original", emails).emails(), Set.of("+331"), Set.of("@old:matrix.example"));
        service.reindex(legacy).block();
        AWAIT.untilAsserted(() -> assertThat(contactsOf(book)).containsExactly(legacy));

        if (delete) {
            deleteContact(book, "legacy");
            AWAIT.untilAsserted(() -> assertThat(contactsOf(book)).isEmpty());
        } else {
            // These tail identifiers are still in the current card, but are outside its indexed prefix.
            upsertContact(book, "legacy", original.replace("FN:Original", "FN:Updated"));
            AWAIT.untilAsserted(() -> assertThat(contactsOf(book))
                .containsExactly(document(book, "legacy", "Updated", Arrays.copyOf(emails, 50))));
        }
    }

    @Test
    void updateShouldRemoveEmailsPhonesAndMatrixIds() throws Exception {
        AddressBookURL book = addressBook("contacts");
        String original = withIdentifiers(vCard("contact-uid", "Original", "keep@external.example", "removed@external.example"), "+331", "@old:matrix.example");
        String updated = withIdentifiers(vCard("contact-uid", "Updated", "keep@external.example"), "+332", "@new:matrix.example");
        upsertContact(book, "identifiers", original);
        AWAIT.untilAsserted(() -> assertThat(contactsOf(book)).hasSize(1));
        upsertContact(book, "identifiers", updated);
        ContactAutocompleteDocument expected = new ContactAutocompleteDocument(collection(book), new ContactId("identifiers.vcf"),
            Optional.of("Updated"), Set.of(new MailAddress("keep@external.example")), Set.of("+332"), Set.of("@new:matrix.example"));
        AWAIT.untilAsserted(() -> assertThat(contactsOf(book)).containsExactly(expected));
        assertThat(service.autocomplete(new ContactAutocompleteQuery("removed", Set.of(collection(book)), 10)).collectList().block()).isEmpty();
        deleteContact(book, "identifiers");
        AWAIT.untilAsserted(() -> assertThat(contactsOf(book)).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Jane Doe", "Nguyễn 100%", "literal%2f"})
    void shouldApplyAllActionsToDecodedSabrePaths(String resourceName) {
        cardDavClient.createUserAddressBook(user.username(), user.id(), "Friends %", "Friends").block();
        AddressBookURL book = addressBook("Friends%20%25");
        String original = vCard("contact-uid", "Original", "old@external.example");
        String updated = vCard("contact-uid", "Updated", "new@external.example");
        upsertContact(book, resourceName, original);
        AWAIT.untilAsserted(() -> assertThat(contactsOf(book)).containsExactly(document(book, resourceName, "Original", "old@external.example")));
        upsertContact(book, resourceName, updated);
        AWAIT.untilAsserted(() -> assertThat(contactsOf(book)).containsExactly(document(book, resourceName, "Updated", "new@external.example")));
        deleteContact(book, resourceName);
        AWAIT.untilAsserted(() -> assertThat(contactsOf(book)).isEmpty());
    }

    @Test
    void unrelatedEmptyBirthdayShouldNotPreventCreateUpdateOrDelete() {
        AddressBookURL book = addressBook("contacts");
        String original = vCard("contact-uid", "Original", "old@external.example").replace("END:VCARD", "BDAY:\r\nEND:VCARD");
        String updated = vCard("contact-uid", "Updated", "new@external.example").replace("END:VCARD", "BDAY:\r\nEND:VCARD");
        upsertContact(book, "birthday", original);
        AWAIT.untilAsserted(() -> assertThat(contactsOf(book)).hasSize(1));
        upsertContact(book, "birthday", updated);
        AWAIT.untilAsserted(() -> assertThat(contactsOf(book)).containsExactly(document(book, "birthday", "Updated", "new@external.example")));
        deleteContact(book, "birthday");
        AWAIT.untilAsserted(() -> assertThat(contactsOf(book)).isEmpty());
    }

    @Test
    void updateAndDeleteShouldNotDependOnSearchRefresh() throws Exception {
        AddressBookURL book = addressBook("contacts");
        String original = vCard("contact-uid", "Original", "old@external.example");
        String updated = vCard("contact-uid", "Updated", "new@external.example");
        upsertContact(book, "fast", original);
        upsertContact(book, "fast", updated);
        deleteContact(book, "fast");
        AWAIT.untilAsserted(() -> {
            verify(service, times(2)).index(any(), any(), any());
            verify(service).delete(any());
        });
        AWAIT.during(Duration.ofSeconds(2)).untilAsserted(() -> assertThat(contactsOf(book)).isEmpty());
        assertThat(deadLetterCount(ContactIndexerConsumer.Queue.CREATE)).isZero();
        assertThat(deadLetterCount(ContactIndexerConsumer.Queue.UPDATE)).isZero();
        assertThat(deadLetterCount(ContactIndexerConsumer.Queue.DELETE)).isZero();
    }

    @Test
    void updateShouldWorkWithoutPreviouslyIndexedContact() throws Exception {
        AddressBookURL book = addressBook("contacts");
        String previous = vCard("contact-uid", "Old", "old@external.example");
        String current = vCard("contact-uid", "New", "new@external.example");
        byte[] updateEvent = new ObjectMapper().writeValueAsBytes(Map.of(
            "path", book.vcardUri("new").toString(),
            "carddata", current,
            "oldcarddata", previous,
            "syncToken", 2L));

        // Publish only the UPDATE event: the contact was never indexed from a CREATE event.
        channel.basicPublish(ContactIndexerConsumer.Queue.UPDATE.exchangeName(), EMPTY_ROUTING_KEY, null, updateEvent);

        AWAIT.untilAsserted(() -> assertThat(contactsOf(book)).containsExactly(document(book, "new", "New", "new@external.example")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"contacts", "collected", "custom", "dab", "domain-members", "team"})
    void shouldResolveOwningDomainFromMetadataNotContactEmail(String kind) {
        AddressBookURL book = createAddressBook(kind);
        upsertContact(book, "resource-name", vCard("different-uid", "External", "person@external.example"));
        AWAIT.untilAsserted(() -> assertThat(contactsOf(book))
            .containsExactly(document(book, "resource-name", "External", "person@external.example")));
        upsertContact(book, "resource-name", vCard("different-uid", "Updated", "updated@external.example"));
        AWAIT.untilAsserted(() -> assertThat(contactsOf(book))
            .containsExactly(document(book, "resource-name", "Updated", "updated@external.example")));
        deleteContact(book, "resource-name");
        AWAIT.untilAsserted(() -> assertThat(contactsOf(book)).isEmpty());
    }

    @Test
    void sameFilenameInDifferentBooksShouldStayIsolated() {
        AddressBookURL personal = addressBook("contacts");
        AddressBookURL domainBook = createAddressBook("dab");
        String card = vCard("same-uid", "Same UID", "external@external.example");
        upsertContact(personal, "same", card);
        upsertContact(domainBook, "same", card);
        AWAIT.untilAsserted(() -> {
            assertThat(contactsOf(personal)).hasSize(1);
            assertThat(contactsOf(domainBook)).hasSize(1);
        });
        deleteContact(domainBook, "same");
        AWAIT.untilAsserted(() -> assertThat(contactsOf(domainBook)).isEmpty());
        assertThat(contactsOf(personal)).hasSize(1);
    }

    @Test
    void subscribedAddressBookEventsShouldNotCreateDuplicateDocuments() throws Exception {
        AddressBookURL source = createAddressBook("dab");
        OpenPaaSUser subscriber = sabreDavExtension.newTestUser();
        sabreDavExtension.davTestHelper().createAddressBookSubscription(subscriber, "subscription", "Shared contacts", source).block();
        AddressBookURL mirror = new AddressBookURL(subscriber.id(), "subscription");
        Predicate<ContactIndexingMessage> mirrorEvent = message -> message.addressBookURL().equals(mirror) && message.isMirror();

        upsertContact(source, "subscribed", vCard("contact-uid", "Original", "old@external.example"));
        awaitPublished(ContactIndexerConsumer.Queue.CREATE, mirrorEvent);
        AWAIT.untilAsserted(() -> assertThat(contactsOf(source)).containsExactly(document(source, "subscribed", "Original", "old@external.example")));
        upsertContact(source, "subscribed", vCard("contact-uid", "Updated", "new@external.example"));
        awaitPublished(ContactIndexerConsumer.Queue.UPDATE, mirrorEvent);
        AWAIT.untilAsserted(() -> assertThat(contactsOf(source)).containsExactly(document(source, "subscribed", "Updated", "new@external.example")));
        deleteContact(source, "subscribed");
        awaitPublished(ContactIndexerConsumer.Queue.DELETE, mirrorEvent);
        AWAIT.untilAsserted(() -> assertThat(contactsOf(source)).isEmpty());
        AWAIT.during(Duration.ofSeconds(2)).untilAsserted(() -> {
            assertThat(contactsOf(mirror)).isEmpty();
            verify(service, times(2)).index(any(), any(), any());
            verify(service).delete(any());
        });
        for (ContactIndexerConsumer.Queue queue : ContactIndexerConsumer.Queue.values()) {
            assertThat(deadLetterCount(queue)).isZero();
        }
    }

    @ParameterizedTest
    @EnumSource(ContactIndexerConsumer.Queue.class)
    void failedWriteShouldBeDeadLetteredAndNotStopConsumer(ContactIndexerConsumer.Queue queue) throws Exception {
        AddressBookURL book = addressBook("contacts");
        if (queue != ContactIndexerConsumer.Queue.CREATE) {
            upsertContact(book, "failure", vCard("failure-uid", "Original", "original@external.example"));
            AWAIT.untilAsserted(() -> assertThat(contactsOf(book)).hasSize(1));
        }
        if (queue == ContactIndexerConsumer.Queue.DELETE) {
            doReturn(Mono.error(new IllegalStateException("Simulated deletion failure"))).when(service).delete(any());
            deleteContact(book, "failure");
        } else {
            doReturn(Mono.error(new IllegalStateException("Simulated indexing failure"))).when(service).index(any(), any(), any());
            upsertContact(book, "failure", vCard("failure-uid", "Failure", "failure@external.example"));
        }
        AWAIT.untilAsserted(() -> assertThat(deadLetterCount(queue)).isEqualTo(1));
        reset(service);
        upsertContact(book, "recovery", vCard("recovery-uid", "Recovery", "recovery@external.example"));
        AWAIT.untilAsserted(() -> assertThat(contactsOf(book)).contains(document(book, "recovery", "Recovery", "recovery@external.example")));
    }

    @Test
    void restartShouldResumeConsuming() {
        consumer.restart();
        AddressBookURL book = addressBook("contacts");
        upsertContact(book, "restart", vCard("contact-uid", "Restart", "restart@external.example"));
        AWAIT.untilAsserted(() -> assertThat(contactsOf(book)).containsExactly(document(book, "restart", "Restart", "restart@external.example")));
    }

    private AddressBookURL createAddressBook(String kind) {
        return switch (kind) {
            case "dab" -> {
                cardDavClient.createDomainAddressBook(domain.id()).block();
                yield new AddressBookURL(domain.id(), kind);
            }
            case "domain-members" -> {
                cardDavClient.createDomainMembersAddressBook(domain.id()).block();
                yield new AddressBookURL(domain.id(), kind);
            }
            case "team" -> {
                teamBook = teamAddressBookService.create(domain.domain(), "Team contacts", Optional.empty()).block();
                yield teamBook.addressBookURL();
            }
            case "custom" -> {
                cardDavClient.createUserAddressBook(user.username(), user.id(), kind, "Custom contacts").block();
                yield addressBook(kind);
            }
            default -> addressBook(kind);
        };
    }

    private void upsertContact(AddressBookURL book, String resourceName, String card) {
        String encodedResourceName = UrlEscapers.urlPathSegmentEscaper().escape(resourceName);
        byte[] payload = card.getBytes(StandardCharsets.UTF_8);
        if (book.baseId().equals(user.id())) {
            cardDavClient.upsertContact(user.username(), book, encodedResourceName, payload).block(Duration.ofSeconds(30));
        } else {
            cardDavClient.upsertDomainContact(domain.id(), book, encodedResourceName, payload).block(Duration.ofSeconds(30));
        }
    }

    private void deleteContact(AddressBookURL book, String resourceName) {
        String encodedResourceName = UrlEscapers.urlPathSegmentEscaper().escape(resourceName);
        if (book.baseId().equals(user.id())) {
            cardDavClient.deleteContact(user.username(), book, encodedResourceName).block(Duration.ofSeconds(30));
        } else {
            cardDavClient.deleteDomainContact(domain.id(), book.vcardUri(encodedResourceName)).block(Duration.ofSeconds(30));
        }
    }

    private AddressBookURL addressBook(String name) {
        return new AddressBookURL(user.id(), name);
    }

    private AddressBookContactCollection collection(AddressBookURL book) {
        return new AddressBookContactCollection(domain.id(), book);
    }

    private List<ContactAutocompleteDocument> contactsOf(AddressBookURL book) {
        return service.list(collection(book)).collectList().block();
    }

    private ContactAutocompleteDocument document(AddressBookURL book, String resourceName, String name, String... emails) {
        return new ContactAutocompleteDocument(collection(book), new ContactId(resourceName + ".vcf"), Optional.of(name),
            Arrays.stream(emails).map(Throwing.function(MailAddress::new)).collect(Collectors.toSet()), Set.of(), Set.of());
    }

    private static String vCard(String uid, String name, String... emails) {
        return "BEGIN:VCARD\r\nVERSION:3.0\r\nUID:" + uid + "\r\nFN:" + name + "\r\n"
            + Arrays.stream(emails).map(email -> "EMAIL:" + email + "\r\n").collect(Collectors.joining())
            + "END:VCARD\r\n";
    }

    private static String withIdentifiers(String card, String phone, String matrix) {
        return card.replace("END:VCARD", "TEL:" + phone + "\r\nSOCIALPROFILE;SERVICE-TYPE=matrix;VALUE=text:" + matrix + "\r\nEND:VCARD");
    }

    private static long deadLetterCount(ContactIndexerConsumer.Queue queue) throws IOException {
        return channel.messageCount(queue.deadLetter());
    }

    private byte[] awaitPublished(ContactIndexerConsumer.Queue queue, Predicate<ContactIndexingMessage> matches) {
        AtomicReference<byte[]> body = new AtomicReference<>();
        AWAIT.until(() -> {
            GetResponse response = channel.basicGet(publishedMessages.get(queue), true);
            if (response == null || !matches.test(ContactIndexingMessage.deserialize(response.getBody()))) {
                return false;
            }
            body.set(response.getBody());
            return true;
        });
        return body.get();
    }
}
