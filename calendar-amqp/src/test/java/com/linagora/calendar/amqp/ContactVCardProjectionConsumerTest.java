/********************************************************************
 *  As a subpart of Twake Mail, this file is edited by Linagora.    *
 *                                                                  *
 *  This file is subject to the Affero Gnu Public License           *
 *  version 3.                                                      *
 ********************************************************************/

package com.linagora.calendar.amqp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.apache.james.backends.rabbitmq.QueueArguments;
import org.apache.james.backends.rabbitmq.ReactorRabbitMQChannelPool;
import org.apache.james.core.Domain;
import org.apache.james.core.MailAddress;
import org.apache.james.metrics.tests.RecordingMetricFactory;
import org.slf4j.LoggerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

import com.linagora.calendar.dav.ContactCollectionResolver;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.MemoryOpenPaaSDomainDAO;
import com.linagora.calendar.storage.MemoryOpenPaaSUserDAO;
import com.linagora.calendar.storage.MemoryTeamAddressBookRepository;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteDocument;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteIdentifierLimiter;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection.AddressBookContactCollection;
import com.linagora.calendar.storage.contactautocomplete.ContactId;
import com.linagora.calendar.storage.contactautocomplete.MemoryContactAutocompleteService;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class ContactVCardProjectionConsumerTest {
    private static final ContactId CONTACT_ID = new ContactId("contact.vcf");

    private MemoryContactAutocompleteService service;
    private ContactIndexerConsumer consumer;
    private ContactCollectionResolver resolver;
    private AddressBookURL book;
    private AddressBookContactCollection collection;

    @BeforeEach
    void setUp() {
        MemoryOpenPaaSDomainDAO domains = new MemoryOpenPaaSDomainDAO();
        OpenPaaSId domainId = domains.add(Domain.of("owner.example")).block().id();
        book = new AddressBookURL(domainId, "dab");
        collection = new AddressBookContactCollection(domainId, book);
        service = new MemoryContactAutocompleteService();
        resolver = new ContactCollectionResolver(
            new MemoryOpenPaaSUserDAO(), domains, new MemoryTeamAddressBookRepository());
        consumer = new ContactIndexerConsumer(mock(ReactorRabbitMQChannelPool.class), service, resolver,
            new ContactAutocompleteIdentifierLimiter(), QueueArguments.Builder::new, new RecordingMetricFactory());
    }

    @ParameterizedTest
    @ValueSource(strings = {"resource-id", "contact.data", "contact.VCF"})
    void shouldPreserveResourceNameAcrossCreateUpdateAndDelete(String filename) throws Exception {
        ContactId id = new ContactId(filename);
        String original = card("Original", "old@example.com", "TEL:+331");
        String updated = card("Updated", "new@example.com", "TEL:+332");
        ContactIndexingMessage createdMessage = new ContactIndexingMessage(book, id, Optional.of(original), Optional.empty(),
            Optional.empty(), Optional.of(1L), Optional.empty());
        ContactIndexingMessage updatedMessage = new ContactIndexingMessage(book, id, Optional.of(updated), Optional.of(original),
            Optional.empty(), Optional.of(2L), Optional.empty());

        consumer.handle(createdMessage, ContactIndexerConsumer.Queue.CREATE).block();
        assertThat(service.get(collection, id).block())
            .isEqualTo(new ContactAutocompleteDocument(collection, id, Optional.of("Original"),
                Set.of(new MailAddress("old@example.com")), Set.of("+331"), Set.of()));

        consumer.handle(updatedMessage, ContactIndexerConsumer.Queue.UPDATE).block();
        assertThat(service.get(collection, id).block())
            .isEqualTo(new ContactAutocompleteDocument(collection, id, Optional.of("Updated"),
                Set.of(new MailAddress("new@example.com")), Set.of("+332"), Set.of()));

        consumer.handle(updatedMessage, ContactIndexerConsumer.Queue.DELETE).block();
        assertThat(service.get(collection, id).block()).isNull();
    }

    @Test
    void shouldApplyCreateUpdateAndDeleteWithNonTelTelephoneUris() throws Exception {
        String original = card("Original", "old@example.com", "TEL;VALUE=uri:sip:old@example.com");
        String updated = card("Updated", "new@example.com", "TEL;VALUE=uri:sips:new@example.com");

        apply(ContactIndexerConsumer.Queue.CREATE, original, Optional.empty(), 1L);
        assertThat(service.get(collection, CONTACT_ID).block())
            .isEqualTo(document("Original", "old@example.com", Set.of("sip:old@example.com"), Set.of()));

        apply(ContactIndexerConsumer.Queue.UPDATE, updated, Optional.of(original), 2L);
        assertThat(service.get(collection, CONTACT_ID).block())
            .isEqualTo(document("Updated", "new@example.com", Set.of("sips:new@example.com"), Set.of()));

        apply(ContactIndexerConsumer.Queue.DELETE, updated, Optional.empty(), 3L);
        assertThat(service.get(collection, CONTACT_ID).block()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"#", "?"})
    void shouldApplyCreateUpdateAndDeleteWithRawMatrixUriDelimiters(String delimiter) throws Exception {
        String oldMxid = "@old" + delimiter + "work:matrix.example";
        String newMxid = "@new" + delimiter + "work:matrix.example";
        String original = card("Original", "old@example.com", "SOCIALPROFILE;SERVICE-TYPE=matrix;VALUE=text:" + oldMxid);
        String updated = card("Updated", "new@example.com", "SOCIALPROFILE;SERVICE-TYPE=matrix;VALUE=text:" + newMxid);

        apply(ContactIndexerConsumer.Queue.CREATE, original, Optional.empty(), 1L);
        assertThat(service.get(collection, CONTACT_ID).block())
            .isEqualTo(document("Original", "old@example.com", Set.of(), Set.of(oldMxid)));

        apply(ContactIndexerConsumer.Queue.UPDATE, updated, Optional.of(original), 2L);
        assertThat(service.get(collection, CONTACT_ID).block())
            .isEqualTo(document("Updated", "new@example.com", Set.of(), Set.of(newMxid)));

        apply(ContactIndexerConsumer.Queue.DELETE, updated, Optional.empty(), 3L);
        assertThat(service.get(collection, CONTACT_ID).block()).isNull();
    }

    @Test
    void shouldApplyCreateUpdateAndDeleteWithEscapedMatrixText() throws Exception {
        String original = card("Original", "old@example.com", "SOCIALPROFILE;SERVICE-TYPE=matrix;VALUE=text:@old\\;work:matrix.example");
        String updated = card("Updated", "new@example.com", "SOCIALPROFILE;SERVICE-TYPE=matrix;VALUE=text:@new\\;work:matrix.example");

        apply(ContactIndexerConsumer.Queue.CREATE, original, Optional.empty(), 1L);
        assertThat(service.get(collection, CONTACT_ID).block())
            .isEqualTo(document("Original", "old@example.com", Set.of(), Set.of("@old;work:matrix.example")));

        apply(ContactIndexerConsumer.Queue.UPDATE, updated, Optional.of(original), 2L);
        assertThat(service.get(collection, CONTACT_ID).block())
            .isEqualTo(document("Updated", "new@example.com", Set.of(), Set.of("@new;work:matrix.example")));

        apply(ContactIndexerConsumer.Queue.DELETE, updated, Optional.empty(), 3L);
        assertThat(service.get(collection, CONTACT_ID).block()).isNull();
    }

    @ParameterizedTest
    @ValueSource(ints = {49, 50, 51})
    void shouldIndexAtMostTheFirst50EmailsByDefault(int identifierCount) {
        apply(ContactIndexerConsumer.Queue.CREATE, cardWithEmails(identifierCount), Optional.empty(), 1L);

        assertThat(service.get(collection, CONTACT_ID).block().emails())
            .extracting(MailAddress::asString)
            .containsExactlyElementsOf(IntStream.range(0, Math.min(identifierCount, 50))
                .mapToObj(index -> "person" + index + "@example.com").toList());
    }

    @Test
    void shouldShareTheConfiguredBudgetAcrossEmailsPhonesAndMatrixIds() throws Exception {
        useIdentifierLimit(5);
        String current = card("Many", "first@example.com", "N:Family;Given;;;\r\nEMAIL:second@example.com\r\n"
            + "TEL:+331\r\nTEL:+332\r\nIMPP:matrix:u/first:example.com\r\nIMPP:matrix:u/second:example.com");

        apply(ContactIndexerConsumer.Queue.CREATE, current, Optional.empty(), 1L);

        assertThat(service.get(collection, CONTACT_ID).block())
            .isEqualTo(new ContactAutocompleteDocument(collection, CONTACT_ID, Optional.of("Many"),
                Optional.of("Given"), Optional.of("Family"),
                Set.of(new MailAddress("first@example.com"), new MailAddress("second@example.com")),
                Set.of("+331", "+332"), Set.of("@first:example.com")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"TEL:+331\r\nTEL:+332", "IMPP:matrix:u/first:example.com\r\nIMPP:matrix:u/second:example.com"})
    void shouldLimitPhoneOrMatrixOnlyContacts(String properties) {
        useIdentifierLimit(1);
        String current = "BEGIN:VCARD\r\nVERSION:4.0\r\nFN:Many\r\n" + properties + "\r\nEND:VCARD\r\n";

        apply(ContactIndexerConsumer.Queue.CREATE, current, Optional.empty(), 1L);

        ContactAutocompleteDocument stored = service.get(collection, CONTACT_ID).block();
        assertThat(stored.phones().size() + stored.matrixIds().size()).isEqualTo(1);
        assertThat(stored.phones()).isSubsetOf(Set.of("+331"));
        assertThat(stored.matrixIds()).isSubsetOf(Set.of("@first:example.com"));
    }

    @Test
    void shouldCountOnlyValidDeduplicatedIdentifiersAgainstTheLimit() throws Exception {
        useIdentifierLimit(2);
        String current = card("Many", "first@example.com", "EMAIL:FIRST@example.com\r\nEMAIL:not-an-email\r\n"
            + "EMAIL:second@example.com\r\nEMAIL:third@example.com");

        apply(ContactIndexerConsumer.Queue.CREATE, current, Optional.empty(), 1L);

        assertThat(service.get(collection, CONTACT_ID).block().emails())
            .containsExactly(new MailAddress("first@example.com"), new MailAddress("second@example.com"));
    }

    @Test
    void shouldCleanLegacyIdentifiersWhenUpdatingAboveBelowAndAboveALoweredLimit() {
        String many = cardWithEmails(6);
        useIdentifierLimit(6);
        apply(ContactIndexerConsumer.Queue.CREATE, many, Optional.empty(), 1L);
        assertThat(service.get(collection, CONTACT_ID).block().emails()).hasSize(6);
        useIdentifierLimit(3);

        // The last three identifiers still exist in current, but must now be removed from storage.
        apply(ContactIndexerConsumer.Queue.UPDATE, many, Optional.of(many), 2L);
        assertThat(service.get(collection, CONTACT_ID).block().emails())
            .extracting(MailAddress::asString)
            .containsExactly("person0@example.com", "person1@example.com", "person2@example.com");

        String few = cardWithEmails(2);
        apply(ContactIndexerConsumer.Queue.UPDATE, few, Optional.of(many), 3L);
        assertThat(service.get(collection, CONTACT_ID).block().emails())
            .extracting(MailAddress::asString)
            .containsExactly("person0@example.com", "person1@example.com");

        apply(ContactIndexerConsumer.Queue.UPDATE, many, Optional.of(few), 4L);
        assertThat(service.get(collection, CONTACT_ID).block().emails())
            .extracting(MailAddress::asString)
            .containsExactly("person0@example.com", "person1@example.com", "person2@example.com");
    }

    @Test
    void shouldDeleteAllIdentifierTypesIndexedBeforeTheLimitWasLowered() {
        String current = card("Many", "first@example.com", "EMAIL:second@example.com\r\nTEL:+331\r\nTEL:+332\r\n"
            + "IMPP:matrix:u/first:example.com\r\nIMPP:matrix:u/second:example.com");
        apply(ContactIndexerConsumer.Queue.CREATE, current, Optional.empty(), 1L);
        ContactAutocompleteDocument stored = service.get(collection, CONTACT_ID).block();
        assertThat(stored.emails()).hasSize(2);
        assertThat(stored.phones()).hasSize(2);
        assertThat(stored.matrixIds()).hasSize(2);
        useIdentifierLimit(1);

        apply(ContactIndexerConsumer.Queue.DELETE, current, Optional.empty(), 2L);

        assertThat(service.get(collection, CONTACT_ID).block()).isNull();
    }

    @Test
    void shouldWarnOncePerTruncatedCurrentCardButNotForPreviousOrDeletedCards() {
        useIdentifierLimit(2);
        Logger logger = (Logger) LoggerFactory.getLogger(ContactAutocompleteIdentifierLimiter.class);
        Level previousLevel = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.WARN);
        try {
            String many = cardWithEmails(6);
            String few = cardWithEmails(1);
            apply(ContactIndexerConsumer.Queue.CREATE, many, Optional.empty(), 1L);
            assertThat(appender.list).filteredOn(event -> event.getLevel() == Level.WARN).hasSize(1);

            apply(ContactIndexerConsumer.Queue.UPDATE, few, Optional.of(many), 2L);
            assertThat(appender.list).filteredOn(event -> event.getLevel() == Level.WARN).hasSize(1);

            apply(ContactIndexerConsumer.Queue.UPDATE, many, Optional.of(few), 3L);
            apply(ContactIndexerConsumer.Queue.DELETE, many, Optional.empty(), 4L);
            assertThat(appender.list).filteredOn(event -> event.getLevel() == Level.WARN).hasSize(2);
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(previousLevel);
            appender.stop();
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void shouldRejectNonpositiveIdentifierLimits(int limit) {
        assertThatThrownBy(() -> useIdentifierLimit(limit))
            .isInstanceOf(IllegalArgumentException.class);
    }

    private void useIdentifierLimit(int limit) {
        String property = "tcalendar.contact.autocomplete.max.indexed.identifiers";
        String previous = System.setProperty(property, Integer.toString(limit));
        try {
            consumer = new ContactIndexerConsumer(mock(ReactorRabbitMQChannelPool.class), service, resolver,
                new ContactAutocompleteIdentifierLimiter(), QueueArguments.Builder::new, new RecordingMetricFactory());
        } finally {
            if (previous == null) {
                System.clearProperty(property);
            } else {
                System.setProperty(property, previous);
            }
        }
    }

    private static String cardWithEmails(int count) {
        return card("Many", "person0@example.com", IntStream.range(1, count)
            .mapToObj(index -> "EMAIL:person" + index + "@example.com")
            .collect(Collectors.joining("\r\n")));
    }

    private void apply(ContactIndexerConsumer.Queue queue, String current, Optional<String> previous, long token) {
        ContactIndexingMessage message = new ContactIndexingMessage(book, CONTACT_ID, Optional.of(current), previous,
            Optional.empty(), Optional.of(token), Optional.empty());
        consumer.handle(message, queue).block();
    }

    private ContactAutocompleteDocument document(String name, String email, Set<String> phones, Set<String> matrixIds) throws Exception {
        return new ContactAutocompleteDocument(collection, CONTACT_ID, Optional.of(name), Set.of(new MailAddress(email)), phones, matrixIds);
    }

    private static String card(String name, String email, String property) {
        return "BEGIN:VCARD\r\nVERSION:4.0\r\nFN:" + name + "\r\nEMAIL:" + email + "\r\n" + property + "\r\nEND:VCARD\r\n";
    }
}
