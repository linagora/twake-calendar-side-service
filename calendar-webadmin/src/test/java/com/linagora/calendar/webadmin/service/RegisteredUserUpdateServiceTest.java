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

package com.linagora.calendar.webadmin.service;

import static com.linagora.calendar.storage.TestFixture.TECHNICAL_TOKEN_SERVICE_TESTING;
import static com.linagora.calendar.storage.booking.BookingLinkDAOContract.INSERT_REQUEST;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import javax.net.ssl.SSLException;

import org.apache.commons.configuration2.MapConfiguration;
import org.apache.james.core.Domain;
import org.apache.james.core.Username;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.linagora.calendar.dav.AddressBookContact;
import com.linagora.calendar.dav.CardDavClient;
import com.linagora.calendar.dav.CardDavClient.DomainMemberCard;
import com.linagora.calendar.dav.SabreDavExtension;
import com.linagora.calendar.dav.SabreDavProvisioningService;
import com.linagora.calendar.storage.DomainSettingsResolver;
import com.linagora.calendar.storage.FileUploadConfiguration;
import com.linagora.calendar.storage.OpenPaaSDomain;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.booking.BookingLink;
import com.linagora.calendar.storage.booking.BookingLinkDeletionTaskStep;
import com.linagora.calendar.storage.model.Upload;
import com.linagora.calendar.storage.model.UploadedMimeType;
import com.linagora.calendar.storage.mongodb.MongoDBBookingLinkDAO;
import com.linagora.calendar.storage.mongodb.MongoDBDomainSettingsDAO;
import com.linagora.calendar.storage.mongodb.MongoDBOpenPaaSDomainDAO;
import com.linagora.calendar.storage.mongodb.MongoDBOpenPaaSUserDAO;
import com.linagora.calendar.storage.mongodb.MongoDBUploadedFileDAO;
import com.mongodb.reactivestreams.client.MongoDatabase;

class RegisteredUserUpdateServiceTest {
    private static final String TELEPHONE = "+33612345678";

    @RegisterExtension
    static SabreDavExtension sabreDavExtension = SabreDavExtension.shared();

    private OpenPaaSDomain domain;
    private MongoDBOpenPaaSUserDAO userDAO;
    private MongoDBBookingLinkDAO bookingLinkDAO;
    private MongoDBUploadedFileDAO uploadedFileDAO;
    private CardDavClient cardDavClient;
    private RegisteredUserUpdateService testee;

    @BeforeEach
    void setUp() throws SSLException {
        MongoDatabase mongoDB = sabreDavExtension.dockerSabreDavSetup().getMongoDB();
        domain = sabreDavExtension.dockerSabreDavSetup()
            .getOpenPaaSProvisioningService()
            .createDomainIfAbsent(Domain.of(SabreDavProvisioningService.DOMAIN))
            .block();
        MongoDBOpenPaaSDomainDAO domainDAO = new MongoDBOpenPaaSDomainDAO(mongoDB);
        userDAO = new MongoDBOpenPaaSUserDAO(mongoDB, domainDAO);
        bookingLinkDAO = new MongoDBBookingLinkDAO(mongoDB, Clock.systemUTC());
        cardDavClient = new CardDavClient(sabreDavExtension.dockerSabreDavSetup().davConfiguration(), TECHNICAL_TOKEN_SERVICE_TESTING);
        DomainSettingsResolver domainSettingsResolver = new DomainSettingsResolver(new MongoDBDomainSettingsDAO(mongoDB),
            Set.of(), Set.of(), new MapConfiguration(Map.of()));
        uploadedFileDAO = new MongoDBUploadedFileDAO(mongoDB, FileUploadConfiguration.DEFAULT);
        testee = new RegisteredUserUpdateService(userDAO, bookingLinkDAO, uploadedFileDAO,
            new DomainMemberCardRenaming(cardDavClient, domainDAO, domainSettingsResolver));
    }

    @Test
    void updateShouldUpdateTheUser() {
        OpenPaaSUser user = sabreDavExtension.newTestUser();
        Username renamed = renamedAddress();

        testee.update(user.id(), renamed, "Renamed", "User").block();

        assertThat(userDAO.retrieve(user.id()).block())
            .isEqualTo(new OpenPaaSUser(renamed, user.id(), "Renamed", "User"));
    }

    @Test
    void updateShouldListBookingLinksUnderTheNewAddress() {
        OpenPaaSUser user = sabreDavExtension.newTestUser();
        BookingLink bookingLink = bookingLinkDAO.insert(user.username(), INSERT_REQUEST).block();
        Username renamed = renamedAddress();

        testee.update(user.id(), renamed, user.firstname(), user.lastname()).block();

        assertThat(bookingLinkDAO.findByUsername(renamed).map(BookingLink::publicId).collectList().block())
            .containsExactly(bookingLink.publicId());
        assertThat(bookingLinkDAO.findByUsername(user.username()).collectList().block()).isEmpty();
    }

    @Test
    void updateShouldKeepThePublicBookingPageResolvingItsOwner() {
        OpenPaaSUser user = sabreDavExtension.newTestUser();
        BookingLink bookingLink = bookingLinkDAO.insert(user.username(), INSERT_REQUEST).block();
        Username renamed = renamedAddress();

        testee.update(user.id(), renamed, user.firstname(), user.lastname()).block();

        Username owner = bookingLinkDAO.findByPublicId(bookingLink.publicId()).block().username();
        assertThat(userDAO.retrieve(owner).block().id()).isEqualTo(user.id());
    }

    @Test
    void deletingTheDataOfTheNewAddressShouldDeleteTheBookingLinks() {
        OpenPaaSUser user = sabreDavExtension.newTestUser();
        BookingLink bookingLink = bookingLinkDAO.insert(user.username(), INSERT_REQUEST).block();
        Username renamed = renamedAddress();
        testee.update(user.id(), renamed, user.firstname(), user.lastname()).block();

        new BookingLinkDeletionTaskStep(bookingLinkDAO).deleteUserData(renamed).block();

        assertThat(bookingLinkDAO.findByPublicId(bookingLink.publicId()).blockOptional()).isEmpty();
    }

    @Test
    void updateShouldDeleteTheUploadedFilesOfThePreviousAddress() {
        OpenPaaSUser user = sabreDavExtension.newTestUser();
        byte[] data = "BEGIN:VCALENDAR".getBytes();
        uploadedFileDAO.saveFile(user.username(),
            new Upload("events.ics", UploadedMimeType.TEXT_CALENDAR, Instant.now(), (long) data.length, data)).block();
        Username renamed = renamedAddress();

        testee.update(user.id(), renamed, user.firstname(), user.lastname()).block();

        assertThat(uploadedFileDAO.listFiles(user.username()).collectList().block()).isEmpty();
        assertThat(uploadedFileDAO.listFiles(renamed).collectList().block()).isEmpty();
    }

    @Test
    void updateShouldReplaceTheDomainMemberCardOfThePreviousAddress() throws Exception {
        OpenPaaSUser user = sabreDavExtension.newTestUser();
        addDomainMemberCard(user.username());
        Username renamed = renamedAddress();

        testee.update(user.id(), renamed, "Renamed", "User").block();

        assertThat(domainMemberCards(user.username())).isEmpty();
        assertThat(domainMemberCards(renamed))
            .singleElement()
            .satisfies(card -> {
                assertThat(card.contact().mail()).contains(renamed.asMailAddress());
                assertThat(card.contact().givenName()).contains("Renamed");
                assertThat(card.contact().familyName()).contains("User");
                assertThat(card.contact().displayName()).contains("Renamed User");
                assertThat(card.contact().telephoneNumber()).contains(TELEPHONE);
            });
    }

    @Test
    void updateShouldNotAddADomainMemberCardWhenTheUserHadNone() throws Exception {
        OpenPaaSUser user = sabreDavExtension.newTestUser();
        Username renamed = renamedAddress();

        testee.update(user.id(), renamed, "Renamed", "User").block();

        assertThat(domainMemberCards(renamed)).isEmpty();
    }

    @Test
    void updateShouldKeepTheDomainMemberCardWhenTheAddressIsUnchanged() throws Exception {
        OpenPaaSUser user = sabreDavExtension.newTestUser();
        AddressBookContact contact = addDomainMemberCard(user.username());

        testee.update(user.id(), user.username(), "Renamed", "User").block();

        assertThat(domainMemberCards(user.username()))
            .singleElement()
            .satisfies(card -> assertThat(card.contact().hasSameContentAs(contact)).isTrue());
    }

    private Username renamedAddress() {
        return Username.of("renamed_" + UUID.randomUUID() + "@" + SabreDavProvisioningService.DOMAIN);
    }

    private AddressBookContact addDomainMemberCard(Username username) throws Exception {
        AddressBookContact contact = AddressBookContact.builder()
            .mail(username.asMailAddress())
            .givenName("Previous")
            .familyName("Name")
            .displayName("Previous Name")
            .telephoneNumber(TELEPHONE)
            .build();
        cardDavClient.upsertContactDomainMembers(domain.id(), contact.vcardUid(), contact.toVcardBytes()).block();
        return contact;
    }

    private List<DomainMemberCard> domainMemberCards(Username username) throws Exception {
        return cardDavClient.findContactsDomainMembersByEmail(domain.id(), username.asMailAddress())
            .collectList()
            .block();
    }
}
