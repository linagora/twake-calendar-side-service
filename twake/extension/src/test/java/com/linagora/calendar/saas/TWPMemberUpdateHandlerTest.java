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

package com.linagora.calendar.saas;

import static com.linagora.calendar.storage.TestFixture.TECHNICAL_TOKEN_SERVICE_TESTING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.apache.commons.configuration2.MapConfiguration;
import org.apache.james.core.Domain;
import org.apache.james.core.Username;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.google.common.collect.ImmutableListMultimap;
import com.linagora.calendar.dav.CardDavClient;
import com.linagora.calendar.dav.SabreDavExtension;
import com.linagora.calendar.storage.DomainSettingsResolver;
import com.linagora.calendar.storage.MemoryDomainSettingsDAO;
import com.linagora.calendar.storage.OpenPaaSDomain;
import com.linagora.calendar.storage.UserContactResolver.UserContact;
import com.linagora.calendar.storage.mongodb.MongoDBOpenPaaSDomainDAO;
import com.linagora.calendar.storage.mongodb.MongoDBOpenPaaSUserDAO;
import com.mongodb.reactivestreams.client.MongoDatabase;

import reactor.core.publisher.Mono;

class TWPMemberUpdateHandlerTest {
    private static final String WORK_PHONE = "+33123456789";
    private static final String EXTENSION_PROPERTY = "X-TEST-EXTENSION";

    @RegisterExtension
    static SabreDavExtension sabreDavExtension = SabreDavExtension.shared();

    private TWPMemberUpdateHandler testee;
    private SaaSUserProvisioner provisioner;
    private CardDavClient cardDavClient;
    private OpenPaaSDomain domain;
    private Username alice;
    private Mono<Optional<UserContact>> directory;

    @BeforeEach
    void setUp() throws Exception {
        MongoDatabase mongoDB = sabreDavExtension.dockerSabreDavSetup().getMongoDB();
        MongoDBOpenPaaSDomainDAO domainDAO = new MongoDBOpenPaaSDomainDAO(mongoDB);
        cardDavClient = new CardDavClient(sabreDavExtension.dockerSabreDavSetup().davConfiguration(), TECHNICAL_TOKEN_SERVICE_TESTING);
        DomainSettingsResolver domainSettingsResolver = new DomainSettingsResolver(
            new MemoryDomainSettingsDAO(), Set.of(), Set.of(), new MapConfiguration(Map.of()));
        provisioner = new SaaSUserProvisioner(new MongoDBOpenPaaSUserDAO(mongoDB, domainDAO), domainDAO,
            cardDavClient, domainSettingsResolver, username -> Mono.defer(() -> directory));
        testee = new TWPMemberUpdateHandler(provisioner);
        domain = domainDAO.add(Domain.of("test-domain-" + UUID.randomUUID() + ".tld")).block();
        alice = Username.fromLocalPartWithDomain("alice", domain.domain());
    }

    @Test
    void shouldWriteWorkPhoneAndExtensionOfDirectoryOnCard() {
        // Given a member with a card, who then gets a work number and an extension in the directory
        directory = Mono.just(Optional.of(aliceContact().build()));
        addCard();
        directory = Mono.just(Optional.of(aliceContact()
            .telephoneNumber(Optional.of(WORK_PHONE))
            .extraProperties(ImmutableListMultimap.of(EXTENSION_PROPERTY, "1234"))
            .build()));

        // When the b2b.member.updated event of that member is handled
        handleMemberUpdated();

        // Then the card of the member carries both
        assertThat(cards()).singleElement().asString()
            .contains(WORK_PHONE)
            .contains(EXTENSION_PROPERTY + ":1234");
    }

    @Test
    void shouldRemoveWorkPhoneAndExtensionFromCard() {
        // Given a member whose card carries a work number and an extension, both then removed from the directory
        directory = Mono.just(Optional.of(aliceContact()
            .telephoneNumber(Optional.of(WORK_PHONE))
            .extraProperties(ImmutableListMultimap.of(EXTENSION_PROPERTY, "1234"))
            .build()));
        addCard();
        directory = Mono.just(Optional.of(aliceContact().build()));

        // When the b2b.member.updated event of that member is handled
        handleMemberUpdated();

        // Then the card of the member carries neither
        assertThat(cards()).singleElement().asString()
            .contains("Alice Martin")
            .doesNotContain("TEL")
            .doesNotContain(EXTENSION_PROPERTY);
    }

    @Test
    void shouldFailAndKeepCardWhenDirectoryFails() {
        // Given a member whose card carries a work number, and a failing directory
        directory = Mono.just(Optional.of(aliceContact().telephoneNumber(Optional.of(WORK_PHONE)).build()));
        addCard();
        directory = Mono.error(new RuntimeException("LDAP is down"));

        // When the b2b.member.updated event of that member is handled
        // Then the handling fails, so that the event goes to the dead letter queue, and the card is kept
        assertThatThrownBy(this::handleMemberUpdated)
            .hasMessageContaining("LDAP is down");
        assertThat(cards()).singleElement().asString().contains(WORK_PHONE);
    }

    @Test
    void shouldNotWriteCardWhenMemberUnknownToDirectory() {
        // Given a member the directory does not know, as after a deletion
        directory = Mono.just(Optional.empty());

        // When the b2b.member.updated event of that member is handled
        handleMemberUpdated();

        // Then no card is written
        assertThat(cards()).isEmpty();
    }

    @Test
    void shouldNotAddCardWhenMemberHasNone() {
        // Given a member of the directory without a card, as after an LDAP sync whose filter excludes that member
        directory = Mono.just(Optional.of(aliceContact().build()));

        // When the b2b.member.updated event of that member is handled
        handleMemberUpdated();

        // Then no card is added
        assertThat(cards()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"username\": \"alice\"}", "{\"username\": \"alice\", \"email\": null}"})
    void shouldIgnoreMemberWithoutEmail(String event) {
        assertThatCode(() -> handle(event)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"email\": \" \"}", "{\"email\": 12}"})
    void shouldFailWhenEmailIsInvalid(String event) {
        assertThatThrownBy(() -> handle(event))
            .hasMessageContaining("email");
    }

    @ParameterizedTest
    @ValueSource(strings = {"not json", "[]"})
    void shouldFailWhenEventIsMalformed(String event) {
        assertThatThrownBy(() -> handle(event)).isInstanceOf(Exception.class);
    }

    private UserContact.Builder aliceContact() {
        return UserContact.builder().displayName(Optional.of("Alice Martin"));
    }

    private void addCard() {
        provisioner.addToDomainAddressBook(alice).block();
    }

    private void handleMemberUpdated() {
        handle("""
            {
                "organizationId": "org1234",
                "username": "alice",
                "email": "%s",
                "workPhone": "+33999999999"
            }
            """.formatted(alice.asString()));
    }

    private void handle(String event) {
        testee.handleMessage(event.getBytes(StandardCharsets.UTF_8)).block();
    }

    private List<String> cards() {
        return Mono.fromCallable(alice::asMailAddress)
            .flatMapMany(mail -> cardDavClient.findContactsDomainMembersByEmail(domain.id(), mail))
            .map(card -> card.contact().toVcardString())
            .collectList()
            .block();
    }
}
