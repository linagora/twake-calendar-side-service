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

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import javax.net.ssl.SSLException;

import org.apache.james.core.MailAddress;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSDomain;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteDocument;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteService;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection.AddressBookContactCollection;
import com.linagora.calendar.storage.contactautocomplete.ContactId;
import com.linagora.calendar.storage.contactautocomplete.MemoryContactAutocompleteService;
import com.linagora.calendar.storage.mongodb.MongoDBOpenPaaSDomainDAO;
import com.linagora.calendar.storage.mongodb.MongoDBOpenPaaSUserDAO;
import com.linagora.calendar.storage.mongodb.MongoDBTeamAddressBookRepository;
import com.mongodb.reactivestreams.client.MongoDatabase;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.http.HttpHeaderNames;
import reactor.core.publisher.Mono;

public class DavContactDeletionTaskStepTest {

    @RegisterExtension
    static SabreDavExtension sabreDavExtension = SabreDavExtension.shared();

    private DavContactDeletionTaskStep testee;
    private CardDavClient cardDavClient;
    private OpenPaaSUser openPaaSUser;
    private OpenPaaSUser openPaaSUser2;
    private OpenPaaSDomain domain;
    private ContactAutocompleteService autocomplete;

    @BeforeEach
    void setUp() throws SSLException {
        cardDavClient = new CardDavClient(sabreDavExtension.dockerSabreDavSetup().davConfiguration(), TECHNICAL_TOKEN_SERVICE_TESTING);
        MongoDatabase mongoDB = sabreDavExtension.dockerSabreDavSetup().getMongoDB();
        MongoDBOpenPaaSDomainDAO domainDAO = new MongoDBOpenPaaSDomainDAO(mongoDB);
        MongoDBOpenPaaSUserDAO userDAO = new MongoDBOpenPaaSUserDAO(mongoDB, domainDAO);
        autocomplete = new MemoryContactAutocompleteService();
        testee = new DavContactDeletionTaskStep(cardDavClient, userDAO,
            new ContactCollectionResolver(userDAO, domainDAO, new MongoDBTeamAddressBookRepository(mongoDB)), autocomplete);

        this.openPaaSUser = sabreDavExtension.newTestUser();
        this.domain = domainDAO.retrieve(openPaaSUser.username().getDomainPart().orElseThrow()).block();
        this.openPaaSUser2 = sabreDavExtension.newTestUser();
    }

    @Test
    void deleteUserDataShouldDeleteNonSystemAddressBooks() {
        String addressBookId = "testbook";
        String name = "Test Address Book";
        cardDavClient.createUserAddressBook(openPaaSUser.username(), openPaaSUser.id(), addressBookId, name).block();
        testee.deleteUserData(openPaaSUser.username()).block();

        assertThat(cardDavClient.listUserAddressBookIds(openPaaSUser.username(), openPaaSUser.id()).collectList().block())
            .extracting(CardDavClient.AddressBook::value)
            .doesNotContain(addressBookId);
    }

    @Test
    void deleteUserDataShouldDeleteContactsInSystemAddressBooks() throws Exception {
        String addressBookId = "collected";
        String vcardUid = UUID.randomUUID().toString();
        String vcard = """
            BEGIN:VCARD
            VERSION:3.0
            UID:%s
            FN:John Doe
            EMAIL:john.doe@example.com
            END:VCARD
            """.formatted(vcardUid);
        AddressBookURL addressBookURL = new AddressBookURL(openPaaSUser.id(), addressBookId);
        cardDavClient.upsertContact(openPaaSUser.username(), addressBookURL, vcardUid, vcard.getBytes(StandardCharsets.UTF_8)).block();
        autocomplete.reindex(new ContactAutocompleteDocument(new AddressBookContactCollection(domain.id(), addressBookURL),
            new ContactId(vcardUid), Optional.of("John Doe"), Set.of(new MailAddress("john.doe@example.com")), Set.of(), Set.of())).block();
        testee.deleteUserData(openPaaSUser.username()).block();

        assertThat(cardDavClient.exportContact(openPaaSUser.username(), addressBookURL).block())
            .isNull();
        assertThat(autocomplete.list(new AddressBookContactCollection(domain.id(), addressBookURL))
            .collectList().block()).isEmpty();
    }

    @Test
    void deleteUserDataShouldNotDeleteOtherUsersAddressBook() {
        String addressBookId = "testbook";
        String name = "Test Address Book";
        cardDavClient.createUserAddressBook(openPaaSUser.username(), openPaaSUser.id(), addressBookId, name).block();
        testee.deleteUserData(openPaaSUser2.username()).block();
        assertThat(cardDavClient.listUserAddressBookIds(openPaaSUser.username(), openPaaSUser.id()).collectList().block())
            .extracting(CardDavClient.AddressBook::value)
            .contains(addressBookId);
    }

    @Test
    void deleteUserDataShouldNotDeleteOtherUsersContacts() {
        String addressBookId = "collected";
        String vcardUid = UUID.randomUUID().toString();
        String vcard = """
            BEGIN:VCARD
            VERSION:3.0
            UID:%s
            FN:John Doe
            EMAIL:john.doe@example.com
            END:VCARD
            """.formatted(vcardUid);
        AddressBookURL addressBookURL = new AddressBookURL(openPaaSUser.id(), addressBookId);
        cardDavClient.upsertContact(openPaaSUser.username(), addressBookURL, vcardUid, vcard.getBytes(StandardCharsets.UTF_8)).block();
        testee.deleteUserData(openPaaSUser2.username()).block();
        String actual = new String(cardDavClient.exportContact(openPaaSUser.username(), addressBookURL).block(), StandardCharsets.UTF_8);

        assertThat(actual).contains("UID:" + vcardUid);
    }

    @Test
    void deleteUserDataShouldDeleteContactsStoredUnderAnotherNameThanTheirUid() {
        AddressBookURL addressBookURL = new AddressBookURL(openPaaSUser.id(), "contacts");
        putRawContact(addressBookURL, "foo.vcf", vcardWithUid("bar"));

        testee.deleteUserData(openPaaSUser.username()).block();

        assertThat(cardDavClient.listUserContactHrefs(openPaaSUser.username(), addressBookURL).collectList().block())
            .isEmpty();
    }

    @Test
    void deleteUserDataShouldDeleteContactsWithoutUid() {
        AddressBookURL addressBookURL = new AddressBookURL(openPaaSUser.id(), "contacts");
        putRawContact(addressBookURL, "no-uid.vcf", """
            BEGIN:VCARD
            VERSION:3.0
            FN:No Uid
            EMAIL:no.uid@example.com
            END:VCARD
            """);

        testee.deleteUserData(openPaaSUser.username()).block();

        assertThat(cardDavClient.listUserContactHrefs(openPaaSUser.username(), addressBookURL).collectList().block())
            .isEmpty();
    }

    @Test
    void deleteUserDataShouldDeleteContactsWithAnEncodedName() {
        AddressBookURL addressBookURL = new AddressBookURL(openPaaSUser.id(), "collected");
        putRawContact(addressBookURL, "%252F.vcf", vcardWithUid(UUID.randomUUID().toString()));
        putRawContact(addressBookURL, "x.VCF", vcardWithUid(UUID.randomUUID().toString()));

        testee.deleteUserData(openPaaSUser.username()).block();

        assertThat(cardDavClient.listUserContactHrefs(openPaaSUser.username(), addressBookURL).collectList().block())
            .isEmpty();
    }

    @Test
    void deleteUserDataShouldBeIdempotent() {
        AddressBookURL addressBookURL = new AddressBookURL(openPaaSUser.id(), "contacts");
        putRawContact(addressBookURL, "foo.vcf", vcardWithUid("bar"));
        testee.deleteUserData(openPaaSUser.username()).block();

        testee.deleteUserData(openPaaSUser.username()).block();

        assertThat(cardDavClient.listUserContactHrefs(openPaaSUser.username(), addressBookURL).collectList().block())
            .isEmpty();
    }

    private static String vcardWithUid(String uid) {
        return """
            BEGIN:VCARD
            VERSION:3.0
            UID:%s
            FN:John Doe
            EMAIL:john.doe@example.com
            END:VCARD
            """.formatted(uid);
    }

    private void putRawContact(AddressBookURL addressBookURL, String encodedFileName, String vcard) {
        Integer status = cardDavClient.httpClientWithImpersonation(openPaaSUser.username())
            .headers(headers -> headers.add(HttpHeaderNames.CONTENT_TYPE, "application/vcard"))
            .put()
            .uri(addressBookURL.asUri().toASCIIString() + "/" + encodedFileName)
            .send(Mono.just(Unpooled.wrappedBuffer(vcard.getBytes(StandardCharsets.UTF_8))))
            .responseSingle((response, buf) -> buf.then(Mono.just(response.status().code())))
            .block();
        assertThat(status).isEqualTo(201);
    }
}
