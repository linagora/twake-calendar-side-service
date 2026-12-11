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
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import jakarta.mail.internet.AddressException;

import org.apache.james.core.MailAddress;
import org.apache.james.json.DTOConverter;
import org.apache.james.server.task.json.dto.AdditionalInformationDTO;
import org.apache.james.server.task.json.dto.AdditionalInformationDTOModule;
import org.apache.james.task.Hostname;
import org.apache.james.task.MemoryTaskManager;
import org.apache.james.task.TaskExecutionDetails;
import org.apache.james.task.TaskManager;
import org.apache.james.utils.UpdatableTickingClock;
import org.apache.james.webadmin.WebAdminServer;
import org.apache.james.webadmin.routes.TasksRoutes;
import org.apache.james.webadmin.utils.JsonTransformer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.linagora.calendar.smtp.Mail;
import com.linagora.calendar.smtp.MailSender;
import com.linagora.calendar.smtp.SmtpSendingFailedException;
import com.linagora.calendar.storage.unsent.MemoryUnsentMailRepository;
import com.linagora.calendar.storage.unsent.UnsentMailRepository.SendingTrial;
import com.linagora.calendar.storage.unsent.UnsentMailRepository.UnsentMailId;
import com.linagora.calendar.storage.unsent.UnsentMailRepository.UnsentMailQuery;
import com.linagora.calendar.webadmin.service.UnsentMailDeletionService;
import com.linagora.calendar.webadmin.service.UnsentMailResendService;
import com.linagora.calendar.webadmin.task.UnsentMailDeletionTaskAdditionalInformationDTO;
import com.linagora.calendar.webadmin.task.UnsentMailPurgeTaskAdditionalInformationDTO;
import com.linagora.calendar.webadmin.task.UnsentMailResendTaskAdditionalInformationDTO;

import io.restassured.RestAssured;
import reactor.core.publisher.Mono;

class UnsentMailRoutesTest {
    private static final Instant NOW = Instant.parse("2026-08-27T10:00:00Z");
    private static final byte[] MIME_MESSAGE = """
        From: sender@linagora.com\r
        To: recipient@linagora.com\r
        Subject: Hi\r
        \r
        Hello!""".getBytes(StandardCharsets.UTF_8);

    private static class RecordingMailSender implements MailSender, MailSender.Factory {
        private final List<Mail> sent = new CopyOnWriteArrayList<>();
        private volatile boolean failing = false;

        @Override
        public Mono<MailSender> create() {
            return Mono.just(this);
        }

        @Override
        public Mono<Void> send(Mail mail) {
            if (failing) {
                return Mono.error(new SmtpSendingFailedException("Connection refused"));
            }
            sent.add(mail);
            return Mono.empty();
        }
    }

    private WebAdminServer webAdminServer;
    private MemoryUnsentMailRepository repository;
    private RecordingMailSender mailSender;
    private UpdatableTickingClock clock;
    private TaskManager taskManager;

    private static MailAddress mailAddress(String value) throws AddressException {
        return new MailAddress(value);
    }

    @BeforeEach
    void setUp() {
        clock = new UpdatableTickingClock(NOW);
        repository = new MemoryUnsentMailRepository(clock);
        mailSender = new RecordingMailSender();
        UnsentMailResendService resendService = new UnsentMailResendService(repository, mailSender, clock);
        UnsentMailDeletionService deletionService = new UnsentMailDeletionService(repository);

        taskManager = new MemoryTaskManager(new Hostname("foo"));
        webAdminServer = WebAdminUtils.createWebAdminServer(
                new UnsentMailRoutes(repository, resendService, deletionService, taskManager, new JsonTransformer(), clock),
                new TasksRoutes(taskManager, new JsonTransformer(),
                    new DTOConverter<>(ImmutableSet.<AdditionalInformationDTOModule<? extends TaskExecutionDetails.AdditionalInformation, ? extends AdditionalInformationDTO>>builder()
                        .add(UnsentMailResendTaskAdditionalInformationDTO.module())
                        .add(UnsentMailDeletionTaskAdditionalInformationDTO.module())
                        .add(UnsentMailPurgeTaskAdditionalInformationDTO.module())
                        .build())))
            .start();

        RestAssured.enableLoggingOfRequestAndResponseIfValidationFails();
        RestAssured.requestSpecification = WebAdminUtils.buildRequestSpecification(webAdminServer)
            .build();
    }

    @AfterEach
    void tearDown() {
        webAdminServer.destroy();
    }

    private UnsentMailId store(String sender, String recipient) throws AddressException {
        return repository.store(Optional.of(mailAddress(sender)), ImmutableList.of(mailAddress(recipient)),
            MIME_MESSAGE, new SendingTrial(NOW, "Connection refused")).block();
    }

    @Test
    void listShouldReturnEmptyWhenNoUnsentMail() {
        String response = when()
            .get("/unsentMails")
        .then()
            .statusCode(200)
            .extract().body().asString();

        assertThatJson(response).isEqualTo("[]");
    }

    @Test
    void listShouldReturnUnsentMailIds() throws Exception {
        UnsentMailId id = store("sender@linagora.com", "recipient@linagora.com");

        String response = when()
            .get("/unsentMails")
        .then()
            .statusCode(200)
            .extract().body().asString();

        assertThatJson(response).isEqualTo("""
            [{"id": "%s"}]""".formatted(id.value()));
    }

    @Test
    void listShouldFilterBySender() throws Exception {
        UnsentMailId id = store("sender@linagora.com", "recipient@linagora.com");
        store("other@linagora.com", "recipient@linagora.com");

        String response = given()
            .queryParam("sender", "sender@linagora.com")
        .when()
            .get("/unsentMails")
        .then()
            .statusCode(200)
            .extract().body().asString();

        assertThatJson(response).isEqualTo("""
            [{"id": "%s"}]""".formatted(id.value()));
    }

    @Test
    void listShouldFilterByRecipient() throws Exception {
        store("sender@linagora.com", "recipient@linagora.com");
        UnsentMailId id = store("sender@linagora.com", "other@linagora.com");

        String response = given()
            .queryParam("recipient", "other@linagora.com")
        .when()
            .get("/unsentMails")
        .then()
            .statusCode(200)
            .extract().body().asString();

        assertThatJson(response).isEqualTo("""
            [{"id": "%s"}]""".formatted(id.value()));
    }

    @Test
    void listShouldRejectInvalidSender() {
        given()
            .queryParam("sender", "bad")
        .when()
            .get("/unsentMails")
        .then()
            .statusCode(400);
    }

    @Test
    void getShouldReturnUnsentMailDetails() throws Exception {
        UnsentMailId id = store("sender@linagora.com", "recipient@linagora.com");

        String response = when()
            .get("/unsentMails/" + id.value())
        .then()
            .statusCode(200)
            .extract().body().asString();

        assertThatJson(response).isEqualTo("""
            {
              "id": "%s",
              "mailFrom": "sender@linagora.com",
              "rcptTo": ["recipient@linagora.com"],
              "body": "%s",
              "createdAt": "2026-08-27T10:00:00Z",
              "sendingTrials": [
                {"date": "2026-08-27T10:00:00Z", "errorMessage": "Connection refused"}
              ]
            }""".formatted(id.value(), new String(MIME_MESSAGE, StandardCharsets.UTF_8)
                .replace("\r\n", "\\r\\n")));
    }

    @Test
    void getShouldReturnNotFoundWhenNoSuchMail() {
        when()
            .get("/unsentMails/" + UnsentMailId.generate().value())
        .then()
            .statusCode(404);
    }

    @Test
    void deleteShouldRemoveTheUnsentMail() throws Exception {
        UnsentMailId id = store("sender@linagora.com", "recipient@linagora.com");

        when()
            .delete("/unsentMails/" + id.value())
        .then()
            .statusCode(204);

        assertThat(repository.read(id).blockOptional()).isEmpty();
    }

    @Test
    void deleteAllShouldRemoveEveryUnsentMail() throws Exception {
        store("sender@linagora.com", "recipient@linagora.com");
        store("other@linagora.com", "recipient@linagora.com");

        when()
            .delete("/unsentMails")
        .then()
            .statusCode(204);

        assertThat(repository.list(UnsentMailQuery.ALL).collectList().block()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"sender", "recipient", "limit", "olderThan"})
    void deleteAllShouldRejectFilterParameters(String parameterName) throws Exception {
        store("sender@linagora.com", "recipient@linagora.com");

        given()
            .queryParam(parameterName, "other@linagora.com")
        .when()
            .delete("/unsentMails")
        .then()
            .statusCode(400)
            .body("type", is("InvalidArgument"))
            .body("message", containsString("POST /unsentMails?action=delete"));

        assertThat(repository.list(UnsentMailQuery.ALL).collectList().block())
            .describedAs("A filter passed to DELETE /unsentMails must never be silently dropped")
            .hasSize(1);
    }

    @Test
    void resendShouldSendAndDropTheStoredMails() throws Exception {
        store("sender@linagora.com", "recipient@linagora.com");

        String taskId = given()
            .queryParam("action", "resend")
        .when()
            .post("/unsentMails")
            .jsonPath()
            .get("taskId");

        given()
            .basePath(TasksRoutes.BASE)
        .when()
            .get(taskId + "/await")
        .then()
            .statusCode(200)
            .body("status", is("completed"))
            .body("additionalInformation.sentCount", is(1))
            .body("additionalInformation.failedCount", is(0));

        assertThat(mailSender.sent).hasSize(1);
        assertThat(repository.list(UnsentMailQuery.ALL).collectList().block()).isEmpty();
    }

    @Test
    void resendShouldApplyLimit() throws Exception {
        store("sender@linagora.com", "recipient@linagora.com");
        clock.setInstant(NOW.plusSeconds(3600));
        store("sender@linagora.com", "recipient@linagora.com");

        String taskId = given()
            .queryParam("action", "resend")
            .queryParam("limit", 1)
        .when()
            .post("/unsentMails")
            .jsonPath()
            .get("taskId");

        given()
            .basePath(TasksRoutes.BASE)
        .when()
            .get(taskId + "/await")
        .then()
            .statusCode(200)
            .body("status", is("completed"))
            .body("additionalInformation.sentCount", is(1));

        assertThat(repository.list(UnsentMailQuery.ALL).collectList().block()).hasSize(1);
    }

    @Test
    void resendShouldRetainTheMailAndRecordTheTrialUponFailure() throws Exception {
        UnsentMailId id = store("sender@linagora.com", "recipient@linagora.com");
        mailSender.failing = true;
        clock.setInstant(NOW.plusSeconds(3600));

        String taskId = given()
            .queryParam("action", "resend")
        .when()
            .post("/unsentMails")
            .jsonPath()
            .get("taskId");

        given()
            .basePath(TasksRoutes.BASE)
        .when()
            .get(taskId + "/await")
        .then()
            .statusCode(200)
            .body("status", is("failed"))
            .body("additionalInformation.sentCount", is(0))
            .body("additionalInformation.failedCount", is(1));

        assertThat(repository.list(UnsentMailQuery.ALL).collectList().block())
            .describedAs("The failed resend records a trial onto the very same entry, it does not store a duplicate")
            .containsExactly(id);
        assertThat(repository.read(id).block().sendingTrials()).hasSize(2);
    }

    @Test
    void resendOneShouldOnlySendThatMail() throws Exception {
        UnsentMailId id = store("sender@linagora.com", "recipient@linagora.com");
        store("other@linagora.com", "recipient@linagora.com");

        String taskId = given()
            .queryParam("action", "resend")
        .when()
            .post("/unsentMails/" + id.value())
            .jsonPath()
            .get("taskId");

        given()
            .basePath(TasksRoutes.BASE)
        .when()
            .get(taskId + "/await")
        .then()
            .statusCode(200)
            .body("status", is("completed"))
            .body("additionalInformation.sentCount", is(1))
            .body("additionalInformation.unsentMailId", is(id.value()));

        assertThat(repository.list(UnsentMailQuery.ALL).collectList().block()).hasSize(1);
    }

    @Test
    void resendOneShouldReturnNotFoundWhenNoSuchMail() {
        UnsentMailId id = UnsentMailId.generate();

        given()
            .queryParam("action", "resend")
        .when()
            .post("/unsentMails/" + id.value())
        .then()
            .statusCode(404)
            .body("type", is("notFound"))
            .body("message", is("Unsent mail '%s' does not exist".formatted(id.value())));
    }

    @Test
    void resendOneShouldNotSubmitATaskWhenNoSuchMail() {
        given()
            .queryParam("action", "resend")
        .when()
            .post("/unsentMails/" + UnsentMailId.generate().value());

        assertThat(taskManager.list()).isEmpty();
    }

    @Test
    void deleteTaskShouldRemoveEveryUnsentMail() throws Exception {
        store("sender@linagora.com", "recipient@linagora.com");
        store("other@linagora.com", "recipient@linagora.com");

        String taskId = given()
            .queryParam("action", "delete")
        .when()
            .post("/unsentMails")
            .jsonPath()
            .get("taskId");

        given()
            .basePath(TasksRoutes.BASE)
        .when()
            .get(taskId + "/await")
        .then()
            .statusCode(200)
            .body("status", is("completed"))
            .body("type", is("delete-unsent-mails"))
            .body("additionalInformation.deletedCount", is(2))
            .body("additionalInformation.failedCount", is(0));

        assertThat(repository.list(UnsentMailQuery.ALL).collectList().block()).isEmpty();
    }

    @Test
    void deleteTaskShouldNotSendTheMails() throws Exception {
        store("sender@linagora.com", "recipient@linagora.com");

        String taskId = given()
            .queryParam("action", "delete")
        .when()
            .post("/unsentMails")
            .jsonPath()
            .get("taskId");

        given()
            .basePath(TasksRoutes.BASE)
        .when()
            .get(taskId + "/await")
        .then()
            .statusCode(200)
            .body("status", is("completed"));

        assertThat(mailSender.sent).isEmpty();
    }

    @Test
    void deleteTaskShouldApplySenderFilter() throws Exception {
        UnsentMailId retained = store("other@linagora.com", "recipient@linagora.com");
        store("sender@linagora.com", "recipient@linagora.com");

        String taskId = given()
            .queryParam("action", "delete")
            .queryParam("sender", "sender@linagora.com")
        .when()
            .post("/unsentMails")
            .jsonPath()
            .get("taskId");

        given()
            .basePath(TasksRoutes.BASE)
        .when()
            .get(taskId + "/await")
        .then()
            .statusCode(200)
            .body("status", is("completed"))
            .body("additionalInformation.deletedCount", is(1))
            .body("additionalInformation.sender", is("sender@linagora.com"));

        assertThat(repository.list(UnsentMailQuery.ALL).collectList().block()).containsExactly(retained);
    }

    @Test
    void deleteTaskShouldApplyLimit() throws Exception {
        store("sender@linagora.com", "recipient@linagora.com");
        clock.setInstant(NOW.plusSeconds(3600));
        UnsentMailId retained = store("sender@linagora.com", "recipient@linagora.com");

        String taskId = given()
            .queryParam("action", "delete")
            .queryParam("limit", 1)
        .when()
            .post("/unsentMails")
            .jsonPath()
            .get("taskId");

        given()
            .basePath(TasksRoutes.BASE)
        .when()
            .get(taskId + "/await")
        .then()
            .statusCode(200)
            .body("status", is("completed"))
            .body("additionalInformation.deletedCount", is(1))
            .body("additionalInformation.limit", is(1));

        assertThat(repository.list(UnsentMailQuery.ALL).collectList().block()).containsExactly(retained);
    }

    @Test
    void deleteTaskShouldSucceedWhenNoUnsentMail() {
        String taskId = given()
            .queryParam("action", "delete")
        .when()
            .post("/unsentMails")
            .jsonPath()
            .get("taskId");

        given()
            .basePath(TasksRoutes.BASE)
        .when()
            .get(taskId + "/await")
        .then()
            .statusCode(200)
            .body("status", is("completed"))
            .body("additionalInformation.deletedCount", is(0));
    }

    @Test
    void deleteTaskShouldRejectInvalidSender() {
        given()
            .queryParam("action", "delete")
            .queryParam("sender", "invalid")
        .when()
            .post("/unsentMails")
        .then()
            .statusCode(400);
    }

    private String awaitPurge(String taskId) {
        return given()
            .basePath(TasksRoutes.BASE)
        .when()
            .get(taskId + "/await")
        .then()
            .statusCode(200)
            .body("status", is("completed"))
            .body("type", is("purge-unsent-mails"))
            .extract().body().asString();
    }

    @Test
    void purgeShouldDeleteTheMailsOlderThanThirtyDaysByDefault() throws Exception {
        store("sender@linagora.com", "recipient@linagora.com");
        clock.setInstant(NOW.plus(20, ChronoUnit.DAYS));
        UnsentMailId retained = store("sender@linagora.com", "recipient@linagora.com");
        clock.setInstant(NOW.plus(31, ChronoUnit.DAYS));

        String taskId = given()
            .queryParam("action", "purge")
        .when()
            .post("/unsentMails")
            .jsonPath()
            .get("taskId");

        String details = awaitPurge(taskId);

        assertThatJson(details).inPath("additionalInformation").isEqualTo("""
            {
              "type": "purge-unsent-mails",
              "timestamp": "${json-unit.ignore}",
              "createdBefore": "2026-08-28T10:00:00Z",
              "deletedCount": 1,
              "failedCount": 0
            }""");
        assertThat(repository.list(UnsentMailQuery.ALL).collectList().block()).containsExactly(retained);
    }

    @Test
    void purgeShouldApplyOlderThan() throws Exception {
        store("sender@linagora.com", "recipient@linagora.com");
        clock.setInstant(NOW.plus(2, ChronoUnit.DAYS));
        UnsentMailId retained = store("sender@linagora.com", "recipient@linagora.com");

        String taskId = given()
            .queryParam("action", "purge")
            .queryParam("olderThan", "1d")
        .when()
            .post("/unsentMails")
            .jsonPath()
            .get("taskId");

        awaitPurge(taskId);

        assertThat(repository.list(UnsentMailQuery.ALL).collectList().block()).containsExactly(retained);
    }

    @Test
    void purgeShouldReadOlderThanInDaysByDefault() throws Exception {
        store("sender@linagora.com", "recipient@linagora.com");
        clock.setInstant(NOW.plus(2, ChronoUnit.DAYS));

        String taskId = given()
            .queryParam("action", "purge")
            .queryParam("olderThan", "1")
        .when()
            .post("/unsentMails")
            .jsonPath()
            .get("taskId");

        awaitPurge(taskId);

        assertThat(repository.list(UnsentMailQuery.ALL).collectList().block()).isEmpty();
    }

    @Test
    void purgeShouldNotSendTheMails() throws Exception {
        store("sender@linagora.com", "recipient@linagora.com");
        clock.setInstant(NOW.plus(31, ChronoUnit.DAYS));

        String taskId = given()
            .queryParam("action", "purge")
        .when()
            .post("/unsentMails")
            .jsonPath()
            .get("taskId");

        awaitPurge(taskId);

        assertThat(mailSender.sent).isEmpty();
    }

    @Test
    void purgeShouldSucceedWhenNoUnsentMail() {
        String taskId = given()
            .queryParam("action", "purge")
        .when()
            .post("/unsentMails")
            .jsonPath()
            .get("taskId");

        given()
            .basePath(TasksRoutes.BASE)
        .when()
            .get(taskId + "/await")
        .then()
            .body("additionalInformation.deletedCount", is(0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0d", "-1d", "invalid"})
    void purgeShouldRejectInvalidOlderThan(String olderThan) {
        given()
            .queryParam("action", "purge")
            .queryParam("olderThan", olderThan)
        .when()
            .post("/unsentMails")
        .then()
            .statusCode(400)
            .body("message", containsString("olderThan"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"sender", "recipient", "limit"})
    void purgeShouldRejectFilterParameters(String parameterName) throws Exception {
        store("sender@linagora.com", "recipient@linagora.com");
        clock.setInstant(NOW.plus(31, ChronoUnit.DAYS));

        given()
            .queryParam("action", "purge")
            .queryParam(parameterName, "1")
        .when()
            .post("/unsentMails")
        .then()
            .statusCode(400)
            .body("message", containsString("POST /unsentMails?action=delete"));

        assertThat(repository.list(UnsentMailQuery.ALL).collectList().block()).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"delete", "resend"})
    void otherActionsShouldRejectOlderThan(String action) throws Exception {
        store("sender@linagora.com", "recipient@linagora.com");

        given()
            .queryParam("action", action)
            .queryParam("olderThan", "30d")
        .when()
            .post("/unsentMails")
        .then()
            .statusCode(400)
            .body("message", containsString("POST /unsentMails?action=purge"));

        assertThat(repository.list(UnsentMailQuery.ALL).collectList().block()).hasSize(1);
        assertThat(mailSender.sent).isEmpty();
    }

    @Test
    void listShouldRejectOlderThan() {
        given()
            .queryParam("olderThan", "30d")
        .when()
            .get("/unsentMails")
        .then()
            .statusCode(400)
            .body("message", containsString("POST /unsentMails?action=purge"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"36501d", "1000000000000d", "9223372036854775807d"})
    void purgeShouldRejectOutOfRangeOlderThan(String olderThan) throws Exception {
        store("sender@linagora.com", "recipient@linagora.com");

        given()
            .queryParam("action", "purge")
            .queryParam("olderThan", olderThan)
        .when()
            .post("/unsentMails")
        .then()
            .statusCode(400)
            .body("message", containsString("olderThan"));

        assertThat(repository.list(UnsentMailQuery.ALL).collectList().block()).hasSize(1);
    }

    @Test
    void purgeShouldTruncateTheCutoffToTheMillisecond() throws Exception {
        clock.setInstant(NOW.plus(31, ChronoUnit.DAYS).plusNanos(700_000));

        String taskId = given()
            .queryParam("action", "purge")
        .when()
            .post("/unsentMails")
            .jsonPath()
            .get("taskId");

        assertThatJson(awaitPurge(taskId)).inPath("additionalInformation.createdBefore")
            .isEqualTo("\"2026-08-28T10:00:00Z\"");
    }

    @Test
    void postShouldRejectUnknownAction() {
        given()
            .queryParam("action", "unknown")
        .when()
            .post("/unsentMails")
        .then()
            .statusCode(400);
    }
}
