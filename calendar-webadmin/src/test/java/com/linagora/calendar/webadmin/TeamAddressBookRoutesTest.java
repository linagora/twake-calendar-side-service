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

package com.linagora.calendar.webadmin;

import static com.linagora.calendar.storage.TestFixture.TECHNICAL_TOKEN_SERVICE_TESTING;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.matchesPattern;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import javax.net.ssl.SSLException;

import org.apache.james.core.Domain;
import org.apache.james.core.Username;
import org.apache.james.json.DTOConverter;
import org.apache.james.server.task.json.dto.AdditionalInformationDTO;
import org.apache.james.server.task.json.dto.AdditionalInformationDTOModule;
import org.apache.james.task.Hostname;
import org.apache.james.task.MemoryTaskManager;
import org.apache.james.task.TaskExecutionDetails;
import org.apache.james.task.TaskManager;
import org.apache.james.webadmin.WebAdminServer;
import org.apache.james.webadmin.routes.TasksRoutes;
import org.apache.james.webadmin.utils.JsonTransformer;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableSet;
import com.linagora.calendar.dav.CardDavClient;
import com.linagora.calendar.dav.CardDavClient.AddressBookSharee;
import com.linagora.calendar.dav.DavClientException;
import com.linagora.calendar.dav.DavResponseException;
import com.linagora.calendar.dav.SabreDavExtension;
import com.linagora.calendar.dav.TeamAddressBookService;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSDomain;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.OpenPaaSUserDAO;
import com.linagora.calendar.storage.model.TeamAddressBook;
import com.linagora.calendar.storage.mongodb.MongoDBOpenPaaSDomainDAO;
import com.linagora.calendar.storage.mongodb.MongoDBOpenPaaSUserDAO;
import com.linagora.calendar.storage.mongodb.MongoDBTeamAddressBookRepository;
import com.linagora.calendar.webadmin.service.AddressBookImportService;
import com.linagora.calendar.webadmin.task.DomainAddressBookImportTaskAdditionalInformationDTO;
import com.mongodb.reactivestreams.client.MongoDatabase;

import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.response.ValidatableResponse;
import reactor.core.publisher.Mono;

class TeamAddressBookRoutesTest {
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @RegisterExtension
    static SabreDavExtension sabreDavExtension = SabreDavExtension.shared();

    private final List<TeamAddressBook> ownedBooks = new ArrayList<>();
    private WebAdminServer webAdminServer;
    private MongoDatabase mongoDB;
    private MongoDBTeamAddressBookRepository repository;
    private OpenPaaSUserDAO userDAO;
    private CardDavClient cardDavClient;
    private TeamAddressBookService service;
    private OpenPaaSDomain domain;
    private OpenPaaSDomain otherDomain;

    @BeforeEach
    void setUp() throws SSLException {
        mongoDB = sabreDavExtension.dockerSabreDavSetup().getMongoDB();
        MongoDBOpenPaaSDomainDAO domainDAO = new MongoDBOpenPaaSDomainDAO(mongoDB);
        userDAO = new MongoDBOpenPaaSUserDAO(mongoDB, domainDAO);
        repository = new MongoDBTeamAddressBookRepository(mongoDB);
        cardDavClient = new CardDavClient(sabreDavExtension.dockerSabreDavSetup().davConfiguration(), TECHNICAL_TOKEN_SERVICE_TESTING);
        service = new TeamAddressBookService(domainDAO, repository, cardDavClient);
        domain = domainDAO.add(Domain.of("team-" + newId() + ".tld")).block();
        otherDomain = domainDAO.add(Domain.of("other-" + newId() + ".tld")).block();

        TaskManager taskManager = new MemoryTaskManager(new Hostname("foo"));
        webAdminServer = WebAdminUtils.createWebAdminServer(
                new TeamAddressBookRoutes(service, cardDavClient, userDAO, new AddressBookImportService(cardDavClient), taskManager),
                new TasksRoutes(taskManager, new JsonTransformer(),
                    new DTOConverter<>(ImmutableSet.<AdditionalInformationDTOModule<? extends TaskExecutionDetails.AdditionalInformation, ? extends AdditionalInformationDTO>>builder()
                        .add(DomainAddressBookImportTaskAdditionalInformationDTO.module())
                        .build())))
            .start();

        RestAssured.requestSpecification = WebAdminUtils.buildRequestSpecification(webAdminServer).build();
    }

    @AfterEach
    void tearDown() {
        try {
            // The shared Sabre extension does not clean team_addressbooks. Only remove books owned by this test.
            ownedBooks.forEach(book -> service.delete(
                book.domainId().equals(domain.id()) ? domain.domain() : otherDomain.domain(), book.id()).block());
        } finally {
            webAdminServer.destroy();
        }
    }

    @Test
    void createShouldPersistExactlyTheTeamMetadataAndProvisionDav() throws IOException {
        String id = create(domain, """
            {"dav:name":"Sales team","carddav:description":"Team contacts"}
            """);

        assertMetadata(id, domain, "Sales team");
        JsonNode metadata = details(domain, id);
        assertThat(metadata.path("dav:name").asText()).isEqualTo("Sales team");
        assertThat(metadata.path("carddav:description").asText()).isEqualTo("Team contacts");
        assertThat(metadata.path("type").asText()).isEqualTo("team");
        assertThat(metadata.at("/_links/self/href").asText()).isEqualTo(davHref(id));
        assertThat(metadata).isEqualTo(davMetadata(domain, id));
    }

    @Test
    void createShouldGenerateDistinctObjectIdsWhenIdAndDescriptionAreOmitted() throws IOException {
        String first = createBook(domain);
        String second = createBook(domain);

        assertThat(first).matches("[0-9a-f]{24}").isNotEqualTo(second);
        assertThat(second).matches("[0-9a-f]{24}");
        assertMetadata(first, domain, "Team contacts");
        assertThat(details(domain, first).path("dav:name").asText()).isEqualTo("Team contacts");
        assertThat(details(domain, second).at("/_links/self/href").asText()).isEqualTo(davHref(second));
    }

    @Test
    void generatedIdShouldBeAcceptedInUppercaseForSubsequentOperations() throws IOException {
        String id = createBook(domain);
        String uppercase = id.toUpperCase(Locale.US);

        assertThat(details(domain, uppercase).at("/_links/self/href").asText()).isEqualTo(davHref(id));
        patch(uppercase, "{\"dav:name\":\"Canonical book\"}");
        assertMetadata(id, domain, "Canonical book");
        assertCount(uppercase, 0);
        given().when().delete(bookPath(domain, uppercase)).then().statusCode(204);
        assertThat(repository.retrieve(new OpenPaaSId(id)).blockOptional()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{}", "{\"dav:name\":null}", "{\"dav:name\":\"\"}", "{\"dav:name\":\"   \"}",
        "{\"dav:name\":\"Team\",\"id\":\"0123456789abcdef01234567\"}",
        "{\"dav:name\":\"Team\",\"id\":\"not-an-object-id\"}",
        "{\"dav:name\":\"Team\",\"id\":\"\"}",
        "{\"dav:name\":\"Team\",\"unknown\":true}", "not json", "null", "[]"
    })
    void createShouldRejectInvalidPayloadWithoutPersistingMetadata(String body) {
        given()
            .contentType(ContentType.JSON)
            .body(body)
        .when()
            .post(basePath(domain))
        .then()
            .statusCode(400)
            .body("type", is("InvalidArgument"));

        assertThat(repository.listByDomain(domain.id()).collectList().block()).isEmpty();
    }

    @Test
    void listShouldReturnFullSabreEntriesWithWebAdminSelfLinkAndDomainScoping() throws IOException {
        String first = create(domain, """
            {"dav:name":"First team","carddav:description":"First description"}
            """);
        String second = createBook(domain);
        String foreign = createBook(otherDomain);
        upsertContact(first, "listed-contact", "Listed contact");

        JsonNode response = list(domain);
        assertThat(response.at("/_links/self/href").asText()).isEqualTo(basePath(domain));
        List<JsonNode> entries = new ArrayList<>();
        response.path("_embedded").path("dav:addressbook").forEach(entries::add);
        assertThat(entries).containsExactlyInAnyOrder(davMetadata(domain, first), davMetadata(domain, second));
        assertThat(list(otherDomain).path("_embedded").path("dav:addressbook"))
            .containsExactly(davMetadata(otherDomain, foreign));
        assertThat(details(domain, first)).isEqualTo(davMetadata(domain, first));
        assertThat(details(domain, first).has("_embedded")).isFalse();
        assertCount(first, 1);
    }

    @Test
    void listShouldReturnAnEmptyHalEnvelopeForDomainWithoutBooks() throws IOException {
        createBook(otherDomain);

        assertThat(list(domain)).isEqualTo(OBJECT_MAPPER.readTree("""
            {"_links":{"self":{"href":"%s"}},"_embedded":{"dav:addressbook":[]}}
            """.formatted(basePath(domain))));
    }

    @Test
    void patchShouldUpdateNameAndDescriptionInDavAndOnlyNameInMetadata() throws IOException {
        String id = createBook(domain);

        patch(id, """
            {"dav:name":"New name","carddav:description":"New description"}
            """);

        assertMetadata(id, domain, "New name");
        assertThat(details(domain, id).path("dav:name").asText()).isEqualTo("New name");
        assertThat(details(domain, id).path("carddav:description").asText()).isEqualTo("New description");
        assertThat(details(domain, id).path("type").asText()).isEqualTo("team");
    }

    @Test
    void patchShouldPreserveOmittedFieldsAndAllowClearingDescription() throws IOException {
        String id = create(domain, """
            {"dav:name":"Original name","carddav:description":"Original description"}
            """);

        patch(id, "{\"carddav:description\":\"Changed description\"}");
        assertMetadata(id, domain, "Original name");
        assertThat(details(domain, id).path("dav:name").asText()).isEqualTo("Original name");
        assertThat(details(domain, id).path("carddav:description").asText()).isEqualTo("Changed description");

        patch(id, "{\"dav:name\":\"Changed name\"}");
        assertMetadata(id, domain, "Changed name");
        assertThat(details(domain, id).path("carddav:description").asText()).isEqualTo("Changed description");

        patch(id, "{\"carddav:description\":\"\"}");
        assertThat(details(domain, id).path("dav:name").asText()).isEqualTo("Changed name");
        assertThat(details(domain, id).path("carddav:description").asText()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{}", "{\"dav:name\":\"\"}", "{\"dav:name\":\"   \"}", "{\"dav:name\":null}",
        "{\"carddav:description\":null}", "{\"unknown\":\"value\"}", "not json", "null", "[]"
    })
    void patchShouldRejectInvalidPayloadAndPreserveDavAndMetadata(String body) throws IOException {
        String id = createBook(domain);
        JsonNode original = details(domain, id);

        given()
            .contentType(ContentType.JSON)
            .body(body)
        .when()
            .patch(bookPath(domain, id))
        .then()
            .statusCode(400)
            .body("type", is("InvalidArgument"));

        assertMetadata(id, domain, "Team contacts");
        assertThat(details(domain, id)).isEqualTo(original);
    }

    @Test
    void deleteShouldRemoveDavBookAndCardsAndMetadataAndBeIdempotent() throws IOException {
        String id = createBook(domain);
        upsertContact(id, "deleted-contact", "Deleted contact");
        assertCount(id, 1);

        given().when().delete(bookPath(domain, id)).then().statusCode(204);
        given().when().delete(bookPath(domain, id)).then().statusCode(204);
        given().when().delete(bookPath(domain, newId())).then().statusCode(204);

        assertThat(repository.retrieve(new OpenPaaSId(id)).blockOptional()).isEmpty();
        assertThat(Mono.from(mongoDB.getCollection(MongoDBTeamAddressBookRepository.COLLECTION)
            .find(new Document("_id", new ObjectId(id))).first()).blockOptional()).isEmpty();
        assertThatThrownBy(() -> cardDavClient.reportDomainAddressBookContacts(domain.id(), bookURL(id)).block())
            .isInstanceOf(DavClientException.class);
        given().when().get(bookPath(domain, id)).then().statusCode(404);
    }

    @Test
    void allBookOperationsShouldHideOtherDomainsAndWrongDomainDeleteShouldNotMutate() throws IOException {
        String id = createBook(domain);
        upsertContact(id, "scoped-contact", "Scoped contact");
        JsonNode original = details(domain, id);

        assertBookOperationsFail(otherDomain.domain().asString(), id, 404);
        given().when().delete(bookPath(otherDomain, id)).then().statusCode(204);

        assertMetadata(id, domain, "Team contacts");
        assertThat(details(domain, id)).isEqualTo(original);
        assertThat(exportBook(id)).contains("UID:scoped-contact");
        assertCount(id, 1);
    }

    @Test
    void allBookOperationsExceptIdempotentDeleteShouldReturn404ForUnknownBook() {
        String id = newId();

        assertBookOperationsFail(domain.domain().asString(), id, 404);
        given().when().delete(bookPath(domain, id)).then().statusCode(204);
    }

    @ParameterizedTest
    @MethodSource("domainErrorCases")
    void allOperationsShouldRejectUnknownOrInvalidDomain(String domainName, int status) {
        String base = "/domains/" + domainName + "/team-addressbooks";
        given().when().get(base).then().statusCode(status);
        given().body("{\"dav:name\":\"Team\"}").when().post(base).then().statusCode(status);
        String id = newId();
        assertBookOperationsFail(domainName, id, status);
        given().when().delete(base + "/" + id).then().statusCode(status);
    }

    static Stream<Arguments> domainErrorCases() {
        return Stream.of(
            Arguments.of("missing-" + newId() + ".tld", 404),
            Arguments.of("invalid@domain", 400));
    }

    @Test
    void contactCountAndExportShouldHandleEmptyAndPopulatedBooksIndependently() {
        String id = createBook(domain);
        String otherId = createBook(domain);
        upsertContact(otherId, "not-counted", "Other book");
        assertCount(id, 0);
        assertThat(exportBook(id)).isEmpty();

        upsertContact(id, "counted-1", "First contact");
        upsertContact(id, "counted-2", "Second contact");

        assertCount(id, 2);
        assertThat(exportBook(id))
            .contains("BEGIN:VCARD", "UID:counted-1", "FN:First contact", "UID:counted-2", "FN:Second contact")
            .doesNotContain("not-counted");
    }

    @Test
    void importShouldCompleteWithDomainTaskDetailsAndCounters() {
        String id = createBook(domain);
        String taskId = importBook(id, vcard("imported-1", "First imported contact") + vcard("imported-2", "Second imported contact"));

        awaitTask(taskId)
            .body("type", is("domain-addressbook-import"))
            .body("additionalInformation.domain", is(domain.domain().asString()))
            .body("additionalInformation.addressBookId", is(id))
            .body("additionalInformation.totalContactCount", is(2))
            .body("additionalInformation.importedContactCount", is(2))
            .body("additionalInformation.failedContactCount", is(0));
        assertCount(id, 2);
        assertThat(exportBook(id)).contains("UID:imported-1", "FN:First imported contact", "UID:imported-2", "FN:Second imported contact");
    }

    @Test
    void reimportShouldUpdateMatchingUidWithoutDuplicatingOrLosingOtherContacts() {
        String id = createBook(domain);
        awaitTask(importBook(id, vcard("updated", "Original name") + vcard("untouched", "Untouched contact")));

        awaitTask(importBook(id, vcard("updated", "Updated name")))
            .body("additionalInformation.totalContactCount", is(1))
            .body("additionalInformation.importedContactCount", is(1))
            .body("additionalInformation.failedContactCount", is(0));

        assertCount(id, 2);
        assertThat(exportBook(id)).contains("FN:Updated name", "UID:untouched", "FN:Untouched contact").doesNotContain("FN:Original name");
    }

    @Test
    void exportedVcardsShouldBeImportableIntoAnotherTeamBook() {
        String source = createBook(domain);
        String target = createBook(domain);
        upsertContact(source, "roundtrip-1", "First roundtrip contact");
        upsertContact(source, "roundtrip-2", "Second roundtrip contact");

        awaitTask(importBook(target, exportBook(source)));

        assertCount(target, 2);
        assertThat(exportBook(target)).contains("UID:roundtrip-1", "UID:roundtrip-2");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "not a vcard", "null", "[]"})
    void importShouldRejectInvalidOrEmptyVcards(String body) {
        String id = createBook(domain);

        given()
            .queryParam("action", "import")
            .body(body)
        .when()
            .post(bookPath(domain, id))
        .then()
            .statusCode(400)
            .body("type", is("InvalidArgument"));
        assertCount(id, 0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "unsupported", "clear"})
    void postShouldRejectMissingOrUnsupportedAction(String action) {
        String id = createBook(domain);

        given().queryParam("action", action)
        .when().post(bookPath(domain, id))
        .then().statusCode(400).body("type", is("InvalidArgument"));
    }

    @Test
    void actionShouldBeCaseInsensitiveAndTrimmed() {
        String id = createBook(domain);

        given().queryParam("action", " ExPoRt ")
        .when().post(bookPath(domain, id))
        .then().statusCode(200);
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 3, 5})
    void inviteeShouldGrantNumericRolesWithActualDavAccess(int access) throws IOException {
        String id = createBook(domain);
        OpenPaaSUser member = newUser(domain);
        upsertContact(id, "shared-contact", "Shared contact");
        assertCannotRead(member, id);

        share(id, member, access);

        assertThat(aclPrincipals(id)).contains(principal(member));
        assertThat(exportAs(member, id)).contains("UID:shared-contact");
        if (access == 2) {
            assertCannotWrite(member, id);
        } else {
            writeAs(member, id, "member-contact");
            assertThat(exportBook(id)).contains("UID:member-contact");
        }
        if (access == 5) {
            OpenPaaSUser delegatedByAdmin = newUser(domain);
            cardDavClient.updateAddressBookShares(member.username(), bookURL(id),
                List.of(new AddressBookSharee("mailto:" + delegatedByAdmin.username().asString(), 2))).block();
            assertThat(exportAs(delegatedByAdmin, id)).contains("UID:shared-contact");
        } else {
            OpenPaaSUser forbiddenDelegate = newUser(domain);
            assertThatThrownBy(() -> cardDavClient.updateAddressBookShares(member.username(), bookURL(id),
                List.of(new AddressBookSharee("mailto:" + forbiddenDelegate.username().asString(), 2))).block())
                .isInstanceOfSatisfying(DavResponseException.class, error -> assertThat(error.statusCode()).isEqualTo(403));
            assertCannotRead(forbiddenDelegate, id);
        }
    }

    @Test
    void inviteeShouldChangeAndRemoveAMemberWithoutChangingOtherDelegations() throws IOException {
        String id = createBook(domain);
        OpenPaaSUser member = newUser(domain);
        OpenPaaSUser untouched = newUser(domain);
        upsertContact(id, "shared-contact", "Shared contact");
        share(id, member, 2);
        share(id, untouched, 3);
        assertCannotWrite(member, id);

        share(id, member, 3);
        writeAs(member, id, "written-after-upgrade");
        assertThat(exportBook(id)).contains("UID:written-after-upgrade");

        share(id, member, 2);
        assertThat(exportAs(member, id)).contains("UID:shared-contact");
        assertCannotWrite(member, id);

        share(id, member, 4);
        assertCannotRead(member, id);
        assertThat(aclPrincipals(id)).doesNotContain(principal(member)).contains(principal(untouched));
        writeAs(untouched, id, "untouched-delegation");
        assertThat(exportAs(untouched, id)).contains("UID:untouched-delegation");
    }

    @Test
    void inviteeShouldRejectMissingAndCrossDomainGrantsAtomically() throws IOException {
        String id = createBook(domain);
        OpenPaaSUser valid = newUser(domain);
        OpenPaaSUser foreign = newUser(otherDomain);
        String missing = "missing@" + domain.domain().asString();
        JsonNode original = details(domain, id);

        for (String rejected : List.of(missing, foreign.username().asString())) {
            given()
                .body("""
                    {"dav:share-resource":{"dav:sharee":[
                      {"dav:href":"mailto:%s","dav:share-access":2},
                      {"dav:href":"mailto:%s","dav:share-access":3}
                    ]}}
                    """.formatted(valid.username().asString(), rejected))
            .when()
                .post(bookPath(domain, id) + "/invitee")
            .then()
                .statusCode(400)
                .body("type", is("InvalidArgument"));
        }

        assertThat(details(domain, id)).isEqualTo(original);
        assertCannotRead(valid, id);
        assertCannotRead(foreign, id);
    }

    @Test
    void inviteeShouldAllowRevocationOfMissingAndDeletedUsersAndPreserveOtherMembers() throws IOException {
        String id = createBook(domain);
        OpenPaaSUser deleted = newUser(domain);
        OpenPaaSUser untouched = newUser(domain);
        share(id, deleted, 2);
        share(id, untouched, 3);
        userDAO.delete(deleted.username()).block();

        share(id, deleted, 4);
        given()
            .body("""
                {"dav:share-resource":{"dav:sharee":[{"dav:href":"mailto:missing@%s","dav:share-access":4}]}}
                """.formatted(domain.domain().asString()))
        .when()
            .post(bookPath(domain, id) + "/invitee")
        .then()
            .statusCode(204);

        assertThat(aclPrincipals(id)).doesNotContain(principal(deleted)).contains(principal(untouched));
        writeAs(untouched, id, "still-shared");
        assertThat(exportAs(untouched, id)).contains("UID:still-shared");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{}", "null", "[]", "not json", "{\"dav:sharee\":[]}", "{\"dav:share-resource\":{}}",
        "{\"dav:share-resource\":{\"dav:sharee\":null}}", "{\"dav:share-resource\":{\"dav:sharee\":{}}}",
        "{\"dav:share-resource\":{\"dav:sharee\":[null]}}",
        "{\"dav:share-resource\":{\"dav:sharee\":[{\"dav:href\":\"\",\"dav:share-access\":2}]}}",
        "{\"dav:share-resource\":{\"dav:sharee\":[{\"dav:href\":\"mailto:user@example.com\",\"dav:share-access\":1}]}}",
        "{\"dav:share-resource\":{\"dav:sharee\":[{\"dav:href\":\"mailto:user@example.com\",\"dav:share-access\":6}]}}"
    })
    void inviteeShouldRejectInvalidPayloadWithoutChangingSharing(String body) throws IOException {
        String id = createBook(domain);
        OpenPaaSUser untouched = newUser(domain);
        share(id, untouched, 2);
        JsonNode original = details(domain, id);

        given().body(body)
        .when().post(bookPath(domain, id) + "/invitee")
        .then().statusCode(400).body("type", is("InvalidArgument"));

        assertThat(details(domain, id)).isEqualTo(original);
        assertThat(aclPrincipals(id)).contains(principal(untouched));
    }

    @Test
    void publishAndUnpublishShouldControlDomainReadAccessAndPreserveDelegation() throws IOException {
        String id = createBook(domain);
        OpenPaaSUser reader = newUser(domain);
        OpenPaaSUser delegate = newUser(domain);
        OpenPaaSUser outsider = newUser(otherDomain);
        upsertContact(id, "public-contact", "Public contact");
        share(id, delegate, 3);
        assertCannotRead(reader, id);
        assertCannotRead(outsider, id);

        updatePublicRight(id, "{DAV:}read");

        assertThat(exportAs(reader, id)).contains("UID:public-contact");
        assertCannotWrite(reader, id);
        assertCannotRead(outsider, id);
        assertThat(aclPrincipals(id)).contains(principal(delegate));
        writeAs(delegate, id, "delegated-while-public");

        updatePublicRight(id, "");

        assertCannotRead(reader, id);
        assertCannotRead(outsider, id);
        assertThat(aclPrincipals(id)).contains(principal(delegate));
        assertThat(exportAs(delegate, id)).contains("UID:public-contact", "UID:delegated-while-public");
        writeAs(delegate, id, "delegated-while-private");
        assertThat(exportBook(id)).contains("UID:delegated-while-private");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{}", "null", "[]", "not json", "{\"public_right\":null}", "{\"public_right\":true}",
        "{\"public_right\":\"{DAV:}write\"}", "{\"public_right\":\"{DAV:}all\"}"
    })
    void publicRightShouldRejectInvalidPayloadAndLeaveBookPrivate(String body) {
        String id = createBook(domain);
        OpenPaaSUser reader = newUser(domain);

        given().body(body)
        .when().post(bookPath(domain, id) + "/publicRight")
        .then().statusCode(400).body("type", is("InvalidArgument"));

        assertCannotRead(reader, id);
    }

    private String createBook(OpenPaaSDomain owner) {
        return create(owner, "{\"dav:name\":\"Team contacts\"}");
    }

    private String create(OpenPaaSDomain owner, String payload) {
        String id = given()
            .contentType(ContentType.JSON)
            .body(payload)
        .when()
            .post(basePath(owner))
        .then()
            .statusCode(201)
            .contentType(ContentType.JSON)
            .body("id", matchesPattern("[0-9a-f]{24}"))
            .extract().jsonPath().getString("id");
        ownedBooks.add(new TeamAddressBook(new OpenPaaSId(id), owner.id(), "Owned by this test"));
        return id;
    }

    private void assertMetadata(String id, OpenPaaSDomain owner, String displayName) {
        assertThat(repository.retrieve(new OpenPaaSId(id)).block())
            .isEqualTo(new TeamAddressBook(new OpenPaaSId(id), owner.id(), displayName));
        Document stored = Mono.from(mongoDB.getCollection(MongoDBTeamAddressBookRepository.COLLECTION)
            .find(new Document("_id", new ObjectId(id))).first()).block();
        assertThat(stored).isEqualTo(new Document("_id", new ObjectId(id))
            .append("domainId", new ObjectId(owner.id().value()))
            .append("displayName", displayName));
    }

    private JsonNode list(OpenPaaSDomain owner) throws IOException {
        return OBJECT_MAPPER.readTree(given().when().get(basePath(owner)).then()
            .statusCode(200).contentType(ContentType.JSON).extract().asString());
    }

    private JsonNode details(OpenPaaSDomain owner, String id) throws IOException {
        return OBJECT_MAPPER.readTree(given().when().get(bookPath(owner, id)).then()
            .statusCode(200).contentType(ContentType.JSON).extract().asString());
    }

    private JsonNode davMetadata(OpenPaaSDomain owner, String id) throws IOException {
        JsonNode listing = OBJECT_MAPPER.readTree(cardDavClient.listDomainAddressBooksAsBytes(owner.id(), new OpenPaaSId(id)).block());
        List<JsonNode> entries = new ArrayList<>();
        listing.path("_embedded").path("dav:addressbook").forEach(entries::add);
        return entries.stream().filter(entry -> davHref(id).equals(entry.at("/_links/self/href").asText()))
            .findFirst().orElseThrow();
    }

    private List<String> aclPrincipals(String id) throws IOException {
        List<String> principals = new ArrayList<>();
        details(domain, id).path("acl").forEach(ace -> principals.add(ace.path("principal").asText()));
        return principals;
    }

    private void patch(String id, String payload) {
        given().contentType(ContentType.JSON).body(payload)
        .when().patch(bookPath(domain, id))
        .then().statusCode(204);
    }

    private void assertCount(String id, int count) {
        given().when().get(bookPath(domain, id) + "/contactCount")
        .then().statusCode(200).contentType(ContentType.JSON).body("count", is(count));
    }

    private String importBook(String id, String vcards) {
        return given().queryParam("action", "import").body(vcards)
        .when().post(bookPath(domain, id))
        .then().statusCode(201).extract().jsonPath().getString("taskId");
    }

    private ValidatableResponse awaitTask(String taskId) {
        return given().when().get(TasksRoutes.BASE + "/" + taskId + "/await")
            .then().statusCode(200).body("status", is("completed"));
    }

    private String exportBook(String id) {
        return given().queryParam("action", "export")
        .when().post(bookPath(domain, id))
        .then().statusCode(200).contentType("text/vcard; charset=utf-8").extract().asString();
    }

    private void upsertContact(String id, String uid, String name) {
        cardDavClient.upsertDomainContact(domain.id(), bookURL(id), uid, vcard(uid, name).getBytes(StandardCharsets.UTF_8)).block();
    }

    private String vcard(String uid, String name) {
        return """
            BEGIN:VCARD
            VERSION:4.0
            UID:%s
            FN:%s
            EMAIL:%s@example.com
            END:VCARD
            """.formatted(uid, name, uid);
    }

    private void share(String id, OpenPaaSUser member, int access) {
        given()
            .body("""
                {"dav:share-resource":{"dav:sharee":[{"dav:href":"mailto:%s","dav:share-access":%d}]}}
                """.formatted(member.username().asString(), access))
        .when().post(bookPath(domain, id) + "/invitee")
        .then().statusCode(204);
    }

    private void updatePublicRight(String id, String right) {
        given().body("{\"public_right\":\"%s\"}".formatted(right))
        .when().post(bookPath(domain, id) + "/publicRight")
        .then().statusCode(204);
    }

    private OpenPaaSUser newUser(OpenPaaSDomain owner) {
        return userDAO.add(Username.fromLocalPartWithDomain("user-" + newId(), owner.domain().asString())).block();
    }

    private String principal(OpenPaaSUser user) {
        return "principals/users/" + user.id().value();
    }

    private String exportAs(OpenPaaSUser user, String id) {
        return new String(cardDavClient.exportContact(user.username(), bookURL(id)).block(), StandardCharsets.UTF_8);
    }

    private void assertCannotRead(OpenPaaSUser user, String id) {
        assertThatThrownBy(() -> exportAs(user, id)).isInstanceOf(DavClientException.class);
    }

    private void writeAs(OpenPaaSUser user, String id, String uid) {
        cardDavClient.upsertContact(user.username(), bookURL(id), uid, vcard(uid, "Member contact").getBytes(StandardCharsets.UTF_8)).block();
    }

    private void assertCannotWrite(OpenPaaSUser user, String id) {
        assertThatThrownBy(() -> writeAs(user, id, "forbidden-write")).isInstanceOf(DavClientException.class);
    }

    private void assertBookOperationsFail(String domainName, String id, int status) {
        String path = "/domains/" + domainName + "/team-addressbooks/" + id;
        String type = status == 400 ? "InvalidArgument" : "notFound";
        given().when().get(path).then().statusCode(status).body("type", is(type));
        given().when().get(path + "/contactCount").then().statusCode(status).body("type", is(type));
        given().body("{\"dav:name\":\"Do not update\"}").when().patch(path).then().statusCode(status).body("type", is(type));
        given().queryParam("action", "export").when().post(path).then().statusCode(status).body("type", is(type));
        given().queryParam("action", "import").body(vcard("not-imported", "Do not import"))
            .when().post(path).then().statusCode(status).body("type", is(type));
        given().body("{\"public_right\":\"{DAV:}read\"}")
            .when().post(path + "/publicRight").then().statusCode(status).body("type", is(type));
        given().body("{\"dav:share-resource\":{\"dav:sharee\":[]}}")
            .when().post(path + "/invitee").then().statusCode(status).body("type", is(type));
    }

    private static String newId() {
        return new ObjectId().toHexString();
    }

    private String basePath(OpenPaaSDomain owner) {
        return "/domains/" + owner.domain().asString() + "/team-addressbooks";
    }

    private String bookPath(OpenPaaSDomain owner, String id) {
        return basePath(owner) + "/" + id;
    }

    private AddressBookURL bookURL(String id) {
        return new AddressBookURL(new OpenPaaSId(id), id);
    }

    private String davHref(String id) {
        return bookURL(id).asUri().toASCIIString() + ".json";
    }
}
