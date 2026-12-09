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

package com.linagora.calendar.amqp;

import static com.rabbitmq.client.MessageProperties.PERSISTENT_TEXT_PLAIN;
import static org.apache.james.backends.rabbitmq.Constants.EMPTY_ROUTING_KEY;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.apache.james.backends.rabbitmq.QueueArguments;
import org.apache.james.backends.rabbitmq.RabbitMQConfiguration;
import org.apache.james.backends.rabbitmq.RabbitMQConnectionFactory;
import org.apache.james.backends.rabbitmq.RabbitMQExtension;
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
import org.junit.jupiter.params.provider.ValueSource;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.fge.lambdas.Throwing;
import com.google.common.collect.ImmutableMap;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.contactsearch.ContactSearchDocument;
import com.linagora.calendar.storage.contactsearch.ContactSearchQuery;
import com.linagora.calendar.storage.contactsearch.ContactSearchService;
import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;

/**
 * Behaviour of {@link ContactIndexerConsumer} over a real RabbitMQ, shared by every {@link ContactSearchService}
 * backend. Each test awaits the effect of a message before publishing the next one: the consumer gives no
 * ordering guarantee.
 */
abstract class ContactIndexerConsumerContract {

    static final ConditionFactory AWAIT = Awaitility.with()
        .pollInterval(Duration.ofMillis(100))
        .await()
        .atMost(30, TimeUnit.SECONDS);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final Duration NO_EFFECT_OBSERVATION = Duration.ofSeconds(2);

    @RegisterExtension
    static RabbitMQExtension rabbitMQExtension = RabbitMQExtension.singletonRabbitMQ()
        .isolationPolicy(RabbitMQExtension.IsolationPolicy.WEAK);

    private static ReactorRabbitMQChannelPool channelPool;
    private static SimpleConnectionPool connectionPool;
    static Channel channel;

    private ContactIndexerConsumer consumer;
    private ContactSearchService contactSearchService;
    private OpenPaaSId baseId;

    @BeforeAll
    static void setUpRabbitMQ() throws Exception {
        RabbitMQConfiguration configuration = rabbitMQExtension.getRabbitMQ().getConfiguration();
        connectionPool = new SimpleConnectionPool(new RabbitMQConnectionFactory(configuration),
            SimpleConnectionPool.Configuration.builder().retries(2).initialDelay(Duration.ofMillis(5)));
        channelPool = new ReactorRabbitMQChannelPool(connectionPool.getResilientConnection(),
            ReactorRabbitMQChannelPool.Configuration.builder().retries(2).maxBorrowDelay(Duration.ofMillis(250)).maxChannel(10),
            new RecordingMetricFactory(), new NoopGaugeRegistry());
        channelPool.start();
        Connection connection = connectionPool.getResilientConnection().block();
        channel = connection.createChannel();
    }

    @AfterAll
    static void tearDownRabbitMQ() {
        channelPool.close();
        connectionPool.close();
    }

    /**
     * To be called by the {@code @BeforeEach} of each implementation, once its search service is ready.
     */
    void startConsumer(ContactSearchService contactSearchService) throws IOException {
        this.contactSearchService = contactSearchService;
        this.baseId = new OpenPaaSId(UUID.randomUUID().toString());
        consumer = new ContactIndexerConsumer(channelPool, contactSearchService, QueueArguments.Builder::new, new RecordingMetricFactory());
        consumer.init();
        Arrays.stream(ContactIndexerConsumer.Queue.values())
            .forEach(Throwing.consumer(queue -> channel.queuePurge(queue.deadLetter())));
    }

    @AfterEach
    void stopConsumer() {
        consumer.close();
    }

    @Test
    void shouldApplySequentialCreateUpdateAndDelete() throws Exception {
        AddressBookURL contacts = addressBook("contacts");

        publish(ContactIndexerConsumer.Queue.CREATE, message(contacts, "alice.vcf", vCard("alice-uid", "Alice", "alice@domain.tld")));
        AWAIT.untilAsserted(() -> assertThat(contactsOf(contacts))
            .containsExactly(document(contacts, "alice.vcf", "Alice", "alice@domain.tld")));

        publish(ContactIndexerConsumer.Queue.UPDATE, message(contacts, "alice.vcf", vCard("alice-uid", "Alice Cooper", "alice@domain.tld")));
        AWAIT.untilAsserted(() -> assertThat(contactsOf(contacts))
            .containsExactly(document(contacts, "alice.vcf", "Alice Cooper", "alice@domain.tld")));

        publish(ContactIndexerConsumer.Queue.DELETE, message(contacts, "alice.vcf", vCard("alice-uid", "Alice Cooper", "alice@domain.tld")));
        AWAIT.untilAsserted(() -> assertThat(contactsOf(contacts)).isEmpty());
    }

    @Test
    void updateShouldReplaceTheWholeContactIncludingRemovedEmails() throws Exception {
        AddressBookURL contacts = addressBook("contacts");

        publish(ContactIndexerConsumer.Queue.CREATE, message(contacts, "bob.vcf", vCard("bob-uid", "Bob", "bob@domain.tld", "bob@other.tld")));
        AWAIT.untilAsserted(() -> assertThat(contactsOf(contacts))
            .containsExactly(document(contacts, "bob.vcf", "Bob", "bob@domain.tld", "bob@other.tld")));

        publish(ContactIndexerConsumer.Queue.UPDATE, message(contacts, "bob.vcf", vCard("bob-uid", "Bob", "bob@domain.tld")));
        AWAIT.untilAsserted(() -> assertThat(contactsOf(contacts))
            .containsExactly(document(contacts, "bob.vcf", "Bob", "bob@domain.tld")));

        assertThat(search("other.tld", contacts)).isEmpty();
    }

    @Test
    void updateShouldIndexAContactNotIndexedYet() throws Exception {
        AddressBookURL contacts = addressBook("contacts");

        publish(ContactIndexerConsumer.Queue.UPDATE, message(contacts, "carol.vcf", vCard("carol-uid", "Carol", "carol@domain.tld")));

        AWAIT.untilAsserted(() -> assertThat(contactsOf(contacts))
            .containsExactly(document(contacts, "carol.vcf", "Carol", "carol@domain.tld")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"contacts", "collected", "dab", "domain-members"})
    void shouldIndexContactsOfPersonalAndDomainAddressBooks(String addressBookId) throws Exception {
        AddressBookURL addressBook = addressBook(addressBookId);

        publish(ContactIndexerConsumer.Queue.CREATE, message(addressBook, "dave.vcf", vCard("dave-uid", "Dave", "dave@domain.tld")));

        AWAIT.untilAsserted(() -> assertThat(search("dave", addressBook))
            .containsExactly(document(addressBook, "dave.vcf", "Dave", "dave@domain.tld")));
    }

    @Test
    void shouldIdentifyTheContactByItsFileNameRatherThanItsUid() throws Exception {
        AddressBookURL contacts = addressBook("contacts");

        publish(ContactIndexerConsumer.Queue.CREATE, message(contacts, "file-name.vcf", vCard("another-uid", "Erin", "erin@domain.tld")));
        AWAIT.untilAsserted(() -> assertThat(contactsOf(contacts))
            .containsExactly(document(contacts, "file-name.vcf", "Erin", "erin@domain.tld")));

        publish(ContactIndexerConsumer.Queue.DELETE, pathOnlyMessage(contacts, "file-name.vcf"));
        AWAIT.untilAsserted(() -> assertThat(contactsOf(contacts)).isEmpty());
    }

    @Test
    void contactsOfDifferentBooksShouldStayIsolated() throws Exception {
        AddressBookURL contacts = addressBook("contacts");
        AddressBookURL dab = new AddressBookURL(new OpenPaaSId(UUID.randomUUID().toString()), "dab");

        publish(ContactIndexerConsumer.Queue.CREATE, message(contacts, "same.vcf", vCard("same-uid", "Frank", "frank@domain.tld")));
        publish(ContactIndexerConsumer.Queue.CREATE, message(dab, "same.vcf", vCard("same-uid", "Frank Domain", "frank@domain.tld")));
        AWAIT.untilAsserted(() -> assertThat(search("frank", contacts, dab)).hasSize(2));

        publish(ContactIndexerConsumer.Queue.UPDATE, message(dab, "same.vcf", vCard("same-uid", "Frank Domain", "frank.domain@domain.tld")));
        AWAIT.untilAsserted(() -> assertThat(contactsOf(dab))
            .containsExactly(document(dab, "same.vcf", "Frank Domain", "frank.domain@domain.tld")));

        publish(ContactIndexerConsumer.Queue.DELETE, pathOnlyMessage(dab, "same.vcf"));
        AWAIT.untilAsserted(() -> assertThat(contactsOf(dab)).isEmpty());

        assertThat(contactsOf(contacts))
            .containsExactly(document(contacts, "same.vcf", "Frank", "frank@domain.tld"));
    }

    @Test
    void deleteShouldNotRequireCardData() throws Exception {
        AddressBookURL contacts = addressBook("contacts");
        publish(ContactIndexerConsumer.Queue.CREATE, message(contacts, "grace.vcf", vCard("grace-uid", "Grace", "grace@domain.tld")));
        AWAIT.untilAsserted(() -> assertThat(contactsOf(contacts)).hasSize(1));

        publish(ContactIndexerConsumer.Queue.DELETE, pathOnlyMessage(contacts, "grace.vcf"));

        AWAIT.untilAsserted(() -> assertThat(contactsOf(contacts)).isEmpty());
    }

    @Test
    void deleteOfAnUnknownContactShouldBeAcknowledged() throws Exception {
        AddressBookURL contacts = addressBook("contacts");

        publish(ContactIndexerConsumer.Queue.DELETE, pathOnlyMessage(contacts, "unknown.vcf"));

        AWAIT.during(NO_EFFECT_OBSERVATION).untilAsserted(() -> assertThat(deadLetterCount(ContactIndexerConsumer.Queue.DELETE)).isZero());
    }

    @Test
    void shouldAcceptSyncTokenAndEtagMetadata() throws Exception {
        AddressBookURL contacts = addressBook("contacts");
        Map<String, Object> payload = ImmutableMap.<String, Object>builder()
            .putAll(message(contacts, "heidi.vcf", vCard("heidi-uid", "Heidi", "heidi@domain.tld")))
            .put("syncToken", 42)
            .put("etag", "\"0123456789abcdef\"")
            .build();

        publish(ContactIndexerConsumer.Queue.CREATE, payload);

        AWAIT.untilAsserted(() -> assertThat(contactsOf(contacts))
            .containsExactly(document(contacts, "heidi.vcf", "Heidi", "heidi@domain.tld")));
    }

    @Test
    void mirrorCreationShouldBeIgnored() throws Exception {
        AddressBookURL source = addressBook("contacts");
        AddressBookURL subscriber = new AddressBookURL(new OpenPaaSId(UUID.randomUUID().toString()), "subscription");

        publish(ContactIndexerConsumer.Queue.CREATE, mirrorMessage(subscriber, source, "ivan.vcf", vCard("ivan-uid", "Ivan", "ivan@domain.tld")));

        AWAIT.during(NO_EFFECT_OBSERVATION).untilAsserted(() -> assertThat(contactsOf(subscriber, source)).isEmpty());
    }

    @Test
    void mirrorDeletionShouldBeIgnored() throws Exception {
        AddressBookURL subscriber = addressBook("subscription");
        AddressBookURL source = new AddressBookURL(new OpenPaaSId(UUID.randomUUID().toString()), "contacts");
        publish(ContactIndexerConsumer.Queue.CREATE, message(subscriber, "judy.vcf", vCard("judy-uid", "Judy", "judy@domain.tld")));
        AWAIT.untilAsserted(() -> assertThat(contactsOf(subscriber)).hasSize(1));

        publish(ContactIndexerConsumer.Queue.DELETE, mirrorMessage(subscriber, source, "judy.vcf", vCard("judy-uid", "Judy", "judy@domain.tld")));

        AWAIT.during(NO_EFFECT_OBSERVATION).untilAsserted(() -> assertThat(contactsOf(subscriber)).hasSize(1));
    }

    AddressBookURL addressBook(String addressBookId) {
        return new AddressBookURL(baseId, addressBookId);
    }

    List<ContactSearchDocument> contactsOf(AddressBookURL... addressBooks) {
        return search("", addressBooks);
    }

    List<ContactSearchDocument> search(String text, AddressBookURL... addressBooks) {
        return contactSearchService.search(new ContactSearchQuery(text, Set.of(addressBooks), ContactSearchQuery.MAX_LIMIT))
            .collectList()
            .block();
    }

    static ContactSearchDocument document(AddressBookURL addressBook, String contactId, String displayName, String... emails) {
        return new ContactSearchDocument(addressBook, contactId, Optional.of(displayName),
            Arrays.stream(emails).map(Throwing.function(MailAddress::new)).collect(Collectors.toSet()));
    }

    static String vCard(String uid, String displayName, String... emails) {
        String emailLines = Arrays.stream(emails)
            .map(email -> "EMAIL;TYPE=Work:" + email + "\r\n")
            .collect(Collectors.joining());
        return "BEGIN:VCARD\r\n"
            + "VERSION:3.0\r\n"
            + "UID:" + uid + "\r\n"
            + "FN:" + displayName + "\r\n"
            + emailLines
            + "END:VCARD\r\n";
    }

    static Map<String, Object> message(AddressBookURL addressBook, String contactId, String cardData) {
        return Map.of(
            "path", contactPath(addressBook, contactId),
            "owner", "principals/users/" + addressBook.baseId().value(),
            "carddata", cardData);
    }

    static Map<String, Object> pathOnlyMessage(AddressBookURL addressBook, String contactId) {
        return Map.of("path", contactPath(addressBook, contactId));
    }

    static Map<String, Object> mirrorMessage(AddressBookURL subscriber, AddressBookURL source, String contactId, String cardData) {
        return Map.of(
            "path", contactPath(subscriber, contactId),
            "sourcePath", contactPath(source, contactId),
            "owner", "principals/users/" + source.baseId().value(),
            "carddata", cardData);
    }

    private static String contactPath(AddressBookURL addressBook, String contactId) {
        return "addressbooks/" + addressBook.baseId().value() + "/" + addressBook.addressBookId() + "/" + contactId;
    }

    static void publish(ContactIndexerConsumer.Queue queue, Map<String, Object> payload) throws IOException {
        publish(queue, OBJECT_MAPPER.writeValueAsString(payload));
    }

    static void publish(ContactIndexerConsumer.Queue queue, String payload) throws IOException {
        AMQP.BasicProperties properties = new AMQP.BasicProperties.Builder()
            .deliveryMode(PERSISTENT_TEXT_PLAIN.getDeliveryMode())
            .priority(PERSISTENT_TEXT_PLAIN.getPriority())
            .contentType(PERSISTENT_TEXT_PLAIN.getContentType())
            .build();
        channel.basicPublish(queue.exchangeName(), EMPTY_ROUTING_KEY, properties, payload.getBytes(StandardCharsets.UTF_8));
    }

    static long deadLetterCount(ContactIndexerConsumer.Queue queue) throws IOException {
        return channel.messageCount(queue.deadLetter());
    }
}
