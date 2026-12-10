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
import static net.javacrumbs.jsonunit.assertj.JsonAssertions.assertThatJson;
import static org.hamcrest.Matchers.is;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.google.common.collect.ImmutableSet;
import com.linagora.calendar.dav.DavResponseException;
import com.linagora.calendar.dav.SyncChangeLogClient;
import com.linagora.calendar.dav.SyncChangeLogClient.ChangeLogCleanup;
import com.linagora.calendar.webadmin.task.SyncChangeLogPruneTaskAdditionalInformationDTO;

import io.restassured.RestAssured;
import reactor.core.publisher.Mono;

class SyncChangeLogRoutesTest {
    private WebAdminServer webAdminServer;
    private SyncChangeLogClient client;

    @BeforeEach
    void setUp() {
        client = mock(SyncChangeLogClient.class);
        TaskManager taskManager = new MemoryTaskManager(new Hostname("foo"));
        webAdminServer = WebAdminUtils.createWebAdminServer(
                new SyncChangeLogRoutes(client, taskManager, new JsonTransformer()),
                new TasksRoutes(taskManager, new JsonTransformer(),
                    new DTOConverter<>(ImmutableSet.<AdditionalInformationDTOModule<? extends TaskExecutionDetails.AdditionalInformation, ? extends AdditionalInformationDTO>>of(
                        SyncChangeLogPruneTaskAdditionalInformationDTO.module()))))
            .start();

        RestAssured.enableLoggingOfRequestAndResponseIfValidationFails();
        RestAssured.requestSpecification = WebAdminUtils.buildRequestSpecification(webAdminServer).build();
    }

    @AfterEach
    void tearDown() {
        webAdminServer.destroy();
    }

    private String submitAndAwait() {
        String taskId = given()
            .queryParam("action", "prune")
        .when()
            .post("/syncChanges")
        .then()
            .statusCode(201)
            .extract().jsonPath().get("taskId");

        return given()
            .basePath(TasksRoutes.BASE)
        .when()
            .get(taskId + "/await")
        .then()
            .statusCode(200)
            .body("type", is("prune-sync-changes"))
            .extract().body().asString();
    }

    @Test
    void pruneShouldReportTheChangesSabreDeleted() {
        when(client.prune()).thenReturn(Mono.just(new ChangeLogCleanup(5, 1)));

        String details = submitAndAwait();

        assertThatJson(details).isEqualTo("""
            {
              "type": "prune-sync-changes",
              "status": "completed",
              "additionalInformation": {
                "type": "prune-sync-changes",
                "timestamp": "${json-unit.ignore}",
                "calendarChangesDeleted": 5,
                "addressBookChangesDeleted": 1
              },
              "taskId": "${json-unit.ignore}",
              "startedDate": "${json-unit.ignore}",
              "submitDate": "${json-unit.ignore}",
              "completedDate": "${json-unit.ignore}",
              "submittedFrom": "${json-unit.ignore}",
              "executedOn": "${json-unit.ignore}",
              "cancelledFrom": null
            }""");
    }

    @Test
    void pruneShouldFailWhenSabreFails() {
        when(client.prune()).thenReturn(Mono.error(new DavResponseException(401, "pruning the sync change logs", "")));

        String details = submitAndAwait();

        assertThatJson(details).inPath("status").isEqualTo("failed");
        assertThatJson(details).inPath("additionalInformation.calendarChangesDeleted").isEqualTo(0);
    }

    @Test
    void postShouldRejectUnknownAction() {
        given()
            .queryParam("action", "unknown")
        .when()
            .post("/syncChanges")
        .then()
            .statusCode(400);
    }

    @Test
    void postShouldRequireAnAction() {
        given()
        .when()
            .post("/syncChanges")
        .then()
            .statusCode(400);
    }
}
