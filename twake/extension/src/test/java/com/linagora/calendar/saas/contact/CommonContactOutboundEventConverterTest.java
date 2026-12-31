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

package com.linagora.calendar.saas.contact;

import static net.javacrumbs.jsonunit.assertj.JsonAssertions.assertThatJson;
import static net.javacrumbs.jsonunit.assertj.JsonAssertions.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import org.apache.james.core.Domain;
import org.apache.james.core.Username;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.linagora.calendar.saas.contact.CommonContactOutboundEvent.Action;
import com.linagora.calendar.saas.contact.CommonContactOutboundEvent.AddressBookDeletedEvent;
import com.linagora.calendar.storage.MemoryOpenPaaSDomainDAO;
import com.linagora.calendar.storage.MemoryOpenPaaSUserDAO;
import com.linagora.calendar.storage.OpenPaaSDomain;
import com.linagora.calendar.storage.OpenPaaSUser;

import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

class CommonContactOutboundEventConverterTest {
    private static final String CONTACT_PATH = "addressbooks/principal/collected/contact-resource.vcf";
    private static final long SYNC_TOKEN = 42L;
    private static final String ETAG = "\"6b1c3d2e9f0a4b5c8d7e6f5a4b3c2d1e\"";
    private static final int CONCURRENT_CONVERSIONS = 2000;

    private CommonContactEventConverter testee;
    private MemoryOpenPaaSDomainDAO domainDAO;
    private MemoryOpenPaaSUserDAO userDAO;

    @BeforeEach
    void setUp() {
        userDAO = new MemoryOpenPaaSUserDAO();
        domainDAO = new MemoryOpenPaaSDomainDAO();
        testee = new CommonContactEventConverter(userDAO, domainDAO);
    }

    @Test
    void shouldConvertAddressBookDeletionWithoutContactData() throws Exception {
        OpenPaaSUser owner = userDAO.add(Username.of("owner@linagora.com")).block();

        AddressBookDeletedEvent event = testee.convertAddressBookDeletion(
            new SabreAddressBookDeletedNotificationDTO("addressbooks/principal/custom", "principals/users/" + owner.id().value())).block();

        assertThatJson(new String(event.serialize(), StandardCharsets.UTF_8)).isEqualTo("""
            {
              "audience": { "user": "owner@linagora.com" },
              "action": "DELETE",
              "path": "addressbooks/principal/custom"
            }
            """);
    }

    @Test
    void shouldResolveDomainAudienceForAddressBookDeletion() {
        OpenPaaSDomain domain = domainDAO.add(Domain.of("linagora.com")).block();

        AddressBookDeletedEvent event = testee.convertAddressBookDeletion(
            new SabreAddressBookDeletedNotificationDTO("addressbooks/principal/custom", "principals/domains/" + domain.id().value())).block();

        assertThat(event.audience()).isEqualTo(new CommonContactOutboundEvent.Audience.Domain(domain.domain()));
    }

    @Test
    void shouldThrowWhenDeletedAddressBookOwnerCannotBeResolved() {
        assertThatThrownBy(() -> testee.convertAddressBookDeletion(
            new SabreAddressBookDeletedNotificationDTO("addressbooks/principal/custom", "principals/users/unknown")).block())
            .isInstanceOf(CommonContactEventConversionException.class);
    }

    @Test
    void shouldConvertContactData() throws Exception {
        OpenPaaSUser owner = userDAO.add(Username.of("owner@linagora.com")).block();

        CommonContactOutboundEvent event = testee.convert(Action.ADD,
            new SabreContactNotificationDTO(CONTACT_PATH, "principals/users/" + owner.id().value(), """
                BEGIN:VCARD
                VERSION:4.0
                UID:contact-uid
                FN:Alice
                END:VCARD
                """, SYNC_TOKEN, ETAG, Optional.empty())).block();

        assertThatJson(new String(event.serialize(), StandardCharsets.UTF_8)).isEqualTo("""
            {
              "audience": { "user": "owner@linagora.com" },
              "action": "ADD",
              "path": "addressbooks/principal/collected/contact-resource.vcf",
              "uid": "contact-uid",
              "revision": 42,
              "etag": "\\"6b1c3d2e9f0a4b5c8d7e6f5a4b3c2d1e\\"",
              "payload": {
                "@type": "Card",
                "version": "2.0",
                "uid": "contact-uid",
                "name": {
                  "@type": "Name",
                  "full": "Alice"
                },
                "vCardProps": [["version", {}, "text", "4.0"]]
              }
            }
            """);
    }

    @Test
    void shouldResolveUserAudienceFromOwner() {
        OpenPaaSUser owner = userDAO.add(Username.of("owner@linagora.com")).block();

        CommonContactOutboundEvent event = testee.convert(Action.ADD,
            new SabreContactNotificationDTO(CONTACT_PATH, "principals/users/" + owner.id().value(), """
                BEGIN:VCARD
                VERSION:4.0
                UID:contact-uid
                FN:Alice
                END:VCARD
                """, SYNC_TOKEN, ETAG, Optional.empty())).block();

        assertThat(event.audience()).isEqualTo(new CommonContactOutboundEvent.Audience.User(owner.username()));
    }

    @Test
    void shouldResolveDomainAudienceFromDomainOwner() {
        OpenPaaSDomain domain = domainDAO.add(Domain.of("linagora.com")).block();

        CommonContactOutboundEvent event = testee.convert(Action.ADD,
            new SabreContactNotificationDTO(CONTACT_PATH, "principals/domains/" + domain.id().value(), """
                BEGIN:VCARD
                VERSION:4.0
                UID:contact-uid
                FN:Alice
                END:VCARD
                """, SYNC_TOKEN, ETAG, Optional.empty())).block();

        assertThat(event.audience()).isEqualTo(new CommonContactOutboundEvent.Audience.Domain(domain.domain()));
    }

    @Test
    void shouldConvertWorkplaceFqdnToVCardProps() throws Exception {
        // Given a domain member card carrying the workspace host of the member
        OpenPaaSDomain domain = domainDAO.add(org.apache.james.core.Domain.of("org.example.com")).block();

        // When the Sabre notification of that card is converted
        CommonContactOutboundEvent event = testee.convert(Action.ADD,
            new SabreContactNotificationDTO(CONTACT_PATH, "principals/domains/" + domain.id().value(), """
                BEGIN:VCARD
                VERSION:4.0
                UID:contact-uid
                FN:Alice Martin
                N:Martin;Alice;;;
                EMAIL:alice@org.example.com
                X-TWAKE-WORKPLACE-FQDN:alice.org.example.com
                END:VCARD
                """, SYNC_TOKEN, ETAG, Optional.empty())).block();

        // Then the workspace host is published among the vCard properties, for the stack to build the cozy URL
        assertThatJson(new String(event.serialize(), StandardCharsets.UTF_8))
            .inPath("$.payload.vCardProps")
            .isArray()
            .contains(json("""
                ["x-twake-workplace-fqdn", {}, "unknown", "alice.org.example.com"]
                """));
    }

    @Test
    void shouldConvertContactDataWithRevision() throws Exception {
        OpenPaaSUser owner = userDAO.add(Username.of("owner@linagora.com")).block();

        CommonContactOutboundEvent event = testee.convert(Action.UPDATE,
            new SabreContactNotificationDTO(CONTACT_PATH, "principals/users/" + owner.id().value(), """
                BEGIN:VCARD
                VERSION:4.0
                UID:contact-uid
                FN:Alice
                REV:20261030T101500Z
                END:VCARD
                """, SYNC_TOKEN, ETAG, Optional.empty())).block();

        assertThatJson(new String(event.serialize(), StandardCharsets.UTF_8))
            .inPath("$.payload.updated")
            .isEqualTo("\"2026-10-30T10:15:00Z\"");
    }

    @Test
    void shouldConvertContactDataWithDates() throws Exception {
        OpenPaaSUser owner = userDAO.add(Username.of("owner@linagora.com")).block();

        CommonContactOutboundEvent event = testee.convert(Action.UPDATE,
            new SabreContactNotificationDTO(CONTACT_PATH, "principals/users/" + owner.id().value(), """
                BEGIN:VCARD
                VERSION:4.0
                UID:contact-uid
                FN:Alice
                BDAY:19850412
                ANNIVERSARY:20100605
                END:VCARD
                """, SYNC_TOKEN, ETAG, Optional.empty())).block();

        assertThatJson(new String(event.serialize(), StandardCharsets.UTF_8))
            .inPath("$.payload.anniversaries")
            .isObject()
            .hasSize(2);
    }

    @Test
    void shouldConvertContactDataWithTextBirthday() {
        CommonContactOutboundEvent.ContactChangedEvent event = testee.convert(Action.ADD, new CommonContactOutboundEvent.Audience.Unknown(), CONTACT_PATH, """
            BEGIN:VCARD
            VERSION:4.0
            UID:contact-text-birthday
            FN:Alice
            EMAIL:alice@example.com
            BDAY;VALUE=text:circa 1980
            END:VCARD
            """, SYNC_TOKEN, ETAG);

        assertThat(event.payload().path("name").path("full").asText(null))
            .isEqualTo("Alice");
    }

    @Test
    void shouldKeepDateAnniversariesAlongsideTextBirthday() {
        CommonContactOutboundEvent.ContactChangedEvent event = testee.convert(Action.ADD, new CommonContactOutboundEvent.Audience.Unknown(), CONTACT_PATH, """
            BEGIN:VCARD
            VERSION:4.0
            UID:contact-text-birthday
            FN:Alice
            BDAY;VALUE=text:circa 1980
            ANNIVERSARY:20100605
            END:VCARD
            """, SYNC_TOKEN, ETAG);

        assertThatJson(event.payload().toString())
            .inPath("$.anniversaries")
            .isObject()
            .hasSize(1);
    }

    @Test
    void shouldKeepStructuredNameAndAddresses() {
        CommonContactOutboundEvent.ContactChangedEvent event = testee.convert(Action.ADD, new CommonContactOutboundEvent.Audience.Unknown(), CONTACT_PATH, """
            BEGIN:VCARD
            VERSION:4.0
            UID:parser-regression
            FN:Alice Martin
            N:Martin;Alice;;;
            ADR;TYPE=work:;;1 Main St;Paris;;75001;France
            END:VCARD
            """, SYNC_TOKEN, ETAG);

        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(event.payload().path("name").path("components").size())
                .isEqualTo(2);
            softly.assertThat(event.payload().path("addresses").size())
                .isEqualTo(1);
        });
    }

    @Test
    void shouldRefuseCardsTooCostlyToParse() {
        String card = "BEGIN:VCARD\r\nVERSION:3.0\r\nUID:costly\r\nFN:Someone\r\n"
            + "ADR;TYPE=home:;;s\r\n".repeat(25_000)
            + "LABEL;TYPE=work:s\r\n".repeat(25_000)
            + "END:VCARD\r\n";

        assertTimeoutPreemptively(Duration.ofSeconds(5), () ->
            assertThatThrownBy(() -> testee.convert(Action.ADD, new CommonContactOutboundEvent.Audience.Unknown(), CONTACT_PATH, card, SYNC_TOKEN, ETAG))
                .isInstanceOf(CommonContactEventConversionException.class));
    }

    @Test
    void shouldConvertCardsHoldingAnEmbeddedVCardWithoutIt() {
        String card = "BEGIN:VCARD\r\nVERSION:3.0\r\nUID:agent\r\nFN:Someone\r\n"
            + "AGENT:BEGIN:VCARD\\nVERSION:3.0\\n"
            + "ADR;TYPE=home:;;s\\n".repeat(25_000)
            + "LABEL;TYPE=work:s\\n".repeat(25_000)
            + "END:VCARD\r\n"
            + "END:VCARD\r\n";

        CommonContactOutboundEvent.ContactChangedEvent event = assertTimeoutPreemptively(Duration.ofSeconds(5),
            () -> testee.convert(Action.ADD, new CommonContactOutboundEvent.Audience.Unknown(), CONTACT_PATH, card, SYNC_TOKEN, ETAG));

        assertThat(event.payload().path("name").path("full").asText(null))
            .isEqualTo("Someone");
    }

    @Test
    void shouldKeepFormattedNameEqualToUid() {
        CommonContactOutboundEvent.ContactChangedEvent event = testee.convert(Action.ADD, new CommonContactOutboundEvent.Audience.Unknown(), CONTACT_PATH, """
            BEGIN:VCARD
            VERSION:4.0
            UID:contact-uid
            FN:contact-uid
            END:VCARD
            """, SYNC_TOKEN, ETAG);

        assertThat(event.payload().path("name").path("full").asText(null))
            .isEqualTo("contact-uid");
    }

    @Test
    void shouldKeepFormattedNameEqualToUidAlongsideStructuredName() {
        CommonContactOutboundEvent.ContactChangedEvent event = testee.convert(Action.ADD, new CommonContactOutboundEvent.Audience.Unknown(), CONTACT_PATH, """
            BEGIN:VCARD
            VERSION:4.0
            UID:contact-uid
            FN:contact-uid
            N:Martin;Alice;;;
            END:VCARD
            """, SYNC_TOKEN, ETAG);

        assertThat(event.payload().path("name").path("full").asText(null))
            .isEqualTo("contact-uid");
    }

    @Test
    void shouldConvertExtensionPropertyWithTextParameter() {
        CommonContactOutboundEvent.ContactChangedEvent event = testee.convert(Action.ADD, new CommonContactOutboundEvent.Audience.Unknown(), CONTACT_PATH, """
            BEGIN:VCARD
            VERSION:4.0
            UID:contact-text-parameter
            FN:Alice
            EMAIL:alice@example.com
            X-TEST;X-LABEL=Matrix:kept
            END:VCARD
            """, SYNC_TOKEN, ETAG);

        assertThatJson(event.payload().toString())
            .inPath("$.vCardProps")
            .isArray()
            .contains(json("""
                ["x-test", {"x-label": "Matrix"}, "unknown", "kept"]
                """));
    }

    @Test
    void shouldKeepOtherDataOfAContactHoldingAnExtensionPropertyWithTextParameter() {
        CommonContactOutboundEvent.ContactChangedEvent event = testee.convert(Action.ADD, new CommonContactOutboundEvent.Audience.Unknown(), CONTACT_PATH, """
            BEGIN:VCARD
            VERSION:4.0
            UID:contact-text-parameter
            FN:Alice
            EMAIL:alice@example.com
            X-TEST;X-LABEL=Matrix:kept
            END:VCARD
            """, SYNC_TOKEN, ETAG);

        assertThat(event.uid().value()).isEqualTo("contact-text-parameter");
        assertThat(event.payload().path("name").path("full").asText(null)).isEqualTo("Alice");
        assertThat(event.payload().path("emails").toString()).contains("alice@example.com");
    }

    @Test
    void shouldConvertExtensionPropertyWithGroupAndMultiValuedTextParameter() {
        CommonContactOutboundEvent.ContactChangedEvent event = testee.convert(Action.ADD, new CommonContactOutboundEvent.Audience.Unknown(), CONTACT_PATH, """
            BEGIN:VCARD
            VERSION:4.0
            UID:contact-text-parameter
            FN:Alice
            item1.X-TEST;TYPE=home,work;VALUE=text:kept
            X-OTHER;X-INDEX=3:also kept
            END:VCARD
            """, SYNC_TOKEN, ETAG);

        assertThatJson(event.payload().toString())
            .inPath("$.vCardProps")
            .isArray()
            .contains(json("""
                ["x-test", {"group": "item1", "type": ["home", "work"]}, "text", "kept"]
                """), json("""
                ["x-other", {"x-index": 3}, "unknown", "also kept"]
                """));
    }

    @Test
    void shouldNotCarryCustomTimeZonesOverToTheNextContact() {
        String contactWithCustomTimeZone = """
            BEGIN:VCARD
            VERSION:4.0
            UID:contact-with-time-zone
            FN:Alice
            ADR;TZ=+0530:;;1 Main Road;Mumbai;;;India
            END:VCARD
            """;

        CommonContactOutboundEvent.ContactChangedEvent firstEvent = testee.convert(Action.ADD, new CommonContactOutboundEvent.Audience.Unknown(),
            CONTACT_PATH, contactWithCustomTimeZone, SYNC_TOKEN, ETAG);
        CommonContactOutboundEvent.ContactChangedEvent secondEvent = testee.convert(Action.ADD, new CommonContactOutboundEvent.Audience.Unknown(),
            CONTACT_PATH, contactWithCustomTimeZone, SYNC_TOKEN, ETAG);

        assertThat(secondEvent.payload()).isEqualTo(firstEvent.payload());
    }

    @Test
    void shouldSelectTheNameInTheLanguageOfEachContactWhenConvertedConcurrently() {
        String englishContact = """
            BEGIN:VCARD
            VERSION:4.0
            UID:english-contact
            LANGUAGE:en
            FN;ALTID=1;LANGUAGE=en:Alice English
            FN;ALTID=1;LANGUAGE=fr:Alice Francais
            END:VCARD
            """;
        String frenchContact = """
            BEGIN:VCARD
            VERSION:4.0
            UID:french-contact
            LANGUAGE:fr
            FN;ALTID=1;LANGUAGE=en:Bob English
            FN;ALTID=1;LANGUAGE=fr:Bob Francais
            END:VCARD
            """;

        List<String> englishContactNames = Flux.range(0, CONCURRENT_CONVERSIONS)
            .parallel()
            .runOn(Schedulers.parallel())
            .map(i -> i % 2 == 0 ? englishContact : frenchContact)
            .map(cardData -> testee.convert(Action.ADD, new CommonContactOutboundEvent.Audience.Unknown(), CONTACT_PATH, cardData, SYNC_TOKEN, ETAG))
            .filter(event -> event.uid().value().equals("english-contact"))
            .map(event -> event.payload().path("name").path("full").asText(null))
            .sequential()
            .collectList()
            .block();

        assertThat(englishContactNames)
            .hasSize(CONCURRENT_CONVERSIONS / 2)
            .containsOnly("Alice English");
    }

    @Test
    void shouldThrowWhenContactDataHasNoUid() {
        OpenPaaSUser owner = userDAO.add(Username.of("owner@linagora.com")).block();

        assertThatThrownBy(() -> testee.convert(Action.UPDATE,
            new SabreContactNotificationDTO(CONTACT_PATH, "principals/users/" + owner.id().value(), """
                BEGIN:VCARD
                VERSION:4.0
                FN:Alice
                END:VCARD
                """, SYNC_TOKEN, ETAG, Optional.empty())).block())
            .isInstanceOf(CommonContactEventConversionException.class);
    }

    @Test
    void shouldThrowWhenUserOwnerCannotBeResolved() {
        assertThatThrownBy(() -> testee.convert(Action.ADD,
            new SabreContactNotificationDTO(CONTACT_PATH, "principals/users/unknown", """
                BEGIN:VCARD
                VERSION:4.0
                UID:contact-uid
                FN:Alice
                END:VCARD
                """, SYNC_TOKEN, ETAG, Optional.empty())).block())
            .isInstanceOf(CommonContactEventConversionException.class);
    }

    @Test
    void shouldThrowWhenVCardCannotBeConverted() {
        OpenPaaSUser owner = userDAO.add(Username.of("owner@linagora.com")).block();

        assertThatThrownBy(() -> testee.convert(Action.ADD,
            new SabreContactNotificationDTO(CONTACT_PATH, "principals/users/" + owner.id().value(), "not-a-vcard", SYNC_TOKEN, ETAG, Optional.empty())).block())
            .isInstanceOf(CommonContactEventConversionException.class);
    }

    @Test
    void shouldNotLetJSPropShadowTheUid() {
        CommonContactOutboundEvent.ContactChangedEvent event = convert("""
            BEGIN:VCARD
            VERSION:4.0
            UID:contact-uid
            FN:Alice
            JSPROP;JSPTR=uid:"other-uid"
            JSPROP;JSPTR=@type:"Group"
            JSPROP;JSPTR=name/full:"Mallory"
            END:VCARD
            """);

        assertThatJson(event.payload())
            .isObject()
            .containsEntry("uid", "contact-uid")
            .containsEntry("@type", "Card");
        assertThatJson(event.payload()).node("name.full").isEqualTo("Alice");
    }

    @Test
    void shouldKeepVendorJSPropExtensions() {
        CommonContactOutboundEvent.ContactChangedEvent event = convert("""
            BEGIN:VCARD
            VERSION:4.0
            UID:contact-uid
            FN:Alice
            JSPROP;JSPTR="example.com:color":"blue"
            END:VCARD
            """);

        assertThatJson(event.payload()).isObject().containsEntry("example.com:color", "blue");
    }

    @Test
    void shouldRefuseVCardWithTooManyNameComponents() {
        String additionalNames = String.join(",", Collections.nCopies(VCardToJSContact.MAX_NAME_COMPONENTS, "a"));

        assertThatThrownBy(() -> convert("""
            BEGIN:VCARD
            VERSION:4.0
            UID:contact-uid
            FN:Alice
            N:Doe;Alice;%s;;
            END:VCARD
            """.formatted(additionalNames)))
            .isInstanceOf(CommonContactEventConversionException.class)
            .rootCause()
            .hasMessageContaining("name components");
    }

    @Test
    void shouldConvertVCardWithSeveralNameComponents() {
        CommonContactOutboundEvent.ContactChangedEvent event = convert("""
            BEGIN:VCARD
            VERSION:4.0
            UID:contact-uid
            FN:Alice
            N:Doe,Smith;Alice;Jane,Ann;Dr.;Jr.
            END:VCARD
            """);

        assertThatJson(event.payload()).node("name.components").isArray().hasSize(7);
    }

    @Test
    void shouldRefuseVCardWithTooManyProperties() {
        String emails = "EMAIL:alice@example.com\n".repeat(VCardToJSContact.MAX_PROPERTIES);

        assertThatThrownBy(() -> convert("""
            BEGIN:VCARD
            VERSION:4.0
            UID:contact-uid
            FN:Alice
            %sEND:VCARD
            """.formatted(emails)))
            .isInstanceOf(CommonContactEventConversionException.class)
            .rootCause()
            .hasMessageContaining("properties");
    }

    @Test
    void shouldConvertEmailOfInternetType() {
        CommonContactOutboundEvent.ContactChangedEvent event = convert("""
            BEGIN:VCARD
            VERSION:3.0
            UID:contact-uid
            FN:Alice Example
            N:Example;Alice;;;
            EMAIL;TYPE=internet:alice@example.com
            END:VCARD
            """);

        assertThat(event.uid().value()).isEqualTo("contact-uid");
        assertThatJson(event.payload()).node("emails").isEqualTo("""
            {
              "EMAIL-1": {
                "@type": "EmailAddress",
                "address": "alice@example.com"
              }
            }
            """);
    }

    @Test
    void shouldKeepOtherTypesOfAnEmailOfInternetType() {
        CommonContactOutboundEvent.ContactChangedEvent event = convert("""
            BEGIN:VCARD
            VERSION:3.0
            UID:contact-uid
            FN:Alice Example
            EMAIL;TYPE=INTERNET,WORK;TYPE=pref:alice@example.com
            END:VCARD
            """);

        assertThatJson(event.payload()).node("emails.EMAIL-1.contexts").isEqualTo("""
            { "work": true }
            """);
    }

    @Test
    void shouldConvertEmailOfOtherLegacyTypes() {
        CommonContactOutboundEvent.ContactChangedEvent event = convert("""
            BEGIN:VCARD
            VERSION:3.0
            UID:contact-uid
            FN:Alice Example
            EMAIL;TYPE=x400:alice@example.com
            EMAIL;TYPE=aol:bob@example.com
            END:VCARD
            """);

        assertThatJson(event.payload()).node("emails").isObject().hasSize(2);
    }

    @Test
    void shouldConvertTelephoneOfLegacyType() {
        CommonContactOutboundEvent.ContactChangedEvent event = convert("""
            BEGIN:VCARD
            VERSION:3.0
            UID:contact-uid
            FN:Alice Example
            TEL;TYPE=CAR,CELL:+33123456789
            END:VCARD
            """);

        assertThatJson(event.payload()).node("phones.PHONE-1").isEqualTo("""
            {
              "@type": "Phone",
              "number": "+33123456789",
              "features": { "mobile": true }
            }
            """);
    }

    @Test
    void shouldConvertAddressOfLegacyType() {
        CommonContactOutboundEvent.ContactChangedEvent event = convert("""
            BEGIN:VCARD
            VERSION:3.0
            UID:contact-uid
            FN:Alice Example
            ADR;TYPE=dom,postal,HOME:;;1 rue de la Paix;Paris;;75002;France
            END:VCARD
            """);

        assertThatJson(event.payload()).node("addresses.ADR-1.contexts").isEqualTo("""
            { "private": true }
            """);
    }

    private CommonContactOutboundEvent.ContactChangedEvent convert(String vCard) {
        return testee.convert(Action.ADD, new CommonContactOutboundEvent.Audience.Unknown(), CONTACT_PATH, vCard, SYNC_TOKEN, ETAG);
    }
}
