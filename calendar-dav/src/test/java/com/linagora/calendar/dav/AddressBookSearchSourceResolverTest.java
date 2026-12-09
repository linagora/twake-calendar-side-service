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
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.linagora.calendar.dav.CardDavClient.AddressBookSharee;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSDomain;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.mongodb.MongoDBOpenPaaSDomainDAO;

class AddressBookSearchSourceResolverTest {
    @RegisterExtension
    static SabreDavExtension sabreDavExtension = SabreDavExtension.shared();

    private static DavTestHelper davTestHelper;

    private CardDavClient cardDavClient;
    private AddressBookSearchSourceResolver testee;
    private OpenPaaSUser requester;
    private OpenPaaSUser owner;

    @BeforeAll
    static void setUp() throws SSLException {
        davTestHelper = new DavTestHelper(sabreDavExtension.dockerSabreDavSetup().davConfiguration(), TECHNICAL_TOKEN_SERVICE_TESTING);
    }

    @BeforeEach
    void setupEach() throws SSLException {
        cardDavClient = new CardDavClient(sabreDavExtension.dockerSabreDavSetup().davConfiguration(), TECHNICAL_TOKEN_SERVICE_TESTING);
        testee = new AddressBookSearchSourceResolver(cardDavClient);
        requester = sabreDavExtension.newTestUser();
        owner = sabreDavExtension.newTestUser();
    }

    @Test
    void resolveShouldReturnNothingWhenNoAddressBookIsRequested() {
        assertThat(testee.resolve(requester, List.of()).block()).isEmpty();
    }

    @Test
    void resolveShouldKeepPersonalAddressBooks() {
        AddressBookURL contacts = new AddressBookURL(requester.id(), "contacts");
        AddressBookURL collected = new AddressBookURL(requester.id(), "collected");

        assertThat(testee.resolve(requester, List.of(contacts, collected)).block())
            .containsExactlyInAnyOrder(contacts, collected);
    }

    @Test
    void resolveShouldDropUnknownPersonalAddressBooks() {
        AddressBookURL unknown = new AddressBookURL(requester.id(), "unknown-" + UUID.randomUUID());

        assertThat(testee.resolve(requester, List.of(unknown)).block()).isEmpty();
    }

    @Test
    void resolveShouldDropAddressBooksOfOtherUsersThatAreNotShared() {
        AddressBookURL ownerContacts = new AddressBookURL(owner.id(), "contacts");

        assertThat(testee.resolve(requester, List.of(ownerContacts)).block()).isEmpty();
    }

    @Test
    void resolveShouldDropUnknownAddressBooksOfOtherBases() {
        AddressBookURL unknown = new AddressBookURL(new OpenPaaSId(UUID.randomUUID().toString()), "contacts");

        assertThat(testee.resolve(requester, List.of(unknown)).block()).isEmpty();
    }

    @Test
    void resolveShouldTranslateSharedMirrorToItsSource() {
        AddressBookURL source = new AddressBookURL(owner.id(), "contacts");
        share(source, requester);
        AddressBookURL mirror = mirrorOf(requester);

        assertThat(testee.resolve(requester, List.of(mirror)).block())
            .containsExactly(source);
    }

    @Test
    void resolveShouldKeepSharedSourceWhenRequestedDirectly() {
        AddressBookURL source = new AddressBookURL(owner.id(), "contacts");
        share(source, requester);

        assertThat(testee.resolve(requester, List.of(source)).block())
            .containsExactly(source);
    }

    @Test
    void resolveShouldRemoveDuplicatesBetweenMirrorAndSource() {
        AddressBookURL source = new AddressBookURL(owner.id(), "contacts");
        share(source, requester);
        AddressBookURL mirror = mirrorOf(requester);

        assertThat(testee.resolve(requester, List.of(mirror, source)).block())
            .containsExactly(source);
    }

    @Test
    void resolveShouldTranslateSubscriptionToItsPublicSource() {
        AddressBookURL source = publicAddressBookOf(owner);
        davTestHelper.createAddressBookSubscription(requester, "subscription", "Subscription", source).block();

        assertThat(testee.resolve(requester, List.of(new AddressBookURL(requester.id(), "subscription"))).block())
            .containsExactly(source);
    }

    @Test
    void resolveShouldDropSubscriptionWhoseSourceIsNoLongerPublic() {
        AddressBookURL source = publicAddressBookOf(owner);
        davTestHelper.createAddressBookSubscription(requester, "subscription", "Subscription", source).block();
        cardDavClient.updateAddressBookPublicRight(owner.username(), source, false).block();

        assertThat(testee.resolve(requester, List.of(new AddressBookURL(requester.id(), "subscription"))).block())
            .isEmpty();
    }

    @Test
    void resolveShouldKeepTheDomainAddressBookOfTheRequesterDomain() {
        OpenPaaSDomain domain = sabreDavExtension.dockerSabreDavSetup().getOpenPaaSProvisioningService().getDomain().block();
        davTestHelper.createDomainAddressBook(domain.id()).block();
        AddressBookURL domainAddressBook = new AddressBookURL(domain.id(), CardDavClient.DOMAIN_ADDRESS_BOOK_ID);

        assertThat(testee.resolve(requester, List.of(domainAddressBook)).block())
            .containsExactly(domainAddressBook);
    }

    @Test
    void resolveShouldDropTheDomainAddressBookOfAnotherDomain() {
        MongoDBOpenPaaSDomainDAO domainDAO = new MongoDBOpenPaaSDomainDAO(sabreDavExtension.dockerSabreDavSetup().getMongoDB());
        OpenPaaSDomain otherDomain = domainDAO.add(Domain.of("other-" + UUID.randomUUID() + ".tld")).block();
        davTestHelper.createDomainAddressBook(otherDomain.id()).block();
        AddressBookURL otherDomainAddressBook = new AddressBookURL(otherDomain.id(), CardDavClient.DOMAIN_ADDRESS_BOOK_ID);

        assertThat(testee.resolve(requester, List.of(otherDomainAddressBook)).block()).isEmpty();
    }

    @Test
    void resolveShouldOnlyKeepReadableAddressBooksOfAMixedRequest() {
        AddressBookURL personal = new AddressBookURL(requester.id(), "contacts");
        AddressBookURL notShared = new AddressBookURL(owner.id(), "collected");

        assertThat(testee.resolve(requester, List.of(personal, notShared)).block())
            .containsExactly(personal);
    }

    private void share(AddressBookURL source, OpenPaaSUser sharee) {
        cardDavClient.updateAddressBookShares(owner.username(), source,
            List.of(new AddressBookSharee("mailto:" + sharee.username().asString(), DavRight.READ.access()))).block();
    }

    private AddressBookURL mirrorOf(OpenPaaSUser user) {
        return cardDavClient.listUserAddressBookUrls(user.username(), user.id(), CardDavClient.MirrorAddressBooks.INCLUDE)
            .filter(addressBook -> !List.of("contacts", "collected").contains(addressBook.addressBookId()))
            .blockFirst();
    }

    private AddressBookURL publicAddressBookOf(OpenPaaSUser user) {
        String addressBookId = "public-" + UUID.randomUUID();
        cardDavClient.createUserAddressBook(user.username(), user.id(), addressBookId, "Public").block();
        AddressBookURL addressBook = new AddressBookURL(user.id(), addressBookId);
        cardDavClient.updateAddressBookPublicRight(user.username(), addressBook, true).block();
        return addressBook;
    }
}
