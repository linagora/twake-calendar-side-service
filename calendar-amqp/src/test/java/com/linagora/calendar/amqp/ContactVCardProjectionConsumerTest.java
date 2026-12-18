/********************************************************************
 *  As a subpart of Twake Mail, this file is edited by Linagora.    *
 *                                                                  *
 *  This file is subject to the Affero Gnu Public License           *
 *  version 3.                                                      *
 ********************************************************************/

package com.linagora.calendar.amqp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.util.Optional;
import java.util.Set;

import org.apache.james.backends.rabbitmq.QueueArguments;
import org.apache.james.backends.rabbitmq.ReactorRabbitMQChannelPool;
import org.apache.james.core.Domain;
import org.apache.james.core.MailAddress;
import org.apache.james.metrics.tests.RecordingMetricFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.MemoryOpenPaaSDomainDAO;
import com.linagora.calendar.storage.MemoryOpenPaaSUserDAO;
import com.linagora.calendar.storage.MemoryTeamAddressBookRepository;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteDocument;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection.AddressBookContactCollection;
import com.linagora.calendar.storage.contactautocomplete.ContactId;
import com.linagora.calendar.storage.contactautocomplete.MemoryContactAutocompleteService;

class ContactVCardProjectionConsumerTest {
    private static final ContactId CONTACT_ID = new ContactId("contact.vcf");

    private MemoryContactAutocompleteService service;
    private ContactIndexerConsumer consumer;
    private AddressBookURL book;
    private AddressBookContactCollection collection;

    @BeforeEach
    void setUp() {
        MemoryOpenPaaSDomainDAO domains = new MemoryOpenPaaSDomainDAO();
        OpenPaaSId domainId = domains.add(Domain.of("owner.example")).block().id();
        book = new AddressBookURL(domainId, "dab");
        collection = new AddressBookContactCollection(domainId, book);
        service = new MemoryContactAutocompleteService();
        ContactCollectionResolver resolver = new ContactCollectionResolver(
            new MemoryOpenPaaSUserDAO(), domains, new MemoryTeamAddressBookRepository());
        consumer = new ContactIndexerConsumer(mock(ReactorRabbitMQChannelPool.class), service, resolver,
            QueueArguments.Builder::new, new RecordingMetricFactory());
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
