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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import org.apache.james.backends.rabbitmq.QueueArguments;
import org.apache.james.backends.rabbitmq.ReactorRabbitMQChannelPool;
import org.apache.james.core.Domain;
import org.apache.james.core.MailAddress;
import org.apache.james.core.Username;
import org.apache.james.metrics.tests.RecordingMetricFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import com.linagora.calendar.dav.ContactCollectionResolver;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.MemoryOpenPaaSDomainDAO;
import com.linagora.calendar.storage.MemoryOpenPaaSUserDAO;
import com.linagora.calendar.storage.MemoryTeamAddressBookRepository;
import com.linagora.calendar.storage.MemoryTombstoneRepository;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteDocument;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteIdentifierLimiter;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteService;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection.AddressBookContactCollection;
import com.linagora.calendar.storage.contactautocomplete.ContactId;
import com.linagora.calendar.storage.contactautocomplete.MemoryContactAutocompleteService;

import reactor.core.publisher.Mono;

class ContactIndexerConsumerTest {
    private static final ContactId CONTACT_ID = new ContactId("resource-file.vcf");
    private static final AddressBookURL UNKNOWN_BOOK = new AddressBookURL(new OpenPaaSId("unknown-owner"), "contacts");
    private static final String CURRENT_CARD = card("Current", "current@external.example", "+332", "@current:matrix.example");
    private static final String PREVIOUS_CARD = card("Previous", "previous@external.example", "+331", "@previous:matrix.example");
    private static final String MALFORMED_CARD = "BEGIN:VCARD\r\nVERSION:3.0\r\nFN:Malformed\r\n"
        + "TEL;VALUE=uri:not-a-tel-uri\r\nEND:VCARD\r\n";

    private ContactAutocompleteService service;
    private ReactorRabbitMQChannelPool channelPool;
    private ContactCollectionResolver resolver;
    private final MemoryOpenPaaSUserDAO users = new MemoryOpenPaaSUserDAO();
    private MemoryTeamAddressBookRepository teams;
    private AddressBookURL addressBook;
    private AddressBookContactCollection collection;
    private ContactIndexerConsumer testee;

    @BeforeEach
    void setUp() {
        MemoryOpenPaaSDomainDAO domains = new MemoryOpenPaaSDomainDAO();
        OpenPaaSId domainId = domains.add(Domain.of("owner.example")).block().id();
        addressBook = new AddressBookURL(domainId, "dab");
        collection = new AddressBookContactCollection(domainId, addressBook);
        teams = new MemoryTeamAddressBookRepository();
        resolver = spy(new ContactCollectionResolver(users, domains, teams, new MemoryTombstoneRepository()));
        channelPool = mock(ReactorRabbitMQChannelPool.class);
        service = new MemoryContactAutocompleteService();
        testee = newConsumer(service);
    }

    @ParameterizedTest
    @EnumSource(ContactIndexerConsumer.Queue.class)
    void mirrorsShouldBeIgnoredBeforeOwnerResolutionOrCardRequirements(ContactIndexerConsumer.Queue queue) {
        ContactIndexingMessage message = new ContactIndexingMessage(UNKNOWN_BOOK, CONTACT_ID, Optional.empty(), Optional.empty(),
            Optional.of("addressbooks/source/contacts/original.vcf"), Optional.empty(), Optional.empty());

        assertThat(testee.handle(message, queue).block()).isNull();

        verifyNoInteractions(resolver);
    }

    @ParameterizedTest
    @EnumSource(ContactIndexerConsumer.Queue.class)
    void mirrorsShouldBeIgnoredBeforeParsingMalformedCards(ContactIndexerConsumer.Queue queue) {
        ContactIndexingMessage message = new ContactIndexingMessage(UNKNOWN_BOOK, CONTACT_ID, Optional.of(MALFORMED_CARD), Optional.of(MALFORMED_CARD),
            Optional.of("addressbooks/source/contacts/original.vcf"), Optional.of(1L), Optional.empty());

        assertThat(testee.handle(message, queue).block()).isNull();

        verifyNoInteractions(resolver);
    }

    @ParameterizedTest
    @EnumSource(value = ContactIndexerConsumer.Queue.class, names = {"CREATE", "UPDATE"})
    void missingCardShouldFailForIndexActions(ContactIndexerConsumer.Queue queue) {
        ContactIndexingMessage message = message(Optional.empty(), Optional.of(PREVIOUS_CARD), Optional.empty());

        assertThatThrownBy(() -> testee.handle(message, queue).block())
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Missing 'carddata' for " + message.contactPath());

        assertThat(service.list(collection).collectList().block()).isEmpty();
    }

    @Test
    void updateShouldIndexCurrentWhenOldCardIsMissing() throws Exception {
        ContactAutocompleteDocument current = currentDocument();
        ContactIndexingMessage message = message(Optional.of(CURRENT_CARD), Optional.empty(), Optional.empty());

        assertThat(testee.handle(message, ContactIndexerConsumer.Queue.UPDATE).block()).isNull();

        assertThat(service.list(collection).collectList().block()).containsExactly(current);
    }

    @ParameterizedTest
    @EnumSource(value = ContactIndexerConsumer.Queue.class, names = {"CREATE", "UPDATE"})
    void malformedProjectedPropertyShouldFailBeforeStorageForIndexActions(ContactIndexerConsumer.Queue queue) {
        ContactIndexingMessage message = message(Optional.of(MALFORMED_CARD), Optional.of(PREVIOUS_CARD), Optional.of(1L));

        assertThatThrownBy(() -> testee.handle(message, queue).block())
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Malformed contact vCard");

        assertThat(service.list(collection).collectList().block()).isEmpty();
    }

    @Test
    void updateShouldIndexCurrentWhenOldCardHasMalformedProjectedProperty() throws Exception {
        ContactAutocompleteDocument current = currentDocument();
        ContactIndexingMessage message = message(Optional.of(CURRENT_CARD), Optional.of(MALFORMED_CARD), Optional.of(1L));

        assertThat(testee.handle(message, ContactIndexerConsumer.Queue.UPDATE).block()).isNull();

        assertThat(service.list(collection).collectList().block()).containsExactly(current);
    }

    @ParameterizedTest
    @EnumSource(value = ContactIndexerConsumer.Queue.class, names = {"CREATE", "UPDATE"})
    void delayedIndexEventShouldNotRecreatePurgedTeamContacts(ContactIndexerConsumer.Queue queue) {
        var team = teams.create(collection.domainId(), "Project team").block();
        addressBook = team.addressBookURL();
        collection = new AddressBookContactCollection(team.domainId(), addressBook);
        ContactIndexingMessage message = message(Optional.of(CURRENT_CARD), Optional.of(PREVIOUS_CARD), Optional.of(42L));
        testee.handle(message, ContactIndexerConsumer.Queue.CREATE).block();
        assertThat(service.list(collection).collectList().block()).hasSize(1);

        resolver.markDeleted(collection).block();
        teams.delete(team.id()).block();
        service.deleteAll(resolver.resolve(addressBook).block()).block();
        assertThat(service.list(collection).collectList().block()).isEmpty();

        testee.handle(message, queue).block();

        assertThat(service.list(collection).collectList().block()).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(value = ContactIndexerConsumer.Queue.class, names = {"CREATE", "UPDATE"})
    void delayedIndexEventShouldNotRecreatePurgedUserAddressBookContacts(ContactIndexerConsumer.Queue queue) throws Exception {
        var owner = users.add(Username.of("user@owner.example")).block();
        addressBook = new AddressBookURL(owner.id(), "contacts");
        collection = new AddressBookContactCollection(collection.domainId(), addressBook);
        ContactIndexingMessage message = message(Optional.of(CURRENT_CARD), Optional.of(PREVIOUS_CARD), Optional.of(42L));

        // Simulate an indexed contact being purged before a delayed event is consumed.
        service.reindex(currentDocument()).block();
        resolver.markDeleted(collection).block();
        service.deleteAll(collection).block();

        testee.handle(message, queue).block();

        assertThat(service.list(collection).collectList().block()).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(ContactIndexerConsumer.Queue.class)
    void unknownOwnerShouldFailBeforeStorage(ContactIndexerConsumer.Queue queue) {
        ContactIndexingMessage message = new ContactIndexingMessage(UNKNOWN_BOOK, CONTACT_ID, Optional.of(CURRENT_CARD), Optional.of(PREVIOUS_CARD),
            Optional.empty(), Optional.empty(), Optional.empty());

        assertThatThrownBy(() -> testee.handle(message, queue).block())
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Unknown address book owner: " + UNKNOWN_BOOK);

        assertThat(service.list(collection).collectList().block()).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(value = ContactIndexerConsumer.Queue.class, names = {"CREATE", "UPDATE"})
    void indexFailureShouldPropagate(ContactIndexerConsumer.Queue queue) {
        IllegalStateException failure = new IllegalStateException("index unavailable");
        ContactIndexerConsumer failingTestee = newConsumer(new MemoryContactAutocompleteService() {
            @Override
            public Mono<Void> index(ContactAutocompleteDocument current, Optional<ContactAutocompleteDocument> previous,
                                    Optional<Long> syncToken) {
                return Mono.error(failure);
            }
        });
        ContactIndexingMessage message = message(Optional.of(CURRENT_CARD), Optional.of(PREVIOUS_CARD), Optional.of(42L));

        assertThatThrownBy(() -> failingTestee.handle(message, queue).block()).isSameAs(failure);
    }

    @Test
    void deleteFailureShouldPropagate() {
        IllegalStateException failure = new IllegalStateException("delete unavailable");
        ContactIndexerConsumer failingTestee = newConsumer(new MemoryContactAutocompleteService() {
            @Override
            public Mono<Void> delete(ContactAutocompleteDocument previous) {
                return Mono.error(failure);
            }
        });
        ContactIndexingMessage message = message(Optional.of(CURRENT_CARD), Optional.empty(), Optional.of(42L));

        assertThatThrownBy(() -> failingTestee.handle(message, ContactIndexerConsumer.Queue.DELETE).block()).isSameAs(failure);
    }

    @ParameterizedTest
    @MethodSource("syncTokens")
    void createShouldForwardParsedDocumentWithNoPreviousDocumentAndUnchangedToken(Optional<Long> syncToken) throws Exception {
        ContactAutocompleteDocument current = currentDocument();
        // Even an old card on CREATE must not be parsed or forwarded.
        ContactIndexingMessage message = message(Optional.of(CURRENT_CARD), Optional.of(MALFORMED_CARD), syncToken);

        testee.handle(message, ContactIndexerConsumer.Queue.CREATE).block();

        assertThat(service.list(collection).collectList().block()).containsExactly(current);
    }

    @ParameterizedTest
    @MethodSource("syncTokens")
    void updateShouldForwardParsedCurrentAndPreviousDocumentsAndUnchangedToken(Optional<Long> syncToken) throws Exception {
        ContactAutocompleteDocument current = currentDocument();
        ContactAutocompleteDocument previous = previousDocument();
        ContactIndexingMessage message = message(Optional.of(CURRENT_CARD), Optional.of(PREVIOUS_CARD), syncToken);

        testee.handle(message, ContactIndexerConsumer.Queue.UPDATE).block();

        assertThat(service.list(collection).collectList().block()).containsExactly(current);
        assertThat(service.list(collection).collectList().block()).doesNotContain(previous);
    }

    @Test
    void deleteShouldUseIndexedSnapshotWhenCurrentCardCannotBeParsed() throws Exception {
        ContactAutocompleteDocument indexed = currentDocument();
        service.index(indexed, Optional.empty(), Optional.empty()).block();
        ContactIndexingMessage message = message(Optional.of(MALFORMED_CARD), Optional.empty(), Optional.of(42L));

        testee.handle(message, ContactIndexerConsumer.Queue.DELETE).block();

        assertThat(service.list(collection).collectList().block()).isEmpty();
    }

    @Test
    void deleteShouldSucceedWhenNoIndexedSnapshotExistsAndCurrentCardCannotBeParsed() {
        ContactIndexingMessage message = message(Optional.of(MALFORMED_CARD), Optional.empty(), Optional.of(42L));

        assertThat(testee.handle(message, ContactIndexerConsumer.Queue.DELETE).block()).isNull();

        assertThat(service.list(collection).collectList().block()).isEmpty();
    }

    @ParameterizedTest
    @MethodSource("syncTokens")
    void deleteShouldForwardParsedCurrentCardRegardlessOfToken(Optional<Long> syncToken) throws Exception {
        ContactAutocompleteDocument current = currentDocument();
        service.index(current, Optional.empty(), Optional.empty()).block();
        ContactIndexingMessage message = message(Optional.of(CURRENT_CARD), Optional.empty(), syncToken);

        testee.handle(message, ContactIndexerConsumer.Queue.DELETE).block();

        assertThat(service.list(collection).collectList().block()).isEmpty();
    }

    static Stream<Optional<Long>> syncTokens() {
        return Stream.of(Optional.empty(), Optional.of(0L), Optional.of(42L), Optional.of(2147483648L), Optional.of(Long.MAX_VALUE));
    }

    private ContactIndexerConsumer newConsumer(ContactAutocompleteService autocompleteService) {
        return new ContactIndexerConsumer(channelPool, autocompleteService, resolver,
            new ContactAutocompleteIdentifierLimiter(), QueueArguments.Builder::new, new RecordingMetricFactory());
    }

    private ContactIndexingMessage message(Optional<String> cardData, Optional<String> oldCardData, Optional<Long> syncToken) {
        return new ContactIndexingMessage(addressBook, CONTACT_ID, cardData, oldCardData, Optional.empty(), syncToken, Optional.empty());
    }

    private ContactAutocompleteDocument currentDocument() throws Exception {
        return new ContactAutocompleteDocument(collection, CONTACT_ID, Optional.of("Current Contact"), Optional.of("Current"), Optional.of("Contact"),
            Set.of(new MailAddress("current@external.example")), Set.of("+332"), Set.of("@current:matrix.example"));
    }

    private ContactAutocompleteDocument previousDocument() throws Exception {
        return new ContactAutocompleteDocument(collection, CONTACT_ID, Optional.of("Previous Contact"), Optional.of("Previous"), Optional.of("Contact"),
            Set.of(new MailAddress("previous@external.example")), Set.of("+331"), Set.of("@previous:matrix.example"));
    }

    private static String card(String givenName, String email, String phone, String matrixId) {
        return "BEGIN:VCARD\r\nVERSION:3.0\r\nUID:not-the-resource-filename\r\nFN:" + givenName + " Contact\r\n"
            + "N:Contact;" + givenName + ";;;\r\nEMAIL:" + email + "\r\nTEL:" + phone + "\r\nIMPP:matrix:" + matrixId + "\r\nEND:VCARD\r\n";
    }
}
