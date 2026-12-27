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

import static io.restassured.RestAssured.given;
import static io.restassured.RestAssured.when;
import static net.javacrumbs.jsonunit.assertj.JsonAssertions.assertThatJson;
import static org.hamcrest.CoreMatchers.equalTo;
import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.CoreMatchers.notNullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.apache.commons.configuration2.MapConfiguration;
import org.apache.james.core.Username;
import org.apache.james.json.DTOConverter;
import org.apache.james.server.task.json.dto.AdditionalInformationDTO;
import org.apache.james.server.task.json.dto.AdditionalInformationDTOModule;
import org.apache.james.task.Hostname;
import org.apache.james.task.MemoryTaskManager;
import org.apache.james.task.TaskExecutionDetails;
import org.apache.james.webadmin.WebAdminServer;
import org.apache.james.webadmin.routes.TasksRoutes;
import org.apache.james.webadmin.utils.JsonTransformer;
import org.eclipse.jetty.http.HttpStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.google.common.collect.ImmutableSet;
import com.linagora.calendar.dav.CalDavClient;
import com.linagora.calendar.dav.CardDavClient;
import com.linagora.calendar.dav.dto.CalendarListResponse;
import com.linagora.calendar.storage.DomainSettingsResolver;
import com.linagora.calendar.storage.FileUploadConfiguration;
import com.linagora.calendar.storage.MemoryDomainSettingsDAO;
import com.linagora.calendar.storage.MemoryOpenPaaSDomainDAO;
import com.linagora.calendar.storage.MemoryOpenPaaSUserDAO;
import com.linagora.calendar.storage.MemoryUploadedFileDAO;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.OpenPaaSUserDAO;
import com.linagora.calendar.storage.booking.MemoryBookingLinkDAO;
import com.linagora.calendar.webadmin.service.DomainMemberCardRenaming;
import com.linagora.calendar.webadmin.service.RegisteredUserDeletionService;
import com.linagora.calendar.webadmin.service.RegisteredUserUpdateService;
import com.linagora.calendar.webadmin.task.AddMissingFieldsTaskAdditionalInformationDTO;

import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import net.javacrumbs.jsonunit.core.Option;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

class CalendarUserRoutesTest {

    private WebAdminServer webAdminServer;
    private OpenPaaSUserDAO userDAO;
    private MemoryTaskManager taskManager;

    @BeforeEach
    void setUp() {
        userDAO = spy(new MemoryOpenPaaSUserDAO());
        taskManager = new MemoryTaskManager(Hostname.fromLocalHostname());
        webAdminServer = WebAdminUtils.createWebAdminServer(new CalendarUserRoutes(userDAO, userDeletionService(userDAO), userUpdateService(userDAO), taskManager, new JsonTransformer()),
            new TasksRoutes(taskManager, new JsonTransformer(),
                new DTOConverter<>(ImmutableSet.<AdditionalInformationDTOModule<? extends TaskExecutionDetails.AdditionalInformation, ? extends AdditionalInformationDTO>>builder()
                    .add(AddMissingFieldsTaskAdditionalInformationDTO.module())
                    .build()))).start();

        RestAssured.requestSpecification = WebAdminUtils.buildRequestSpecification(webAdminServer)
            .setBasePath(CalendarUserRoutes.BASE_PATH)
            .build();
    }

    @AfterEach
    void tearDown() {
        webAdminServer.destroy();
    }

    @Test
    void actionShouldNotBeReadFromAFormBody() {
        given()
            .contentType("application/x-www-form-urlencoded")
            .body("action=addMissingFields")
        .when()
            .post()
        .then()
            .statusCode(400);
    }

    @Test
    void getUsersShouldReturnUsers() {
        OpenPaaSUser user = userDAO.add(Username.of("james@linagora.com"), "James", "Bond").block();

        when()
            .get()
        .then()
            .contentType(ContentType.JSON)
            .statusCode(200)
            .body("[0].email", equalTo("james@linagora.com"))
            .body("[0].firstname", equalTo("James"))
            .body("[0].lastname", equalTo("Bond"))
            .body("[0].id", equalTo(user.id().value()));
    }

    @Test
    void getUsersShouldReturnUserWhenMatchEmailFilter() {
        OpenPaaSUser user = userDAO.add(Username.of("james@linagora.com"), "James", "Bond").block();

        given()
            .queryParam("email", "james@linagora.com")
            .get()
        .then()
            .contentType(ContentType.JSON)
            .statusCode(200)
            .body("email", equalTo("james@linagora.com"))
            .body("firstname", equalTo("James"))
            .body("lastname", equalTo("Bond"))
            .body("id", equalTo(user.id().value()));
    }

    @Test
    void getUsersShouldThrow404WhenNotMatchEmailFilter() {
        given()
            .queryParam("email", "james@linagora.com")
            .get()
        .then()
            .contentType(ContentType.JSON)
            .statusCode(404);
    }

    @Test
    void getUsersShouldReturnEmptyListWhenNoUsersRegistered() {
        when()
            .get()
        .then()
            .statusCode(200)
            .body("size()", equalTo(0));
    }

    @Test
    void postUserShouldAddUser() {
        given()
            .body("{\"email\":\"test@linagora.com\",\"firstname\":\"Test\",\"lastname\":\"User\"}")
        .when()
            .post()
        .then()
            .statusCode(201);
    }

    @Test
    void postUserShouldReturn400WhenEmailMissing() {
        given()
            .body("{\"firstname\":\"James\",\"lastname\":\"Bond\"}")
        .when()
            .post()
        .then()
            .statusCode(400)
            .contentType(ContentType.JSON)
            .body("statusCode", is(HttpStatus.BAD_REQUEST_400))
            .body("type", is("InvalidArgument"))
            .body("message", is("JSON payload of the request is not valid"));
    }

    @Test
    void postUserShouldReturn400WhenFirstnameMissing() {
        given()
            .body("{\"email\":\"james@linagora.com\",\"lastname\":\"Bond\"}")
        .when()
            .post()
        .then()
            .statusCode(400)
            .contentType(ContentType.JSON)
            .body("statusCode", is(HttpStatus.BAD_REQUEST_400))
            .body("type", is("InvalidArgument"))
            .body("message", is("Invalid arguments supplied in the user request"));
    }

    @Test
    void postUserShouldReturn400WhenLastnameMissing() {
        given()
            .body("{\"email\":\"james@linagora.com\",\"firstname\":\"James\"}")
        .when()
            .post()
        .then()
            .statusCode(400)
            .contentType(ContentType.JSON)
            .body("statusCode", is(HttpStatus.BAD_REQUEST_400))
            .body("type", is("InvalidArgument"))
            .body("message", is("Invalid arguments supplied in the user request"));
    }

    @Test
    void postUserShouldReturn400WhenEmailHasNoDomain() {
        given()
            .body("{\"email\":\"not-an-email\",\"firstname\":\"James\",\"lastname\":\"Bond\"}")
        .when()
            .post()
        .then()
            .statusCode(400)
            .contentType(ContentType.JSON)
            .body("statusCode", is(HttpStatus.BAD_REQUEST_400))
            .body("type", is("InvalidArgument"))
            .body("message", is("Invalid arguments supplied in the user request"))
            .body("details", is("Email 'not-an-email' must contain a domain"));

        when()
            .get()
        .then()
            .statusCode(200)
            .body("size()", equalTo(0));
    }

    @Test
    void patchUserShouldReturn400WhenIdIsMalformed() {
        String malformedId = "not-an-id";
        doReturn(Mono.error(new IllegalArgumentException("Invalid id 'not-an-id': expected a 24-character hexadecimal id")))
            .when(userDAO).retrieve(new OpenPaaSId(malformedId));

        given()
            .queryParam("id", malformedId)
            .body("{\"email\":\"james@linagora.com\",\"firstname\":\"James\",\"lastname\":\"Bond\"}")
        .when()
            .patch()
        .then()
            .statusCode(400)
            .contentType(ContentType.JSON)
            .body("statusCode", is(HttpStatus.BAD_REQUEST_400))
            .body("type", is("InvalidArgument"))
            .body("details", is("Invalid id 'not-an-id': expected a 24-character hexadecimal id"));
    }

    @Test
    void patchUserShouldReturn400WhenEmailHasNoDomain() {
        OpenPaaSUser user = userDAO.add(Username.of("james@linagora.com"), "James", "Bond").block();

        given()
            .queryParam("id", user.id().value())
            .body("{\"email\":\"not-an-email\",\"firstname\":\"James\",\"lastname\":\"Bond\"}")
        .when()
            .patch()
        .then()
            .statusCode(400)
            .contentType(ContentType.JSON)
            .body("statusCode", is(HttpStatus.BAD_REQUEST_400))
            .body("type", is("InvalidArgument"))
            .body("message", is("Invalid arguments supplied in the user request"))
            .body("details", is("Email 'not-an-email' must contain a domain"));

        when()
            .get()
        .then()
            .statusCode(200)
            .body("[0].email", equalTo("james@linagora.com"));
    }

    @Test
    void getUsersShouldSucceedWhenUserHasEmptyFirstname() {
        userDAO.add(Username.of("james@linagora.com"), "", "Bond").block();

        when()
            .get()
        .then()
            .statusCode(200)
            .body("[0].email", equalTo("james@linagora.com"))
            .body("[0].firstname", equalTo(""))
            .body("[0].lastname", equalTo("Bond"));
    }

    @Test
    void getUsersShouldSucceedWhenUserHasEmptyLastname() {
        userDAO.add(Username.of("james@linagora.com"), "James", "").block();

        when()
            .get()
        .then()
            .statusCode(200)
            .body("[0].email", equalTo("james@linagora.com"))
            .body("[0].firstname", equalTo("James"))
            .body("[0].lastname", equalTo(""));
    }

    @Test
    void patchUserShouldReturn400WhenFirstnameMissing() {
        OpenPaaSUser user = userDAO.add(Username.of("james@linagora.com"), "James", "Bond").block();

        given()
            .queryParam("id", user.id().value())
            .body("{\"email\":\"james@linagora.com\",\"lastname\":\"Bond\"}")
        .when()
            .patch()
        .then()
            .statusCode(400)
            .contentType(ContentType.JSON)
            .body("statusCode", is(HttpStatus.BAD_REQUEST_400))
            .body("type", is("InvalidArgument"))
            .body("message", is("Invalid arguments supplied in the user request"));
    }

    @Test
    void patchUserShouldReturn400WhenLastnameMissing() {
        OpenPaaSUser user = userDAO.add(Username.of("james@linagora.com"), "James", "Bond").block();

        given()
            .queryParam("id", user.id().value())
            .body("{\"email\":\"james@linagora.com\",\"firstname\":\"James\"}")
        .when()
            .patch()
        .then()
            .statusCode(400)
            .contentType(ContentType.JSON)
            .body("statusCode", is(HttpStatus.BAD_REQUEST_400))
            .body("type", is("InvalidArgument"))
            .body("message", is("Invalid arguments supplied in the user request"));
    }

    @Test
    void postUserShouldReturn409WhenDuplicateEmails() {
        userDAO.add(Username.of("james@linagora.com"), "James", "Bond").block();

        given()
            .body("{\"email\":\"james@linagora.com\",\"firstname\":\"Test\",\"lastname\":\"User\"}")
        .when()
            .post()
        .then()
            .statusCode(409)
            .contentType(ContentType.JSON)
            .body("statusCode", is(HttpStatus.CONFLICT_409))
            .body("type", is("InvalidArgument"))
            .body("message", is("james@linagora.com already exists"));
    }

    @Test
    void headUserByEmailShouldReturn200WhenUserExists() {
        userDAO.add(Username.of("james@linagora.com"), "James", "Bond").block();

        given()
            .queryParam("email", "james@linagora.com")
        .when()
            .head()
        .then()
            .statusCode(200);
    }

    @Test
    void headUserByIdShouldReturn200WhenUserExists() {
        OpenPaaSUser user = userDAO.add(Username.of("james@linagora.com"), "James", "Bond").block();

        given()
            .queryParam("id", user.id().value())
        .when()
            .head()
        .then()
            .statusCode(200);
    }

    @Test
    void headUserByEmailShouldReturn404WhenUserDoesNotExist() {
        given()
            .queryParam("email", "unknown@linagora.com")
        .when()
            .head()
        .then()
            .statusCode(404);
    }

    @Test
    void headUserShouldReturn400WhenNoParamProvided() {
        when()
            .head()
        .then()
            .statusCode(400);
    }

    @Test
    void headUserShouldReturn400WhenBothEmailAndIdProvided() {
        given()
            .queryParam("email", "james@linagora.com")
            .queryParam("id", "some-id")
        .when()
            .head()
        .then()
            .statusCode(400);
    }

    @Test
    void patchUserShouldUpdateUser() {
        OpenPaaSUser original = userDAO.add(Username.of("james@linagora.com"), "James", "Bond").block();

        given()
            .queryParam("id", original.id().value())
            .body("{\"email\":\"james2@linagora.com\",\"firstname\":\"James2\",\"lastname\":\"Bond2\"}")
        .when()
            .patch()
        .then()
            .statusCode(204);

        when()
            .get()
            .then()
            .statusCode(200)
            .body("[0].email", equalTo("james2@linagora.com"))
            .body("[0].firstname", equalTo("James2"))
            .body("[0].lastname", equalTo("Bond2"))
            .body("[0].id", equalTo(original.id().value()));
    }

    @Test
    void postUserShouldReturn400WhenBodyIsJsonNull() {
        given()
            .body("null")
        .when()
            .post()
        .then()
            .statusCode(400)
            .body("type", is("InvalidArgument"))
            .body("message", is("JSON payload of the request is not valid"));
    }

    @Test
    void patchUserShouldReturn400WhenBodyIsJsonNull() {
        OpenPaaSUser user = userDAO.add(Username.of("jbond@linagora.com"), "James", "Bond").block();

        given()
            .queryParam("id", user.id().value())
            .body("null")
        .when()
            .patch()
        .then()
            .statusCode(400)
            .body("type", is("InvalidArgument"))
            .body("message", is("JSON payload of the request is not valid"));
    }

    @Test
    void patchUserShouldReturn400WhenIdMissing() {
        given()
            .body("{\"email\":\"jbond@linagora.com\",\"firstname\":\"James\",\"lastname\":\"Bond\"}")
        .when()
            .patch()
        .then()
            .statusCode(400)
            .body("message", equalTo("Missing 'id' query parameter"));
    }

    @Test
    void patchUserShouldReturn400WhenRequiredFieldsMissing() {
        OpenPaaSUser user = userDAO.add(Username.of("james@linagora.com"), "James", "Bond").block();

        given()
            .queryParam("id", user.id().value())
            .body("{\"firstname\":\"James2\",\"lastname\":\"Bond2\"}")
        .when()
            .patch()
        .then()
            .statusCode(400)
            .body("message", equalTo("JSON payload of the request is not valid"));
    }

    @Test
    void patchUserShouldReturn409WhenUpdatingToExistingEmail() {
        userDAO.add(Username.of("user1@linagora.com"), "User", "One").block();
        OpenPaaSUser user2 = userDAO.add(Username.of("user2@linagora.com"), "User", "Two").block();

        given()
            .queryParam("id", user2.id().value())
            .body("{\"email\":\"user1@linagora.com\",\"firstname\":\"User\",\"lastname\":\"Two\"}")
        .when()
            .patch()
        .then()
            .statusCode(409)
            .body("message", equalTo("user1@linagora.com already exists"));
    }

    @Test
    void patchUserShouldReturn409WhenUserNotFound() {
        String nonExistingId = UUID.randomUUID().toString();

        given()
            .queryParam("id", nonExistingId)
            .body("{\"email\":\"new@linagora.com\",\"firstname\":\"Updated\",\"lastname\":\"User\"}")
        .when()
            .patch()
        .then()
            .statusCode(404)
            .body("message", equalTo("User with id " + nonExistingId + " not found"));
    }

    @Test
    void deleteUserShouldRemoveUser() {
        userDAO.add(Username.of("james@linagora.com"), "James", "Bond").block();

        given()
            .queryParam("email", "james@linagora.com")
        .when()
            .delete()
        .then()
            .statusCode(204);

        given()
            .queryParam("email", "james@linagora.com")
        .when()
            .head()
        .then()
            .statusCode(404);
    }

    @Test
    void deleteUserShouldReturn404WhenUserDoesNotExist() {
        given()
            .queryParam("email", "unknown@linagora.com")
        .when()
            .delete()
        .then()
            .statusCode(404)
            .body("message", equalTo("User does not exist"));
    }

    @Test
    void deleteUserShouldReturn400WhenEmailMissing() {
        when()
            .delete()
        .then()
            .statusCode(400)
            .body("message", equalTo("Missing 'email' query parameter"));
    }

    @Test
    void deleteUserShouldNotAffectOtherUsers() {
        userDAO.add(Username.of("james@linagora.com"), "James", "Bond").block();
        userDAO.add(Username.of("other@linagora.com"), "Other", "User").block();

        given()
            .queryParam("email", "james@linagora.com")
        .when()
            .delete()
        .then()
            .statusCode(204);

        given()
            .queryParam("email", "other@linagora.com")
        .when()
            .head()
        .then()
            .statusCode(200);
    }

    @Test
    void postWithAddMissingFieldsActionShouldSubmitTask() {
        userDAO.add(Username.of("user1@linagora.com"), "User", "One").block();
        userDAO.add(Username.of("user2@linagora.com"), "User", "Two").block();

        String taskId = given()
            .queryParam("action", "addMissingFields")
        .when()
            .post()
        .then()
            .statusCode(201)
            .contentType(ContentType.JSON)
            .body("taskId", notNullValue())
            .extract()
            .body()
            .jsonPath()
            .get("taskId");

        String taskResponse = given()
            .basePath(TasksRoutes.BASE)
        .when()
            .get(taskId + "/await")
        .then()
            .extract()
            .body()
            .asString();

        assertThatJson(taskResponse)
            .withOptions(Option.IGNORING_EXTRA_FIELDS)
            .isEqualTo("""
                {
                    "additionalInformation": {
                        "type": "add-missing-fields",
                        "processedUsers": 2,
                        "upgradedUsers": 0,
                        "errorCount": 0
                    },
                    "type": "add-missing-fields",
                    "taskId": "%s",
                    "status": "completed"
                }""".formatted(taskId));
    }

    @Test
    void postWithInvalidActionShouldReturn400() {
        given()
            .queryParam("action", "invalidAction")
        .when()
            .post()
        .then()
            .statusCode(400)
            .contentType(ContentType.JSON)
            .body("statusCode", is(HttpStatus.BAD_REQUEST_400))
            .body("type", is("InvalidArgument"))
            .body("message", is("Invalid action: 'invalidAction'. Supported actions are: addMissingFields"));
    }

    static RegisteredUserDeletionService userDeletionService(OpenPaaSUserDAO userDAO) {
        CalDavClient calDavClient = mock(CalDavClient.class);
        when(calDavClient.findUserCalendars(any(), any(), anyMap())).thenReturn(Mono.just(new CalendarListResponse(Map.of())));
        return new RegisteredUserDeletionService(userDAO, new MemoryOpenPaaSDomainDAO(), calDavClient);
    }

    static RegisteredUserUpdateService userUpdateService(OpenPaaSUserDAO userDAO) {
        CardDavClient cardDavClient = mock(CardDavClient.class);
        when(cardDavClient.findContactsDomainMembersByEmail(any(), any())).thenReturn(Flux.empty());
        DomainSettingsResolver domainSettingsResolver = new DomainSettingsResolver(new MemoryDomainSettingsDAO(),
            Set.of(), Set.of(), new MapConfiguration(Map.of()));
        return new RegisteredUserUpdateService(userDAO, new MemoryBookingLinkDAO(Clock.systemUTC()),
            new MemoryUploadedFileDAO(Clock.systemUTC(), FileUploadConfiguration.DEFAULT),
            new DomainMemberCardRenaming(cardDavClient, new MemoryOpenPaaSDomainDAO(), domainSettingsResolver));
    }
}
