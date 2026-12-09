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

package com.linagora.calendar.dav;

import static com.linagora.calendar.storage.TestFixture.TECHNICAL_TOKEN_SERVICE_TESTING;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import javax.net.ssl.SSLException;

import org.apache.james.core.Domain;
import org.apache.james.core.Username;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.linagora.calendar.dav.CardDavClient.AddressBookSharee;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSDomain;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.mongodb.MongoDBOpenPaaSDomainDAO;

class AddressBookSearchSourceResolverTest {
    private static final int NO_ACCESS = 4;

    @RegisterExtension
    static SabreDavExtension sabreDavExtension = SabreDavExtension.shared();

    private static DavTestHelper davTestHelper;

    private CardDavClient cardDavClient;
    private AddressBookSearchSourceResolver testee;
    private OpenPaaSDomain domain;
    private OpenPaaSUser requester;
    private OpenPaaSUser owner;
    private AddressBookURL requesterContacts;
    private AddressBookURL requesterCollected;

    @BeforeAll
    static void setUp() throws SSLException {
        davTestHelper = new DavTestHelper(sabreDavExtension.dockerSabreDavSetup().davConfiguration(), TECHNICAL_TOKEN_SERVICE_TESTING);
    }

    /**
     * Each test runs in its own domain, so that the domain address books created by a test are not seen by others.
     */
    @BeforeEach
    void setupEach() throws SSLException {
        cardDavClient = new CardDavClient(sabreDavExtension.dockerSabreDavSetup().davConfiguration(), TECHNICAL_TOKEN_SERVICE_TESTING);
        testee = new AddressBookSearchSourceResolver(cardDavClient,
            new MongoDBOpenPaaSDomainDAO(sabreDavExtension.dockerSabreDavSetup().getMongoDB()));
        domain = newDomain();
        requester = newUser(domain);
        owner = newUser(domain);
        requesterContacts = new AddressBookURL(requester.id(), "contacts");
        requesterCollected = new AddressBookURL(requester.id(), "collected");
    }

    @Test
    void resolveShouldReturnThePersonalAddressBooks() {
        assertThat(testee.resolve(requester).block())
            .containsExactlyInAnyOrder(requesterContacts, requesterCollected);
    }

    @Test
    void resolveShouldReturnAddressBooksCreatedByTheRequester() {
        AddressBookURL created = new AddressBookURL(requester.id(), "created-" + UUID.randomUUID());
        cardDavClient.createUserAddressBook(requester.username(), requester.id(), created.addressBookId(), "Created").block();

        assertThat(testee.resolve(requester).block())
            .containsExactlyInAnyOrder(requesterContacts, requesterCollected, created);
    }

    @Test
    void resolveShouldNotReturnAddressBooksOfOtherUsersThatAreNotShared() {
        assertThat(testee.resolve(requester).block())
            .doesNotContain(new AddressBookURL(owner.id(), "contacts"), new AddressBookURL(owner.id(), "collected"));
    }

    @Test
    void resolveShouldReturnTheSourceOfASharedAddressBook() {
        AddressBookURL source = new AddressBookURL(owner.id(), "contacts");
        share(source, requester, DavRight.READ.access());

        assertThat(testee.resolve(requester).block())
            .containsExactlyInAnyOrder(requesterContacts, requesterCollected, source);
    }

    @Test
    void resolveShouldNotReturnTheSourceOfARevokedShare() {
        AddressBookURL source = new AddressBookURL(owner.id(), "contacts");
        share(source, requester, DavRight.READ.access());
        share(source, requester, NO_ACCESS);

        assertThat(testee.resolve(requester).block())
            .containsExactlyInAnyOrder(requesterContacts, requesterCollected);
    }

    @Test
    void resolveShouldReturnThePublicSourceOfASubscription() {
        AddressBookURL source = publicAddressBookOf(owner);
        davTestHelper.createAddressBookSubscription(requester, "subscription", "Subscription", source).block();

        assertThat(testee.resolve(requester).block())
            .containsExactlyInAnyOrder(requesterContacts, requesterCollected, source);
    }

    @Test
    void resolveShouldNotReturnTheSourceOfASubscriptionOnceUnpublished() {
        AddressBookURL source = publicAddressBookOf(owner);
        davTestHelper.createAddressBookSubscription(requester, "subscription", "Subscription", source).block();
        cardDavClient.updateAddressBookPublicRight(owner.username(), source, false).block();

        assertThat(testee.resolve(requester).block())
            .containsExactlyInAnyOrder(requesterContacts, requesterCollected);
    }

    @Test
    void resolveShouldReturnTheDomainAddressBookOfTheRequesterDomain() {
        davTestHelper.createDomainAddressBook(domain.id()).block();

        assertThat(testee.resolve(requester).block())
            .contains(new AddressBookURL(domain.id(), CardDavClient.DOMAIN_ADDRESS_BOOK_ID));
    }

    @Test
    void resolveShouldReturnTheDomainMembersAddressBookWhenReadable() {
        cardDavClient.createDomainMembersAddressBook(domain.id(), true).block();

        assertThat(testee.resolve(requester).block())
            .contains(new AddressBookURL(domain.id(), CardDavClient.DOMAIN_MEMBERS_ADDRESS_BOOK_ID));
    }

    @Test
    void resolveShouldNotReturnTheDomainMembersAddressBookWhenRestricted() {
        cardDavClient.createDomainMembersAddressBook(domain.id(), false).block();

        assertThat(testee.resolve(requester).block())
            .doesNotContain(new AddressBookURL(domain.id(), CardDavClient.DOMAIN_MEMBERS_ADDRESS_BOOK_ID));
    }

    @Test
    void resolveShouldNotReturnDomainAddressBooksThatDoNotExist() {
        assertThat(testee.resolve(requester).block())
            .containsExactlyInAnyOrder(requesterContacts, requesterCollected);
    }

    @Test
    void resolveShouldNotReturnTheDomainAddressBooksOfAnotherDomain() {
        OpenPaaSDomain otherDomain = newDomain();
        davTestHelper.createDomainAddressBook(otherDomain.id()).block();
        cardDavClient.createDomainMembersAddressBook(otherDomain.id(), true).block();

        assertThat(testee.resolve(requester).block())
            .doesNotContain(new AddressBookURL(otherDomain.id(), CardDavClient.DOMAIN_ADDRESS_BOOK_ID),
                new AddressBookURL(otherDomain.id(), CardDavClient.DOMAIN_MEMBERS_ADDRESS_BOOK_ID));
    }

    private OpenPaaSDomain newDomain() {
        return sabreDavExtension.dockerSabreDavSetup().getOpenPaaSProvisioningService()
            .createDomainIfAbsent(Domain.of("domain-" + UUID.randomUUID() + ".tld"))
            .block();
    }

    private OpenPaaSUser newUser(OpenPaaSDomain userDomain) {
        return sabreDavExtension.dockerSabreDavSetup().getOpenPaaSProvisioningService()
            .createUser(Username.fromLocalPartWithDomain("user_" + UUID.randomUUID(), userDomain.domain()))
            .block();
    }

    private void share(AddressBookURL source, OpenPaaSUser sharee, int access) {
        cardDavClient.updateAddressBookShares(owner.username(), source,
            List.of(new AddressBookSharee("mailto:" + sharee.username().asString(), access))).block();
    }

    private AddressBookURL publicAddressBookOf(OpenPaaSUser user) {
        String addressBookId = "public-" + UUID.randomUUID();
        cardDavClient.createUserAddressBook(user.username(), user.id(), addressBookId, "Public").block();
        AddressBookURL addressBook = new AddressBookURL(user.id(), addressBookId);
        cardDavClient.updateAddressBookPublicRight(user.username(), addressBook, true).block();
        return addressBook;
    }
}
