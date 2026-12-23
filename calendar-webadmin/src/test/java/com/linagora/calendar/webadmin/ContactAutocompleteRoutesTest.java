/********************************************************************
 *  As a subpart of Twake Mail, this file is edited by Linagora.    *
 *                                                                  *
 *  https://twake-mail.com/                                        *
 *  https://linagora.com                                           *
 *                                                                  *
 *  This file is subject to The Affero Gnu Public License           *
 *  version 3.                                                     *
 *                                                                  *
 *  https://www.gnu.org/licenses/agpl-3.0.en.html                   *
 ********************************************************************/

package com.linagora.calendar.webadmin;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import org.apache.james.core.Domain;
import org.apache.james.core.Username;
import org.apache.james.json.DTOConverter;
import org.apache.james.server.task.json.dto.AdditionalInformationDTO;
import org.apache.james.server.task.json.dto.AdditionalInformationDTOModule;
import org.apache.james.task.Hostname;
import org.apache.james.task.MemoryTaskManager;
import org.apache.james.task.Task;
import org.apache.james.task.TaskExecutionDetails;
import org.apache.james.task.TaskManager;
import org.apache.james.webadmin.WebAdminServer;
import org.apache.james.webadmin.routes.TasksRoutes;
import org.apache.james.webadmin.utils.JsonTransformer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.google.common.collect.ImmutableSet;
import com.linagora.calendar.storage.MemoryOpenPaaSDomainDAO;
import com.linagora.calendar.storage.MemoryOpenPaaSUserDAO;
import com.linagora.calendar.storage.OpenPaaSDomain;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.webadmin.service.ContactAutocompleteReindexService;
import com.linagora.calendar.webadmin.task.ContactAutocompleteReindexTask;
import com.linagora.calendar.webadmin.task.ContactAutocompleteReindexTaskAdditionalInformationDTO;

import io.restassured.RestAssured;
import io.restassured.response.ValidatableResponse;
import reactor.core.publisher.Mono;

class ContactAutocompleteRoutesTest {
    private WebAdminServer webAdminServer;
    private ContactAutocompleteReindexService service;
    private OpenPaaSUser user;
    private OpenPaaSDomain domain;

    @BeforeEach
    void setUp() {
        service = mock(ContactAutocompleteReindexService.class);
        when(service.reindex(any(), any())).thenReturn(Mono.just(Task.Result.COMPLETED));
        MemoryOpenPaaSUserDAO userDAO = new MemoryOpenPaaSUserDAO();
        MemoryOpenPaaSDomainDAO domainDAO = new MemoryOpenPaaSDomainDAO();
        domain = domainDAO.add(Domain.of("example.com")).block();
        user = userDAO.add(Username.of("alice@example.com"), "Alice", "Example").block();
        TaskManager taskManager = new MemoryTaskManager(new Hostname("foo"));
        ContactAutocompleteRoutes routes = new ContactAutocompleteRoutes(new JsonTransformer(), taskManager,
            new ContactAutocompleteRoutes.ReindexRequestToTask(service, userDAO, domainDAO));
        webAdminServer = WebAdminUtils.createWebAdminServer(routes,
            new TasksRoutes(taskManager, new JsonTransformer(), new DTOConverter<>(ImmutableSet.<AdditionalInformationDTOModule<? extends TaskExecutionDetails.AdditionalInformation, ? extends AdditionalInformationDTO>>builder()
                .add(ContactAutocompleteReindexTaskAdditionalInformationDTO.module())
                .build()))).start();
        RestAssured.requestSpecification = WebAdminUtils.buildRequestSpecification(webAdminServer).build();
    }

    @AfterEach
    void tearDown() {
        webAdminServer.destroy();
    }

    @Test
    void shouldReindexAllContacts() {
        submitAndAwait("/contacts/autocomplete")
            .body("additionalInformation", not(hasKey("username")))
            .body("additionalInformation", not(hasKey("domain")));

        verify(service).reindex(any(), eq(new ContactAutocompleteReindexTask.Scope.All()));
        verifyNoMoreInteractions(service);
    }

    @Test
    void shouldReindexUserContacts() {
        submitAndAwait("/users/alice@example.com/contacts/autocomplete")
            .body("additionalInformation.username", is("alice@example.com"))
            .body("additionalInformation", not(hasKey("domain")));

        verify(service).reindex(any(), eq(new ContactAutocompleteReindexTask.Scope.ForUser(user)));
        verifyNoMoreInteractions(service);
    }

    @Test
    void shouldReindexDomainContacts() {
        submitAndAwait("/domains/example.com/contacts/autocomplete")
            .body("additionalInformation.domain", is("example.com"))
            .body("additionalInformation", not(hasKey("username")));

        verify(service).reindex(any(), eq(new ContactAutocompleteReindexTask.Scope.ForDomain(domain)));
        verifyNoMoreInteractions(service);
    }

    @Test
    void shouldRejectUnknownUser() {
        given()
            .queryParam("task", "reindex")
        .when()
            .post("/users/unknown@example.com/contacts/autocomplete")
        .then()
            .statusCode(404);

        verifyNoInteractions(service);
    }

    @Test
    void shouldRejectUnknownDomain() {
        given()
            .queryParam("task", "reindex")
        .when()
            .post("/domains/unknown.example.com/contacts/autocomplete")
        .then()
            .statusCode(404);

        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "/contacts/autocomplete",
        "/users/alice@example.com/contacts/autocomplete",
        "/domains/example.com/contacts/autocomplete"
    })
    void shouldRequireTaskParameter(String path) {
        given()
        .when()
            .post(path)
        .then()
            .statusCode(400);

        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "/contacts/autocomplete",
        "/users/alice@example.com/contacts/autocomplete",
        "/domains/example.com/contacts/autocomplete"
    })
    void shouldRejectUnknownTask(String path) {
        given()
            .queryParam("task", "archive")
        .when()
            .post(path)
        .then()
            .statusCode(400);

        verifyNoInteractions(service);
    }

    private ValidatableResponse submitAndAwait(String path) {
        String taskId = given()
            .queryParam("task", "reindex")
        .when()
            .post(path)
        .then()
            .statusCode(201)
            .body("taskId", notNullValue())
            .header("Location", startsWith("/tasks/"))
            .extract().jsonPath().getString("taskId");

        return given()
        .when()
            .get("/tasks/" + taskId + "/await")
        .then()
            .statusCode(200)
            .body("taskId", is(taskId))
            .body("status", is("completed"))
            .body("type", is("reindex-contact-autocomplete"))
            .body("additionalInformation.type", is("reindex-contact-autocomplete"))
            .body("additionalInformation.timestamp", notNullValue())
            .body("additionalInformation.processedContactCount", is(0))
            .body("additionalInformation.failedContactCount", is(0))
            .body("additionalInformation.failedAddressBookCount", is(0))
            .body("additionalInformation.failedUserCount", is(0))
            .body("additionalInformation.failedDomainCount", is(0));
    }
}
