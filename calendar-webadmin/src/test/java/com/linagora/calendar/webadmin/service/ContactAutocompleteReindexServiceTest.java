/********************************************************************
 *  As a subpart of Twake Mail, this file is edited by Linagora.    *
 *                                                                  *
 *  https://twake-mail.com/                                        *
 *  https://linagora.com                                           *
 *                                                                  *
 *  This file is subject to The Affero Gnu Public License           *
 *  version 3.                                                     *
 *                                                                  *
 *  https://www.gnu.org/licenses/agpl-3.0.en.html                   *
 ********************************************************************/

package com.linagora.calendar.webadmin.service;

import static com.linagora.calendar.storage.TestFixture.TECHNICAL_TOKEN_SERVICE_TESTING;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import javax.net.ssl.SSLException;

import org.apache.james.core.MailAddress;
import org.apache.james.task.Task;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.linagora.calendar.dav.CardDavClient;
import com.linagora.calendar.dav.SabreDavExtension;
import com.linagora.calendar.dav.TeamAddressBookService;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSDomain;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteDocument;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteIdentifierLimiter;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteService;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection.AddressBookContactCollection;
import com.linagora.calendar.storage.contactautocomplete.ContactId;
import com.linagora.calendar.storage.contactautocomplete.MemoryContactAutocompleteService;
import com.linagora.calendar.storage.model.TeamAddressBook;
import com.linagora.calendar.storage.mongodb.MongoDBOpenPaaSDomainDAO;
import com.linagora.calendar.storage.mongodb.MongoDBOpenPaaSUserDAO;
import com.linagora.calendar.storage.mongodb.MongoDBTeamAddressBookRepository;
import com.linagora.calendar.webadmin.task.ContactAutocompleteReindexTask;
import com.mongodb.reactivestreams.client.MongoDatabase;

class ContactAutocompleteReindexServiceTest {
    @RegisterExtension
    static SabreDavExtension sabreDavExtension = SabreDavExtension.shared();

    private final List<TeamAddressBook> ownedBooks = new ArrayList<>();
    private OpenPaaSUser user;
    private OpenPaaSDomain domain;
    private AddressBookURL addressBook;
    private CardDavClient cardDavClient;
    private TeamAddressBookService teamAddressBookService;
    private ContactAutocompleteService autocomplete;
    private ContactAutocompleteReindexService service;

    @BeforeEach
    void setUp() throws SSLException {
        MongoDatabase mongoDB = sabreDavExtension.dockerSabreDavSetup().getMongoDB();
        MongoDBOpenPaaSDomainDAO domainDAO = new MongoDBOpenPaaSDomainDAO(mongoDB);
        MongoDBOpenPaaSUserDAO userDAO = new MongoDBOpenPaaSUserDAO(mongoDB, domainDAO);
        MongoDBTeamAddressBookRepository teamAddressBookRepository = new MongoDBTeamAddressBookRepository(mongoDB);

        user = sabreDavExtension.newTestUser();
        domain = domainDAO.retrieve(user.username().getDomainPart().orElseThrow()).block();
        addressBook = new AddressBookURL(user.id(), "contacts");

        cardDavClient = new CardDavClient(
            sabreDavExtension.dockerSabreDavSetup().davConfiguration(), TECHNICAL_TOKEN_SERVICE_TESTING);
        teamAddressBookService = new TeamAddressBookService(domainDAO, teamAddressBookRepository, cardDavClient);
        autocomplete = new MemoryContactAutocompleteService();
        service = new ContactAutocompleteReindexService(
            userDAO, domainDAO, cardDavClient, teamAddressBookRepository, autocomplete,
            new ContactAutocompleteIdentifierLimiter());
    }

    @AfterEach
    void tearDown() {
        // The shared Sabre extension does not clean team_addressbooks.
        ownedBooks.forEach(book -> teamAddressBookService.delete(domain.domain(), book.id()).block());
    }

    @Test
    void reindexShouldIndexUserAddressBooks() throws Exception {
        // Given
        AddressBookURL collected = new AddressBookURL(user.id(), "collected");
        cardDavClient.upsertContact(user.username(), addressBook, "alice", card("alice", "Alice", "alice@example.com"))
            .block();
        cardDavClient.upsertContact(user.username(), collected, "bob", card("bob", "Bob", "bob@example.com"))
            .block();
        ContactAutocompleteReindexService.Context context = new ContactAutocompleteReindexService.Context();

        // When
        Task.Result result = service.reindex(context, new ContactAutocompleteReindexTask.Scope.ForUser(user)).block();

        // Then
        assertThat(result).isEqualTo(Task.Result.COMPLETED);
        assertThat(autocomplete.list(collection(addressBook)).collectList().block())
            .containsExactly(document(addressBook, "alice.vcf", "Alice", "alice@example.com"));
        assertThat(autocomplete.list(collection(collected)).collectList().block())
            .containsExactly(document(collected, "bob.vcf", "Bob", "bob@example.com"));
    }

    @Test
    void reindexShouldRemoveStaleDocuments() throws Exception {
        // Given
        autocomplete.reindex(document(addressBook, "stale.vcf", "Stale", "stale@example.com"))
            .block();
        ContactAutocompleteReindexService.Context context = new ContactAutocompleteReindexService.Context();

        // When
        service.reindex(context, new ContactAutocompleteReindexTask.Scope.ForUser(user)).block();

        // Then
        assertThat(autocomplete.list(collection(addressBook)).collectList().block()).isEmpty();
    }

    @Test
    void reindexShouldIndexDomainAddressBooks() throws Exception {
        // Given
        AddressBookURL domainAddressBook = new AddressBookURL(domain.id(), "dab");
        cardDavClient.createDomainAddressBook(domain.id()).block();
        cardDavClient.upsertDomainContact(domain.id(), domainAddressBook, "domain",
                card("domain", "Domain contact", "domain@example.com"))
            .block();
        ContactAutocompleteReindexService.Context context = new ContactAutocompleteReindexService.Context();

        // When
        service.reindex(context, new ContactAutocompleteReindexTask.Scope.ForDomain(domain)).block();

        // Then
        assertThat(autocomplete.list(collection(domainAddressBook)).collectList().block())
            .containsExactly(document(domainAddressBook, "domain.vcf", "Domain contact", "domain@example.com"));
    }

    @Test
    void reindexShouldIndexTeamAddressBooks() throws Exception {
        // Given
        TeamAddressBook team = teamAddressBookService.create(domain.domain(), "Team contacts", Optional.empty())
            .block();
        ownedBooks.add(team);
        cardDavClient.upsertDomainContact(domain.id(), team.addressBookURL(), "team",
                card("team", "Team contact", "team@example.com"))
            .block();
        ContactAutocompleteReindexService.Context context = new ContactAutocompleteReindexService.Context();

        // When
        service.reindex(context, new ContactAutocompleteReindexTask.Scope.ForDomain(domain)).block();

        // Then
        assertThat(autocomplete.list(collection(team.addressBookURL())).collectList().block())
            .containsExactly(document(team.addressBookURL(), "team.vcf", "Team contact", "team@example.com"));
    }

    @Test
    void reindexShouldIndexDomainUsersAddressBooks() throws Exception {
        // Given
        cardDavClient.upsertContact(user.username(), addressBook, "alice", card("alice", "Alice", "alice@example.com"))
            .block();
        ContactAutocompleteReindexService.Context context = new ContactAutocompleteReindexService.Context();

        // When
        service.reindex(context, new ContactAutocompleteReindexTask.Scope.ForDomain(domain)).block();

        // Then
        assertThat(autocomplete.list(collection(addressBook)).collectList().block())
            .containsExactly(document(addressBook, "alice.vcf", "Alice", "alice@example.com"));
    }

    @Test
    void reindexShouldSkipSubscribedContacts() {
        // Given
        OpenPaaSUser owner = sabreDavExtension.newTestUser();
        AddressBookURL source = new AddressBookURL(owner.id(), "contacts");
        AddressBookURL subscription = new AddressBookURL(user.id(), "subscription");
        cardDavClient.upsertContact(owner.username(), source, "alice", card("alice", "Alice", "alice@example.com"))
            .block();
        cardDavClient.updateAddressBookPublicRight(owner.username(), source, true).block();
        sabreDavExtension.davTestHelper()
            .createAddressBookSubscription(user, "subscription", "Subscribed contacts", source)
            .block();
        // Verify the subscription exists so skipping it cannot pass on an incomplete fixture.
        assertThat(cardDavClient.listUserAddressBookUrls(
                user.username(), user.id(), CardDavClient.MirrorAddressBooks.INCLUDE)
            .collectList()
            .block())
            .contains(subscription);
        ContactAutocompleteReindexService.Context context = new ContactAutocompleteReindexService.Context();

        // When
        service.reindex(context, new ContactAutocompleteReindexTask.Scope.ForUser(user)).block();

        // Then
        assertThat(context.snapshot().processedContactCount()).isZero();
    }

    @Test
    void reindexShouldReturnPartialAndKeepValidContactsWhenAnotherContactCannotBeParsed() throws Exception {
        // Given
        cardDavClient.upsertContact(user.username(), addressBook, "unsupported", cardWithUnsupportedAgent())
            .block();
        cardDavClient.upsertContact(user.username(), addressBook, "alice", card("alice", "Alice", "alice@example.com"))
            .block();
        ContactAutocompleteReindexService.Context context = new ContactAutocompleteReindexService.Context();

        // When
        Task.Result result = service.reindex(context, new ContactAutocompleteReindexTask.Scope.ForUser(user)).block();

        // Then
        assertThat(result).isEqualTo(Task.Result.PARTIAL);
        assertThat(autocomplete.list(collection(addressBook)).collectList().block())
            .containsExactly(document(addressBook, "alice.vcf", "Alice", "alice@example.com"));
        assertThat(context.snapshot().processedContactCount()).isEqualTo(1);
        assertThat(context.snapshot().failedContactCount()).isEqualTo(1);
    }

    private AddressBookContactCollection collection(AddressBookURL url) {
        return new AddressBookContactCollection(domain.id(), url);
    }

    private ContactAutocompleteDocument document(AddressBookURL url, String contactId,
                                                 String name, String email) throws Exception {
        return new ContactAutocompleteDocument(
            collection(url), new ContactId(contactId), Optional.of(name),
            Set.of(new MailAddress(email)), Set.of(), Set.of());
    }

    private static byte[] card(String uid, String name, String email) {
        return """
            BEGIN:VCARD
            VERSION:3.0
            UID:%s
            FN:%s
            EMAIL:%s
            END:VCARD
            """.formatted(uid, name, email).getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] cardWithUnsupportedAgent() {
        // Sabre accepts AGENT properties, but the autocomplete parser deliberately refuses them.
        return """
            BEGIN:VCARD
            VERSION:3.0
            UID:unsupported
            FN:Unsupported contact
            AGENT:mailto:agent@example.com
            END:VCARD
            """.getBytes(StandardCharsets.UTF_8);
    }
}
