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
 *                                                                  *
 *  https://www.gnu.org/licenses/agpl-3.0.en.html                   *
 ********************************************************************/

package com.linagora.calendar.dav;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.apache.james.core.Domain;
import org.apache.james.core.MailAddress;
import org.apache.james.core.Username;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import com.linagora.calendar.dav.CardDavClient.AddressBook;
import com.linagora.calendar.dav.CardDavClient.AddressBookType;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.MemoryOpenPaaSDomainDAO;
import com.linagora.calendar.storage.MemoryOpenPaaSUserDAO;
import com.linagora.calendar.storage.MemoryTeamAddressBookRepository;
import com.linagora.calendar.storage.OpenPaaSDomain;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteDocument;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection.AddressBookContactCollection;
import com.linagora.calendar.storage.contactautocomplete.ContactId;
import com.linagora.calendar.storage.contactautocomplete.MemoryContactAutocompleteService;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

class ContactAutocompleteDeletionTaskStepTest {
    private MemoryOpenPaaSUserDAO userDAO;
    private CardDavClient cardDavClient;
    private MemoryContactAutocompleteService autocomplete;
    private ContactAutocompleteDeletionTaskStep testee;
    private OpenPaaSDomain domain;
    private OpenPaaSUser bob;

    @BeforeEach
    void setUp() {
        userDAO = new MemoryOpenPaaSUserDAO();
        MemoryOpenPaaSDomainDAO domainDAO = new MemoryOpenPaaSDomainDAO();
        domain = domainDAO.add(Domain.of("linagora.com")).block();
        bob = userDAO.add(Username.of("bob@linagora.com")).block();
        cardDavClient = mock(CardDavClient.class);
        ContactCollectionResolver collectionResolver = new ContactCollectionResolver(userDAO, domainDAO, new MemoryTeamAddressBookRepository());
        autocomplete = spy(new MemoryContactAutocompleteService());
        testee = new ContactAutocompleteDeletionTaskStep(cardDavClient, userDAO, domainDAO, collectionResolver, autocomplete);
    }

    @Test
    void deleteUserDataShouldRemoveTheCardOfTheUserFromTheDomainMembers() throws Exception {
        when(cardDavClient.listUserAddressBookIds(bob.username(), bob.id())).thenReturn(Flux.empty());
        indexDomainMember("bob.vcf", bob.username());
        ContactAutocompleteDocument aliceCard = indexDomainMember("alice.vcf", Username.of("alice@linagora.com"));

        testee.deleteUserData(bob.username()).block();

        assertThat(autocomplete.list(domainMembers()).collectList().block())
            .containsExactly(aliceCard);
    }

    @Test
    void deleteUserDataShouldRemoveTheDomainMemberCardOfAnUnregisteredUser() throws Exception {
        Username unregistered = Username.of("missing@linagora.com");
        indexDomainMember("missing.vcf", unregistered);

        testee.deleteUserData(unregistered).block();

        assertThat(autocomplete.list(domainMembers()).collectList().block()).isEmpty();
    }

    @Test
    void deleteUserDataShouldSucceedWhenTheDomainIsUnknown() {
        assertThatCode(() -> testee.deleteUserData(Username.of("bob@unknown.tld")).block())
            .doesNotThrowAnyException();
    }

    @Test
    void deleteUserDataShouldPurgeTheDomainMembersWhenAnAddressBookPurgeFails() throws Exception {
        indexDomainMember("bob.vcf", bob.username());
        when(cardDavClient.listUserAddressBookIds(bob.username(), bob.id()))
            .thenReturn(Flux.error(new DavResponseException(503, "listing address books", "")));

        assertThatThrownBy(() -> testee.deleteUserData(bob.username()).block())
            .isInstanceOf(DavResponseException.class);
        assertThat(autocomplete.list(domainMembers()).collectList().block()).isEmpty();
    }

    @Test
    void deleteUserDataShouldPurgeSystemAndCustomAddressBookCollections() throws Exception {
        List<String> books = List.of("contacts", "collected", "custom");
        when(cardDavClient.listUserAddressBookIds(bob.username(), bob.id())).thenReturn(Flux.just(
            new AddressBook("contacts", AddressBookType.SYSTEM),
            new AddressBook("collected", AddressBookType.SYSTEM),
            new AddressBook("custom", AddressBookType.USER)));
        for (String book : books) {
            indexContact(bob, book);
        }

        testee.deleteUserData(bob.username()).block();

        for (String book : books) {
            assertThat(autocomplete.list(collection(bob, book)).collectList().block()).isEmpty();
        }
    }

    @Test
    void deleteUserDataShouldNotAffectOtherUsersCollections() throws Exception {
        OpenPaaSUser alice = userDAO.add(Username.of("alice@linagora.com")).block();
        ContactAutocompleteDocument aliceContact = indexContact(alice, "contacts");
        when(cardDavClient.listUserAddressBookIds(bob.username(), bob.id()))
            .thenReturn(Flux.just(new AddressBook("contacts", AddressBookType.SYSTEM)));

        testee.deleteUserData(bob.username()).block();

        assertThat(autocomplete.list(collection(alice, "contacts")).collectList().block())
            .containsExactly(aliceContact);
    }

    @Test
    void deleteUserDataShouldDoNothingForUnknownUser() {
        testee.deleteUserData(Username.of("missing@linagora.com")).block();

        verifyNoInteractions(cardDavClient);
    }

    @Test
    void deleteUserDataShouldPropagateAddressBookListingFailures() {
        DavResponseException failure = new DavResponseException(503, "listing address books", "");
        when(cardDavClient.listUserAddressBookIds(bob.username(), bob.id())).thenReturn(Flux.error(failure));

        assertThatThrownBy(() -> testee.deleteUserData(bob.username()).block()).isSameAs(failure);
    }

    @Test
    void deleteUserDataShouldContinueOtherBooksAndReportPurgeFailure() {
        RuntimeException failure = new IllegalStateException("purge failed");
        when(cardDavClient.listUserAddressBookIds(bob.username(), bob.id())).thenReturn(Flux.just(
            new AddressBook("contacts", AddressBookType.SYSTEM),
            new AddressBook("custom", AddressBookType.USER)));
        doReturn(Mono.error(failure)).when(autocomplete).deleteAll(collection(bob, "contacts"));

        assertThatThrownBy(() -> testee.deleteUserData(bob.username()).block()).isSameAs(failure);
        verify(autocomplete).deleteAll(collection(bob, "custom"));
    }

    @Test
    void deleteUserDataShouldLogFailedAddressBookWithException() {
        RuntimeException failure = new IllegalStateException("purge failed");
        when(cardDavClient.listUserAddressBookIds(bob.username(), bob.id()))
            .thenReturn(Flux.just(new AddressBook("contacts", AddressBookType.SYSTEM)));
        doReturn(Mono.error(failure)).when(autocomplete).deleteAll(collection(bob, "contacts"));
        Logger logger = (Logger) LoggerFactory.getLogger(ContactAutocompleteDeletionTaskStep.class);
        Level previousLevel = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.WARN);
        try {
            testee.deleteUserData(bob.username()).onErrorComplete().block();

            assertThat(appender.list).singleElement().satisfies(event -> {
                assertThat(event.getLevel()).isEqualTo(Level.WARN);
                assertThat(event.getFormattedMessage()).contains(new AddressBookURL(bob.id(), "contacts").asUri().toASCIIString());
                assertThat(event.getThrowableProxy().getMessage()).isEqualTo(failure.getMessage());
            });
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(previousLevel);
            appender.stop();
        }
    }

    @Test
    void deleteUserDataShouldBeIdempotent() throws Exception {
        indexContact(bob, "contacts");
        when(cardDavClient.listUserAddressBookIds(bob.username(), bob.id()))
            .thenReturn(Flux.just(new AddressBook("contacts", AddressBookType.SYSTEM)));
        testee.deleteUserData(bob.username()).block();

        testee.deleteUserData(bob.username()).block();

        assertThat(autocomplete.list(collection(bob, "contacts")).collectList().block()).isEmpty();
    }

    @Test
    void shouldRunBeforeDavContactDeletion() {
        assertThat(testee.priority()).isLessThan(new DavContactDeletionTaskStep(cardDavClient, userDAO).priority());
    }

    private AddressBookContactCollection collection(OpenPaaSUser owner, String book) {
        return new AddressBookContactCollection(domain.id(), new AddressBookURL(owner.id(), book));
    }

    private AddressBookContactCollection domainMembers() {
        return new AddressBookContactCollection(domain.id(),
            new AddressBookURL(domain.id(), CardDavClient.DOMAIN_MEMBERS_ADDRESS_BOOK_ID));
    }

    private ContactAutocompleteDocument indexDomainMember(String contactId, Username member) throws Exception {
        ContactAutocompleteDocument card = new ContactAutocompleteDocument(domainMembers(),
            new ContactId(contactId), Optional.of(contactId),
            Set.of(member.asMailAddress()), Set.of(), Set.of());
        autocomplete.reindex(card).block();
        return card;
    }

    private ContactAutocompleteDocument indexContact(OpenPaaSUser owner, String book) throws Exception {
        ContactAutocompleteDocument contact = new ContactAutocompleteDocument(collection(owner, book),
            new ContactId("contact.vcf"), Optional.of("Contact"),
            Set.of(new MailAddress("contact@example.com")), Set.of(), Set.of());
        autocomplete.reindex(contact).block();
        return contact;
    }
}
