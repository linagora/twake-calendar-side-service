/********************************************************************
 *  As a subpart of Twake Mail, this file is edited by Linagora.    *
 *                                             *
 *  https://twake-mail.com/                                         *
 *  https://linagora.com                                            *
 *                                             *
 *  This file is subject to The Affero Gnu Public License           *
 *  version 3.                                 *
 *                                             *
 *  https://www.gnu.org/licenses/agpl-3.0.en.html                   *
 *                                             *
 *  This program is distributed in the hope that it will be         *
 *  useful, but WITHOUT ANY WARRANTY; without even the implied      *
 *  warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR         *
 *  PURPOSE. See the GNU Affero General Public License for          *
 *  more details.                              *
 ********************************************************************/

package com.linagora.calendar.webadmin;

import static com.linagora.calendar.dav.SabreDavProvisioningService.DOMAIN;
import static com.linagora.calendar.storage.TestFixture.TECHNICAL_TOKEN_SERVICE_TESTING;
import static io.restassured.RestAssured.given;
import static io.restassured.RestAssured.when;
import static java.time.ZoneOffset.UTC;
import static net.javacrumbs.jsonunit.assertj.JsonAssertions.assertThatJson;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.AssertionsForInterfaceTypes.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.UUID;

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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.google.common.collect.ImmutableSet;
import com.linagora.calendar.dav.CalDavClient;
import com.linagora.calendar.dav.CalDavClient.CalDavExportException;
import com.linagora.calendar.dav.DavClientException;
import com.linagora.calendar.dav.ResourceService;
import com.linagora.calendar.dav.DavRight;
import com.linagora.calendar.dav.ResourceService.ResourceAdministrator;
import com.linagora.calendar.dav.SabreDavExtension;
import com.linagora.calendar.storage.CalendarURL;
import com.linagora.calendar.storage.OpenPaaSDomain;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.OpenPaaSUserDAO;
import com.linagora.calendar.storage.ResourceInsertRequest;
import com.linagora.calendar.storage.model.Resource;
import com.linagora.calendar.storage.model.ResourceId;
import com.linagora.calendar.storage.mongodb.MongoDBOpenPaaSDomainDAO;
import com.linagora.calendar.storage.mongodb.MongoDBOpenPaaSUserDAO;
import com.linagora.calendar.storage.mongodb.MongoDBResourceDAO;
import com.linagora.calendar.webadmin.service.CalendarImportService;
import com.linagora.calendar.webadmin.task.DomainCalendarImportTaskAdditionalInformationDTO;
import com.mongodb.reactivestreams.client.MongoDatabase;

import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.path.json.JsonPath;
import net.javacrumbs.jsonunit.core.Option;

class ResourceRoutesTest {

    @RegisterExtension
    static SabreDavExtension sabreDavExtension = SabreDavExtension.shared();

    private WebAdminServer webAdminServer;
    private OpenPaaSUserDAO userDAO;
    private MongoDBOpenPaaSDomainDAO domainDAO;
    private MongoDBResourceDAO resourceDAO;
    private ResourceService resourceService;
    private CalDavClient calDavClient;

    @BeforeEach
    void setUp() throws SSLException {
        MongoDatabase mongoDB = sabreDavExtension.dockerSabreDavSetup().getMongoDB();
        domainDAO = new MongoDBOpenPaaSDomainDAO(mongoDB);
        userDAO = new MongoDBOpenPaaSUserDAO(mongoDB, domainDAO);
        resourceDAO = new MongoDBResourceDAO(mongoDB, Clock.system(UTC));
        calDavClient = new CalDavClient(sabreDavExtension.dockerSabreDavSetup().davConfiguration(), TECHNICAL_TOKEN_SERVICE_TESTING);
        resourceService = new ResourceService(userDAO, resourceDAO, calDavClient);

        TaskManager taskManager = new MemoryTaskManager(new Hostname("foo"));
        webAdminServer = WebAdminUtils.createWebAdminServer(
            new ResourceRoutes(domainDAO, userDAO,
                new JsonTransformer(), resourceService,
                new DomainCalendarContentHandler(calDavClient, new CalendarImportService(calDavClient), new PendingImports(taskManager, WebAdminImportConfiguration.DEFAULT))),
            new TasksRoutes(taskManager, new JsonTransformer(),
                new DTOConverter<>(ImmutableSet.<AdditionalInformationDTOModule<? extends TaskExecutionDetails.AdditionalInformation, ? extends AdditionalInformationDTO>>builder()
                    .add(DomainCalendarImportTaskAdditionalInformationDTO.module())
                    .build()))).start();

        RestAssured.requestSpecification = WebAdminUtils.buildRequestSpecification(webAdminServer)
            .build();
    }

    @AfterEach
    void tearDown() {
        webAdminServer.destroy();
    }

    // The second name holds no control character, and is only refused by the DAV server
    @ParameterizedTest
    @ValueSource(strings = {"a\\u0000b", "a\\uFFFEb"})
    void patchShouldReturn400AndKeepTheNameWhenItCanNotBeWrittenInXml(String name) {
        String resourceId = createDavResource();
        String previousName = given().when().get("/domains/" + DOMAIN + "/resources/" + resourceId).jsonPath().getString("name");

        given()
            .body("{\"name\":\"" + name + "\"}")
        .when()
            .patch("/domains/" + DOMAIN + "/resources/" + resourceId)
        .then()
            .statusCode(400)
            .body("type", is("InvalidArgument"));

        assertThat(given().when().get("/domains/" + DOMAIN + "/resources/" + resourceId).jsonPath().getString("name")).isEqualTo(previousName);
    }

    @ParameterizedTest
    @ValueSource(strings = {"action=Export", "action=EXPORT", "action=%20export", "action=export%20", "action=Import", "action=%20import", "action=export&action=import"})
    void actionShouldBeMatchedExactly(String query) {
        String resourceId = createDavResource();

        given()
            .urlEncodingEnabled(false)
        .when()
            .post("/domains/" + DOMAIN + "/resources/" + resourceId + "?" + query)
        .then()
            .statusCode(400)
            .body("type", is("InvalidArgument"));
    }

    @Test
    void actionShouldNotBeReadFromAFormBody() {
        String resourceId = createDavResource();

        given()
            .contentType("application/x-www-form-urlencoded")
            .body("action=export")
        .when()
            .post("/domains/" + DOMAIN + "/resources/" + resourceId)
        .then()
            .statusCode(400)
            .body("type", is("InvalidArgument"));
    }

    private ResourceId createResource(OpenPaaSDomain domain, OpenPaaSUser creator, OpenPaaSUser... administrators) {
        return resourceService.create(
            new ResourceInsertRequest(creator.id(), "Descripting", domain.id(), "laptop", "Resource name"),
            List.of(administrators).stream()
                .map(user -> new ResourceAdministrator(user.username(), DavRight.ADMINISTRATION))
                .toList()).block();
    }

    @Test
    void getResourcesShouldReturnEmptyByDefault() {
        domainDAO.add(Domain.of("linagora.com")).block();

        String string = when()
            .get("/domains/linagora.com/resources")
        .then()
            .contentType(ContentType.JSON)
            .statusCode(200)
            .extract()
            .body()
            .asString();

        assertThatJson(string).isEqualTo("[]");
    }

    @Test
    void getResourcesShouldReturn404WhenDomainDoesNotExist() {
        String notExistDomain = UUID.randomUUID() + ".com";
        when()
            .get("/domains/" + notExistDomain + "/resources")
        .then()
            .contentType(ContentType.JSON)
            .statusCode(404);
    }

    @Test
    void getResourcesShouldReturn400WhenBadDomain() {
        when()
            .get("/domains/linagor@.com/resources")
        .then()
            .contentType(ContentType.JSON)
            .statusCode(400);
    }

    @Test
    void getResourcesShouldReturnOnlyResourcesOfThatDomain() {
        OpenPaaSDomain domain = domainDAO.add(Domain.of("linagora.com")).block();
        OpenPaaSUser user1 = userDAO.add(Username.of("user1@linagora.com")).block();
        OpenPaaSUser user2 = userDAO.add(Username.of("user2@linagora.com")).block();
        ResourceId resourceId = createResource(domain, user1, user1, user2);

        OpenPaaSDomain domain2 = domainDAO.add(Domain.of("twake.app")).block();
        OpenPaaSUser user3 = userDAO.add(Username.of("user3@twake.app")).block();
        OpenPaaSUser user4 = userDAO.add(Username.of("user4@twake.app")).block();
        createResource(domain2, user3, user3, user4);

        String string = when()
            .get("/domains/linagora.com/resources")
        .then()
            .contentType(ContentType.JSON)
            .statusCode(200)
            .extract()
            .body()
            .asString();

        assertThatJson(string)
            .withOptions(Option.IGNORING_ARRAY_ORDER, Option.IGNORING_EXTRA_FIELDS)
            .isEqualTo("""
                           [
                           {
                               "name": "Resource name",
                               "deleted": false,
                               "description": "Descripting",
                               "id": "RESOURCE_ID_1",
                               "icon": "laptop",
                               "domain": "linagora.com",
                               "creator":"user1@linagora.com",
                               "administrators": [
                                   {
                                       "email": "user1@linagora.com"
                                   },
                                   {
                                       "email": "user2@linagora.com"
                                   }
                               ]
                           }
                                            ]"""
            .replace("RESOURCE_ID_1", resourceId.value()));
    }

    @Test
    void getResourceShouldReturnCorrespondingValue() {
        OpenPaaSDomain domain = domainDAO.add(Domain.of("linagora.com")).block();
        OpenPaaSUser user1 = userDAO.add(Username.of("user1@linagora.com")).block();
        OpenPaaSUser user2 = userDAO.add(Username.of("user2@linagora.com")).block();
        ResourceId resourceId = createResource(domain, user1, user1, user2);

        String string = when()
            .get("/domains/linagora.com/resources/" + resourceId.value())
         .then()
            .contentType(ContentType.JSON)
            .statusCode(200)
            .extract()
            .body()
            .asString();


        assertThatJson(string)
            .withOptions(Option.IGNORING_ARRAY_ORDER, Option.IGNORING_EXTRA_FIELDS)
            .isEqualTo("""
                           {
                               "name": "Resource name",
                               "deleted": false,
                               "description": "Descripting",
                               "creator":"user1@linagora.com",
                               "id": "RESOURCE_ID_1",
                               "icon": "laptop",
                               "domain": "linagora.com",
                               "administrators": [
                                   {
                                       "email": "user1@linagora.com"
                                   },
                                   {
                                       "email": "user2@linagora.com"
                                   }
                               ]
                           }
                           """
            .replace("RESOURCE_ID_1", resourceId.value()));
    }

    @Test
    void getResourcesShouldIncludeResourceWhenCreatorWasDeleted() {
        OpenPaaSDomain domain = domainDAO.add(Domain.of("linagora.com")).block();
        OpenPaaSUser creator = userDAO.add(Username.of("creator@linagora.com")).block();
        OpenPaaSUser administrator = userDAO.add(Username.of("admin@linagora.com")).block();
        ResourceId resourceId = createResource(domain, creator, administrator);
        userDAO.delete(creator.username()).block();

        String response = when()
            .get("/domains/linagora.com/resources")
        .then()
            .contentType(ContentType.JSON)
            .statusCode(200)
            .extract().asString();

        assertThatJson(response).isEqualTo("""
            [{
                "name": "Resource name",
                "deleted": false,
                "description": "Descripting",
                "id": "%s",
                "icon": "laptop",
                "domain": "linagora.com",
                "creator": null,
                "administrators": [{"email": "admin@linagora.com", "davRight": "dav:administration"}]
            }]
            """.formatted(resourceId.value()));
        assertThat(resourceDAO.findById(resourceId).block().creator()).isEqualTo(creator.id());
    }

    @Test
    void getResourceShouldReturnResourceWhenCreatorWasDeleted() {
        OpenPaaSDomain domain = domainDAO.add(Domain.of("linagora.com")).block();
        OpenPaaSUser creator = userDAO.add(Username.of("creator@linagora.com")).block();
        OpenPaaSUser administrator = userDAO.add(Username.of("admin@linagora.com")).block();
        ResourceId resourceId = createResource(domain, creator, administrator);
        userDAO.delete(creator.username()).block();

        String response = when()
            .get("/domains/linagora.com/resources/" + resourceId.value())
        .then()
            .contentType(ContentType.JSON)
            .statusCode(200)
            .extract().asString();

        assertThatJson(response).isEqualTo("""
            {
                "name": "Resource name",
                "deleted": false,
                "description": "Descripting",
                "id": "%s",
                "icon": "laptop",
                "domain": "linagora.com",
                "creator": null,
                "administrators": [{"email": "admin@linagora.com", "davRight": "dav:administration"}]
            }
            """.formatted(resourceId.value()));
        assertThat(resourceDAO.findById(resourceId).block().creator()).isEqualTo(creator.id());
    }

    @Test
    void patchShouldUpdateTheResource() {
        OpenPaaSDomain domain = domainDAO.add(Domain.of("linagora.com")).block();
        OpenPaaSUser user1 = userDAO.add(Username.of("user1@linagora.com")).block();
        OpenPaaSUser user2 = userDAO.add(Username.of("user2@linagora.com")).block();
        ResourceId resourceId = createResource(domain, user1, user1, user2);

        given()
            .body("""
                {
                               "name": "Resource name 2",
                               "description": "Descripting 2",
                               "icon": "battery",
                               "administrators": [
                                   {
                                       "email": "user2@linagora.com"
                                   }
                               ]
                           }
                """)
            .patch("/domains/linagora.com/resources/" + resourceId.value())
            .then()
            .statusCode(204);

        String string = when()
            .get("/domains/linagora.com/resources/" + resourceId.value())
        .then()
            .contentType(ContentType.JSON)
            .statusCode(200)
            .extract()
            .body()
            .asString();

        assertThatJson(string)
            .withOptions(Option.IGNORING_EXTRA_FIELDS)
            .isEqualTo("""
                           {
                               "name": "Resource name 2",
                               "deleted": false,
                               "description": "Descripting 2",
                               "creator":"user1@linagora.com",
                               "id": "RESOURCE_ID_1",
                               "icon": "battery",
                               "domain": "linagora.com",
                               "administrators": [
                                   {
                                       "email": "user2@linagora.com"
                                   }
                               ]
                           }
                           """
            .replace("RESOURCE_ID_1", resourceId.value()));
    }

    @Test
    void patchShouldSupportPartialUpdates() {
        OpenPaaSDomain domain = domainDAO.add(Domain.of("linagora.com")).block();
        OpenPaaSUser user1 = userDAO.add(Username.of("user1@linagora.com")).block();
        OpenPaaSUser user2 = userDAO.add(Username.of("user2@linagora.com")).block();
        ResourceId resourceId = createResource(domain, user1, user1, user2);

        given()
            .body("""
                {"name": "Resource name 2"}
                """)
            .patch("/domains/linagora.com/resources/" + resourceId.value())
            .then()
            .statusCode(204);

        String string = when()
            .get("/domains/linagora.com/resources/" + resourceId.value())
        .then()
            .contentType(ContentType.JSON)
            .statusCode(200)
            .extract()
            .body()
            .asString();

        assertThatJson(string)
            .withOptions(Option.IGNORING_ARRAY_ORDER, Option.IGNORING_EXTRA_FIELDS)
            .isEqualTo("""
                           {
                               "name": "Resource name 2",
                               "deleted": false,
                               "description": "Descripting",
                               "creator":"user1@linagora.com",
                               "id": "RESOURCE_ID_1",
                               "icon": "laptop",
                               "domain": "linagora.com",
                               "administrators": [
                                   {
                                       "email": "user1@linagora.com"
                                   },
                                   {
                                       "email": "user2@linagora.com"
                                   }
                               ]
                           }
                           """
            .replace("RESOURCE_ID_1", resourceId.value()));
    }

    @Test
    void patchShouldReturn400WhenAdminNotFound() {
        OpenPaaSDomain domain = domainDAO.add(Domain.of("linagora.com")).block();
        OpenPaaSUser user1 = userDAO.add(Username.of("user1@linagora.com")).block();
        OpenPaaSUser user2 = userDAO.add(Username.of("user2@linagora.com")).block();
        ResourceId resourceId = resourceDAO.insert(new ResourceInsertRequest(user1.id(), "Descripting", domain.id(), "laptop", "Resource name")).block();

        given()
            .body("""
                "administrators": [
                  {"email": "notfound@linagora.com"},
                  {"email": "user2@linagora.com"}
                ]
                """)
            .patch("/domains/linagora.com/resources/" + resourceId.value())
            .then()
            .statusCode(400);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "notfound",
        "6901de931710f414cf7953a9"
    })
    void patchShouldReturn404WhenResourceNotFound(String notFoundId) {
        domainDAO.add(Domain.of("linagora.com")).block();
        given()
            .body("""
                {"name":"user2@linagora.com"}
                """)
            .patch("/domains/linagora.com/resources/" + notFoundId)
            .then()
            .statusCode(404);
    }

    @Test
    void postShouldCreateTheResource() {
        OpenPaaSUser user1 = sabreDavExtension.newTestUser();
        OpenPaaSUser user2 = sabreDavExtension.newTestUser();

        given()
            .body("""
                {
                               "name": "Resource name",
                               "description": "Descripting",
                               "creator":"{USER1}",
                               "icon": "laptop",
                               "administrators": [
                                   {
                                       "email": "{USER1}"
                                   },
                                   {
                                       "email": "{USER2}"
                                   }
                               ]
                           }
                """
                .replace("{USER1}", user1.username().asString())
                .replace("{USER2}", user2.username().asString()))
            .post("/domains/" + DOMAIN + "/resources")
        .then()
            .statusCode(201);

        String string = when()
            .get("/domains/" + DOMAIN + "/resources")
         .then()
            .contentType(ContentType.JSON)
            .statusCode(200)
            .extract()
            .body()
            .asString();


        assertThatJson(string)
            .whenIgnoringPaths("[0].id")
            .withOptions(Option.IGNORING_ARRAY_ORDER, Option.IGNORING_EXTRA_FIELDS)
            .isEqualTo("""
                           [{
                               "name": "Resource name",
                               "deleted": false,
                               "description": "Descripting",
                               "creator":"{USER1}",
                               "id": "RESOURCE_ID_1",
                               "icon": "laptop",
                               "domain": "{DOMAIN}",
                               "administrators": [
                                   {
                                       "email": "{USER1}"
                                   },
                                   {
                                       "email": "{USER2}"
                                   }
                               ]
                           }]
                           """
                .replace("{DOMAIN}", DOMAIN)
                .replace("{USER1}", user1.username().asString())
                .replace("{USER2}", user2.username().asString()));
    }

    @Test
    void postShouldRejectDeletedField() {
        domainDAO.add(Domain.of("linagora.com")).block();
        userDAO.add(Username.of("user1@linagora.com")).block();
        userDAO.add(Username.of("user2@linagora.com")).block();

        given()
            .body("""
                {
                               "name": "Resource name",
                               "description": "Descripting",
                               "deleted": false,
                               "creator":"user1@linagora.com",
                               "icon": "laptop",
                               "administrators": [
                                   {
                                       "email": "user1@linagora.com"
                                   },
                                   {
                                       "email": "user2@linagora.com"
                                   }
                               ]
                           }
                """)
            .post("/domains/linagora.com/resources")
        .then()
            .statusCode(400);
    }

    @Test
    void postShouldReturn400WhenBodyIsJsonNull() {
        domainDAO.add(Domain.of("linagora.com")).block();

        given()
            .body("null")
            .post("/domains/linagora.com/resources")
        .then()
            .statusCode(400)
            .body("type", is("InvalidArgument"))
            .body("message", is("JSON payload of the request is not valid"));
    }

    @Test
    void patchShouldReturn400WhenBodyIsJsonNull() {
        OpenPaaSDomain domain = domainDAO.add(Domain.of("linagora.com")).block();
        OpenPaaSUser user = userDAO.add(Username.of("user1@linagora.com")).block();
        ResourceId resourceId = resourceDAO.insert(new ResourceInsertRequest(user.id(), "Descripting", domain.id(), "laptop", "Resource name")).block();

        given()
            .body("null")
            .patch("/domains/linagora.com/resources/" + resourceId.value())
        .then()
            .statusCode(400)
            .body("type", is("InvalidArgument"))
            .body("message", is("JSON payload of the request is not valid"));
    }

    @Test
    void postShouldRejectIdField() {
        domainDAO.add(Domain.of("linagora.com")).block();
        userDAO.add(Username.of("user1@linagora.com")).block();
        userDAO.add(Username.of("user2@linagora.com")).block();

        given()
            .body("""
                {
                               "name": "Resource name",
                               "description": "Descripting",
                               "id": "abc",
                               "creator":"user1@linagora.com",
                               "icon": "laptop",
                               "administrators": [
                                   {
                                       "email": "user1@linagora.com"
                                   },
                                   {
                                       "email": "user2@linagora.com"
                                   }
                               ]
                           }
                """)
            .post("/domains/linagora.com/resources")
        .then()
            .statusCode(400);
    }

    @Test
    void postShouldReturn404WhenDomainNotFound() {
        given()
            .body("""
                {
                               "name": "Resource name",
                               "description": "Descripting",
                               "creator":"user1@linagora.com",
                               "icon": "laptop",
                               "administrators": []
                           }
                """)
            .post("/domains/notfound.com/resources")
        .then()
            .statusCode(404);
    }

    @Test
    void postShouldRejectUnknownCreator() {
        domainDAO.add(Domain.of("linagora.com")).block();
        userDAO.add(Username.of("user1@linagora.com")).block();
        userDAO.add(Username.of("user2@linagora.com")).block();

        given()
            .body("""
                {
                               "name": "Resource name",
                               "description": "Descripting",
                               "creator":"notfound@linagora.com",
                               "icon": "laptop",
                               "administrators": [
                                   {
                                       "email": "user1@linagora.com"
                                   },
                                   {
                                       "email": "user2@linagora.com"
                                   }
                               ]
                           }
                """)
            .post("/domains/linagora.com/resources")
        .then()
            .statusCode(400);
    }

    @Test
    void postShouldRejectUnknownAdmin() {
        domainDAO.add(Domain.of("linagora.com")).block();
        userDAO.add(Username.of("user1@linagora.com")).block();
        userDAO.add(Username.of("user2@linagora.com")).block();

        given()
            .body("""
                {
                               "name": "Resource name",
                               "description": "Descripting",
                               "creator":"user1@linagora.com",
                               "icon": "laptop",
                               "administrators": [
                                   {
                                       "email": "notfound@linagora.com"
                                   },
                                   {
                                       "email": "user2@linagora.com"
                                   }
                               ]
                           }
                """)
            .post("/domains/linagora.com/resources")
        .then()
            .statusCode(400);
    }

    @Test
    void postShouldRejectAdministratorOfAnotherDomain() {
        OpenPaaSUser creator = sabreDavExtension.newTestUser();
        OpenPaaSUser foreignUser = newUserOfAnotherDomain();

        given()
            .body("""
                {
                    "name": "Resource name",
                    "creator": "%s",
                    "administrators": [{ "email": "%s" }]
                }
                """.formatted(creator.username().asString(), foreignUser.username().asString()))
            .post("/domains/" + DOMAIN + "/resources")
        .then()
            .statusCode(400)
            .body("message", containsString("User must belong to domain: " + DOMAIN));
    }

    @Test
    void postShouldRejectNonExistingAdministratorOfAnotherDomainWithTheSameAnswer() {
        OpenPaaSUser creator = sabreDavExtension.newTestUser();

        given()
            .body("""
                {
                    "name": "Resource name",
                    "creator": "%s",
                    "administrators": [{ "email": "nobody@other-%s.tld" }]
                }
                """.formatted(creator.username().asString(), UUID.randomUUID()))
            .post("/domains/" + DOMAIN + "/resources")
        .then()
            .statusCode(400)
            .body("message", containsString("User must belong to domain: " + DOMAIN));
    }

    @Test
    void postShouldRejectCreatorOfAnotherDomain() {
        sabreDavExtension.newTestUser();
        OpenPaaSUser foreignUser = newUserOfAnotherDomain();

        given()
            .body("""
                {
                    "name": "Resource name",
                    "creator": "%s",
                    "administrators": []
                }
                """.formatted(foreignUser.username().asString()))
            .post("/domains/" + DOMAIN + "/resources")
        .then()
            .statusCode(400)
            .body("message", containsString("User must belong to domain: " + DOMAIN));
    }

    @Test
    void patchShouldRejectAdministratorOfAnotherDomain() {
        OpenPaaSUser creator = sabreDavExtension.newTestUser();
        OpenPaaSDomain domain = domainDAO.retrieve(Domain.of(DOMAIN)).block();
        OpenPaaSUser foreignUser = newUserOfAnotherDomain();
        ResourceId resourceId = createResource(domain, creator, creator);

        given()
            .body("""
                {
                    "administrators": [
                        { "email": "%s" },
                        { "email": "%s" }
                    ]
                }
                """.formatted(creator.username().asString(), foreignUser.username().asString()))
            .patch("/domains/" + DOMAIN + "/resources/" + resourceId.value())
        .then()
            .statusCode(400)
            .body("message", containsString("User must belong to domain: " + DOMAIN));

        ArrayNode invites = sabreDavExtension.davTestHelper()
            .getCalendarDelegateInvites(domain.id(), resourceId)
            .block();
        assertThat(invites.findValuesAsText("href"))
            .doesNotContain("mailto:" + foreignUser.username().asString());
    }

    @Test
    void patchShouldRejectNonExistingAdministratorOfAnotherDomainWithTheSameAnswer() {
        OpenPaaSUser creator = sabreDavExtension.newTestUser();
        OpenPaaSDomain domain = domainDAO.retrieve(Domain.of(DOMAIN)).block();
        ResourceId resourceId = createResource(domain, creator, creator);

        given()
            .body("""
                {
                    "administrators": [{ "email": "nobody@other-%s.tld" }]
                }
                """.formatted(UUID.randomUUID()))
            .patch("/domains/" + DOMAIN + "/resources/" + resourceId.value())
        .then()
            .statusCode(400)
            .body("message", containsString("User must belong to domain: " + DOMAIN));
    }

    private OpenPaaSUser newUserOfAnotherDomain() {
        Domain otherDomain = Domain.of("other-" + UUID.randomUUID() + ".tld");
        domainDAO.add(otherDomain).block();
        return userDAO.add(Username.of("foreign@" + otherDomain.asString())).block();
    }

    @Test
    void postShouldAcceptNoAdmins() {
        domainDAO.add(Domain.of("linagora.com")).block();
        userDAO.add(Username.of("user1@linagora.com")).block();

        given()
            .body("""
                {
                               "name": "Resource name",
                               "description": "Descripting",
                               "creator":"notfound@linagora.com",
                               "icon": "laptop",
                               "administrators": []
                           }
                """)
            .post("/domains/linagora.com/resources")
        .then()
            .statusCode(400);
    }

    @Test
    void deleteResourceShouldUpdateDeletedField() {
        OpenPaaSDomain domain = domainDAO.add(Domain.of("linagora.com")).block();
        OpenPaaSUser user1 = userDAO.add(Username.of("user1@linagora.com")).block();
        OpenPaaSUser user2 = userDAO.add(Username.of("user2@linagora.com")).block();
        ResourceId resourceId = resourceDAO.insert(new ResourceInsertRequest(user1.id(), "Descripting", domain.id(), "laptop", "Resource name")).block();

        when()
            .delete("/domains/linagora.com/resources/" + resourceId.value())
         .then()
            .contentType(ContentType.JSON)
            .statusCode(204);

        String string = when()
            .get("/domains/linagora.com/resources/" + resourceId.value())
         .then()
            .contentType(ContentType.JSON)
            .statusCode(200)
            .extract()
            .body()
            .asString();


        assertThatJson(string)
            .withOptions(Option.IGNORING_ARRAY_ORDER)
            .isEqualTo("""
                           {
                               "name": "Resource name",
                               "deleted": true,
                               "description": "Descripting",
                               "creator":"user1@linagora.com",
                               "id": "RESOURCE_ID_1",
                               "icon": "laptop",
                               "domain": "linagora.com",
                               "administrators": []
                           }
                           """
            .replace("RESOURCE_ID_1", resourceId.value()));
    }

    @Test
    void getResourceShouldReturnNotFoundWhenNotExist() {
        domainDAO.add(Domain.of("linagora.com")).block();
        when()
            .get("/domains/linagora.com/resources/notfound")
        .then()
            .contentType(ContentType.JSON)
            .statusCode(404);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "notfound",
        "6901de931710f414cf7953a9"
    })
    void deleteResourceShouldReturnNotFoundWhenNotExist(String notFoundId) {
        domainDAO.add(Domain.of("linagora.com")).block();
        when()
            .delete("/domains/linagora.com/resources/" + notFoundId)
        .then()
            .statusCode(404)
            .contentType(ContentType.JSON);
    }

    @Test
    void createResourceShouldGrantDelegationRightsToSingleAdmin() {
        // Given
        OpenPaaSUser creator = sabreDavExtension.newTestUser();
        OpenPaaSUser admin = sabreDavExtension.newTestUser();
        // When
        String location = given()
            .body("""
                {
                    "name": "Meeting Room A",
                    "description": "Room for team meetings",
                    "creator": "%s",
                    "icon": "meeting-room",
                    "administrators": [
                        { "email": "%s" }
                    ]
                }
                """.formatted(creator.username().asString(), admin.username().asString()))
            .post("/domains/" + DOMAIN + "/resources")
            .then()
            .statusCode(201)
            .extract()
            .header("Location");

        String resourceId = location.substring(location.lastIndexOf('/') + 1);

        // Then verify delegation on DAV
        OpenPaaSDomain openPaaSDomain = domainDAO.retrieve(creator.username().getDomainPart().get()).block();

        ArrayNode invites = sabreDavExtension.davTestHelper()
            .getCalendarDelegateInvites(openPaaSDomain.id(), new ResourceId(resourceId))
            .block();

        assertThat(invites)
            .as("DAV invite list should contain admin delegation entry")
            .isNotEmpty()
            .anySatisfy(invite ->
                assertThat(invite.get("href").asText()).contains(admin.username().asString())
                    .satisfies(_ -> assertThat(invite.get("access").asInt()).isEqualTo(3)));

        String resource = when()
            .get("/domains/" + DOMAIN + "/resources/" + resourceId)
            .then()
            .statusCode(200)
            .extract()
            .asString();

        assertThatJson(resource)
            .inPath("$.administrators[0].davRight")
            .isEqualTo("dav:read-write");
    }

    @Test
    void createResourceShouldSupportAdministrationRight() {
        OpenPaaSUser creator = sabreDavExtension.newTestUser();
        OpenPaaSUser admin = sabreDavExtension.newTestUser();

        String location = given()
            .body("""
                {
                    "name": "Managed Room",
                    "description": "Room with ACL administrator",
                    "creator": "%s",
                    "icon": "meeting-room",
                    "administrators": [
                        {
                            "email": "%s",
                            "davRight": "dav:administration"
                        }
                    ]
                }
                """.formatted(creator.username().asString(), admin.username().asString()))
            .post("/domains/" + DOMAIN + "/resources")
            .then()
            .statusCode(201)
            .extract()
            .header("Location");

        String resourceId = location.substring(location.lastIndexOf('/') + 1);
        OpenPaaSDomain openPaaSDomain = domainDAO.retrieve(creator.username().getDomainPart().get()).block();
        ArrayNode invites = sabreDavExtension.davTestHelper()
            .getCalendarDelegateInvites(openPaaSDomain.id(), new ResourceId(resourceId))
            .block();

        assertThat(invites)
            .anySatisfy(invite -> {
                assertThat(invite.get("href").asText()).contains(admin.username().asString());
                assertThat(invite.get("access").asInt()).isEqualTo(5);
            });

        String resource = when()
            .get("/domains/" + DOMAIN + "/resources/" + resourceId)
            .then()
            .statusCode(200)
            .extract()
            .asString();

        assertThatJson(resource)
            .inPath("$.administrators[0].davRight")
            .isEqualTo("dav:administration");
    }

    @ParameterizedTest
    @ValueSource(strings = {"abcxyz", "dav:unsupported"})
    void createResourceShouldRejectUnsupportedAdministratorRight(String davRight) {
        OpenPaaSUser creator = sabreDavExtension.newTestUser();
        OpenPaaSUser administrator = sabreDavExtension.newTestUser();

        String response = given()
            .body("""
                {
                    "name": "Invalid right room",
                    "description": "Room with invalid administrator right",
                    "creator": "%s",
                    "icon": "meeting-room",
                    "administrators": [{ "email": "%s", "davRight": "%s" }]
                }
                """.formatted(creator.username().asString(), administrator.username().asString(), davRight))
            .post("/domains/" + DOMAIN + "/resources")
            .then()
            .statusCode(400)
            .extract()
            .asString();

        assertThatJson(response)
            .inPath("$.message")
            .isEqualTo("Unsupported DAV right: " + davRight);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"description\": \"nameless\", \"icon\": \"projector\", \"creator\": \"%s\"}",
        "{\"name\": null, \"icon\": \"projector\", \"creator\": \"%s\"}",
        "{\"name\": \"\", \"icon\": \"projector\", \"creator\": \"%s\"}",
        "{\"name\": \"  \", \"icon\": \"projector\", \"creator\": \"%s\"}"
    })
    void createResourceShouldRejectMissingOrBlankName(String body) {
        OpenPaaSUser creator = sabreDavExtension.newTestUser();

        String response = given()
            .body(body.formatted(creator.username().asString()))
            .post("/domains/" + DOMAIN + "/resources")
            .then()
            .statusCode(400)
            .extract()
            .asString();

        assertThatJson(response)
            .inPath("$.message")
            .isEqualTo("Field 'name' is required");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "../../etc", "door", "meeting_room"})
    void createResourceShouldRejectUnsupportedIcon(String icon) {
        OpenPaaSUser creator = sabreDavExtension.newTestUser();

        String response = given()
            .body("""
                {
                    "name": "QA Bad Icon",
                    "creator": "%s",
                    "icon": "%s"
                }
                """.formatted(creator.username().asString(), icon))
            .post("/domains/" + DOMAIN + "/resources")
            .then()
            .statusCode(400)
            .extract()
            .asString();

        assertThatJson(response)
            .inPath("$.message")
            .asString()
            .startsWith("Field 'icon' must be one of ");
    }

    @Test
    void createResourceShouldNotStoreInvalidResource() {
        OpenPaaSUser creator = sabreDavExtension.newTestUser();

        given()
            .body("""
                {
                    "name": "",
                    "creator": "%s",
                    "icon": "../../etc"
                }
                """.formatted(creator.username().asString()))
            .post("/domains/" + DOMAIN + "/resources")
            .then()
            .statusCode(400);

        String resources = when()
            .get("/domains/" + DOMAIN + "/resources")
        .then()
            .statusCode(200)
            .extract()
            .asString();

        assertThat(resources).doesNotContain("../../etc");
    }

    @Test
    void createResourceShouldAllowIconToBeOmitted() {
        OpenPaaSUser creator = sabreDavExtension.newTestUser();

        given()
            .body("""
                {
                    "name": "Iconless room",
                    "creator": "%s"
                }
                """.formatted(creator.username().asString()))
            .post("/domains/" + DOMAIN + "/resources")
            .then()
            .statusCode(201);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  "})
    void patchShouldRejectBlankName(String name) {
        OpenPaaSDomain domain = domainDAO.add(Domain.of("linagora.com")).block();
        OpenPaaSUser user1 = userDAO.add(Username.of("user1@linagora.com")).block();
        ResourceId resourceId = createResource(domain, user1, user1);

        String response = given()
            .body("""
                {"name": "%s"}
                """.formatted(name))
            .patch("/domains/linagora.com/resources/" + resourceId.value())
            .then()
            .statusCode(400)
            .extract()
            .asString();

        assertThatJson(response)
            .inPath("$.message")
            .isEqualTo("Field 'name' is required");
        assertThatJson(when().get("/domains/linagora.com/resources/" + resourceId.value()).then().extract().asString())
            .inPath("$.name")
            .isEqualTo("Resource name");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "../../etc", "door"})
    void patchShouldRejectUnsupportedIcon(String icon) {
        OpenPaaSDomain domain = domainDAO.add(Domain.of("linagora.com")).block();
        OpenPaaSUser user1 = userDAO.add(Username.of("user1@linagora.com")).block();
        ResourceId resourceId = createResource(domain, user1, user1);

        given()
            .body("""
                {"icon": "%s"}
                """.formatted(icon))
            .patch("/domains/linagora.com/resources/" + resourceId.value())
            .then()
            .statusCode(400);

        assertThatJson(when().get("/domains/linagora.com/resources/" + resourceId.value()).then().extract().asString())
            .inPath("$.icon")
            .isEqualTo("laptop");
    }

    @Test
    void updateResourceShouldSupportUpdateAdministratorDavRight() {
        OpenPaaSUser creator = sabreDavExtension.newTestUser();
        OpenPaaSUser admin = sabreDavExtension.newTestUser();

        String location = given()
            .body("""
                {
                    "name": "Upgradeable Room",
                    "description": "Room with upgradeable administrator",
                    "creator": "%s",
                    "icon": "meeting-room",
                    "administrators": [{ "email": "%s" }]
                }
                """.formatted(creator.username().asString(), admin.username().asString()))
            .post("/domains/" + DOMAIN + "/resources")
            .then()
            .statusCode(201)
            .extract()
            .header("Location");

        String resourceId = location.substring(location.lastIndexOf('/') + 1);
        given()
            .body("""
                {
                    "administrators": [
                        {
                            "email": "%s",
                            "davRight": "dav:administration"
                        }
                    ]
                }
                """.formatted(admin.username().asString()))
            .patch("/domains/" + DOMAIN + "/resources/" + resourceId)
            .then()
            .statusCode(204);

        OpenPaaSDomain openPaaSDomain = domainDAO.retrieve(creator.username().getDomainPart().get()).block();
        ArrayNode invites = sabreDavExtension.davTestHelper()
            .getCalendarDelegateInvites(openPaaSDomain.id(), new ResourceId(resourceId))
            .block();

        assertThat(invites)
            .anySatisfy(invite -> {
                assertThat(invite.get("href").asText()).contains(admin.username().asString());
                assertThat(invite.get("access").asInt()).isEqualTo(5);
            });
    }

    @Test
    void createResourceShouldAllowAdministratorsFieldToBeOmitted() {
        OpenPaaSUser creator = sabreDavExtension.newTestUser();

        String location = given()
            .body("""
                {
                    "name": "Meeting Room Without Admins",
                    "description": "Room created without administrators field",
                    "creator": "%s",
                    "icon": "meeting-room"
                }
                """.formatted(creator.username().asString()))
            .post("/domains/" + DOMAIN + "/resources")
        .then()
            .statusCode(201)
            .extract()
            .header("Location");

        String resourceId = location.substring(location.lastIndexOf('/') + 1);

        String resource = when()
            .get("/domains/" + DOMAIN + "/resources/" + resourceId)
        .then()
            .statusCode(200)
            .extract()
            .asString();

        assertThatJson(resource)
            .inPath("$.administrators")
            .isArray()
            .isEmpty();
    }

    @Test
    void createResourceShouldGrantDelegationRightsToMultipleAdmins() {
        // Given
        OpenPaaSUser creator = sabreDavExtension.newTestUser();
        OpenPaaSUser admin1 = sabreDavExtension.newTestUser();
        OpenPaaSUser admin2 = sabreDavExtension.newTestUser();

        // When
        String location = given()
            .body("""
                {
                    "name": "Meeting Room B",
                    "description": "Room for board meetings",
                    "creator": "%s",
                    "icon": "meeting-room",
                    "administrators": [
                        { "email": "%s" },
                        { "email": "%s" }
                    ]
                }
                """.formatted(creator.username().asString(),
                admin1.username().asString(), admin2.username().asString()))
            .post("/domains/" + DOMAIN + "/resources")
            .then()
            .statusCode(201)
            .extract()
            .header("Location");

        String resourceId = location.substring(location.lastIndexOf('/') + 1);

        // Then verify delegation on DAV
        OpenPaaSDomain openPaaSDomain = domainDAO.retrieve(creator.username().getDomainPart().get()).block();

        ArrayNode invites = sabreDavExtension.davTestHelper()
            .getCalendarDelegateInvites(openPaaSDomain.id(), new ResourceId(resourceId))
            .block();

        assertThat(invites)
            .as("DAV invite list should contain both admin delegation entries")
            .isNotEmpty();

        assertThat(invites.findValuesAsText("href"))
            .anyMatch(href -> href.contains(admin1.username().asString()))
            .anyMatch(href -> href.contains(admin2.username().asString()));
    }

    @Test
    void deleteResourceShouldRevokeDelegationRightsOnDav() {
        // Given
        OpenPaaSUser creator = sabreDavExtension.newTestUser();
        OpenPaaSUser admin1 = sabreDavExtension.newTestUser();
        OpenPaaSUser admin2 = sabreDavExtension.newTestUser();

        // Create the resource
        String location = given()
            .body("""
                {
                    "name": "Meeting Room C",
                    "description": "Room for presentations",
                    "creator": "%s",
                    "icon": "meeting-room",
                    "administrators": [
                        { "email": "%s" },
                        { "email": "%s" }
                    ]
                }
                """.formatted(creator.username().asString(),
                admin1.username().asString(), admin2.username().asString()))
            .post("/domains/" + DOMAIN + "/resources")
            .then()
            .statusCode(201)
            .extract()
            .header("Location");

        String resourceId = location.substring(location.lastIndexOf('/') + 1);

        OpenPaaSDomain openPaaSDomain = domainDAO.retrieve(creator.username().getDomainPart().get()).block();

        // Sanity check: ensure rights are present before delete
        ArrayNode invitesBefore = sabreDavExtension.davTestHelper()
            .getCalendarDelegateInvites(openPaaSDomain.id(), new ResourceId(resourceId))
            .block();

        assertThat(invitesBefore)
            .as("Invite list before deletion should contain admin users")
            .isNotEmpty()
            .anySatisfy(invite ->
                assertThat(invite.get("href").asText())
                    .satisfiesAnyOf(href -> assertThat(href).contains(admin1.username().asString()),
                        href -> assertThat(href).contains(admin2.username().asString())));

        // When — delete the resource
        when()
            .delete("/domains/" + DOMAIN + "/resources/" + resourceId)
            .then()
            .statusCode(204);

        // Then — DAV rights should be revoked
        ArrayNode invitesAfter = sabreDavExtension.davTestHelper()
            .getCalendarDelegateInvites(openPaaSDomain.id(), new ResourceId(resourceId))
            .block();

        assertThat(invitesAfter)
            .as("Invite list after deletion should be empty or contain no admin delegations")
            .allSatisfy(invite ->
                assertThat(invite.get("href").asText())
                    .doesNotContain(admin1.username().asString())
                    .doesNotContain(admin2.username().asString()));
    }

    @Test
    void updateResourceShouldAddNewAdminOnDav() {
        // Given
        OpenPaaSUser creator = sabreDavExtension.newTestUser();
        OpenPaaSUser admin1 = sabreDavExtension.newTestUser();
        OpenPaaSUser admin2 = sabreDavExtension.newTestUser();

        // Create resource with 1 admin
        String location = given()
            .body("""
                {
                    "name": "Meeting Room D",
                    "description": "Room for updates",
                    "creator": "%s",
                    "icon": "meeting-room",
                    "administrators": [{ "email": "%s" }]
                }
                """.formatted(creator.username().asString(), admin1.username().asString()))
            .post("/domains/" + DOMAIN + "/resources")
            .then()
            .statusCode(201)
            .extract()
            .header("Location");

        String resourceId = location.substring(location.lastIndexOf('/') + 1);
        OpenPaaSDomain domain = domainDAO.retrieve(creator.username().getDomainPart().get()).block();

        // Sanity check
        ArrayNode before = sabreDavExtension.davTestHelper()
            .getCalendarDelegateInvites(domain.id(), new ResourceId(resourceId))
            .block();

        assertThat(before.findValuesAsText("href"))
            .contains("mailto:" + admin1.username().asString())
            .doesNotContain("mailto:" + admin2.username().asString());

        // When — add admin2
        given()
            .body("""
                {
                    "administrators": [
                        { "email": "%s" },
                        { "email": "%s" }
                    ]
                }
                """.formatted(admin1.username().asString(), admin2.username().asString()))
            .patch("/domains/" + DOMAIN + "/resources/" + resourceId)
            .then()
            .statusCode(204);

        // Then — DAV invites should include both admins
        ArrayNode after = sabreDavExtension.davTestHelper()
            .getCalendarDelegateInvites(domain.id(), new ResourceId(resourceId))
            .block();

        assertThat(after.findValuesAsText("href"))
            .contains("mailto:" + admin1.username().asString(),
                "mailto:" + admin2.username().asString());
    }

    @Test
    void updateResourceShouldRevokeRemovedAdminsOnDav() {
        // Given
        OpenPaaSUser creator = sabreDavExtension.newTestUser();
        OpenPaaSUser admin1 = sabreDavExtension.newTestUser();
        OpenPaaSUser admin2 = sabreDavExtension.newTestUser();

        // Create resource with 2 admins
        String location = given()
            .body("""
                {
                    "name": "Meeting Room E",
                    "description": "Room for admin revocation",
                    "creator": "%s",
                    "icon": "meeting-room",
                    "administrators": [
                        { "email": "%s" },
                        { "email": "%s" }
                    ]
                }
                """.formatted(creator.username().asString(),
                admin1.username().asString(), admin2.username().asString()))
            .post("/domains/" + DOMAIN + "/resources")
        .then()
            .statusCode(201)
            .extract()
            .header("Location");

        String resourceId = location.substring(location.lastIndexOf('/') + 1);
        OpenPaaSDomain domain = domainDAO.retrieve(creator.username().getDomainPart().get()).block();

        // Sanity check — before patch
        ArrayNode before = sabreDavExtension.davTestHelper()
            .getCalendarDelegateInvites(domain.id(), new ResourceId(resourceId))
            .block();

        assertThat(before.findValuesAsText("href"))
            .contains("mailto:" + admin1.username().asString(),
                "mailto:" + admin2.username().asString());

        // When — remove admin2
        given()
            .body("""
                {
                    "administrators": [
                        { "email": "%s" }
                    ]
                }
                """.formatted(admin1.username().asString()))
            .patch("/domains/" + DOMAIN + "/resources/" + resourceId)
        .then()
            .statusCode(204);

        // Then — DAV should no longer contain admin2
        ArrayNode after = sabreDavExtension.davTestHelper()
            .getCalendarDelegateInvites(domain.id(), new ResourceId(resourceId))
            .block();

        assertThat(after.findValuesAsText("href"))
            .contains("mailto:" + admin1.username().asString())
            .doesNotContain("mailto:" + admin2.username().asString());
    }

    @Test
    void updateResourceShouldIgnoreWhenAdministratorsFieldIsAbsent() {
        // Given
        OpenPaaSUser creator = sabreDavExtension.newTestUser();
        OpenPaaSUser admin = sabreDavExtension.newTestUser();

        String location = given()
            .body("""
                {
                    "name": "Meeting Room F",
                    "description": "Original description",
                    "creator": "%s",
                    "icon": "meeting-room",
                    "administrators": [{ "email": "%s" }]
                }
                """.formatted(creator.username().asString(), admin.username().asString()))
            .post("/domains/" + DOMAIN + "/resources")
        .then()
            .statusCode(201)
            .extract()
            .header("Location");

        String resourceId = location.substring(location.lastIndexOf('/') + 1);
        OpenPaaSDomain domain = domainDAO.retrieve(creator.username().getDomainPart().get()).block();

        // Sanity check — ensure admin exists before patch
        ArrayNode before = sabreDavExtension.davTestHelper()
            .getCalendarDelegateInvites(domain.id(), new ResourceId(resourceId))
            .block();

        assertThat(before.findValuesAsText("href"))
            .contains("mailto:" + admin.username().asString());

        // When — update description only
        given()
            .body("""
                {
                    "description": "Updated description only"
                }
                """)
            .patch("/domains/" + DOMAIN + "/resources/" + resourceId)
            .then()
            .statusCode(204);

        // Then — DAV should remain unchanged
        ArrayNode after = sabreDavExtension.davTestHelper()
            .getCalendarDelegateInvites(domain.id(), new ResourceId(resourceId))
            .block();

        assertThat(after.findValuesAsText("href"))
            .contains("mailto:" + admin.username().asString());
    }

    @Test
    void updateResourceShouldRevokeAllAdminsWhenAdministratorsListEmpty() {
        // Given
        OpenPaaSUser creator = sabreDavExtension.newTestUser();
        OpenPaaSUser admin1 = sabreDavExtension.newTestUser();
        OpenPaaSUser admin2 = sabreDavExtension.newTestUser();

        // Create resource with 2 admins
        String location = given()
            .body("""
                {
                    "name": "Meeting Room G",
                    "description": "Room for clearing all admins",
                    "creator": "%s",
                    "icon": "meeting-room",
                    "administrators": [
                        { "email": "%s" },
                        { "email": "%s" }
                    ]
                }
                """.formatted(creator.username().asString(),
                admin1.username().asString(), admin2.username().asString()))
            .post("/domains/" + DOMAIN + "/resources")
        .then()
            .statusCode(201)
            .extract()
            .header("Location");

        String resourceId = location.substring(location.lastIndexOf('/') + 1);
        OpenPaaSDomain domain = domainDAO.retrieve(creator.username().getDomainPart().get()).block();

        // Sanity check — before patch
        ArrayNode before = sabreDavExtension.davTestHelper()
            .getCalendarDelegateInvites(domain.id(), new ResourceId(resourceId))
            .block();

        assertThat(before.findValuesAsText("href"))
            .contains("mailto:" + admin1.username().asString(),
                "mailto:" + admin2.username().asString());

        // When — update with empty admin list
        given()
            .body("""
                {
                    "administrators": []
                }
                """)
            .patch("/domains/" + DOMAIN + "/resources/" + resourceId)
        .then()
            .statusCode(204);

        // Then — DAV should have no admin delegations
        ArrayNode after = sabreDavExtension.davTestHelper()
            .getCalendarDelegateInvites(domain.id(), new ResourceId(resourceId))
            .block();

        assertThat(after.findValuesAsText("href"))
            .as("All admin delegations should be revoked when administrators=[]")
            .noneMatch(href -> href.contains("mailto:" + admin1.username().asString()))
            .noneMatch(href -> href.contains("mailto:" + admin2.username().asString()));
    }

    @Test
    void eventCountShouldReturnZeroWhenCalendarIsEmpty() {
        String resourceId = createDavResource();

        given()
        .when()
            .get("/domains/{domain}/resources/{resourceId}/eventCount", DOMAIN, resourceId)
        .then()
            .statusCode(200)
            .body("count", is(0));
    }

    @Test
    void eventCountShouldReturnTheNumberOfEventsOfTheCalendar() {
        String resourceId = createDavResource();
        awaitTask(importCalendar(resourceId, icsOf(
            event("counted-1", "First event"),
            event("counted-2", "Second event"))));

        given()
        .when()
            .get("/domains/{domain}/resources/{resourceId}/eventCount", DOMAIN, resourceId)
        .then()
            .statusCode(200)
            .body("count", is(2));
    }

    @Test
    void eventCountShouldReturn404WhenResourceDoesNotExist() {
        given()
        .when()
            .get("/domains/{domain}/resources/{resourceId}/eventCount", DOMAIN, unknownResourceId())
        .then()
            .statusCode(404)
            .body("type", is("notFound"));
    }

    @Test
    void eventCountShouldReturn404WhenDomainDoesNotExist() {
        given()
        .when()
            .get("/domains/unknown.tld/resources/{resourceId}/eventCount", unknownResourceId())
        .then()
            .statusCode(404)
            .body("type", is("notFound"));
    }

    @Test
    void exportShouldReturnTheEventsOfTheCalendar() {
        String resourceId = createDavResource();
        awaitTask(importCalendar(resourceId, icsOf(event("exported-event", "Sprint review"))));

        assertThat(exportCalendar(resourceId))
            .contains("UID:exported-event")
            .contains("SUMMARY:Sprint review");
    }

    @Test
    void exportShouldReturn404WhenResourceDoesNotExist() {
        given()
            .queryParam("action", "export")
        .when()
            .post("/domains/{domain}/resources/{resourceId}", DOMAIN, unknownResourceId())
        .then()
            .statusCode(404)
            .body("type", is("notFound"));
    }

    @Test
    void exportShouldReturn400WhenActionIsNotSupported() {
        String resourceId = createDavResource();

        given()
            .queryParam("action", "unsupported")
        .when()
            .post("/domains/{domain}/resources/{resourceId}", DOMAIN, resourceId)
        .then()
            .statusCode(400)
            .body("type", is("InvalidArgument"));
    }

    @Test
    void exportShouldSucceedWhenResourceIsMarkedAsDeleted() {
        String resourceId = createDavResource();
        awaitTask(importCalendar(resourceId, icsOf(event("kept-event", "Kept event"))));
        deleteResource(resourceId);

        assertThat(exportCalendar(resourceId))
            .contains("UID:kept-event");
    }

    @Test
    void importShouldAddEventsToTheCalendar() {
        String resourceId = createDavResource();

        awaitTask(importCalendar(resourceId, icsOf(
            event("imported-1", "First imported event"),
            event("imported-2", "Second imported event"))));

        assertThat(exportCalendar(resourceId))
            .contains("UID:imported-1")
            .contains("SUMMARY:First imported event")
            .contains("UID:imported-2")
            .contains("SUMMARY:Second imported event");
    }

    @Test
    void importShouldReturnCompletedTaskDetails() {
        String resourceId = createDavResource();

        String taskId = importCalendar(resourceId, icsOf(
            event("imported-1", "First imported event"),
            event("imported-2", "Second imported event")));

        given()
        .when()
            .get(TasksRoutes.BASE + "/" + taskId + "/await")
        .then()
            .statusCode(200)
            .body("status", is("completed"))
            .body("type", is("domain-calendar-import"))
            .body("additionalInformation.domain", is(DOMAIN))
            .body("additionalInformation.calendarType", is("resource"))
            .body("additionalInformation.calendarId", is(resourceId))
            .body("additionalInformation.totalEventCount", is(2))
            .body("additionalInformation.importedEventCount", is(2))
            .body("additionalInformation.failedEventCount", is(0));
    }

    @Test
    void importShouldOverwriteEventsSharingTheSameUid() {
        String resourceId = createDavResource();

        awaitTask(importCalendar(resourceId, icsOf(event("imported-1", "Initial summary"))));
        awaitTask(importCalendar(resourceId, icsOf(event("imported-1", "Updated summary"))));

        given()
        .when()
            .get("/domains/{domain}/resources/{resourceId}/eventCount", DOMAIN, resourceId)
        .then()
            .statusCode(200)
            .body("count", is(1));
        assertThat(exportCalendar(resourceId))
            .contains("SUMMARY:Updated summary")
            .doesNotContain("SUMMARY:Initial summary");
    }

    @Test
    void importShouldReturn400WhenBodyIsNotAValidIcs() {
        String resourceId = createDavResource();

        given()
            .queryParam("action", "import")
            .body("not an ICS document")
        .when()
            .post("/domains/{domain}/resources/{resourceId}", DOMAIN, resourceId)
        .then()
            .statusCode(400)
            .body("type", is("InvalidArgument"));
    }

    @Test
    void importShouldReturn400WhenNoEventToImport() {
        String resourceId = createDavResource();

        given()
            .queryParam("action", "import")
            .body(icsOf())
        .when()
            .post("/domains/{domain}/resources/{resourceId}", DOMAIN, resourceId)
        .then()
            .statusCode(400)
            .body("type", is("InvalidArgument"))
            .body("message", is("Invalid request body: no event to import"));
    }

    @Test
    void importShouldReturn404WhenResourceDoesNotExist() {
        given()
            .queryParam("action", "import")
            .body(icsOf(event("imported-1", "First imported event")))
        .when()
            .post("/domains/{domain}/resources/{resourceId}", DOMAIN, unknownResourceId())
        .then()
            .statusCode(404)
            .body("type", is("notFound"));
    }

    @Test
    void importShouldReturn404WhenResourceIsMarkedAsDeleted() {
        String resourceId = createDavResource();
        deleteResource(resourceId);

        given()
            .queryParam("action", "import")
            .body(icsOf(event("imported-1", "First imported event")))
        .when()
            .post("/domains/{domain}/resources/{resourceId}", DOMAIN, resourceId)
        .then()
            .statusCode(404)
            .body("type", is("notFound"))
            .body("message", is("Resource does not exist"));
    }

    @Test
    void exportedContentShouldBeImportableAsIs() {
        String sourceResourceId = createDavResource();
        String targetResourceId = createDavResource();
        awaitTask(importCalendar(sourceResourceId, icsOf(
            event("round-trip-1", "First event"),
            event("round-trip-2", "Second event"))));

        awaitTask(importCalendar(targetResourceId, exportCalendar(sourceResourceId)));

        assertThat(exportCalendar(targetResourceId))
            .contains("UID:round-trip-1")
            .contains("UID:round-trip-2");
    }

    @Test
    void publicRightShouldGrantPublicReadRight() {
        String resourceId = createDavResource();

        given()
            .body("""
                {"public_right":"{DAV:}read"}
                """)
        .when()
            .post("/domains/{domain}/resources/{resourceId}/publicRight", DOMAIN, resourceId)
        .then()
            .statusCode(204);

        assertThat(authenticatedPrincipalPrivileges(resourceId))
            .contains("{DAV:}read");
    }

    @Test
    void publicReadRightShouldLetAnyUserOfTheDomainReadEvents() {
        String resourceId = createDavResource();
        upsertEvent(resourceId, "public-event", "Booked room");
        OpenPaaSUser randomUser = sabreDavExtension.newTestUser();

        updatePublicRight(resourceId, "{DAV:}read");

        assertThat(new String(calDavClient.export(resourceCalendarURL(resourceId), randomUser.username()).block(), StandardCharsets.UTF_8))
            .contains("UID:public-event")
            .contains("SUMMARY:Booked room");
    }

    @Test
    void publicReadRightShouldNotLetUsersOfTheDomainWriteEvents() {
        String resourceId = createDavResource();
        OpenPaaSUser randomUser = sabreDavExtension.newTestUser();

        updatePublicRight(resourceId, "{DAV:}read");

        assertThatThrownBy(() -> sabreDavExtension.davTestHelper()
                .upsertCalendar(randomUser.username(), eventURI(resourceId, "intruder-event"), icsOf(event("intruder-event", "Intrusion")))
                .block())
            .isInstanceOf(DavClientException.class);
    }

    @Test
    void usersOfTheDomainShouldNotReadEventsOnceHidden() {
        String resourceId = createDavResource();
        upsertEvent(resourceId, "hidden-event", "Booked room");
        OpenPaaSUser randomUser = sabreDavExtension.newTestUser();
        updatePublicRight(resourceId, "{DAV:}read");

        updatePublicRight(resourceId, "");

        assertThatThrownBy(() -> calDavClient.export(resourceCalendarURL(resourceId), randomUser.username()).block())
            .isInstanceOf(CalDavExportException.class);
    }

    @Test
    void publicRightShouldRemovePublicRights() {
        String resourceId = createDavResource();
        updatePublicRight(resourceId, "{DAV:}read");

        updatePublicRight(resourceId, "");

        assertThat(authenticatedPrincipalPrivileges(resourceId))
            .doesNotContain("{DAV:}read");
    }

    @Test
    void publicRightShouldRejectUnsupportedValue() {
        String resourceId = createDavResource();

        given()
            .body("""
                {"public_right":"{DAV:}all"}
                """)
        .when()
            .post("/domains/{domain}/resources/{resourceId}/publicRight", DOMAIN, resourceId)
        .then()
            .statusCode(400)
            .body("type", is("InvalidArgument"));
    }

    @Test
    void publicRightShouldReturn404WhenResourceDoesNotExist() {
        given()
            .body("""
                {"public_right":"{DAV:}read"}
                """)
        .when()
            .post("/domains/{domain}/resources/{resourceId}/publicRight", DOMAIN, unknownResourceId())
        .then()
            .statusCode(404)
            .body("type", is("notFound"));
    }

    @Test
    void publicRightShouldReturn404WhenResourceIsDeleted() {
        String resourceId = createDavResource();
        deleteResource(resourceId);

        given()
            .body("""
                {"public_right":"{DAV:}read"}
                """)
        .when()
            .post("/domains/{domain}/resources/{resourceId}/publicRight", DOMAIN, resourceId)
        .then()
            .statusCode(404)
            .body("type", is("notFound"));
    }

    @Test
    void contentRoutesShouldIgnoreResourcesOfOtherDomains() {
        OpenPaaSDomain otherDomain = domainDAO.add(Domain.of("other-" + UUID.randomUUID() + ".tld")).block();
        String resourceId = createDavResource();

        given()
        .when()
            .get("/domains/{domain}/resources/{resourceId}/eventCount", otherDomain.domain().asString(), resourceId)
        .then()
            .statusCode(404)
            .body("message", is("Resource does not exist"));
    }

    private String createDavResource() {
        OpenPaaSUser administrator = sabreDavExtension.newTestUser();
        OpenPaaSDomain domain = domainDAO.retrieve(Domain.of(DOMAIN)).block();

        return resourceService.create(
                new ResourceInsertRequest(administrator.id(), "A meeting room", domain.id(), "laptop", "Room " + UUID.randomUUID()),
                List.of(new ResourceAdministrator(administrator.username(), DavRight.ADMINISTRATION)))
            .block()
            .value();
    }

    private void deleteResource(String resourceId) {
        Resource resource = resourceService.retrieve(new ResourceId(resourceId), ResourceService.ONLY_ACTIVE).block();
        resourceService.delete(resource).block();
    }

    private void updatePublicRight(String resourceId, String publicRight) {
        given()
            .body("""
                {"public_right":"%s"}
                """.formatted(publicRight))
        .when()
            .post("/domains/{domain}/resources/{resourceId}/publicRight", DOMAIN, resourceId)
        .then()
            .statusCode(204);
    }

    private void upsertEvent(String resourceId, String eventUid, String summary) {
        OpenPaaSDomain domain = domainDAO.retrieve(Domain.of(DOMAIN)).block();
        sabreDavExtension.davTestHelper()
            .upsertCalendar(domain.id(), eventURI(resourceId, eventUid), icsOf(event(eventUid, summary)))
            .block();
    }

    private URI eventURI(String resourceId, String eventUid) {
        return URI.create(resourceCalendarURL(resourceId).asUri() + "/" + eventUid + ".ics");
    }

    private CalendarURL resourceCalendarURL(String resourceId) {
        return CalendarURL.from(new ResourceId(resourceId).asOpenPaaSId());
    }

    private List<String> authenticatedPrincipalPrivileges(String resourceId) {
        OpenPaaSDomain domain = domainDAO.retrieve(Domain.of(DOMAIN)).block();
        String metadata = sabreDavExtension.davTestHelper()
            .getCalendarMetadata(domain.id(), resourceCalendarURL(resourceId))
            .block();
        return JsonPath.from(metadata)
            .getList("acl.findAll { it.principal == '{DAV:}authenticated' }.privilege");
    }

    private String unknownResourceId() {
        return new ObjectId().toHexString();
    }

    private String exportCalendar(String resourceId) {
        return given()
            .queryParam("action", "export")
        .when()
            .post("/domains/{domain}/resources/{resourceId}", DOMAIN, resourceId)
        .then()
            .statusCode(200)
            .extract()
            .asString();
    }

    private String importCalendar(String resourceId, String ics) {
        return given()
            .queryParam("action", "import")
            .body(ics)
        .when()
            .post("/domains/{domain}/resources/{resourceId}", DOMAIN, resourceId)
        .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getString("taskId");
    }

    private void awaitTask(String taskId) {
        given()
        .when()
            .get(TasksRoutes.BASE + "/" + taskId + "/await")
        .then()
            .statusCode(200)
            .body("status", is("completed"));
    }

    private String icsOf(String... vEvents) {
        return """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//Linagora//Twake Calendar//EN
            %sEND:VCALENDAR
            """.formatted(String.join("", vEvents));
    }

    private String event(String eventUid, String summary) {
        return """
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20260601T080000Z
            DTSTART:20260601T100000Z
            DTEND:20260601T110000Z
            SUMMARY:%s
            END:VEVENT
            """.formatted(eventUid, summary);
    }
}
