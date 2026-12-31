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

import static com.linagora.calendar.dav.SabreDavProvisioningService.DATABASE;
import static com.linagora.calendar.dav.SabreDavProvisioningService.DOMAIN;
import static com.linagora.calendar.storage.TestFixture.TECHNICAL_TOKEN_SERVICE_TESTING;
import static net.javacrumbs.jsonunit.assertj.JsonAssertions.assertThatJson;
import static net.javacrumbs.jsonunit.assertj.JsonAssertions.json;
import static net.javacrumbs.jsonunit.core.Option.IGNORING_ARRAY_ORDER;
import static net.javacrumbs.jsonunit.core.Option.IGNORING_EXTRA_FIELDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.AssertionsForClassTypes.assertThatCode;
import static org.assertj.core.api.AssertionsForClassTypes.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;

import javax.net.ssl.SSLException;

import org.apache.james.core.Domain;
import org.apache.james.core.MailAddress;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.linagora.calendar.dav.CardDavClient.CardDavSearchException;
import com.linagora.calendar.dav.CardDavClient.DomainMemberCard;
import com.linagora.calendar.dav.dto.ContactSearchResponse;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSDomain;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection.AddressBookContactCollection;
import com.linagora.calendar.storage.model.TeamAddressBook;
import com.linagora.calendar.storage.mongodb.MongoDBOpenPaaSDomainDAO;
import com.linagora.calendar.storage.mongodb.MongoDBTeamAddressBookRepository;
import com.mongodb.reactivestreams.client.MongoClient;
import com.mongodb.reactivestreams.client.MongoClients;
import com.mongodb.reactivestreams.client.MongoDatabase;

public class CardDavClientTest {

    @RegisterExtension
    static SabreDavExtension sabreDavExtension = SabreDavExtension.shared();

    private static DavTestHelper davTestHelper;

    private CardDavClient testee;
    private MongoDBOpenPaaSDomainDAO mongoDBOpenPaaSDomainDAO;
    private OpenPaaSUser user;

    @BeforeAll
    static void setUp() throws SSLException {
        davTestHelper = new DavTestHelper(sabreDavExtension.dockerSabreDavSetup().davConfiguration(), TECHNICAL_TOKEN_SERVICE_TESTING);
    }

    @BeforeEach
    void setupEach() throws Exception {
        mongoDBOpenPaaSDomainDAO = mongoDBOpenPaaSDomainDAO();
        testee = new CardDavClient(sabreDavExtension.dockerSabreDavSetup().davConfiguration(), TECHNICAL_TOKEN_SERVICE_TESTING);
        user = sabreDavExtension.newTestUser();
    }

    @Test
    void upsertContactShouldSucceed() {
        String addressBook = "collected";
        String vcardUid = UUID.randomUUID().toString();
        String vcard = """
            BEGIN:VCARD
            VERSION:3.0
            PRODID:-//Sabre//Sabre VObject 4.2.2//EN
            UID:%s
            FN:John Doe
            EMAIL;TYPE=Work:john.doe@example.com
            END:VCARD
            """.formatted(vcardUid);
        AddressBookURL addressBookURL = new AddressBookURL(user.id(), addressBook);

        testee.upsertContact(user.username(), addressBookURL, vcardUid, vcard.getBytes(StandardCharsets.UTF_8)).block();

        String actual = new String(testee.exportContact(user.username(), addressBookURL).block(), StandardCharsets.UTF_8);

        assertThat(actual).contains("EMAIL;TYPE=Work:john.doe@example.com");
    }

    @Test
    void upsertContactShouldThrowWhenInvalidAddressBook() {
        String addressBook = "invalid";
        String vcardUid = UUID.randomUUID().toString();
        String vcard = """
            BEGIN:VCARD
            VERSION:3.0
            PRODID:-//Sabre//Sabre VObject 4.2.2//EN
            UID:%s
            FN:John Doe
            EMAIL;TYPE=Work:john.doe@example.com
            END:VCARD
            """.formatted(vcardUid);

        assertThatThrownBy(() ->
            testee.upsertContact(user.username(), new AddressBookURL(user.id(), addressBook), vcardUid, vcard.getBytes(StandardCharsets.UTF_8)).block()
        ).isInstanceOfSatisfying(DavResponseException.class, error -> assertThat(error.statusCode()).isEqualTo(404));
    }

    @Test
    void retrieveContactShouldReturnExistingContact() {
        ContactUid contactUid = new ContactUid(UUID.randomUUID().toString());
        String vcard = """
            BEGIN:VCARD
            VERSION:4.0
            UID:{uid}
            FN:John Doe
            EMAIL:john.doe@example.com
            END:VCARD
            """.replace("{uid}", contactUid.value());
        AddressBookURL addressBookURL = new AddressBookURL(user.id(), "collected");
        testee.upsertContact(user.username(), addressBookURL, contactUid.value(), vcard.getBytes(StandardCharsets.UTF_8)).block();

        assertThat(testee.retrieveContact(user.username(), addressBookURL, contactUid).blockOptional())
            .hasValueSatisfying(actual -> assertThat(new String(actual, StandardCharsets.UTF_8))
                .contains("UID:" + contactUid.value(), "EMAIL:john.doe@example.com"));
    }

    @Test
    void retrieveContactShouldReturnEmptyWhenContactDoesNotExist() {
        AddressBookURL addressBookURL = new AddressBookURL(user.id(), "collected");

        assertThat(testee.retrieveContact(user.username(), addressBookURL, new ContactUid(UUID.randomUUID().toString())).blockOptional())
            .isEmpty();
    }

    @Test
    void exportContactShouldReturnMultipleContacts() {
        String addressBook = "collected";
        String vcardUid = UUID.randomUUID().toString();
        String vcardUid2 = UUID.randomUUID().toString();
        String vcard = """
            BEGIN:VCARD
            VERSION:3.0
            PRODID:-//Sabre//Sabre VObject 4.2.2//EN
            UID:%s
            FN:John Doe
            EMAIL;TYPE=Work:john.doe@example.com
            END:VCARD
            """.formatted(vcardUid);
        String vcard2 = """
            BEGIN:VCARD
            VERSION:3.0
            PRODID:-//Sabre//Sabre VObject 4.2.2//EN
            UID:%s
            FN:John Doe 2
            EMAIL;TYPE=Work:john.doe2@example.com
            END:VCARD
            """.formatted(vcardUid2);

        AddressBookURL addressBookURL = new AddressBookURL(user.id(), addressBook);

        testee.upsertContact(user.username(), addressBookURL, vcardUid, vcard.getBytes(StandardCharsets.UTF_8)).block();
        testee.upsertContact(user.username(), addressBookURL, vcardUid2, vcard2.getBytes(StandardCharsets.UTF_8)).block();

        String actual = new String(testee.exportContact(user.username(), addressBookURL).block(), StandardCharsets.UTF_8);

        assertThat(actual).contains("EMAIL;TYPE=Work:john.doe@example.com");
        assertThat(actual).contains("EMAIL;TYPE=Work:john.doe2@example.com");
    }

    @Test
    void exportContactShouldReturnEmptyWhenNoContact() {
        String addressBook = "collected";

        Optional<byte[]> actual = testee.exportContact(user.username(), new AddressBookURL(user.id(), addressBook)).blockOptional();

        assertThat(actual).isEmpty();
    }

    @Test
    void exportContactShouldThrowErrorWhenAddressBookNotFound() {
        String addressBook = "notfound";

        assertThatThrownBy(() ->
            testee.exportContact(user.username(), new AddressBookURL(user.id(), addressBook)).block()
        ).isInstanceOfSatisfying(DavResponseException.class, error -> assertThat(error.statusCode()).isEqualTo(404));
    }

    @Test
    void retrieveSyncTokenShouldReturnCurrentAddressBookToken() {
        AddressBookURL addressBookURL = new AddressBookURL(user.id(), "contacts");

        SyncToken initialToken = testee.retrieveSyncToken(user.username(), addressBookURL).block();

        String vcardUid = UUID.randomUUID().toString();
        String vcard = """
            BEGIN:VCARD
            VERSION:3.0
            UID:%s
            FN:John Doe
            END:VCARD
            """.formatted(vcardUid);
        testee.upsertContact(user.username(), addressBookURL, vcardUid, vcard.getBytes(StandardCharsets.UTF_8)).block();

        SyncToken updatedToken = testee.retrieveSyncToken(user.username(), addressBookURL).block();

        assertThat(initialToken.value()).isNotBlank();
        assertThat(updatedToken).isNotEqualTo(initialToken);
    }

    @Test
    void retrieveDomainAddressBookSyncTokenShouldReturnCurrentAddressBookToken() {
        // Given a domain members address book
        OpenPaaSDomain domain = createNewDomainMemberAddressBook();
        AddressBookURL addressBookURL = new AddressBookURL(domain.id(), CardDavClient.DOMAIN_MEMBERS_ADDRESS_BOOK_ID);
        SyncToken initialToken = testee.retrieveDomainAddressBookSyncToken(domain.id(), addressBookURL).block();

        // When a contact is added to it
        String vcardUid = UUID.randomUUID().toString();
        testee.upsertContactDomainMembers(domain.id(), vcardUid, """
            BEGIN:VCARD
            VERSION:3.0
            UID:%s
            FN:Domain Member
            END:VCARD
            """.formatted(vcardUid).getBytes(StandardCharsets.UTF_8)).block();

        // Then the sync token read with the technical token of the domain moves forward
        SyncToken updatedToken = testee.retrieveDomainAddressBookSyncToken(domain.id(), addressBookURL).block();
        assertThat(Long.parseLong(updatedToken.value())).isGreaterThan(Long.parseLong(initialToken.value()));
    }

    @Test
    void countContactsShouldReturnZeroWhenAddressBookIsEmpty() {
        assertThat(testee.countContacts(user.username(), user.id(), "contacts").block())
            .isEqualTo(0L);
    }

    @Test
    void countContactsShouldReturnContactCount() {
        AddressBookURL addressBookURL = new AddressBookURL(user.id(), "contacts");
        IntStream.range(0, 3).forEach(i -> upsertContact(user, addressBookURL, "John Doe " + i));

        assertThat(testee.countContacts(user.username(), user.id(), "contacts").block())
            .isEqualTo(3L);
    }

    @Test
    void countContactsShouldNotCountContactsOfOtherAddressBooks() {
        upsertContact(user, new AddressBookURL(user.id(), "contacts"), "John Doe");

        assertThat(testee.countContacts(user.username(), user.id(), "collected").block())
            .isEqualTo(0L);
    }

    @Test
    void countContactsShouldReturnEmptyWhenAddressBookDoesNotExist() {
        assertThat(testee.countContacts(user.username(), user.id(), UUID.randomUUID().toString()).blockOptional())
            .isEmpty();
    }

    @Test
    void countContactsShouldSupportDelegatedAddressBooks() {
        OpenPaaSUser sharee = sabreDavExtension.newTestUser();
        AddressBookURL addressBookURL = new AddressBookURL(user.id(), "contacts");
        IntStream.range(0, 2).forEach(i -> upsertContact(user, addressBookURL, "John Doe " + i));
        testee.updateAddressBookShares(user.username(), addressBookURL,
            List.of(new CardDavClient.AddressBookSharee("mailto:" + sharee.username().asString(), DavRight.READ.access()))).block();

        String mirrorId = testee.listUserAddressBookIds(sharee.username(), sharee.id())
            .map(CardDavClient.AddressBook::value)
            .filter(addressBookId -> !List.of("contacts", "collected").contains(addressBookId))
            .blockFirst();

        assertThat(testee.countContacts(sharee.username(), sharee.id(), mirrorId).block())
            .isEqualTo(2L);
    }

    @Test
    void countDomainContactsShouldReturnContactCount() {
        OpenPaaSDomain domain = mongoDBOpenPaaSDomainDAO.add(Domain.of("new-domain" + UUID.randomUUID() + ".tld")).block();
        davTestHelper.createDomainAddressBook(domain.id()).block();
        IntStream.range(0, 2).forEach(i -> {
            String uid = UUID.randomUUID().toString();
            davTestHelper.upsertDomainContact(domain.id(), new AddressBookURL(domain.id(), "dab"), uid, """
                BEGIN:VCARD
                VERSION:4.0
                UID:%s
                FN:John Doe %d
                END:VCARD
                """.formatted(uid, i)).block();
        });

        assertThat(testee.countDomainContacts(domain.id(), "dab").block())
            .isEqualTo(2L);
    }

    @Test
    void createDomainAddressBookShouldCreateTheDomainAddressBook() {
        OpenPaaSDomain domain = mongoDBOpenPaaSDomainDAO.add(Domain.of("new-domain" + UUID.randomUUID() + ".tld")).block();

        testee.createDomainAddressBook(domain.id()).block();

        assertThat(testee.domainAddressBookExists(domain.id(), CardDavClient.DOMAIN_ADDRESS_BOOK_ID).block()).isTrue();
    }

    @Test
    void createDomainAddressBookShouldSucceedWhenItAlreadyExists() {
        OpenPaaSDomain domain = mongoDBOpenPaaSDomainDAO.add(Domain.of("new-domain" + UUID.randomUUID() + ".tld")).block();
        testee.createDomainAddressBook(domain.id()).block();

        assertThatCode(() -> testee.createDomainAddressBook(domain.id()).block()).doesNotThrowAnyException();
        assertThat(testee.domainAddressBookExists(domain.id(), CardDavClient.DOMAIN_ADDRESS_BOOK_ID).block()).isTrue();
    }

    @Test
    void countDomainContactsShouldReturnEmptyWhenAddressBookDoesNotExist() {
        OpenPaaSDomain domain = mongoDBOpenPaaSDomainDAO.add(Domain.of("new-domain" + UUID.randomUUID() + ".tld")).block();

        assertThat(testee.countDomainContacts(domain.id(), UUID.randomUUID().toString()).blockOptional())
            .isEmpty();
    }

    @Test
    void createDomainMembersAddressBookShouldNotThrowWhenCreatedFirstTime() {
        OpenPaaSDomain domain = mongoDBOpenPaaSDomainDAO.add(Domain.of("new-domain" + UUID.randomUUID() + ".tld")).block();
        assertThatCode(() -> testee.createDomainMembersAddressBook(domain.id()).block())
            .doesNotThrowAnyException();
    }

    @Test
    void regularUserShouldSeeDomainMembersAddressBook() {
        OpenPaaSDomain domain = mongoDBOpenPaaSDomainDAO.retrieve(Domain.of(DOMAIN)).block();

        testee.createDomainMembersAddressBook(domain.id()).block();

        String addressBooksJson = davTestHelper.listAddressBooks(user, domain.id()).block();

        assertThatJson(addressBooksJson)
            .withOptions(IGNORING_ARRAY_ORDER)
            .inPath("_embedded.dav:addressbook")
            .isArray()
            .contains(json("""
                {
                    "_links": {
                        "self": {
                            "href": "/addressbooks/{domain_id}/domain-members.json"
                        }
                    },
                    "dav:name": "Domain Members",
                    "carddav:description": "Address book contains all domain members",
                    "dav:acl": [
                        "{DAV:}read"
                    ],
                    "dav:share-access": 1,
                    "openpaas:subscription-type": null,
                    "type": "group",
                    "state": "",
                    "numberOfContacts": null,
                    "acl": [
                        {
                            "privilege": "{DAV:}read",
                            "principal": "principals/domains/{domain_id}",
                            "protected": false
                        }
                    ],
                    "dav:group": "principals/domains/{domain_id}"
                }""".replace("{domain_id}", domain.id().value())));
    }

    @Test
    void createDomainMembersAddressBookShouldNotThrowWhenAlreadyExists() {
        OpenPaaSDomain domain = createNewDomainMemberAddressBook();

        assertThatCode(() -> testee.createDomainMembersAddressBook(domain.id())
            .block())
            .doesNotThrowAnyException();
    }

    @Test
    void upsertContactDomainMembersShouldCreateContactIfNotExists() {
        OpenPaaSDomain domain = createNewDomainMemberAddressBook();
        String vcardUid = UUID.randomUUID().toString();
        String vcard = """
            BEGIN:VCARD
            VERSION:3.0
            PRODID:-//Sabre//Sabre VObject 4.2.2//EN
            UID:%s
            FN:John Doe
            EMAIL;TYPE=Work:john.doe@example.com
            END:VCARD
            """.formatted(vcardUid);

        testee.upsertContactDomainMembers(domain.id(), vcardUid, vcard.getBytes(StandardCharsets.UTF_8)).block();

        assertThat(listContactDomainMembersAsVcard(domain))
            .containsIgnoringNewLines("""
                UID:%s
                FN:John Doe
                EMAIL;TYPE=Work:john.doe@example.com""".trim().formatted(vcardUid));
    }

    @Test
    void upsertContactDomainMembersShouldUpdateContactWhenAlreadyExists() {
        OpenPaaSDomain domain = createNewDomainMemberAddressBook();
        String vcardUid = UUID.randomUUID().toString();

        String originalVcard = """
            BEGIN:VCARD
            VERSION:3.0
            PRODID:-//Sabre//Sabre VObject 4.2.2//EN
            UID:%s
            FN:John Doe
            EMAIL;TYPE=Work:john.doe@example.com
            END:VCARD
            """.formatted(vcardUid);

        testee.upsertContactDomainMembers(domain.id(), vcardUid, originalVcard.getBytes(StandardCharsets.UTF_8)).block();

        String updatedVcard = """
            BEGIN:VCARD
            VERSION:3.0
            PRODID:-//Sabre//Sabre VObject 4.2.2//EN
            UID:%s
            FN:John Smith
            EMAIL;TYPE=Work:john.smith@example.com
            END:VCARD
            """.formatted(vcardUid);

        testee.upsertContactDomainMembers(domain.id(), vcardUid, updatedVcard.getBytes(StandardCharsets.UTF_8)).block();

        assertThat(listContactDomainMembersAsVcard(domain))
            .containsIgnoringNewLines("""
                UID:%s
                FN:John Smith
                EMAIL;TYPE=Work:john.smith@example.com
                """.trim().formatted(vcardUid))
            .doesNotContain("FN:John Doe")
            .doesNotContain("EMAIL;TYPE=Work:john.doe@example.com");
    }

    @Test
    void upsertContactDomainMembersShouldCreateMultipleContactsWithDifferentUids() {
        OpenPaaSDomain domain = createNewDomainMemberAddressBook();

        String vcardUid1 = UUID.randomUUID().toString();
        String vcard1 = """
            BEGIN:VCARD
            VERSION:3.0
            PRODID:-//Sabre//Sabre VObject 4.2.2//EN
            UID:%s
            FN:Alice Smith
            EMAIL;TYPE=Work:alice@example.com
            END:VCARD
            """.formatted(vcardUid1);

        String vcardUid2 = UUID.randomUUID().toString();
        String vcard2 = """
            BEGIN:VCARD
            VERSION:3.0
            PRODID:-//Sabre//Sabre VObject 4.2.2//EN
            UID:%s
            FN:Bob Johnson
            EMAIL;TYPE=Home:bob@example.com
            END:VCARD
            """.formatted(vcardUid2);

        testee.upsertContactDomainMembers(domain.id(), vcardUid1, vcard1.getBytes(StandardCharsets.UTF_8)).block();
        testee.upsertContactDomainMembers(domain.id(), vcardUid2, vcard2.getBytes(StandardCharsets.UTF_8)).block();

        assertThat(listContactDomainMembersAsVcard(domain))
            .containsIgnoringNewLines("""
                UID:%s
                FN:Alice Smith
                EMAIL;TYPE=Work:alice@example.com
                """.trim().formatted(vcardUid1))
            .containsIgnoringNewLines("""
                UID:%s
                FN:Bob Johnson
                EMAIL;TYPE=Home:bob@example.com
                """.trim().formatted(vcardUid2));
    }

    @Test
    void upsertContactDomainMembersShouldNotAffectOtherContacts() {
        OpenPaaSDomain domain = createNewDomainMemberAddressBook();
        // Insert contact A
        String uidA = UUID.randomUUID().toString();
        String vcardA = """
            BEGIN:VCARD
            VERSION:3.0
            PRODID:-//Sabre//Sabre VObject 4.2.2//EN
            UID:%s
            FN:Alice
            EMAIL:alice@example.com
            END:VCARD
            """.formatted(uidA);
        testee.upsertContactDomainMembers(domain.id(), uidA, vcardA.getBytes(StandardCharsets.UTF_8)).block();

        // Insert contact B
        String uidB = UUID.randomUUID().toString();
        String vcardB = """
            BEGIN:VCARD
            VERSION:3.0
            PRODID:-//Sabre//Sabre VObject 4.2.2//EN
            UID:%s
            FN:Bob
            EMAIL:bob@example.com
            END:VCARD
            """.formatted(uidB);
        testee.upsertContactDomainMembers(domain.id(), uidB, vcardB.getBytes(StandardCharsets.UTF_8)).block();

        // Update contact A
        String updatedVcardA = """
            BEGIN:VCARD
            VERSION:3.0
            PRODID:-//Sabre//Sabre VObject 4.2.2//EN
            UID:%s
            FN:Alice Updated
            EMAIL:alice.updated@example.com
            END:VCARD
            """.formatted(uidA);
        testee.upsertContactDomainMembers(domain.id(), uidA, updatedVcardA.getBytes(StandardCharsets.UTF_8)).block();

        // Assert contact list contains updated A and unchanged B
        assertThat(listContactDomainMembersAsVcard(domain))
            .containsIgnoringNewLines("""
                UID:%s
                FN:Alice Updated
                EMAIL:alice.updated@example.com
                """.trim().formatted(uidA))
            .containsIgnoringNewLines("""
                UID:%s
                FN:Bob
                EMAIL:bob@example.com
                """.trim().formatted(uidB));
    }

    @Test
    void upsertContactDomainMembersShouldIsolateContactsBetweenDifferentDomains() {
        OpenPaaSDomain domain = createNewDomainMemberAddressBook();
        OpenPaaSDomain anotherDomain = createNewDomainMemberAddressBook();
        testee.createDomainMembersAddressBook(anotherDomain.id()).block();

        // Insert contact into domain A
        String uidA = UUID.randomUUID().toString();
        String vcardA = """
            BEGIN:VCARD
            VERSION:3.0
            PRODID:-//Sabre//Sabre VObject 4.2.2//EN
            UID:%s
            FN:Alice
            EMAIL:alice@domain-a.com
            END:VCARD
            """.formatted(uidA);
        testee.upsertContactDomainMembers(domain.id(), uidA, vcardA.getBytes(StandardCharsets.UTF_8)).block();

        // Insert contact into domain B
        String uidB = UUID.randomUUID().toString();
        String vcardB = """
            BEGIN:VCARD
            VERSION:3.0
            PRODID:-//Sabre//Sabre VObject 4.2.2//EN
            UID:%s
            FN:Bob
            EMAIL:bob@domain-b.com
            END:VCARD
            """.formatted(uidB);
        testee.upsertContactDomainMembers(anotherDomain.id(), uidB, vcardB.getBytes(StandardCharsets.UTF_8)).block();

        // Assert domain A contains only contact A
        String resultA = listContactDomainMembersAsVcard(domain);
        assertThat(resultA)
            .containsIgnoringNewLines("UID:%s".formatted(uidA))
            .doesNotContain("bob@domain-b.com");

        // Assert domain B contains only contact B
        String resultB = listContactDomainMembersAsVcard(anotherDomain);
        assertThat(resultB)
            .containsIgnoringNewLines("UID:%s".formatted(uidB))
            .doesNotContain("alice@domain-a.com");
    }

    @Test
    void upsertContactDomainMembersShouldThrowWhenVcardInvalid() {
        OpenPaaSDomain domain = createNewDomainMemberAddressBook();
        String vcardUid = UUID.randomUUID().toString();

        // Missing BEGIN:VCARD
        String invalidVcard = """
            VERSION:3.0
            UID:%s
            FN:Invalid Contact
            EMAIL:invalid@example.com
            END:VCARD
            """.formatted(vcardUid);

        assertThatThrownBy(() -> testee.upsertContactDomainMembers(domain.id(), vcardUid,
            invalidVcard.getBytes(StandardCharsets.UTF_8)).block())
            .isInstanceOf(DavClientException.class);
    }

    @Test
    void upsertContactDomainMembersShouldCreateContactWhenDomainMemberAddressBookHasNotExistedYet() {
        OpenPaaSDomain domain = mongoDBOpenPaaSDomainDAO.add(Domain.of("new-domain" + UUID.randomUUID() + ".tld")).block();
        String vcardUid = UUID.randomUUID().toString();
        String vcard = """
            BEGIN:VCARD
            VERSION:3.0
            PRODID:-//Sabre//Sabre VObject 4.2.2//EN
            UID:%s
            FN:John Doe
            EMAIL;TYPE=Work:john.doe@example.com
            END:VCARD
            """.formatted(vcardUid);

        testee.upsertContactDomainMembers(domain.id(), vcardUid, vcard.getBytes(StandardCharsets.UTF_8)).block();

        // The address book should be created automatically and the contact added
        assertThat(listContactDomainMembersAsVcard(domain))
            .containsIgnoringNewLines("""
                UID:%s
                FN:John Doe
                EMAIL;TYPE=Work:john.doe@example.com""".trim().formatted(vcardUid));
    }

    @Test
    void findContactsDomainMembersByEmailShouldReturnCardsOfThatEmailIgnoringCase() throws Exception {
        // Given two domain member cards of John and a card of Jane
        OpenPaaSDomain domain = createNewDomainMemberAddressBook();
        AddressBookContact john = AddressBookContact.builder().uid("john-1").displayName("John Doe").mail("john@example.com").build();
        AddressBookContact jane = AddressBookContact.builder().uid("jane").displayName("Jane Doe").mail("jane@example.com").build();
        testee.upsertContactDomainMembers(domain.id(), "john-1", john.toVcardBytes()).block();
        testee.upsertContactDomainMembers(domain.id(), "jane", jane.toVcardBytes()).block();

        // When the cards of John's email are looked up
        List<DomainMemberCard> cards = testee.findContactsDomainMembersByEmail(domain.id(), new MailAddress("john@example.com"))
            .collectList().block();

        // Then both cards of John are returned, and Jane's is not
        assertThat(cards).containsExactly(new DomainMemberCard("john-1", john));
    }

    @Test
    void findContactsDomainMembersByEmailShouldReturnEmptyWhenAddressBookDoesNotExist() throws Exception {
        // Given a domain without domain members address book
        OpenPaaSDomain newDomain = mongoDBOpenPaaSDomainDAO.add(Domain.of("new-domain" + UUID.randomUUID() + ".tld")).block();

        // When the cards of an email are looked up
        List<DomainMemberCard> cards = testee.findContactsDomainMembersByEmail(newDomain.id(), new MailAddress("john@example.com"))
            .collectList().block();

        // Then no card is returned
        assertThat(cards).isEmpty();
    }

    @Test
    void listContactDomainMembersShouldReturnEmptyVcardWhenNoContactsExist() {
        OpenPaaSDomain domain = createNewDomainMemberAddressBook();
        assertThat(testee.listContactDomainMembers(domain.id()).blockOptional()).isEmpty();
    }

    @Test
    void listContactDomainMembersShouldTriggerCreateDomainMembersAddressBookWhenNotExists() {
        OpenPaaSDomain newDomain = mongoDBOpenPaaSDomainDAO.add(Domain.of("new-domain" + UUID.randomUUID() + ".tld")).block();

        assertThatCode(() -> testee.listContactDomainMembers(newDomain.id()).block())
            .doesNotThrowAnyException();
        assertThat(testee.listContactDomainMembers(newDomain.id()).blockOptional()).isEmpty();
    }

    @Test
    void deleteContactDomainMembersShouldRemoveSpecifiedContactWhenExists() {
        OpenPaaSDomain domain = createNewDomainMemberAddressBook();

        testee.createDomainMembersAddressBook(domain.id()).block();

        String uid = UUID.randomUUID().toString();
        String vcard = """
            BEGIN:VCARD
            VERSION:3.0
            UID:%s
            FN:John
            EMAIL:john@example.com
            END:VCARD
            """.formatted(uid);
        testee.upsertContactDomainMembers(domain.id(), uid, vcard.getBytes(StandardCharsets.UTF_8)).block();

        testee.deleteContactDomainMembers(domain.id(), uid).block();

        String result = listContactDomainMembersAsVcard(domain);
        assertThat(result).doesNotContain("UID:" + uid);
    }

    @Test
    void deleteContactDomainMembersShouldNotThrowWhenContactDoesNotExist() {
        OpenPaaSDomain domain = createNewDomainMemberAddressBook();
        String c = UUID.randomUUID().toString();
        assertThatCode(() -> testee.deleteContactDomainMembers(domain.id(), UUID.randomUUID().toString()).block())
            .doesNotThrowAnyException();
    }

    @Test
    void deleteContactDomainMembersShouldNotAffectOtherContactsInSameDomain() {
        OpenPaaSDomain domain = createNewDomainMemberAddressBook();
        testee.createDomainMembersAddressBook(domain.id()).block();

        String uid1 = UUID.randomUUID().toString();
        String uid2 = UUID.randomUUID().toString();
        String vcard1 = """
            BEGIN:VCARD
            VERSION:3.0
            UID:%s
            FN:Alice
            END:VCARD
            """.formatted(uid1);
        String vcard2 = """
            BEGIN:VCARD
            VERSION:3.0
            UID:%s
            FN:Bob
            END:VCARD
            """.formatted(uid2);
        testee.upsertContactDomainMembers(domain.id(), uid1, vcard1.getBytes(StandardCharsets.UTF_8)).block();
        testee.upsertContactDomainMembers(domain.id(), uid2, vcard2.getBytes(StandardCharsets.UTF_8)).block();

        testee.deleteContactDomainMembers(domain.id(), uid1).block();

        String result = listContactDomainMembersAsVcard(domain);
        assertThat(result).contains("UID:" + uid2);
        assertThat(result).doesNotContain("UID:" + uid1);
    }

    @Test
    void deleteContactDomainMembersShouldNotAffectOtherDomains() {
        OpenPaaSDomain domain = createNewDomainMemberAddressBook();
        OpenPaaSDomain anotherDomain = createNewDomainMemberAddressBook();

        String sharedUid = UUID.randomUUID().toString();

        String vcard = """
            BEGIN:VCARD
            VERSION:3.0
            UID:%s
            FN:Same UID
            END:VCARD
            """.formatted(sharedUid);
        testee.upsertContactDomainMembers(domain.id(), sharedUid, vcard.getBytes(StandardCharsets.UTF_8)).block();
        testee.upsertContactDomainMembers(anotherDomain.id(), sharedUid, vcard.getBytes(StandardCharsets.UTF_8)).block();

        testee.deleteContactDomainMembers(domain.id(), sharedUid).block();

        String resultDomainA = listContactDomainMembersAsVcard(domain);
        assertThat(resultDomainA).doesNotContain("UID:" + sharedUid);

        String resultDomainB = listContactDomainMembersAsVcard(anotherDomain);
        assertThat(resultDomainB).contains("UID:" + sharedUid);
    }

    @Test
    void deleteContactDomainMembersShouldBeNoOpWhenAddressBookNotCreated() {
        OpenPaaSDomain domain = mongoDBOpenPaaSDomainDAO.add(Domain.of("new-domain" + UUID.randomUUID() + ".tld")).block();
        assertThatThrownBy(() -> testee.deleteContactDomainMembers(domain.id(), "any-uid").block())
            .isInstanceOf(DavClientException.class);
    }

    @Test
    void listUserAddressBookIdsShouldReturnCreatedAddressBook() {
        String addressBookId = "testbook";
        String name = "Test Address Book";
        testee.createUserAddressBook(user.username(), user.id(), addressBookId, name).block();

        var addressBooks = testee.listUserAddressBookIds(user.username(), user.id()).collectList().block();
        assertThat(addressBooks)
            .anySatisfy(addressBook -> {
                assertThat(addressBook.value()).isEqualTo(addressBookId);
                assertThat(addressBook.type()).isEqualTo(CardDavClient.AddressBookType.USER);
            });
    }

    @Test
    void listUserAddressBookIdsShouldReturnDefaultAddressBooksWhenNoCustomCreated() {
        var addressBooks = testee.listUserAddressBookIds(user.username(), user.id()).collectList().block();
        assertThat(addressBooks)
            .containsExactlyInAnyOrder(new CardDavClient.AddressBook("collected", CardDavClient.AddressBookType.SYSTEM),
                new CardDavClient.AddressBook("contacts", CardDavClient.AddressBookType.SYSTEM));
    }

    @Test
    void addressBookTypeShouldReadOnlyRequestedAddressBook() {
        String addressBookId = "testbook";
        testee.createUserAddressBook(user.username(), user.id(), addressBookId, "Test Address Book").block();

        assertThat(testee.addressBookType(user.username(), new AddressBookURL(user.id(), addressBookId)).block())
            .isEqualTo(CardDavClient.AddressBookType.USER);
        assertThat(testee.addressBookType(user.username(), new AddressBookURL(user.id(), "contacts")).block())
            .isEqualTo(CardDavClient.AddressBookType.SYSTEM);
        assertThat(testee.addressBookType(user.username(), new AddressBookURL(user.id(), "missing")).blockOptional())
            .isEmpty();
    }

    @Test
    void listUserAddressBookUrlsShouldReturnAddressBooksOfTheUser() {
        String addressBookId = "testbook";
        testee.createUserAddressBook(user.username(), user.id(), addressBookId, "Test Address Book").block();

        assertThat(testee.listUserAddressBookUrls(user.username(), user.id(), CardDavClient.MirrorAddressBooks.EXCLUDE).collectList().block())
            .contains(new AddressBookURL(user.id(), addressBookId),
                new AddressBookURL(user.id(), "collected"),
                new AddressBookURL(user.id(), "contacts"));
    }

    @Test
    void listUserAddressBookUrlsShouldNotReturnMirrorAddressBooksWhenExcludeMirrors() {
        OpenPaaSUser delegate = sabreDavExtension.newTestUser();
        testee.updateAddressBookShares(user.username(), new AddressBookURL(user.id(), "collected"),
            List.of(new CardDavClient.AddressBookSharee("mailto:" + delegate.username().asString(), 3))).block();

        assertThat(testee.listUserAddressBookUrls(delegate.username(), delegate.id(), CardDavClient.MirrorAddressBooks.EXCLUDE)
            .collectList().block())
            .containsExactlyInAnyOrder(new AddressBookURL(delegate.id(), "collected"),
                new AddressBookURL(delegate.id(), "contacts"));
    }

    @Test
    void listUserAddressBookUrlsShouldReturnMirrorAddressBooksWhenIncludeMirrors() {
        OpenPaaSUser delegate = sabreDavExtension.newTestUser();
        testee.updateAddressBookShares(user.username(), new AddressBookURL(user.id(), "collected"),
            List.of(new CardDavClient.AddressBookSharee("mailto:" + delegate.username().asString(), 3))).block();

        assertThat(testee.listUserAddressBookUrls(delegate.username(), delegate.id(), CardDavClient.MirrorAddressBooks.INCLUDE)
            .collectList().block())
            .hasSize(3)
            .contains(new AddressBookURL(delegate.id(), "collected"),
                new AddressBookURL(delegate.id(), "contacts"));
    }

    @Test
    void canonicalCandidatesShouldExcludeUnreadableBooksOfAnotherHome() {
        OpenPaaSUser reader = sabreDavExtension.newTestUser();
        AddressBookURL published = new AddressBookURL(user.id(), "collected");
        testee.updateAddressBookPublicRight(user.username(), published, true).block();

        assertThat(testee.listCanonicalAddressBookCandidates(reader.username(), user.id()).collectList().block())
            .containsExactly(published);
    }

    @Test
    void canonicalCandidatesShouldReflectDelegationAndRevocationInUserHome() {
        OpenPaaSUser delegate = sabreDavExtension.newTestUser();
        AddressBookURL source = new AddressBookURL(user.id(), "collected");
        testee.updateAddressBookShares(user.username(), source,
            List.of(new CardDavClient.AddressBookSharee("mailto:" + delegate.username().asString(), 2))).block();

        assertThat(testee.listCanonicalAddressBookCandidates(delegate.username(), delegate.id()).collectList().block())
            .contains(source);
        testee.updateAddressBookShares(user.username(), source,
            List.of(new CardDavClient.AddressBookSharee("mailto:" + delegate.username().asString(), 4))).block();

        assertThat(testee.listCanonicalAddressBookCandidates(delegate.username(), delegate.id()).collectList().block())
            .doesNotContain(source);
    }

    @Test
    void canonicalCandidatesShouldExcludeSubscriptionsAfterUnpublishingTheirSource() {
        OpenPaaSUser subscriber = sabreDavExtension.newTestUser();
        AddressBookURL source = new AddressBookURL(user.id(), "collected");
        testee.updateAddressBookPublicRight(user.username(), source, true).block();
        davTestHelper.createAddressBookSubscription(subscriber, "subscribed", "Subscribed book", source).block();

        assertThat(testee.listCanonicalAddressBookCandidates(subscriber.username(), subscriber.id()).collectList().block())
            .contains(source);
        testee.updateAddressBookPublicRight(user.username(), source, false).block();

        assertThat(testee.listCanonicalAddressBookCandidates(subscriber.username(), subscriber.id()).collectList().block())
            .doesNotContain(source);
    }

    @Test
    void canonicalCandidatesShouldFilterDomainBooksByCurrentMemberReadAccess() {
        OpenPaaSDomain domain = mongoDBOpenPaaSDomainDAO.retrieve(Domain.of(DOMAIN)).block();
        testee.createDomainMembersAddressBook(domain.id()).block();
        testee.createDomainAddressBook(domain.id()).block();
        AddressBookURL members = new AddressBookURL(domain.id(), "domain-members");
        AddressBookURL dab = new AddressBookURL(domain.id(), "dab");

        assertThat(testee.listCanonicalAddressBookCandidates(user.username(), domain.id()).collectList().block())
            .contains(members, dab);
        testee.updateDomainMembersAcl(domain.id(), false).block();

        assertThat(testee.listCanonicalAddressBookCandidates(user.username(), domain.id()).collectList().block())
            .contains(dab)
            .doesNotContain(members);
    }

    @Test
    void canonicalCandidatesShouldExcludeForeignDomainBooks() {
        OpenPaaSDomain foreign = createNewDomainMemberAddressBook();
        testee.createDomainAddressBook(foreign.id()).block();

        assertThat(testee.listCanonicalAddressBookCandidates(user.username(), foreign.id()).collectList().block()).isEmpty();
    }

    @Test
    void searchSourcesShouldUseRequesterDomainAndPreserveDelegatedBookOwner() {
        OpenPaaSUser owner = sabreDavExtension.newTestUser();
        OpenPaaSDomain domain = mongoDBOpenPaaSDomainDAO.retrieve(user.username().getDomainPart().orElseThrow()).block();
        AddressBookURL source = new AddressBookURL(owner.id(), "collected");
        testee.updateAddressBookShares(owner.username(), source,
            List.of(new CardDavClient.AddressBookSharee("mailto:" + user.username().asString(), 2))).block();

        assertThat(new SabreContactSearchSourceResolver(testee, mongoDBOpenPaaSDomainDAO).resolve(user).block())
            .contains(new AddressBookContactCollection(domain.id(), new AddressBookURL(user.id(), "contacts")),
                new AddressBookContactCollection(domain.id(), source));
    }

    @Test
    void canonicalCandidatesShouldIncludeDelegatedTeamAndExcludeItAfterRevocation() {
        TeamAddressBook team = createTeamAddressBook();
        testee.updateAddressBookShares(team.domainId(), team.addressBookURL(), new CardDavClient.AddressBookSharingUpdate(
            new CardDavClient.AddressBookSharingUpdate.ShareResource(
                List.of(new CardDavClient.AddressBookSharee("mailto:" + user.username().asString(), 2))))).block();

        assertThat(testee.listCanonicalAddressBookCandidates(user.username(), user.id()).collectList().block())
            .contains(team.addressBookURL());
        testee.updateAddressBookShares(team.domainId(), team.addressBookURL(), new CardDavClient.AddressBookSharingUpdate(
            new CardDavClient.AddressBookSharingUpdate.ShareResource(
                List.of(new CardDavClient.AddressBookSharee("mailto:" + user.username().asString(), 4))))).block();

        assertThat(testee.listCanonicalAddressBookCandidates(user.username(), user.id()).collectList().block())
            .doesNotContain(team.addressBookURL());
    }

    @Test
    void canonicalCandidatesShouldIncludePublicTeamOnlyAfterSubscribingAndExcludeItAfterUnpublishing() {
        TeamAddressBook team = createTeamAddressBook();
        testee.updateAddressBookPublicRight(team.domainId(), team.addressBookURL(), true).block();

        assertThat(testee.listCanonicalAddressBookCandidates(user.username(), user.id()).collectList().block())
            .doesNotContain(team.addressBookURL());
        davTestHelper.createAddressBookSubscription(user, "team-sub", "Subscribed team", team.addressBookURL()).block();

        assertThat(testee.listCanonicalAddressBookCandidates(user.username(), user.id()).collectList().block())
            .contains(team.addressBookURL());
        testee.updateAddressBookPublicRight(team.domainId(), team.addressBookURL(), false).block();

        assertThat(testee.listCanonicalAddressBookCandidates(user.username(), user.id()).collectList().block())
            .doesNotContain(team.addressBookURL());
    }

    private TeamAddressBook createTeamAddressBook() {
        MongoDBTeamAddressBookRepository repository = new MongoDBTeamAddressBookRepository(sabreDavExtension.dockerSabreDavSetup().getMongoDB());
        return new TeamAddressBookService(mongoDBOpenPaaSDomainDAO, repository, testee)
            .create(Domain.of(DOMAIN), "Team " + UUID.randomUUID(), Optional.empty()).block();
    }

    @Test
    void listDomainAddressBookUrlsShouldReturnDomainMembersAddressBook() {
        OpenPaaSDomain domain = createNewDomainMemberAddressBook();

        assertThat(testee.listDomainAddressBookUrls(domain.id(), CardDavClient.MirrorAddressBooks.EXCLUDE).collectList().block())
            .contains(new AddressBookURL(domain.id(), "domain-members"));
    }

    @Test
    void listDomainAddressBookUrlsShouldReturnDomainAddressBook() {
        OpenPaaSDomain domain = mongoDBOpenPaaSDomainDAO.add(Domain.of("new-domain" + UUID.randomUUID() + ".tld")).block();
        davTestHelper.createDomainAddressBook(domain.id()).block();

        assertThat(testee.listDomainAddressBookUrls(domain.id(), CardDavClient.MirrorAddressBooks.EXCLUDE).collectList().block())
            .contains(new AddressBookURL(domain.id(), "dab"));
    }

    @Test
    void reportUserAddressBookContactsShouldReturnContactPathAndCardData() {
        String contactFileName = "abcdef";
        String vcardUid = UUID.randomUUID().toString();
        String vcard = """
            BEGIN:VCARD
            VERSION:3.0
            UID:%s
            FN:John Doe
            EMAIL;TYPE=Work:john.doe@example.com
            END:VCARD
            """.formatted(vcardUid);
        AddressBookURL addressBookURL = new AddressBookURL(user.id(), "collected");
        testee.upsertContact(user.username(), addressBookURL, contactFileName, vcard.getBytes(StandardCharsets.UTF_8)).block();

        assertThat(testee.reportUserAddressBookContacts(user.username(), addressBookURL).block().extractContactObjects())
            .singleElement()
            .satisfies(contact -> {
                assertThat(contact.href().toASCIIString())
                    .isEqualTo("/addressbooks/%s/collected/%s.vcf".formatted(user.id().value(), contactFileName));
                assertThat(contact.etag()).matches("\"[0-9a-f]{32}\"");
                assertThat(contact.cardData()).contains("UID:" + vcardUid);
            });
    }

    @Test
    void reportDomainAddressBookContactsShouldReturnContactPathAndCardData() {
        OpenPaaSDomain domain = createNewDomainMemberAddressBook();
        String vcardUid = UUID.randomUUID().toString();
        String vcard = """
            BEGIN:VCARD
            VERSION:3.0
            UID:%s
            FN:Domain Member
            END:VCARD
            """.formatted(vcardUid);
        testee.upsertContactDomainMembers(domain.id(), vcardUid, vcard.getBytes(StandardCharsets.UTF_8)).block();

        assertThat(testee.reportDomainAddressBookContacts(domain.id(), new AddressBookURL(domain.id(), "domain-members"))
            .block().extractContactObjects())
            .singleElement()
            .satisfies(contact -> {
                assertThat(contact.href().toASCIIString())
                    .isEqualTo("/addressbooks/%s/domain-members/%s.vcf".formatted(domain.id().value(), vcardUid));
                assertThat(contact.cardData()).contains("UID:" + vcardUid);
            });
    }

    @Test
    void deleteUserAddressBookShouldRemoveAddressBook() {
        String addressBookId = "todelete";
        String name = "To Delete";
        testee.createUserAddressBook(user.username(), user.id(), addressBookId, name).block();
        testee.deleteUserAddressBook(user.username(), new AddressBookURL(user.id(), addressBookId)).block();

        assertThat(testee.listUserAddressBookIds(user.username(), user.id()).collectList().block())
            .extracting(CardDavClient.AddressBook::value)
            .doesNotContain(addressBookId);
    }

    @Test
    void deleteUserAddressBookShouldThrowOnError() {
        assertThatThrownBy(() -> testee.deleteUserAddressBook(user.username(), new AddressBookURL(user.id(), "doesnotexist")).block())
            .isInstanceOf(DavClientException.class);
    }

    @Test
    void updateAddressBookPropertiesShouldUpdateProvidedProperties() {
        String addressBookId = "toupdate";
        testee.createUserAddressBook(user.username(), user.id(),
            new CardDavClient.NewAddressBook(addressBookId, "Original name", "Original description")).block();

        testee.updateAddressBookProperties(user.username(), new AddressBookURL(user.id(), addressBookId),
            new CardDavClient.AddressBookPropertiesUpdate(Optional.of("Updated name"), Optional.of("Updated description"))).block();

        assertThatJson(listAddressBooks())
            .withOptions(IGNORING_ARRAY_ORDER, IGNORING_EXTRA_FIELDS)
            .inPath("_embedded.dav:addressbook")
            .isArray()
            .contains(json("""
                {"dav:name": "Updated name", "carddav:description": "Updated description"}
                """));
    }

    @Test
    void updateAddressBookPropertiesShouldNotAlterAbsentProperties() {
        String addressBookId = "toupdate";
        testee.createUserAddressBook(user.username(), user.id(),
            new CardDavClient.NewAddressBook(addressBookId, "Original name", "Original description")).block();

        testee.updateAddressBookProperties(user.username(), new AddressBookURL(user.id(), addressBookId),
            new CardDavClient.AddressBookPropertiesUpdate(Optional.of("Updated name"), Optional.empty())).block();

        assertThatJson(listAddressBooks())
            .withOptions(IGNORING_ARRAY_ORDER, IGNORING_EXTRA_FIELDS)
            .inPath("_embedded.dav:addressbook")
            .isArray()
            .contains(json("""
                {"dav:name": "Updated name", "carddav:description": "Original description"}
                """));
    }

    @Test
    void updateAddressBookPropertiesShouldThrowWhenSystemAddressBook() {
        assertThatThrownBy(() -> testee.updateAddressBookProperties(user.username(), new AddressBookURL(user.id(), "contacts"),
            new CardDavClient.AddressBookPropertiesUpdate(Optional.of("Updated name"), Optional.empty())).block())
            .isInstanceOf(SystemAddressBookException.class);
    }

    @Test
    void deleteContactShouldRemoveSpecifiedContactWhenExists() {
        String addressBook = "collected";
        String vcardUid = UUID.randomUUID().toString();
        String vcardUid2 = UUID.randomUUID().toString();
        String vcard = """
            BEGIN:VCARD
            VERSION:3.0
            UID:%s
            FN:John
            EMAIL:john@example.com
            END:VCARD
            """.formatted(vcardUid);
        String vcard2 = """
            BEGIN:VCARD
            VERSION:3.0
            UID:%s
            FN:Jane
            EMAIL:jane@example.com
            END:VCARD
            """.formatted(vcardUid2);
        AddressBookURL addressBookURL = new AddressBookURL(user.id(), addressBook);
        testee.upsertContact(user.username(), addressBookURL, vcardUid, vcard.getBytes(StandardCharsets.UTF_8)).block();
        testee.upsertContact(user.username(), addressBookURL, vcardUid2, vcard2.getBytes(StandardCharsets.UTF_8)).block();
        testee.deleteContact(user.username(), addressBookURL, vcardUid).block();

        String actual = new String(testee.exportContact(user.username(), addressBookURL).block(), StandardCharsets.UTF_8);
        assertThat(actual).doesNotContain("UID:" + vcardUid);
    }

    @Test
    void deleteContactShouldNotAffectOtherContacts() {
        String addressBook = "collected";
        String vcardUid1 = UUID.randomUUID().toString();
        String vcard1 = """
            BEGIN:VCARD
            VERSION:3.0
            UID:%s
            FN:Alice
            EMAIL:alice@example.com
            END:VCARD
            """.formatted(vcardUid1);
        String vcardUid2 = UUID.randomUUID().toString();
        String vcard2 = """
            BEGIN:VCARD
            VERSION:3.0
            UID:%s
            FN:Bob
            EMAIL:bob@example.com
            END:VCARD
            """.formatted(vcardUid2);
        AddressBookURL addressBookURL = new AddressBookURL(user.id(), addressBook);
        testee.upsertContact(user.username(), addressBookURL, vcardUid1, vcard1.getBytes(StandardCharsets.UTF_8)).block();
        testee.upsertContact(user.username(), addressBookURL, vcardUid2, vcard2.getBytes(StandardCharsets.UTF_8)).block();
        testee.deleteContact(user.username(), addressBookURL, vcardUid1).block();
        String actual = new String(testee.exportContact(user.username(), addressBookURL).block(), StandardCharsets.UTF_8);

        assertThat(actual).contains("UID:" + vcardUid2);
    }

    @Test
    void deleteContactShouldThrowWhenContactDoesNotExist() {
        String addressBook = "collected";
        String vcardUid = UUID.randomUUID().toString();
        assertThatThrownBy(() -> testee.deleteContact(user.username(), new AddressBookURL(user.id(), addressBook), vcardUid).block())
            .isInstanceOf(DavClientException.class);
    }

    @Test
    void deleteContactShouldThrowWhenAddressBookDoesNotExist() {
        String addressBook = "notfound";
        String vcardUid = UUID.randomUUID().toString();
        assertThatThrownBy(() -> testee.deleteContact(user.username(), new AddressBookURL(user.id(), addressBook), vcardUid).block())
            .isInstanceOf(DavClientException.class);
    }

    @Test
    void exportAddressBookShouldReturnContactsWhenNoQueryParams() {
        String addressBook = "collected";
        String vcardUid = UUID.randomUUID().toString();

        String vcard = """
            BEGIN:VCARD
            VERSION:3.0
            UID:%s
            FN:John Doe
            EMAIL:john.doe@example.com
            END:VCARD
            """.formatted(vcardUid);

        testee.upsertContact(user.username(), new AddressBookURL(user.id(), addressBook), vcardUid,
            vcard.getBytes(StandardCharsets.UTF_8)).block();

        AddressBookURL url = new AddressBookURL(user.id(), addressBook);

        byte[] result = testee.exportAddressBook(user.username(), url, Map.of()).block();

        assertThat(new String(result, StandardCharsets.UTF_8))
            .contains("john.doe@example.com");
    }

    @Test
    void exportAddressBookShouldThrowWhenAddressBookNotFound() {
        AddressBookURL url = new AddressBookURL(user.id(), "notfound");
        assertThatThrownBy(() -> testee.exportAddressBook(user.username(), url, Map.of()).block())
            .isInstanceOf(CardDavClient.CardDavExportException.class);
    }

    @Test
    void exportAddressBookShouldNotThrowWhenNoContact() {
        String addressBook = "collected";
        AddressBookURL url = new AddressBookURL(user.id(), addressBook);
        assertThatCode(() -> testee
            .exportAddressBook(user.username(), url, Map.of()).block()).doesNotThrowAnyException();
    }

    @Test
    void exportAddressBookShouldThrowWhenUserHasNoReadPermission() {
        // User A (owner)
        OpenPaaSUser owner = user;

        // User B (unauthorized)
        OpenPaaSUser unauthorizedUser = sabreDavExtension.newTestUser();

        String addressBook = "collected";
        String vcardUid = UUID.randomUUID().toString();

        String vcard = """
            BEGIN:VCARD
            VERSION:3.0
            UID:%s
            FN:Secret Contact
            EMAIL:secret@example.com
            END:VCARD
            """.formatted(vcardUid);

        testee.upsertContact(owner.username(), new AddressBookURL(owner.id(), addressBook), vcardUid,
            vcard.getBytes(StandardCharsets.UTF_8)).block();

        AddressBookURL ownerAddressBookUrl = new AddressBookURL(owner.id(), addressBook);

        assertThatThrownBy(() ->
            testee.exportAddressBook(unauthorizedUser.username(), ownerAddressBookUrl, Map.of()).block())
            .isInstanceOf(CardDavClient.CardDavExportException.class)
            .hasMessageContaining("User did not have the required privileges");
    }

    @Test
    void searchContactsShouldFilterAndSortByFullNameBeforeLimiting() {
        AddressBookURL addressBook = new AddressBookURL(user.id(), "contacts");
        String vcard = """
            BEGIN:VCARD
            VERSION:3.0
            UID:{uid}
            FN:{name}
            END:VCARD
            """;
        testee.upsertContact(user.username(), addressBook, "b", vcard.replace("{uid}", "b")
            .replace("{name}", "Bob Search 1061").getBytes(StandardCharsets.UTF_8)).block();
        testee.upsertContact(user.username(), addressBook, "a", vcard.replace("{uid}", "a")
            .replace("{name}", "Alice Search 1061").getBytes(StandardCharsets.UTF_8)).block();
        testee.upsertContact(user.username(), addressBook, "c", vcard.replace("{uid}", "c")
            .replace("{name}", "Other Contact").getBytes(StandardCharsets.UTF_8)).block();

        ContactSearchResponse result = testee.searchContacts(user.username(), addressBook, "Search 1061", 1).block();

        assertThat(result.items()).hasSize(1);
        assertThatJson(result.items().getFirst().toString())
            .inPath("_links.self.href")
            .isEqualTo("/addressbooks/" + user.id().value() + "/contacts/a.vcf");
        assertThat(result.items().getFirst().path("etag").asText()).isNotBlank();
        assertThat(result.items().getFirst().path("data").get(0).asText()).isEqualTo("vcard");
    }

    @Test
    void searchContactsShouldReturnEmptyWhenNoContactMatches() {
        AddressBookURL addressBook = new AddressBookURL(user.id(), "contacts");

        assertThat(testee.searchContacts(user.username(), addressBook, "no-such-contact", 10).block().items())
            .isEmpty();
    }

    @Test
    void searchContactsShouldRejectUnreadableAddressBook() {
        OpenPaaSUser otherUser = sabreDavExtension.newTestUser();
        AddressBookURL addressBook = new AddressBookURL(user.id(), "contacts");

        assertThatThrownBy(() -> testee.searchContacts(otherUser.username(), addressBook, "", 10).block())
            .isInstanceOfSatisfying(CardDavSearchException.class, error -> assertThat(error.statusCode()).isEqualTo(403));
    }

    @Test
    void searchContactsShouldReturnNotFoundForMissingAddressBook() {
        AddressBookURL addressBook = new AddressBookURL(user.id(), UUID.randomUUID().toString());

        assertThatThrownBy(() -> testee.searchContacts(user.username(), addressBook, "", 10).block())
            .isInstanceOfSatisfying(CardDavSearchException.class, error -> assertThat(error.statusCode()).isEqualTo(404));
    }

    @Test
    void shouldRevokeMemberReadWhilePreservingCardsAndTechnicalTokenWrites() {
        OpenPaaSDomain domain = mongoDBOpenPaaSDomainDAO.retrieve(user.username().getDomainPart().orElseThrow()).block();
        AddressBookURL book = new AddressBookURL(domain.id(), CardDavClient.DOMAIN_MEMBERS_ADDRESS_BOOK_ID);
        String cardUid = UUID.randomUUID().toString();
        byte[] original = domainMemberCard(cardUid, "Directory Member");
        testee.upsertContactDomainMembers(domain.id(), cardUid, original).block();
        assertThat(new String(testee.exportContact(user.username(), book).block(), StandardCharsets.UTF_8)).contains(cardUid);

        testee.updateDomainMembersAcl(domain.id(), false).block();

        assertThatThrownBy(() -> testee.exportContact(user.username(), book).block()).hasMessageContaining("403");
        assertThat(testee.retrieveContactDomainMembers(domain.id(), cardUid).block()).isEqualTo(original);
        byte[] updated = domainMemberCard(cardUid, "Updated Member");
        testee.upsertContactDomainMembers(domain.id(), cardUid, updated).block();
        assertThat(testee.retrieveContactDomainMembers(domain.id(), cardUid).block()).isEqualTo(updated);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldCreateMissingBookWithRequestedMemberAccessOnUpsert(boolean readable) {
        OpenPaaSDomain domain = mongoDBOpenPaaSDomainDAO.retrieve(user.username().getDomainPart().orElseThrow()).block();
        AddressBookURL book = new AddressBookURL(domain.id(), CardDavClient.DOMAIN_MEMBERS_ADDRESS_BOOK_ID);
        String cardUid = UUID.randomUUID().toString();
        byte[] card = domainMemberCard(cardUid, "Directory Member");

        testee.upsertContactDomainMembers(domain.id(), cardUid, card, readable).block();

        assertThat(testee.retrieveContactDomainMembers(domain.id(), cardUid).block()).isEqualTo(card);
        if (readable) {
            assertThat(new String(testee.exportContact(user.username(), book).block(), StandardCharsets.UTF_8)).contains(cardUid);
        } else {
            assertThatThrownBy(() -> testee.exportContact(user.username(), book).block()).hasMessageContaining("403");
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldCreateMissingBookWithRequestedMemberAccessOnList(boolean readable) {
        OpenPaaSDomain domain = mongoDBOpenPaaSDomainDAO.retrieve(user.username().getDomainPart().orElseThrow()).block();
        AddressBookURL book = new AddressBookURL(domain.id(), CardDavClient.DOMAIN_MEMBERS_ADDRESS_BOOK_ID);

        testee.listContactDomainMembers(domain.id(), readable).block();

        assertThat(testee.retrieveDomainAddressBookSyncToken(domain.id(), book).block()).isNotNull();
        if (readable) {
            assertThatCode(() -> testee.exportContact(user.username(), book).block()).doesNotThrowAnyException();
        } else {
            assertThatThrownBy(() -> testee.exportContact(user.username(), book).block()).hasMessageContaining("403");
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldPreserveExistingAclWhenCreatingAnExistingBookOrUpdatingContacts(boolean readable) {
        OpenPaaSDomain domain = mongoDBOpenPaaSDomainDAO.retrieve(user.username().getDomainPart().orElseThrow()).block();
        AddressBookURL book = new AddressBookURL(domain.id(), CardDavClient.DOMAIN_MEMBERS_ADDRESS_BOOK_ID);
        testee.createDomainMembersAddressBook(domain.id(), readable).block();

        testee.createDomainMembersAddressBook(domain.id(), !readable).block();
        testee.upsertContactDomainMembers(domain.id(), "member", domainMemberCard("member", "Member"), !readable).block();
        testee.listContactDomainMembers(domain.id(), !readable).block();

        if (readable) {
            assertThat(new String(testee.exportContact(user.username(), book).block(), StandardCharsets.UTF_8)).contains("UID:member");
        } else {
            assertThatThrownBy(() -> testee.exportContact(user.username(), book).block()).hasMessageContaining("403");
        }
    }

    @Test
    void shouldRestoreMemberReadWithoutRecreatingCards() {
        OpenPaaSDomain domain = mongoDBOpenPaaSDomainDAO.retrieve(user.username().getDomainPart().orElseThrow()).block();
        AddressBookURL book = new AddressBookURL(domain.id(), CardDavClient.DOMAIN_MEMBERS_ADDRESS_BOOK_ID);
        String cardUid = UUID.randomUUID().toString();
        byte[] original = domainMemberCard(cardUid, "Directory Member");
        testee.upsertContactDomainMembers(domain.id(), cardUid, original).block();
        testee.updateDomainMembersAcl(domain.id(), false).block();
        assertThatThrownBy(() -> testee.exportContact(user.username(), book).block()).hasMessageContaining("403");

        testee.updateDomainMembersAcl(domain.id(), true).block();

        assertThat(new String(testee.exportContact(user.username(), book).block(), StandardCharsets.UTF_8)).contains(cardUid);
        assertThat(testee.retrieveContactDomainMembers(domain.id(), cardUid).block()).isEqualTo(original);
    }

    @Test
    void shouldGrantReadToMembersWhoJoinAfterTheAclWasApplied() {
        OpenPaaSDomain domain = mongoDBOpenPaaSDomainDAO.retrieve(user.username().getDomainPart().orElseThrow()).block();
        AddressBookURL book = new AddressBookURL(domain.id(), CardDavClient.DOMAIN_MEMBERS_ADDRESS_BOOK_ID);
        String cardUid = UUID.randomUUID().toString();
        testee.upsertContactDomainMembers(domain.id(), cardUid, domainMemberCard(cardUid, "Directory Member")).block();
        testee.updateDomainMembersAcl(domain.id(), false).block();
        testee.updateDomainMembersAcl(domain.id(), true).block();

        OpenPaaSUser newcomer = sabreDavExtension.newTestUser();

        assertThat(new String(testee.exportContact(newcomer.username(), book).block(), StandardCharsets.UTF_8)).contains(cardUid);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldReturn404WithoutCreatingAMissingBook(boolean readable) {
        OpenPaaSDomain domain = mongoDBOpenPaaSDomainDAO.retrieve(user.username().getDomainPart().orElseThrow()).block();
        AddressBookURL book = new AddressBookURL(domain.id(), CardDavClient.DOMAIN_MEMBERS_ADDRESS_BOOK_ID);
        assertThatThrownBy(() -> testee.retrieveDomainAddressBookSyncToken(domain.id(), book).block())
            .isInstanceOf(AddressBookNotFoundException.class);

        assertThatThrownBy(() -> testee.updateDomainMembersAcl(domain.id(), readable).block())
            .isInstanceOfSatisfying(DavResponseException.class, error -> assertThat(error.statusCode()).isEqualTo(404));

        assertThatThrownBy(() -> testee.retrieveDomainAddressBookSyncToken(domain.id(), book).block())
            .isInstanceOf(AddressBookNotFoundException.class);
    }

    @Test
    void shouldPropagateSabreErrorsForAnUnknownDomain() {
        OpenPaaSId unknownDomain = new OpenPaaSId(new ObjectId().toHexString());

        assertThatThrownBy(() -> testee.updateDomainMembersAcl(unknownDomain, false).block())
            .isInstanceOf(DavClientException.class);
    }

    private byte[] domainMemberCard(String cardUid, String name) {
        return """
            BEGIN:VCARD
            VERSION:3.0
            UID:%s
            FN:%s
            END:VCARD
            """.formatted(cardUid, name).getBytes(StandardCharsets.UTF_8);
    }

    private void upsertContact(OpenPaaSUser owner, AddressBookURL addressBookURL, String fullName) {
        String vcardUid = UUID.randomUUID().toString();
        String vcard = """
            BEGIN:VCARD
            VERSION:3.0
            UID:%s
            FN:%s
            END:VCARD
            """.formatted(vcardUid, fullName);
        testee.upsertContact(owner.username(), addressBookURL, vcardUid, vcard.getBytes(StandardCharsets.UTF_8)).block();
    }

    private OpenPaaSDomain createNewDomainMemberAddressBook() {
        OpenPaaSDomain newDomain = mongoDBOpenPaaSDomainDAO.add(Domain.of("new-domain" + UUID.randomUUID() + ".tld")).block();
        testee.createDomainMembersAddressBook(newDomain.id()).block();
        return newDomain;
    }

    private String listContactDomainMembersAsVcard(OpenPaaSDomain domain) {
        return testee.listContactDomainMembers(domain.id())
            .blockOptional()
            .map(bytes -> new String(bytes, StandardCharsets.UTF_8))
            .orElse("");
    }

    private String listAddressBooks() {
        return new String(testee.listUserAddressBooksAsBytes(user.username(), user.id()).block(), StandardCharsets.UTF_8);
    }

    private static MongoDBOpenPaaSDomainDAO mongoDBOpenPaaSDomainDAO() {
        MongoClient mongoClient = MongoClients.create(sabreDavExtension.dockerSabreDavSetup().getMongoDbIpAddress().toString());
        MongoDatabase database = mongoClient.getDatabase(DATABASE);
        return new MongoDBOpenPaaSDomainDAO(database);
    }
}
