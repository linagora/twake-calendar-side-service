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
import java.util.Map;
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
import org.bson.types.ObjectId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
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

class TeamAddressBookRoutesTest {
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @RegisterExtension
    static SabreDavExtension sabreDavExtension = SabreDavExtension.shared();

    private final List<TeamAddressBook> ownedBooks = new ArrayList<>();
    private WebAdminServer webAdminServer;
    private MongoDBTeamAddressBookRepository repository;
    private OpenPaaSUserDAO userDAO;
    private CardDavClient cardDavClient;
    private TeamAddressBookService service;
    private OpenPaaSDomain domain;
    private OpenPaaSDomain otherDomain;

    @BeforeEach
    void setUp() throws SSLException {
        MongoDatabase mongoDB = sabreDavExtension.dockerSabreDavSetup().getMongoDB();
        MongoDBOpenPaaSDomainDAO domainDAO = new MongoDBOpenPaaSDomainDAO(mongoDB);
        userDAO = new MongoDBOpenPaaSUserDAO(mongoDB, domainDAO);
        repository = new MongoDBTeamAddressBookRepository(mongoDB);
        cardDavClient = new CardDavClient(sabreDavExtension.dockerSabreDavSetup().davConfiguration(), TECHNICAL_TOKEN_SERVICE_TESTING);
        service = new TeamAddressBookService(domainDAO, repository, cardDavClient);
        domain = domainDAO.add(Domain.of("team-" + newId() + ".tld")).block();
        otherDomain = domainDAO.add(Domain.of("other-" + newId() + ".tld")).block();

        TaskManager taskManager = new MemoryTaskManager(new Hostname("foo"));
        webAdminServer = WebAdminUtils.createWebAdminServer(
                new TeamAddressBookRoutes(service, cardDavClient, userDAO, new AddressBookImportService(cardDavClient), new PendingImports(taskManager, WebAdminImportConfiguration.DEFAULT)),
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
        String bookId = create(domain, """
            {"dav:name":"Sales team","carddav:description":"Team contacts"}
            """);

        assertMetadata(bookId, domain, "Sales team");
        JsonNode metadata = details(domain, bookId);
        assertThat(metadata.path("dav:name").asText()).isEqualTo("Sales team");
        assertThat(metadata.path("carddav:description").asText()).isEqualTo("Team contacts");
        assertThat(metadata.path("type").asText()).isEqualTo("team");
        assertThat(metadata.at("/_links/self/href").asText()).isEqualTo(davHref(bookId));
        assertThat(metadata).isEqualTo(davMetadata(domain, bookId));
    }

    @Test
    void createShouldPreserveUnicodeAndXmlSpecialCharacters() throws IOException {
        String name = "Đối tác & <Khách hàng> \"Việt Nam\"";
        String description = "Danh bạ – Tiếng Việt & <đối tác>";

        String bookId = create(domain, OBJECT_MAPPER.writeValueAsString(Map.of(
            "dav:name", name, "carddav:description", description)));

        assertMetadata(bookId, domain, name);
        JsonNode metadata = details(domain, bookId);
        assertThat(metadata.path("dav:name").asText()).isEqualTo(name);
        assertThat(metadata.path("carddav:description").asText()).isEqualTo(description);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 65535})
    void createShouldRejectNamesDavCannotRepresent(int codePoint) throws IOException {
        String name = "Partners" + Character.toString(codePoint);

        given()
            .contentType(ContentType.JSON)
            .body(OBJECT_MAPPER.writeValueAsString(Map.of("dav:name", name)))
        .when()
            .post(basePath(domain))
        .then()
            .statusCode(400)
            .body("type", is("InvalidArgument"));

        assertThat(repository.listByDomain(domain.id()).collectList().block()).isEmpty();
    }

    @Test
    void createShouldGenerateDistinctObjectIdsWhenIdAndDescriptionAreOmitted() throws IOException {
        String firstBookId = createBook(domain);
        String secondBookId = createBook(domain);

        assertThat(firstBookId).matches("[0-9a-f]{24}").isNotEqualTo(secondBookId);
        assertThat(secondBookId).matches("[0-9a-f]{24}");
        assertMetadata(firstBookId, domain, "Team contacts");
        assertThat(details(domain, firstBookId).path("dav:name").asText()).isEqualTo("Team contacts");
        assertThat(details(domain, secondBookId).at("/_links/self/href").asText()).isEqualTo(davHref(secondBookId));
    }

    @Test
    void generatedIdShouldBeAcceptedInUppercaseForSubsequentOperations() throws IOException {
        String bookId = createBook(domain);
        String uppercaseId = bookId.toUpperCase(Locale.US);

        assertThat(details(domain, uppercaseId).at("/_links/self/href").asText()).isEqualTo(davHref(bookId));
        patch(uppercaseId, """
            {"dav:name": "Canonical book"}
            """);
        assertMetadata(bookId, domain, "Canonical book");
        assertCount(uppercaseId, 0);
        given().when().delete(bookPath(domain, uppercaseId)).then().statusCode(204);
        assertThat(repository.retrieve(new OpenPaaSId(bookId)).blockOptional()).isEmpty();
    }

    @ParameterizedTest
    @MethodSource("invalidCreationRequests")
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
        String firstBookId = create(domain, """
            {"dav:name":"First team","carddav:description":"First description"}
            """);
        String secondBookId = createBook(domain);
        String foreignBookId = createBook(otherDomain);
        upsertContact(firstBookId, "listed-contact", "Listed contact");

        JsonNode response = list(domain);
        assertThat(response.at("/_links/self/href").asText()).isEqualTo(basePath(domain));
        List<JsonNode> entries = new ArrayList<>();
        response.path("_embedded").path("dav:addressbook").forEach(entries::add);
        assertThat(entries).containsExactlyInAnyOrder(davMetadata(domain, firstBookId), davMetadata(domain, secondBookId));
        assertThat(list(otherDomain).path("_embedded").path("dav:addressbook"))
            .containsExactly(davMetadata(otherDomain, foreignBookId));
        assertThat(details(domain, firstBookId)).isEqualTo(davMetadata(domain, firstBookId));
        assertThat(details(domain, firstBookId).has("_embedded")).isFalse();
        assertCount(firstBookId, 1);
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
        String bookId = createBook(domain);

        patch(bookId, """
            {"dav:name":"New name","carddav:description":"New description"}
            """);

        assertMetadata(bookId, domain, "New name");
        assertThat(details(domain, bookId).path("dav:name").asText()).isEqualTo("New name");
        assertThat(details(domain, bookId).path("carddav:description").asText()).isEqualTo("New description");
        assertThat(details(domain, bookId).path("type").asText()).isEqualTo("team");
    }

    @Test
    void patchShouldPreserveUnicodeAndXmlSpecialCharacters() throws IOException {
        String bookId = createBook(domain);
        String name = "Khách hàng & <Đối tác> \"Quốc tế\"";
        String description = "Liên hệ – Tiếng Việt & <khách hàng>";

        patch(bookId, OBJECT_MAPPER.writeValueAsString(Map.of(
            "dav:name", name, "carddav:description", description)));

        assertMetadata(bookId, domain, name);
        JsonNode metadata = details(domain, bookId);
        assertThat(metadata.path("dav:name").asText()).isEqualTo(name);
        assertThat(metadata.path("carddav:description").asText()).isEqualTo(description);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 65535})
    void rejectedDavNameUpdateShouldPreserveMetadataAndDavProperties(int codePoint) throws IOException {
        String bookId = createBook(domain);
        JsonNode original = details(domain, bookId);
        String name = "Customers" + Character.toString(codePoint);

        given()
            .contentType(ContentType.JSON)
            .body(OBJECT_MAPPER.writeValueAsString(Map.of("dav:name", name)))
        .when()
            .patch(bookPath(domain, bookId))
        .then()
            .statusCode(400)
            .body("type", is("InvalidArgument"));

        assertMetadata(bookId, domain, "Team contacts");
        assertThat(details(domain, bookId)).isEqualTo(original);
    }

    @Test
    void patchShouldPreserveOmittedFieldsAndAllowClearingDescription() throws IOException {
        String bookId = create(domain, """
            {"dav:name":"Original name","carddav:description":"Original description"}
            """);

        patch(bookId, """
            {"carddav:description": "Changed description"}
            """);
        assertMetadata(bookId, domain, "Original name");
        assertThat(details(domain, bookId).path("dav:name").asText()).isEqualTo("Original name");
        assertThat(details(domain, bookId).path("carddav:description").asText()).isEqualTo("Changed description");

        patch(bookId, """
            {"dav:name": "Changed name"}
            """);
        assertMetadata(bookId, domain, "Changed name");
        assertThat(details(domain, bookId).path("carddav:description").asText()).isEqualTo("Changed description");

        patch(bookId, """
            {"carddav:description": ""}
            """);
        assertThat(details(domain, bookId).path("dav:name").asText()).isEqualTo("Changed name");
        assertThat(details(domain, bookId).path("carddav:description").asText()).isEmpty();
    }

    @ParameterizedTest
    @MethodSource("invalidPropertyUpdates")
    void patchShouldRejectInvalidPayloadAndPreserveDavAndMetadata(String body) throws IOException {
        String bookId = createBook(domain);
        JsonNode original = details(domain, bookId);

        given()
            .contentType(ContentType.JSON)
            .body(body)
        .when()
            .patch(bookPath(domain, bookId))
        .then()
            .statusCode(400)
            .body("type", is("InvalidArgument"));

        assertMetadata(bookId, domain, "Team contacts");
        assertThat(details(domain, bookId)).isEqualTo(original);
    }

    @Test
    void deleteShouldRemoveDavBookAndCardsAndMetadataAndBeIdempotent() throws IOException {
        String bookId = createBook(domain);
        upsertContact(bookId, "deleted-contact", "Deleted contact");
        assertCount(bookId, 1);

        given().when().delete(bookPath(domain, bookId)).then().statusCode(204);
        given().when().delete(bookPath(domain, bookId)).then().statusCode(204);
        given().when().delete(bookPath(domain, newId())).then().statusCode(204);

        assertThat(repository.retrieve(new OpenPaaSId(bookId)).blockOptional()).isEmpty();
        assertThatThrownBy(() -> cardDavClient.reportDomainAddressBookContacts(domain.id(), bookURL(bookId)).block())
            .isInstanceOf(DavClientException.class);
        given().when().get(bookPath(domain, bookId)).then().statusCode(404);
    }

    @Test
    void allBookOperationsShouldHideOtherDomainsAndWrongDomainDeleteShouldNotMutate() throws IOException {
        String bookId = createBook(domain);
        upsertContact(bookId, "scoped-contact", "Scoped contact");
        JsonNode original = details(domain, bookId);

        assertBookOperationsFail(otherDomain.domain().asString(), bookId, 404);
        given().when().delete(bookPath(otherDomain, bookId)).then().statusCode(204);

        assertMetadata(bookId, domain, "Team contacts");
        assertThat(details(domain, bookId)).isEqualTo(original);
        assertThat(exportBook(bookId)).contains("UID:scoped-contact");
        assertCount(bookId, 1);
    }

    @Test
    void allBookOperationsExceptIdempotentDeleteShouldReturn404ForUnknownBook() {
        String bookId = newId();

        assertBookOperationsFail(domain.domain().asString(), bookId, 404);
        given().when().delete(bookPath(domain, bookId)).then().statusCode(204);
    }

    @ParameterizedTest
    @MethodSource("domainErrorCases")
    void allOperationsShouldRejectUnknownOrInvalidDomain(String domainName, int status) {
        String base = "/domains/" + domainName + "/team-addressbooks";
        given().when().get(base).then().statusCode(status);
        given().body("""
            {"dav:name": "Team"}
            """).when().post(base).then().statusCode(status);
        String bookId = newId();
        assertBookOperationsFail(domainName, bookId, status);
        given().when().delete(base + "/" + bookId).then().statusCode(status);
    }

    static Stream<Arguments> domainErrorCases() {
        return Stream.of(
            Arguments.of("missing-" + newId() + ".tld", 404),
            Arguments.of("invalid@domain", 400));
    }

    @Test
    void contactCountAndExportShouldHandleEmptyAndPopulatedBooksIndependently() {
        String bookId = createBook(domain);
        String otherBookId = createBook(domain);
        upsertContact(otherBookId, "not-counted", "Other book");
        assertCount(bookId, 0);
        assertThat(exportBook(bookId)).isEmpty();

        upsertContact(bookId, "counted-1", "First contact");
        upsertContact(bookId, "counted-2", "Second contact");

        assertCount(bookId, 2);
        assertThat(exportBook(bookId))
            .contains("BEGIN:VCARD", "UID:counted-1", "FN:First contact", "UID:counted-2", "FN:Second contact")
            .doesNotContain("not-counted");
    }

    @Test
    void importShouldCompleteWithDomainTaskDetailsAndCounters() {
        String bookId = createBook(domain);
        String taskId = importBook(bookId, vcard("imported-1", "First imported contact") + vcard("imported-2", "Second imported contact"));

        awaitTask(taskId)
            .body("type", is("domain-addressbook-import"))
            .body("additionalInformation.domain", is(domain.domain().asString()))
            .body("additionalInformation.addressBookId", is(bookId))
            .body("additionalInformation.totalContactCount", is(2))
            .body("additionalInformation.importedContactCount", is(2))
            .body("additionalInformation.failedContactCount", is(0));
        assertCount(bookId, 2);
        assertThat(exportBook(bookId)).contains("UID:imported-1", "FN:First imported contact", "UID:imported-2", "FN:Second imported contact");
    }

    @Test
    void reimportShouldUpdateMatchingUidWithoutDuplicatingOrLosingOtherContacts() {
        String bookId = createBook(domain);
        awaitTask(importBook(bookId, vcard("updated", "Original name") + vcard("untouched", "Untouched contact")));

        awaitTask(importBook(bookId, vcard("updated", "Updated name")))
            .body("additionalInformation.totalContactCount", is(1))
            .body("additionalInformation.importedContactCount", is(1))
            .body("additionalInformation.failedContactCount", is(0));

        assertCount(bookId, 2);
        assertThat(exportBook(bookId)).contains("FN:Updated name", "UID:untouched", "FN:Untouched contact").doesNotContain("FN:Original name");
    }

    @Test
    void exportedVcardsShouldBeImportableIntoAnotherTeamBook() {
        String sourceBookId = createBook(domain);
        String targetBookId = createBook(domain);
        upsertContact(sourceBookId, "roundtrip-1", "First roundtrip contact");
        upsertContact(sourceBookId, "roundtrip-2", "Second roundtrip contact");

        awaitTask(importBook(targetBookId, exportBook(sourceBookId)));

        assertCount(targetBookId, 2);
        assertThat(exportBook(targetBookId)).contains("UID:roundtrip-1", "UID:roundtrip-2");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "not a vcard", "null", "[]"})
    void importShouldRejectInvalidOrEmptyVcards(String body) {
        String bookId = createBook(domain);

        given()
            .queryParam("action", "import")
            .body(body)
        .when()
            .post(bookPath(domain, bookId))
        .then()
            .statusCode(400)
            .body("type", is("InvalidArgument"));
        assertCount(bookId, 0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "unsupported", "clear"})
    void postShouldRejectMissingOrUnsupportedAction(String action) {
        String bookId = createBook(domain);

        given().queryParam("action", action)
        .when().post(bookPath(domain, bookId))
        .then().statusCode(400).body("type", is("InvalidArgument"));
    }

    @Test
    void readMemberShouldReadContactsButNotWriteOrShare() throws IOException {
        String bookId = createBook(domain);
        OpenPaaSUser member = newUser(domain);
        upsertContact(bookId, "shared-contact", "Shared contact");

        share(bookId, member, 2);

        assertThat(aclPrincipals(bookId)).contains(principal(member));
        assertThat(exportAs(member, bookId)).contains("UID:shared-contact");
        assertCannotWrite(member, bookId);
        assertCannotShare(member, bookId);
    }

    @Test
    void readWriteMemberShouldReadAndWriteContactsButNotShare() throws IOException {
        String bookId = createBook(domain);
        OpenPaaSUser member = newUser(domain);
        upsertContact(bookId, "shared-contact", "Shared contact");

        share(bookId, member, 3);

        assertThat(aclPrincipals(bookId)).contains(principal(member));
        assertThat(exportAs(member, bookId)).contains("UID:shared-contact");
        writeAs(member, bookId, "member-contact");
        assertThat(exportBook(bookId)).contains("UID:member-contact");
        assertCannotShare(member, bookId);
    }

    @Test
    void administratorShouldReadWriteAndShareContacts() throws IOException {
        String bookId = createBook(domain);
        OpenPaaSUser administrator = newUser(domain);
        OpenPaaSUser delegate = newUser(domain);
        upsertContact(bookId, "shared-contact", "Shared contact");

        share(bookId, administrator, 5);

        assertThat(aclPrincipals(bookId)).contains(principal(administrator));
        assertThat(exportAs(administrator, bookId)).contains("UID:shared-contact");
        writeAs(administrator, bookId, "admin-contact");
        assertThat(exportBook(bookId)).contains("UID:admin-contact");
        cardDavClient.updateAddressBookShares(administrator.username(), bookURL(bookId),
            List.of(new AddressBookSharee("mailto:" + delegate.username().asString(), 2))).block();
        assertThat(exportAs(delegate, bookId)).contains("UID:shared-contact");
    }

    @Test
    void upgradingMemberShouldAllowWritingAndPreserveOtherDelegations() throws IOException {
        String bookId = createBook(domain);
        OpenPaaSUser member = newUser(domain);
        OpenPaaSUser untouched = newUser(domain);
        share(bookId, member, 2);
        share(bookId, untouched, 3);
        assertCannotWrite(member, bookId);

        share(bookId, member, 3);

        writeAs(member, bookId, "written-after-upgrade");
        assertThat(exportBook(bookId)).contains("UID:written-after-upgrade");
        assertThat(aclPrincipals(bookId)).contains(principal(untouched));
        writeAs(untouched, bookId, "untouched-delegation");
    }

    @Test
    void downgradingMemberShouldRevokeWritingAndPreserveOtherDelegations() throws IOException {
        String bookId = createBook(domain);
        OpenPaaSUser member = newUser(domain);
        OpenPaaSUser untouched = newUser(domain);
        upsertContact(bookId, "shared-contact", "Shared contact");
        share(bookId, member, 3);
        share(bookId, untouched, 3);
        writeAs(member, bookId, "written-before-downgrade");

        share(bookId, member, 2);

        assertThat(exportAs(member, bookId)).contains("UID:shared-contact");
        assertCannotWrite(member, bookId);
        assertThat(aclPrincipals(bookId)).contains(principal(untouched));
        writeAs(untouched, bookId, "untouched-delegation");
    }

    @Test
    void revokingMemberShouldRemoveAccessAndPreserveOtherDelegations() throws IOException {
        String bookId = createBook(domain);
        OpenPaaSUser member = newUser(domain);
        OpenPaaSUser untouched = newUser(domain);
        upsertContact(bookId, "shared-contact", "Shared contact");
        share(bookId, member, 2);
        share(bookId, untouched, 3);
        assertThat(exportAs(member, bookId)).contains("UID:shared-contact");

        share(bookId, member, 4);

        assertCannotRead(member, bookId);
        assertThat(aclPrincipals(bookId)).doesNotContain(principal(member)).contains(principal(untouched));
        writeAs(untouched, bookId, "untouched-delegation");
        assertThat(exportAs(untouched, bookId)).contains("UID:untouched-delegation");
    }

    @Test
    void inviteeShouldRejectMissingAndCrossDomainGrantsAtomically() throws IOException {
        String bookId = createBook(domain);
        OpenPaaSUser valid = newUser(domain);
        OpenPaaSUser foreign = newUser(otherDomain);
        String missing = "missing@" + domain.domain().asString();
        JsonNode original = details(domain, bookId);

        for (String rejected : List.of(missing, foreign.username().asString())) {
            given()
                .body("""
                    {"dav:share-resource":{"dav:sharee":[
                      {"dav:href":"mailto:%s","dav:share-access":2},
                      {"dav:href":"mailto:%s","dav:share-access":3}
                    ]}}
                    """.formatted(valid.username().asString(), rejected))
            .when()
                .post(bookPath(domain, bookId) + "/invitee")
            .then()
                .statusCode(400)
                .body("type", is("InvalidArgument"));
        }

        assertThat(details(domain, bookId)).isEqualTo(original);
        assertCannotRead(valid, bookId);
        assertCannotRead(foreign, bookId);
    }

    @Test
    void inviteeShouldAllowRevocationOfMissingAndDeletedUsersAndPreserveOtherMembers() throws IOException {
        String bookId = createBook(domain);
        OpenPaaSUser deleted = newUser(domain);
        OpenPaaSUser untouched = newUser(domain);
        share(bookId, deleted, 2);
        share(bookId, untouched, 3);
        userDAO.delete(deleted.username()).block();

        share(bookId, deleted, 4);
        given()
            .body("""
                {"dav:share-resource":{"dav:sharee":[{"dav:href":"mailto:missing@%s","dav:share-access":4}]}}
                """.formatted(domain.domain().asString()))
        .when()
            .post(bookPath(domain, bookId) + "/invitee")
        .then()
            .statusCode(204);

        assertThat(aclPrincipals(bookId)).doesNotContain(principal(deleted)).contains(principal(untouched));
        writeAs(untouched, bookId, "still-shared");
        assertThat(exportAs(untouched, bookId)).contains("UID:still-shared");
    }

    @ParameterizedTest
    @MethodSource("invalidSharingRequests")
    void inviteeShouldRejectInvalidPayloadWithoutChangingSharing(String body) throws IOException {
        String bookId = createBook(domain);
        OpenPaaSUser untouched = newUser(domain);
        share(bookId, untouched, 2);
        JsonNode original = details(domain, bookId);

        given().body(body)
        .when().post(bookPath(domain, bookId) + "/invitee")
        .then().statusCode(400).body("type", is("InvalidArgument"));

        assertThat(details(domain, bookId)).isEqualTo(original);
        assertThat(aclPrincipals(bookId)).contains(principal(untouched));
    }

    @Test
    void publishAndUnpublishShouldControlDomainReadAccessAndPreserveDelegation() throws IOException {
        String bookId = createBook(domain);
        OpenPaaSUser reader = newUser(domain);
        OpenPaaSUser delegate = newUser(domain);
        OpenPaaSUser outsider = newUser(otherDomain);
        upsertContact(bookId, "public-contact", "Public contact");
        share(bookId, delegate, 3);
        assertCannotRead(reader, bookId);
        assertCannotRead(outsider, bookId);

        updatePublicRight(bookId, "{DAV:}read");

        assertThat(exportAs(reader, bookId)).contains("UID:public-contact");
        assertCannotWrite(reader, bookId);
        assertCannotRead(outsider, bookId);
        assertThat(aclPrincipals(bookId)).contains(principal(delegate));
        writeAs(delegate, bookId, "delegated-while-public");

        updatePublicRight(bookId, "");

        assertCannotRead(reader, bookId);
        assertCannotRead(outsider, bookId);
        assertThat(aclPrincipals(bookId)).contains(principal(delegate));
        assertThat(exportAs(delegate, bookId)).contains("UID:public-contact", "UID:delegated-while-public");
        writeAs(delegate, bookId, "delegated-while-private");
        assertThat(exportBook(bookId)).contains("UID:delegated-while-private");
    }

    @ParameterizedTest
    @MethodSource("invalidPublicRights")
    void publicRightShouldRejectInvalidPayloadAndLeaveBookPrivate(String body) {
        String bookId = createBook(domain);
        OpenPaaSUser reader = newUser(domain);

        given().body(body)
        .when().post(bookPath(domain, bookId) + "/publicRight")
        .then().statusCode(400).body("type", is("InvalidArgument"));

        assertCannotRead(reader, bookId);
    }

    static Stream<Arguments> invalidCreationRequests() {
        return Stream.of(
            Arguments.of(Named.of("missing name", "{}")),
            Arguments.of(Named.of("null name", """
                {
                  "dav:name": null
                }
                """)),
            Arguments.of(Named.of("empty name", """
                {
                  "dav:name": ""
                }
                """)),
            Arguments.of(Named.of("blank name", """
                {
                  "dav:name": "   "
                }
                """)),
            Arguments.of(Named.of("supplied ObjectId", """
                {
                  "dav:name": "Team",
                  "id": "0123456789abcdef01234567"
                }
                """)),
            Arguments.of(Named.of("invalid supplied id", """
                {
                  "dav:name": "Team",
                  "id": "not-an-object-id"
                }
                """)),
            Arguments.of(Named.of("empty supplied id", """
                {
                  "dav:name": "Team",
                  "id": ""
                }
                """)),
            Arguments.of(Named.of("unknown field", """
                {
                  "dav:name": "Team",
                  "unknown": true
                }
                """)),
            Arguments.of(Named.of("integer name", """
                {"dav:name": 123}
                """)),
            Arguments.of(Named.of("decimal name", """
                {"dav:name": 12.5}
                """)),
            Arguments.of(Named.of("boolean name", """
                {"dav:name": true}
                """)),
            Arguments.of(Named.of("integer description", """
                {"dav:name": "Team", "carddav:description": 123}
                """)),
            Arguments.of(Named.of("decimal description", """
                {"dav:name": "Team", "carddav:description": 12.5}
                """)),
            Arguments.of(Named.of("boolean description", """
                {"dav:name": "Team", "carddav:description": true}
                """)),
            Arguments.of(Named.of("malformed JSON", "not json")),
            Arguments.of(Named.of("null body", "null")),
            Arguments.of(Named.of("array body", "[]")));
    }

    static Stream<Arguments> invalidPropertyUpdates() {
        return Stream.of(
            Arguments.of(Named.of("missing properties", "{}")),
            Arguments.of(Named.of("empty name", """
                {
                  "dav:name": ""
                }
                """)),
            Arguments.of(Named.of("blank name", """
                {
                  "dav:name": "   "
                }
                """)),
            Arguments.of(Named.of("null name", """
                {
                  "dav:name": null
                }
                """)),
            Arguments.of(Named.of("null description", """
                {
                  "carddav:description": null
                }
                """)),
            Arguments.of(Named.of("unknown field", """
                {
                  "unknown": "value"
                }
                """)),
            Arguments.of(Named.of("integer name", """
                {"dav:name": 123}
                """)),
            Arguments.of(Named.of("decimal name", """
                {"dav:name": 12.5}
                """)),
            Arguments.of(Named.of("boolean name", """
                {"dav:name": true}
                """)),
            Arguments.of(Named.of("integer description", """
                {"carddav:description": 123}
                """)),
            Arguments.of(Named.of("decimal description", """
                {"carddav:description": 12.5}
                """)),
            Arguments.of(Named.of("boolean description", """
                {"carddav:description": true}
                """)),
            Arguments.of(Named.of("malformed JSON", "not json")),
            Arguments.of(Named.of("null body", "null")),
            Arguments.of(Named.of("array body", "[]")));
    }

    static Stream<Arguments> invalidSharingRequests() {
        return Stream.of(
            Arguments.of(Named.of("missing sharing object", "{}")),
            Arguments.of(Named.of("null body", "null")),
            Arguments.of(Named.of("array body", "[]")),
            Arguments.of(Named.of("malformed JSON", "not json")),
            Arguments.of(Named.of("missing sharing wrapper", """
                {
                  "dav:sharee": []
                }
                """)),
            Arguments.of(Named.of("missing sharees", """
                {
                  "dav:share-resource": {}
                }
                """)),
            Arguments.of(Named.of("null sharees", """
                {
                  "dav:share-resource": {
                    "dav:sharee": null
                  }
                }
                """)),
            Arguments.of(Named.of("object instead of sharees array", """
                {
                  "dav:share-resource": {
                    "dav:sharee": {}
                  }
                }
                """)),
            Arguments.of(Named.of("null sharee", """
                {
                  "dav:share-resource": {
                    "dav:sharee": [
                      null
                    ]
                  }
                }
                """)),
            Arguments.of(Named.of("empty sharee href", """
                {
                  "dav:share-resource": {
                    "dav:sharee": [
                      {
                        "dav:href": "",
                        "dav:share-access": 2
                      }
                    ]
                  }
                }
                """)),
            Arguments.of(Named.of("access below supported range", """
                {
                  "dav:share-resource": {
                    "dav:sharee": [
                      {
                        "dav:href": "mailto:user@example.com",
                        "dav:share-access": 1
                      }
                    ]
                  }
                }
                """)),
            Arguments.of(Named.of("access above supported range", """
                {
                  "dav:share-resource": {
                    "dav:sharee": [
                      {
                        "dav:href": "mailto:user@example.com",
                        "dav:share-access": 6
                      }
                    ]
                  }
                }
                """)));
    }

    static Stream<Arguments> invalidPublicRights() {
        return Stream.of(
            Arguments.of(Named.of("missing public right", "{}")),
            Arguments.of(Named.of("null body", "null")),
            Arguments.of(Named.of("array body", "[]")),
            Arguments.of(Named.of("malformed JSON", "not json")),
            Arguments.of(Named.of("null public right", """
                {
                  "public_right": null
                }
                """)),
            Arguments.of(Named.of("boolean public right", """
                {
                  "public_right": true
                }
                """)),
            Arguments.of(Named.of("unsupported write right", """
                {
                  "public_right": "{DAV:}write"
                }
                """)),
            Arguments.of(Named.of("unsupported all right", """
                {
                  "public_right": "{DAV:}all"
                }
                """)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"action=Export", "action=EXPORT", "action=%20export", "action=export%20", "action=Import", "action=%20import", "action=export&action=import"})
    void actionShouldBeMatchedExactly(String query) {
        String bookId = createBook(domain);

        given()
            .urlEncodingEnabled(false)
        .when()
            .post(bookPath(domain, bookId) + "?" + query)
        .then()
            .statusCode(400)
            .body("type", is("InvalidArgument"));
    }

    @Test
    void actionShouldNotBeReadFromAFormBody() {
        String bookId = createBook(domain);

        given()
            .contentType("application/x-www-form-urlencoded")
            .body("action=export")
        .when()
            .post(bookPath(domain, bookId))
        .then()
            .statusCode(400)
            .body("type", is("InvalidArgument"));
    }

    private String createBook(OpenPaaSDomain owner) {
        return create(owner, """
            {"dav:name": "Team contacts"}
            """);
    }

    private String create(OpenPaaSDomain owner, String payload) {
        String bookId = given()
            .contentType(ContentType.JSON)
            .body(payload)
        .when()
            .post(basePath(owner))
        .then()
            .statusCode(201)
            .contentType(ContentType.JSON)
            .body("id", matchesPattern("[0-9a-f]{24}"))
            .extract().jsonPath().getString("id");
        ownedBooks.add(new TeamAddressBook(new OpenPaaSId(bookId), owner.id(), "Owned by this test"));
        return bookId;
    }

    private void assertMetadata(String bookId, OpenPaaSDomain owner, String displayName) {
        assertThat(repository.retrieve(new OpenPaaSId(bookId)).block())
            .isEqualTo(new TeamAddressBook(new OpenPaaSId(bookId), owner.id(), displayName));
    }

    private JsonNode list(OpenPaaSDomain owner) throws IOException {
        return OBJECT_MAPPER.readTree(given().when().get(basePath(owner)).then()
            .statusCode(200).contentType(ContentType.JSON).extract().asString());
    }

    private JsonNode details(OpenPaaSDomain owner, String bookId) throws IOException {
        return OBJECT_MAPPER.readTree(given().when().get(bookPath(owner, bookId)).then()
            .statusCode(200).contentType(ContentType.JSON).extract().asString());
    }

    private JsonNode davMetadata(OpenPaaSDomain owner, String bookId) throws IOException {
        JsonNode listing = OBJECT_MAPPER.readTree(cardDavClient.listDomainAddressBooksAsBytes(owner.id(), new OpenPaaSId(bookId)).block());
        List<JsonNode> entries = new ArrayList<>();
        listing.path("_embedded").path("dav:addressbook").forEach(entries::add);
        return entries.stream().filter(entry -> davHref(bookId).equals(entry.at("/_links/self/href").asText()))
            .findFirst().orElseThrow();
    }

    private List<String> aclPrincipals(String bookId) throws IOException {
        List<String> principals = new ArrayList<>();
        details(domain, bookId).path("acl").forEach(ace -> principals.add(ace.path("principal").asText()));
        return principals;
    }

    private void patch(String bookId, String payload) {
        given().contentType(ContentType.JSON).body(payload)
        .when().patch(bookPath(domain, bookId))
        .then().statusCode(204);
    }

    private void assertCount(String bookId, int count) {
        given().when().get(bookPath(domain, bookId) + "/contactCount")
        .then().statusCode(200).contentType(ContentType.JSON).body("count", is(count));
    }

    private String importBook(String bookId, String vcards) {
        return given().queryParam("action", "import").body(vcards)
        .when().post(bookPath(domain, bookId))
        .then().statusCode(201).extract().jsonPath().getString("taskId");
    }

    private ValidatableResponse awaitTask(String taskId) {
        return given().when().get(TasksRoutes.BASE + "/" + taskId + "/await")
            .then().statusCode(200).body("status", is("completed"));
    }

    private String exportBook(String bookId) {
        return given().queryParam("action", "export")
        .when().post(bookPath(domain, bookId))
        .then().statusCode(200).contentType("text/vcard; charset=utf-8").extract().asString();
    }

    private void upsertContact(String bookId, String uid, String name) {
        cardDavClient.upsertDomainContact(domain.id(), bookURL(bookId), uid, vcard(uid, name).getBytes(StandardCharsets.UTF_8)).block();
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

    private void share(String bookId, OpenPaaSUser member, int access) {
        given()
            .body("""
                {"dav:share-resource":{"dav:sharee":[{"dav:href":"mailto:%s","dav:share-access":%d}]}}
                """.formatted(member.username().asString(), access))
        .when().post(bookPath(domain, bookId) + "/invitee")
        .then().statusCode(204);
    }

    private void updatePublicRight(String bookId, String right) {
        given().body("""
            {"public_right": "%s"}
            """.formatted(right))
        .when().post(bookPath(domain, bookId) + "/publicRight")
        .then().statusCode(204);
    }

    private OpenPaaSUser newUser(OpenPaaSDomain owner) {
        return userDAO.add(Username.fromLocalPartWithDomain("user-" + newId(), owner.domain().asString())).block();
    }

    private String principal(OpenPaaSUser user) {
        return "principals/users/" + user.id().value();
    }

    private String exportAs(OpenPaaSUser user, String bookId) {
        return new String(cardDavClient.exportContact(user.username(), bookURL(bookId)).block(), StandardCharsets.UTF_8);
    }

    private void assertCannotRead(OpenPaaSUser user, String bookId) {
        assertThatThrownBy(() -> exportAs(user, bookId))
            .isInstanceOfSatisfying(DavResponseException.class, error -> assertThat(error.statusCode()).isEqualTo(403));
    }

    private void writeAs(OpenPaaSUser user, String bookId, String uid) {
        cardDavClient.upsertContact(user.username(), bookURL(bookId), uid, vcard(uid, "Member contact").getBytes(StandardCharsets.UTF_8)).block();
    }

    private void assertCannotWrite(OpenPaaSUser user, String bookId) {
        assertThatThrownBy(() -> writeAs(user, bookId, "forbidden-write"))
            .isInstanceOfSatisfying(DavResponseException.class, error -> assertThat(error.statusCode()).isEqualTo(403));
    }

    private void assertCannotShare(OpenPaaSUser user, String bookId) {
        OpenPaaSUser delegate = newUser(domain);

        assertThatThrownBy(() -> cardDavClient.updateAddressBookShares(user.username(), bookURL(bookId),
            List.of(new AddressBookSharee("mailto:" + delegate.username().asString(), 2))).block())
            .isInstanceOfSatisfying(DavResponseException.class, error -> assertThat(error.statusCode()).isEqualTo(403));
        assertCannotRead(delegate, bookId);
    }

    private void assertBookOperationsFail(String domainName, String bookId, int status) {
        String path = "/domains/" + domainName + "/team-addressbooks/" + bookId;
        String type = status == 400 ? "InvalidArgument" : "notFound";
        given().when().get(path).then().statusCode(status).body("type", is(type));
        given().when().get(path + "/contactCount").then().statusCode(status).body("type", is(type));
        given().body("""
            {"dav:name": "Do not update"}
            """).when().patch(path).then().statusCode(status).body("type", is(type));
        given().queryParam("action", "export").when().post(path).then().statusCode(status).body("type", is(type));
        given().queryParam("action", "import").body(vcard("not-imported", "Do not import"))
            .when().post(path).then().statusCode(status).body("type", is(type));
        given().body("""
            {"public_right": "{DAV:}read"}
            """)
            .when().post(path + "/publicRight").then().statusCode(status).body("type", is(type));
        given().body("""
            {"dav:share-resource": {"dav:sharee": []}}
            """)
            .when().post(path + "/invitee").then().statusCode(status).body("type", is(type));
    }

    private static String newId() {
        return new ObjectId().toHexString();
    }

    private String basePath(OpenPaaSDomain owner) {
        return "/domains/" + owner.domain().asString() + "/team-addressbooks";
    }

    private String bookPath(OpenPaaSDomain owner, String bookId) {
        return basePath(owner) + "/" + bookId;
    }

    private AddressBookURL bookURL(String bookId) {
        return new AddressBookURL(new OpenPaaSId(bookId), bookId);
    }

    private String davHref(String bookId) {
        return bookURL(bookId).asUri().toASCIIString() + ".json";
    }
}
