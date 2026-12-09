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
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.startsWith;

import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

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
import com.linagora.calendar.restapi.routes.PeopleSearchRoute;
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

class PeopleSearchAddressBookFilterRouteTest {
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
     * Stands for esn-sabre, not started by these tests: each address book the requester may read, mapped to its
     * source. The resolution against esn-sabre is tested by AddressBookSearchSourceResolverTest.
     */
    static class FakeAddressBookSearchSourceResolver extends AddressBookSearchSourceResolver {
        private final Map<AddressBookURL, AddressBookURL> readableSourceByAddressBook = new ConcurrentHashMap<>();

        FakeAddressBookSearchSourceResolver() {
            super(null);
        }

        void allow(AddressBookURL addressBook, AddressBookURL source) {
            readableSourceByAddressBook.put(addressBook, source);
        }

        void clear() {
            readableSourceByAddressBook.clear();
        }

        @Override
        public Mono<Set<AddressBookURL>> resolve(OpenPaaSUser requester, Collection<AddressBookURL> requestedAddressBooks) {
            return Mono.just(requestedAddressBooks.stream()
                .map(readableSourceByAddressBook::get)
                .filter(Objects::nonNull)
                .collect(Collectors.toUnmodifiableSet()));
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

        RESOLVER.clear();
        RESOLVER.allow(bobContacts, bobContacts);
        RESOLVER.allow(domainAddressBook, domainAddressBook);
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

    private static String quoted(AddressBookURL addressBook) {
        return "\"" + addressBook.asUri().toASCIIString() + "\"";
    }

    @Test
    void shouldReturnContactsOfTheRequestedPersonalAndDomainAddressBooks(TwakeCalendarGuiceServer server) {
        server.getProbe(ContactSearchProbe.class).index(bobContacts, "Carol Personal", "carol.personal@other.tld");
        server.getProbe(ContactSearchProbe.class).index(domainAddressBook, "Carol Domain", "carol.domain@other.tld");

        String response = search("""
            {
              "q": "carol",
              "objectTypes": ["contact"],
              "limit": 10,
              "addressBookUrls": [%s, %s]
            }""".formatted(quoted(bobContacts), quoted(domainAddressBook)));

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
    void shouldOnlySearchTheRequestedAddressBooks(TwakeCalendarGuiceServer server) {
        server.getProbe(ContactSearchProbe.class).index(bobContacts, "Carol Personal", "carol.personal@other.tld");
        server.getProbe(ContactSearchProbe.class).index(domainAddressBook, "Carol Domain", "carol.domain@other.tld");

        String response = search("""
            {
              "q": "carol",
              "objectTypes": ["contact"],
              "limit": 10,
              "addressBookUrls": [%s]
            }""".formatted(quoted(bobContacts)));

        assertThatJson(response).inPath("$[*].emailAddresses[0].value").isArray().containsExactly("carol.personal@other.tld");
    }

    @Test
    void shouldNotReturnContactsOfUnreadableAddressBooks(TwakeCalendarGuiceServer server) {
        server.getProbe(ContactSearchProbe.class).index(aliceContacts, "Carol Alice", "carol.alice@other.tld");

        String response = search("""
            {
              "q": "carol",
              "objectTypes": ["contact"],
              "limit": 10,
              "addressBookUrls": [%s]
            }""".formatted(quoted(aliceContacts)));

        assertThatJson(response).isArray().isEmpty();
    }

    @Test
    void shouldNotFallBackToTheLegacySearchWhenNoRequestedAddressBookIsReadable(TwakeCalendarGuiceServer server) {
        server.getProbe(MemoryAutoCompleteModule.Probe.class).add(USERNAME.asString(), "carol.legacy@other.tld", "Carol", "Legacy");

        String response = search("""
            {
              "q": "carol",
              "objectTypes": ["contact"],
              "limit": 10,
              "addressBookUrls": [%s]
            }""".formatted(quoted(aliceContacts)));

        assertThatJson(response).isArray().isEmpty();
    }

    @Test
    void shouldSearchTheSourceOfARequestedMirror(TwakeCalendarGuiceServer server) {
        AddressBookURL mirror = new AddressBookURL(bob.id(), "shared-by-alice");
        RESOLVER.allow(mirror, aliceContacts);
        server.getProbe(ContactSearchProbe.class).index(aliceContacts, "Carol Alice", "carol.alice@other.tld");

        String response = search("""
            {
              "q": "carol",
              "objectTypes": ["contact"],
              "limit": 10,
              "addressBookUrls": [%s]
            }""".formatted(quoted(mirror)));

        assertThatJson(response).inPath("$[*].emailAddresses[0].value").isArray().containsExactly("carol.alice@other.tld");
    }

    @Test
    void shouldReturnEachEmailOfAContactOnce(TwakeCalendarGuiceServer server) {
        server.getProbe(ContactSearchProbe.class).index(bobContacts, "Carol", "carol.home@other.tld", "carol.work@other.tld");
        server.getProbe(ContactSearchProbe.class).index(domainAddressBook, "Carol", "carol.work@other.tld");

        String response = search("""
            {
              "q": "carol",
              "objectTypes": ["contact"],
              "limit": 10,
              "addressBookUrls": [%s, %s]
            }""".formatted(quoted(bobContacts), quoted(domainAddressBook)));

        assertThatJson(response).inPath("$[*].emailAddresses[0].value").isArray()
            .containsExactlyInAnyOrder("carol.home@other.tld", "carol.work@other.tld");
    }

    @Test
    void shouldApplyTheLimit(TwakeCalendarGuiceServer server) {
        IntStream.range(0, 5).forEach(index ->
            server.getProbe(ContactSearchProbe.class).index(bobContacts, "Carol " + index, "carol" + index + "@other.tld"));

        String response = search("""
            {
              "q": "carol",
              "objectTypes": ["contact"],
              "limit": 2,
              "addressBookUrls": [%s]
            }""".formatted(quoted(bobContacts)));

        assertThatJson(response).inPath("$[*].emailAddresses[0].value").isArray()
            .containsExactly("carol0@other.tld", "carol1@other.tld");
    }

    @Test
    void shouldReturnNoContactWhenTheFilterIsEmpty(TwakeCalendarGuiceServer server) {
        server.getProbe(ContactSearchProbe.class).index(bobContacts, "Carol Personal", "carol.personal@other.tld");
        server.getProbe(MemoryAutoCompleteModule.Probe.class).add(USERNAME.asString(), "carol.legacy@other.tld", "Carol", "Legacy");

        String response = search("""
            {
              "q": "carol",
              "objectTypes": ["contact"],
              "limit": 10,
              "addressBookUrls": []
            }""");

        assertThatJson(response).isArray().isEmpty();
    }

    @Test
    void shouldKeepTheLegacySearchWhenTheFilterIsOmitted(TwakeCalendarGuiceServer server) {
        server.getProbe(ContactSearchProbe.class).index(bobContacts, "Carol Personal", "carol.personal@other.tld");
        server.getProbe(MemoryAutoCompleteModule.Probe.class).add(USERNAME.asString(), "carol.legacy@other.tld", "Carol", "Legacy");

        String response = search("""
            {
              "q": "carol",
              "objectTypes": ["contact"],
              "limit": 10
            }""");

        assertThatJson(response).inPath("$[*].emailAddresses[0].value").isArray().containsExactly("carol.legacy@other.tld");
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
              "limit": 10,
              "addressBookUrls": [%s]
            }""".formatted(quoted(domainAddressBook)));

        assertThatJson(response).node("[0].objectType").isEqualTo("user");
        assertThatJson(response).node("[0].id").isEqualTo(carolId.value());
    }

    @Test
    void shouldOnlyFilterContactsForMixedObjectTypes(TwakeCalendarGuiceServer server) {
        server.getProbe(ResourceProbe.class).save(bob, "carol-room", "laptop");
        server.getProbe(ContactSearchProbe.class).index(bobContacts, "Carol Personal", "carol.personal@other.tld");
        server.getProbe(ContactSearchProbe.class).index(aliceContacts, "Carol Alice", "carol.alice@other.tld");

        String response = search("""
            {
              "q": "carol",
              "objectTypes": [],
              "limit": 10,
              "addressBookUrls": [%s, %s]
            }""".formatted(quoted(bobContacts), quoted(aliceContacts)));

        assertThatJson(response).inPath("$[*].objectType").isArray().containsExactly("resource", "contact");
        assertThatJson(response).node("[1].emailAddresses[0].value").isEqualTo("carol.personal@other.tld");
    }

    @Test
    void shouldKeepOtherObjectTypesWhenTheFilterIsEmpty(TwakeCalendarGuiceServer server) {
        server.getProbe(ResourceProbe.class).save(bob, "carol-room", "laptop");
        server.getProbe(ContactSearchProbe.class).index(bobContacts, "Carol Personal", "carol.personal@other.tld");

        String response = search("""
            {
              "q": "carol",
              "objectTypes": ["resource", "contact"],
              "limit": 10,
              "addressBookUrls": []
            }""");

        assertThatJson(response).inPath("$[*].objectType").isArray().containsExactly("resource");
    }

    static Stream<Arguments> invalidAddressBookUrls() {
        return Stream.of(
            Arguments.of("null", "Invalid request body: 'addressBookUrls' must be an array"),
            Arguments.of("\"/addressbooks/abc/contacts\"", "Invalid request body: 'addressBookUrls' must be an array"),
            Arguments.of("{}", "Invalid request body: 'addressBookUrls' must be an array"),
            Arguments.of("[null]", "Invalid request body: 'addressBookUrls[0]' must be an address book path /addressbooks/{baseId}/{bookId}"),
            Arguments.of("[42]", "Invalid request body: 'addressBookUrls[0]' must be an address book path /addressbooks/{baseId}/{bookId}"),
            Arguments.of("[\"/addressbooks/abc/contacts\", \"abc/contacts\"]",
                "Invalid request body: 'addressBookUrls[1]' must be an address book path /addressbooks/{baseId}/{bookId}"),
            Arguments.of("[\"https://dav.example.com/addressbooks/abc/contacts\"]",
                "Invalid request body: 'addressBookUrls[0]' must be an address book path /addressbooks/{baseId}/{bookId}"),
            Arguments.of("[\"/addressbooks/abc/contacts/card.vcf\"]",
                "Invalid request body: 'addressBookUrls[0]' must be an address book path /addressbooks/{baseId}/{bookId}"),
            Arguments.of("[\"/addressbooks/abc\"]",
                "Invalid request body: 'addressBookUrls[0]' must be an address book path /addressbooks/{baseId}/{bookId}"),
            Arguments.of("[\"/addressbooks/abc/contacts/\"]",
                "Invalid request body: 'addressBookUrls[0]' must be an address book path /addressbooks/{baseId}/{bookId}"),
            Arguments.of("[\"/addressbooks/../contacts\"]",
                "Invalid request body: 'addressBookUrls[0]' must be an address book path /addressbooks/{baseId}/{bookId}"));
    }

    @ParameterizedTest
    @MethodSource("invalidAddressBookUrls")
    void shouldRejectInvalidAddressBookUrls(String addressBookUrls, String expectedDetails) {
        given()
            .body("""
                {
                  "q": "carol",
                  "objectTypes": ["contact"],
                  "limit": 10,
                  "addressBookUrls": %s
                }""".formatted(addressBookUrls))
        .when()
            .post()
        .then()
            .statusCode(HttpStatus.SC_BAD_REQUEST)
            .body("error.details", equalTo(expectedDetails));
    }

    @Test
    void shouldRejectTheFilterWhenObjectTypesExcludeContacts() {
        given()
            .body("""
                {
                  "q": "carol",
                  "objectTypes": ["user", "resource"],
                  "limit": 10,
                  "addressBookUrls": [%s]
                }""".formatted(quoted(bobContacts)))
        .when()
            .post()
        .then()
            .statusCode(HttpStatus.SC_BAD_REQUEST)
            .body("error.details", startsWith("'addressBookUrls' filters contacts only"));
    }

    @Test
    void shouldRejectTooManyAddressBookUrls() {
        String addressBookUrls = IntStream.rangeClosed(0, PeopleSearchRoute.MAX_ADDRESS_BOOK_URLS)
            .mapToObj(index -> "\"/addressbooks/base/book" + index + "\"")
            .collect(Collectors.joining(","));

        given()
            .body("""
                {
                  "q": "carol",
                  "objectTypes": ["contact"],
                  "limit": 10,
                  "addressBookUrls": [%s]
                }""".formatted(addressBookUrls))
        .when()
            .post()
        .then()
            .statusCode(HttpStatus.SC_BAD_REQUEST);
    }
}
