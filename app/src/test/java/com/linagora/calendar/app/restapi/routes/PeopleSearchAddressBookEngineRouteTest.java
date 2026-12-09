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

package com.linagora.calendar.app.restapi.routes;

import static io.restassured.RestAssured.given;
import static io.restassured.config.EncoderConfig.encoderConfig;
import static io.restassured.config.RestAssuredConfig.newConfig;
import static net.javacrumbs.jsonunit.assertj.JsonAssertions.assertThatJson;
import static org.apache.james.backends.rabbitmq.RabbitMQExtension.IsolationPolicy.WEAK;

import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import jakarta.inject.Inject;

import org.apache.http.HttpStatus;
import org.apache.james.backends.rabbitmq.RabbitMQExtension;
import org.apache.james.core.Domain;
import org.apache.james.core.MailAddress;
import org.apache.james.core.Username;
import org.apache.james.utils.GuiceProbe;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.github.fge.lambdas.Throwing;
import com.google.common.collect.ImmutableSet;
import com.google.inject.AbstractModule;
import com.google.inject.multibindings.Multibinder;
import com.linagora.calendar.app.AppTestHelper;
import com.linagora.calendar.app.ResourceProbe;
import com.linagora.calendar.app.TwakeCalendarConfiguration;
import com.linagora.calendar.app.TwakeCalendarExtension;
import com.linagora.calendar.app.TwakeCalendarGuiceServer;
import com.linagora.calendar.app.modules.CalendarDataProbe;
import com.linagora.calendar.app.modules.MemoryAutoCompleteModule;
import com.linagora.calendar.dav.AddressBookSearchSourceResolver;
import com.linagora.calendar.restapi.RestApiServerProbe;
import com.linagora.calendar.restapi.routes.people.search.PeopleSearchContactEngine;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.contactsearch.ContactSearchDocument;
import com.linagora.calendar.storage.contactsearch.ContactSearchService;

import io.restassured.RestAssured;
import io.restassured.authentication.PreemptiveBasicAuthScheme;
import io.restassured.builder.RequestSpecBuilder;
import io.restassured.http.ContentType;
import reactor.core.publisher.Mono;

class PeopleSearchAddressBookEngineRouteTest {
    static class ContactSearchProbe implements GuiceProbe {
        private final ContactSearchService contactSearchService;

        @Inject
        ContactSearchProbe(ContactSearchService contactSearchService) {
            this.contactSearchService = contactSearchService;
        }

        void index(AddressBookURL addressBook, String displayName, String... emails) {
            Set<MailAddress> mailAddresses = Stream.of(emails)
                .map(Throwing.function(MailAddress::new))
                .collect(ImmutableSet.toImmutableSet());
            contactSearchService.index(new ContactSearchDocument(addressBook, UUID.randomUUID() + ".vcf", displayName, mailAddresses)).block();
        }
    }

    /**
     * Stands for esn-sabre, not started by these tests: the source address books the requester may read. The
     * resolution against esn-sabre is tested by AddressBookSearchSourceResolverTest.
     */
    static class FakeAddressBookSearchSourceResolver extends AddressBookSearchSourceResolver {
        private volatile Set<AddressBookURL> readableAddressBooks = ImmutableSet.of();

        FakeAddressBookSearchSourceResolver() {
            super(null, null);
        }

        void allow(AddressBookURL... addressBooks) {
            readableAddressBooks = ImmutableSet.copyOf(addressBooks);
        }

        @Override
        public Mono<Set<AddressBookURL>> resolve(OpenPaaSUser requester) {
            return Mono.just(readableAddressBooks);
        }
    }

    private static final String DOMAIN = "open-paas.ltd";
    private static final String PASSWORD = "secret";
    private static final Username USERNAME = Username.fromLocalPartWithDomain("bob", DOMAIN);
    private static final FakeAddressBookSearchSourceResolver RESOLVER = new FakeAddressBookSearchSourceResolver();

    @RegisterExtension
    @Order(1)
    private static final RabbitMQExtension rabbitMQExtension = RabbitMQExtension.singletonRabbitMQ()
        .isolationPolicy(WEAK);

    @RegisterExtension
    @Order(2)
    static TwakeCalendarExtension twakeCalendarExtension = new TwakeCalendarExtension(
        TwakeCalendarConfiguration.builder()
            .configurationFromClasspath()
            .userChoice(TwakeCalendarConfiguration.UserChoice.MEMORY)
            .dbChoice(TwakeCalendarConfiguration.DbChoice.MEMORY),
        AppTestHelper.BY_PASS_MODULE.apply(rabbitMQExtension),
        new AbstractModule() {
            @Override
            protected void configure() {
                bind(PeopleSearchContactEngine.class).toInstance(PeopleSearchContactEngine.ADDRESS_BOOK);
                bind(AddressBookSearchSourceResolver.class).toInstance(RESOLVER);
                Multibinder<GuiceProbe> guiceProbeMultibinder = Multibinder.newSetBinder(binder(), GuiceProbe.class);
                guiceProbeMultibinder.addBinding().to(ResourceProbe.class);
                guiceProbeMultibinder.addBinding().to(ContactSearchProbe.class);
            }
        });

    private OpenPaaSUser bob;
    private AddressBookURL bobContacts;
    private AddressBookURL aliceContacts;
    private AddressBookURL domainAddressBook;

    @AfterAll
    static void afterAll() {
        RestAssured.reset();
    }

    @BeforeEach
    void setUp(TwakeCalendarGuiceServer server) {
        server.getProbe(CalendarDataProbe.class).addDomain(Domain.of(DOMAIN));

        PreemptiveBasicAuthScheme basicAuthScheme = new PreemptiveBasicAuthScheme();
        basicAuthScheme.setUserName(USERNAME.asString());
        basicAuthScheme.setPassword(PASSWORD);

        RestAssured.requestSpecification = new RequestSpecBuilder()
            .setContentType(ContentType.JSON)
            .setAccept(ContentType.JSON)
            .setConfig(newConfig().encoderConfig(encoderConfig().defaultContentCharset(StandardCharsets.UTF_8)))
            .setPort(server.getProbe(RestApiServerProbe.class).getPort().getValue())
            .setBasePath("/api/people/search")
            .setAuth(basicAuthScheme)
            .build();

        server.getProbe(CalendarDataProbe.class).addUser(USERNAME, PASSWORD);
        bob = server.getProbe(CalendarDataProbe.class).getUser(USERNAME);
        bobContacts = new AddressBookURL(bob.id(), "contacts");
        aliceContacts = new AddressBookURL(new OpenPaaSId(UUID.randomUUID().toString()), "contacts");
        domainAddressBook = new AddressBookURL(new OpenPaaSId(UUID.randomUUID().toString()), "dab");

        RESOLVER.allow(bobContacts, domainAddressBook);
    }

    private String search(String body) {
        return given()
            .body(body)
        .when()
            .post()
        .then()
            .statusCode(HttpStatus.SC_OK)
            .extract()
            .body()
            .asString();
    }

    private String searchContacts(String query, int limit) {
        return search("""
            {
              "q": "%s",
              "objectTypes": ["contact"],
              "limit": %d
            }""".formatted(query, limit));
    }

    @Test
    void shouldReturnContactsOfTheReadablePersonalAndDomainAddressBooks(TwakeCalendarGuiceServer server) {
        server.getProbe(ContactSearchProbe.class).index(bobContacts, "Carol Personal", "carol.personal@other.tld");
        server.getProbe(ContactSearchProbe.class).index(domainAddressBook, "Carol Domain", "carol.domain@other.tld");

        String response = searchContacts("carol", 10);

        assertThatJson(response).isEqualTo("""
            [
              {
                "id": "%s",
                "objectType": "contact",
                "names": [ { "displayName": "Carol Domain", "type": "default" } ],
                "emailAddresses": [ { "value": "carol.domain@other.tld", "type": "Work" } ],
                "phoneNumbers": [],
                "photos": [ { "url": "https://twcalendar.linagora.com/api/avatars?email=carol.domain@other.tld", "type": "default" } ]
              },
              {
                "id": "%s",
                "objectType": "contact",
                "names": [ { "displayName": "Carol Personal", "type": "default" } ],
                "emailAddresses": [ { "value": "carol.personal@other.tld", "type": "Work" } ],
                "phoneNumbers": [],
                "photos": [ { "url": "https://twcalendar.linagora.com/api/avatars?email=carol.personal@other.tld", "type": "default" } ]
              }
            ]""".formatted(UUID.nameUUIDFromBytes("carol.domain@other.tld".getBytes(StandardCharsets.UTF_8)),
            UUID.nameUUIDFromBytes("carol.personal@other.tld".getBytes(StandardCharsets.UTF_8))));
    }

    @Test
    void shouldNotReturnContactsOfUnreadableAddressBooks(TwakeCalendarGuiceServer server) {
        server.getProbe(ContactSearchProbe.class).index(bobContacts, "Carol Personal", "carol.personal@other.tld");
        server.getProbe(ContactSearchProbe.class).index(aliceContacts, "Carol Alice", "carol.alice@other.tld");

        String response = searchContacts("carol", 10);

        assertThatJson(response).inPath("$[*].emailAddresses[0].value").isArray().containsExactly("carol.personal@other.tld");
    }

    @Test
    void shouldNotFallBackToTheLegacySearchWhenNoAddressBookIsReadable(TwakeCalendarGuiceServer server) {
        RESOLVER.allow();
        server.getProbe(MemoryAutoCompleteModule.Probe.class).add(USERNAME.asString(), "carol.legacy@other.tld", "Carol", "Legacy");
        server.getProbe(ContactSearchProbe.class).index(aliceContacts, "Carol Alice", "carol.alice@other.tld");

        String response = searchContacts("carol", 10);

        assertThatJson(response).isArray().isEmpty();
    }

    @Test
    void shouldNotReturnTheLegacyAutoCompleteContacts(TwakeCalendarGuiceServer server) {
        server.getProbe(MemoryAutoCompleteModule.Probe.class).add(USERNAME.asString(), "carol.legacy@other.tld", "Carol", "Legacy");
        server.getProbe(ContactSearchProbe.class).index(bobContacts, "Carol Personal", "carol.personal@other.tld");

        String response = searchContacts("carol", 10);

        assertThatJson(response).inPath("$[*].emailAddresses[0].value").isArray().containsExactly("carol.personal@other.tld");
    }

    @Test
    void shouldReturnEachEmailOfAContactOnce(TwakeCalendarGuiceServer server) {
        server.getProbe(ContactSearchProbe.class).index(bobContacts, "Carol", "carol.home@other.tld", "carol.work@other.tld");
        server.getProbe(ContactSearchProbe.class).index(domainAddressBook, "Carol", "carol.work@other.tld");

        String response = searchContacts("carol", 10);

        assertThatJson(response).inPath("$[*].emailAddresses[0].value").isArray()
            .containsExactlyInAnyOrder("carol.home@other.tld", "carol.work@other.tld");
    }

    @Test
    void shouldApplyTheLimit(TwakeCalendarGuiceServer server) {
        IntStream.range(0, 5).forEach(index ->
            server.getProbe(ContactSearchProbe.class).index(bobContacts, "Carol " + index, "carol" + index + "@other.tld"));

        String response = searchContacts("carol", 2);

        assertThatJson(response).inPath("$[*].emailAddresses[0].value").isArray()
            .containsExactly("carol0@other.tld", "carol1@other.tld");
    }

    @Test
    void shouldClassifyAContactOfAnAddressBookAsAUserWhenItMatchesOne(TwakeCalendarGuiceServer server) {
        Username carol = Username.fromLocalPartWithDomain("carol", DOMAIN);
        OpenPaaSId carolId = server.getProbe(CalendarDataProbe.class).addUser(carol, UUID.randomUUID().toString(), "Carol", "User");
        server.getProbe(ContactSearchProbe.class).index(domainAddressBook, "Carol User", carol.asString());

        String response = search("""
            {
              "q": "carol",
              "objectTypes": ["user", "contact"],
              "limit": 10
            }""");

        assertThatJson(response).node("[0].objectType").isEqualTo("user");
        assertThatJson(response).node("[0].id").isEqualTo(carolId.value());
    }

    @Test
    void shouldKeepOtherObjectTypes(TwakeCalendarGuiceServer server) {
        server.getProbe(ResourceProbe.class).save(bob, "carol-room", "laptop");
        server.getProbe(ContactSearchProbe.class).index(bobContacts, "Carol Personal", "carol.personal@other.tld");

        String response = search("""
            {
              "q": "carol",
              "objectTypes": [],
              "limit": 10
            }""");

        assertThatJson(response).inPath("$[*].objectType").isArray().containsExactly("resource", "contact");
        assertThatJson(response).node("[1].emailAddresses[0].value").isEqualTo("carol.personal@other.tld");
    }
}
