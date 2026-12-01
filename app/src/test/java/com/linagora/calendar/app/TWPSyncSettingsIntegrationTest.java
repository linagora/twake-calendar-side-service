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

package com.linagora.calendar.app;

import static io.restassured.RestAssured.given;
import static io.restassured.config.EncoderConfig.encoderConfig;
import static io.restassured.config.RestAssuredConfig.newConfig;
import static io.restassured.http.ContentType.JSON;
import static java.nio.charset.StandardCharsets.UTF_8;
import static net.javacrumbs.jsonunit.assertj.JsonAssertions.assertThatJson;
import static org.apache.james.backends.rabbitmq.RabbitMQExtension.IsolationPolicy.WEAK;
import static org.assertj.core.api.AssertionsForInterfaceTypes.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.apache.james.backends.rabbitmq.RabbitMQExtension;
import org.apache.james.core.Domain;
import org.apache.james.core.Username;
import org.apache.james.utils.GuiceProbe;
import org.apache.james.utils.WebAdminGuiceProbe;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.google.common.collect.ImmutableMap;
import com.google.inject.Inject;
import com.google.inject.multibindings.Multibinder;
import com.linagora.calendar.app.modules.CalendarDataProbe;
import com.linagora.calendar.dav.CardDavClient;
import com.linagora.calendar.dav.DavModuleTestHelper;
import static com.linagora.calendar.storage.TestFixture.awaitAtMost;
import com.linagora.calendar.restapi.RestApiServerProbe;
import com.linagora.calendar.saas.TWPCalendarSettingsModule;
import com.linagora.tmail.saas.rabbitmq.settings.TWPSettingsConsumer;

import io.restassured.RestAssured;
import io.restassured.authentication.PreemptiveBasicAuthScheme;
import io.restassured.builder.RequestSpecBuilder;
import io.restassured.parsing.Parser;
import io.restassured.path.json.JsonPath;
import io.restassured.specification.RequestSpecification;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.rabbitmq.OutboundMessage;

class TWPSyncSettingsIntegrationTest {
    // User search is disabled, but provisioning still synchronizes the domain member card.
    // Stub CardDAV below so these AMQP/settings tests can run without Sabre.
    private static final Domain DOMAIN = Domain.of("xyz.com");
    private static final String PASSWORD = "secret";
    private static final Username USERNAME = Username.of("bob@xyz.com");
    private static final String LANGUAGE_KEY = "language";
    private static final String LANGUAGE_FR = "fr";
    private static final String LANGUAGE_EN = "en";
    private static final long FIRST_VERSION = 1;
    private static final String EXCHANGE_NAME = "settings";
    private static final String ROUTING_KEY = "user.settings.updated";
    private static final String QUERY_LANGUAGE = """
        [
          {
            "name": "core",
            "keys": [ "language" ]
          }
        ]""";

    public static class TWPSettingsProbe implements GuiceProbe {
        @Inject
        private TWPSettingsConsumer consumer;

        public void closeConsumer() {
            consumer.close();
        }
    }

    @RegisterExtension
    @Order(1)
    private static RabbitMQExtension rabbitMQExtension = RabbitMQExtension.singletonRabbitMQ()
        .isolationPolicy(WEAK);

    @RegisterExtension
    @Order(2)
    TwakeCalendarExtension twakeCalendarExtension = new TwakeCalendarExtension(
        TwakeCalendarConfiguration.builder()
            .configurationFromClasspath()
            .userChoice(TwakeCalendarConfiguration.UserChoice.MEMORY)
            .dbChoice(TwakeCalendarConfiguration.DbChoice.MEMORY)
            .enableTwpSetting(),
        DavModuleTestHelper.RABBITMQ_MODULE.apply(rabbitMQExtension),
        DavModuleTestHelper.BY_PASS_MODULE,
        AppTestHelper.OIDC_BY_PASS_MODULE,
        binder -> {
            CardDavClient cardDavClient = mock(CardDavClient.class);
            when(cardDavClient.findContactsDomainMembersByEmail(any(), any())).thenReturn(Flux.empty());
            when(cardDavClient.upsertContactDomainMembers(any(), anyString(), any(byte[].class), anyBoolean()))
                .thenReturn(Mono.empty());
            binder.bind(CardDavClient.class).toInstance(cardDavClient);
            Multibinder.newSetBinder(binder, GuiceProbe.class)
                .addBinding().to(DomainAdminProbe.class);
            Multibinder.newSetBinder(binder, GuiceProbe.class)
                .addBinding().to(TWPSettingsProbe.class);
            Multibinder.newSetBinder(binder, GuiceProbe.class)
                .addBinding().to(MonitoredRabbitMQProbe.class);
        });

    private RequestSpecification webadminRequestSpecification;

    @BeforeEach
    void setUp(TwakeCalendarGuiceServer server) {
        purgeTWPSettingsDeadLetterQueue();

        server.getProbe(CalendarDataProbe.class)
            .addDomain(DOMAIN)
            .addUser(USERNAME, PASSWORD);

        PreemptiveBasicAuthScheme basicAuthScheme = new PreemptiveBasicAuthScheme();
        basicAuthScheme.setUserName(USERNAME.asString());
        basicAuthScheme.setPassword(PASSWORD);
        RestAssured.defaultParser = Parser.JSON;
        RestAssured.requestSpecification = new RequestSpecBuilder()
            .setContentType(JSON)
            .setAccept(JSON)
            .setConfig(newConfig().encoderConfig(encoderConfig().defaultContentCharset(StandardCharsets.UTF_8)))
            .setPort(server.getProbe(RestApiServerProbe.class).getPort().getValue())
            .setBasePath("")
            .setAuth(basicAuthScheme)
            .build();

        webadminRequestSpecification = new RequestSpecBuilder()
            .setContentType(JSON)
            .setAccept(JSON)
            .setConfig(newConfig().encoderConfig(encoderConfig().defaultContentCharset(StandardCharsets.UTF_8)))
            .setPort(server.getProbe(WebAdminGuiceProbe.class).getWebAdminPort().getValue())
            .setBasePath("/")
            .build();

        awaitAtMost.untilAsserted(() -> given(webadminRequestSpecification)
            .get("/healthcheck")
        .then()
            .statusCode(200)
            .body("checks.find { it.componentName == 'RabbitMQConsumers' }.status",
                equalTo("healthy")));
    }

    @AfterEach
    void tearDown(TwakeCalendarGuiceServer server) {
        server.getProbe(TWPSettingsProbe.class).closeConsumer();
    }

    @Test
    void shouldUpdateLanguageSettingViaTWPAmqpMessage() {
        String message = createSettingsUpdateMessage(USERNAME, Map.of(LANGUAGE_KEY, LANGUAGE_FR), FIRST_VERSION);
        publishAmqpSettingsMessage(message);

        awaitAtMost.untilAsserted(() -> {
            given()
                .body(QUERY_LANGUAGE)
            .when()
                .post("/api/configurations")
            .then()
                .statusCode(200)
                .body("[0].configurations[0].value", equalTo(LANGUAGE_FR));
        });
    }

    @Test
    void shouldUpdateLanguageWithoutAffectingOtherSettings() {
        // Given: initial timezone
        String initialResponseJson =
            given()
                .body("""
                    [
                      {
                        "name": "core",
                        "keys": [ "datetime" ]
                      }
                    ]""")
            .when()
                .post("/api/configurations")
            .then()
                .statusCode(200)
                .extract()
                .asString();

        String initialTimezone = JsonPath.from(initialResponseJson)
            .getString("[0].configurations.find { it.name == 'datetime' }.value.timeZone");
        assertThat(initialTimezone).isNotBlank();

        // When: publish AMQP message to update language field
        String message = createSettingsUpdateMessage(USERNAME, Map.of(LANGUAGE_KEY, LANGUAGE_FR), FIRST_VERSION);
        publishAmqpSettingsMessage(message);

        // Then: verify language is updated AND timezone is preserved
        awaitAtMost.untilAsserted(() -> {
            String updatedResponseJson =
                given()
                    .body("""
                        [
                          {
                            "name": "core",
                            "keys": [ "language", "datetime" ]
                          }
                        ]""")
                .when()
                    .post("/api/configurations")
                .then()
                    .statusCode(200)
                    .extract()
                    .asString();

            String updatedLanguage = JsonPath.from(updatedResponseJson)
                .getString("[0].configurations.find { it.name == 'language' }.value");

            String updatedTimezone = JsonPath.from(updatedResponseJson)
                .getString("[0].configurations.find { it.name == 'datetime' }.value.timeZone");

            assertThat(updatedLanguage).isEqualTo(LANGUAGE_FR);
            assertThat(updatedTimezone).isEqualTo(initialTimezone);
        });
    }

    @Test
    void shouldApplyHighestVersionWhenMessagesArriveOutOfOrder() {
        // When: publish out-of-order AMQP messages
        publishAmqpSettingsMessage(createSettingsUpdateMessage(USERNAME, Map.of(LANGUAGE_KEY, LANGUAGE_EN), FIRST_VERSION + 1));
        publishAmqpSettingsMessage(createSettingsUpdateMessage(USERNAME, Map.of(LANGUAGE_KEY, LANGUAGE_FR), FIRST_VERSION + 2));
        publishAmqpSettingsMessage(createSettingsUpdateMessage(USERNAME, Map.of(LANGUAGE_KEY, "vi"), FIRST_VERSION));

        // Then: wait until consumer finishes and highest version is applied
        awaitAtMost.untilAsserted(() -> {
            String responseJson =
                given()
                    .body(QUERY_LANGUAGE)
                .when()
                    .post("/api/configurations")
                .then()
                    .statusCode(200)
                    .extract()
                    .asString();

            String finalLanguage = JsonPath.from(responseJson)
                .getString("[0].configurations.find { it.name == 'language' }.value");
            assertThat(finalLanguage).isEqualTo(LANGUAGE_FR);
        });
    }

    @Test
    void shouldContinueProcessingWhenConsumingFailingMessage() throws Exception {
        // Given a message whose handling fails because of its invalid language
        publishAmqpSettingsMessage(createSettingsUpdateMessage(USERNAME, Map.of(LANGUAGE_KEY, "??invalid??"), FIRST_VERSION));
        // Wait a bit for consumer to process & error handling to complete
        Thread.sleep(500);

        // When a valid message of the same user is published
        publishAmqpSettingsMessage(createSettingsUpdateMessage(USERNAME, Map.of(LANGUAGE_KEY, LANGUAGE_FR), FIRST_VERSION + 1));

        // Then the consumer still handles it, the language being updated
        awaitAtMost.untilAsserted(() -> {
            String responseJson =
                given()
                    .body(QUERY_LANGUAGE)
                .when()
                    .post("/api/configurations")
                .then()
                    .statusCode(200)
                    .extract()
                    .asString();

            String updatedLanguage = JsonPath.from(responseJson)
                .getString("[0].configurations.find { it.name == 'language' }.value");

            assertThat(updatedLanguage).isEqualTo(LANGUAGE_FR);
        });
    }

    @Test
    void shouldRejectLanguageUpdateViaAPIWhenTWPSyncEnabled() {
        // When: try to manually update language via REST API while TWP sync is enabled
        given()
            .body("""
                [
                  {
                    "name": "core",
                    "configurations": [
                      {
                        "name": "language",
                        "value": "vi"
                      }
                    ]
                  }
                ]
                """)
        .when()
            .patch("/api/configurations?scope=user")
        .then()
            .statusCode(400)
            .body("error.details", equalTo("Cannot modify read-only settings: language"));

        String languageAfterReject =
            given()
                .body(QUERY_LANGUAGE)
            .when()
                .post("/api/configurations")
            .then()
                .statusCode(200)
                .extract()
                .path("[0].configurations.find { it.name == 'language' }.value");

        assertThat(languageAfterReject)
            .as("Language must not be updated when PATCH is rejected")
            .isEqualTo(LANGUAGE_EN);
    }

    @Test
    void shouldAllowPatchNonReadOnlySettingWhenTWPSyncEnabled() {
        // When: patch another setting (datetime)
        given()
            .body("""
                [
                  {
                    "name": "core",
                    "configurations": [
                      {
                        "name": "datetime",
                        "value": {
                          "timeZone": "Asia/Ho_Chi_Minh",
                          "use24hourFormat": true
                        }
                      }
                    ]
                  }
                ]
                """)
        .when()
            .patch("/api/configurations?scope=user")
        .then()
            .statusCode(204);

        // Then: datetime is updated, and language is still unchanged
        String response =
            given()
                .body("""
                    [
                      {
                        "name": "core",
                        "keys": [ "datetime", "language" ]
                      }
                    ]
                    """)
            .when()
                .post("/api/configurations")
            .then()
                .statusCode(200)
                .extract()
                .asString();

        assertThatJson(response)
            .isEqualTo("""
                [{
                    "name": "core",
                    "configurations": [
                        {
                            "name": "datetime",
                            "value": {
                                "timeZone": "Asia/Ho_Chi_Minh",
                                "use24hourFormat": true
                            }
                        },
                        {
                            "name": "language",
                            "value": "en"
                        }
                    ]
                }]
                """);
    }

    @Test
    void shouldExposeWebAdminHealthcheck() {
        awaitAtMost.untilAsserted(() -> {
            String body = given(webadminRequestSpecification)
            .when()
                .get("/healthcheck")
            .then()
                .extract()
                .body()
                .asString();

            assertThatJson(body)
                .inPath("checks")
                .isArray()
                .anySatisfy(node ->
                    assertThatJson(node).isEqualTo("""
                            {
                              "componentName": "RabbitMQDeadLetterQueues",
                              "escapedComponentName": "RabbitMQDeadLetterQueues",
                              "status": "healthy",
                              "cause": null
                            }
                        """))
                .anySatisfy(node ->
                    assertThatJson(node).isEqualTo("""
                            {
                              "componentName": "RabbitMQConsumers",
                              "escapedComponentName": "RabbitMQConsumers",
                              "status": "healthy",
                              "cause": null
                            }
                        """));
        });
    }

    @Test
    void rabbitMQHealthChecksShouldMonitorTheCalendarTWPSettingsQueues(TwakeCalendarGuiceServer server) {
        MonitoredRabbitMQProbe probe = server.getProbe(MonitoredRabbitMQProbe.class);

        assertThat(probe.consumedQueues())
            .contains(TWPCalendarSettingsModule.CONSUMER_CONFIG.queue())
            .doesNotContain(TWPSettingsConsumer.SettingsConsumerConfig.DEFAULT.queue());
        assertThat(probe.deadLetterQueues())
            .contains(TWPCalendarSettingsModule.CONSUMER_CONFIG.deadLetterQueue())
            .doesNotContain(TWPSettingsConsumer.SettingsConsumerConfig.DEFAULT.deadLetterQueue());
    }

    private void purgeTWPSettingsDeadLetterQueue() {
        try {
            rabbitMQExtension.managementAPI()
                .purgeQueue("/", TWPCalendarSettingsModule.CONSUMER_CONFIG.deadLetterQueue());
        } catch (Exception e) {
            throw new RuntimeException("Unable to purge TWP settings dead letter queue before healthcheck assertion", e);
        }
    }

    private void publishAmqpSettingsMessage(String message) {
        rabbitMQExtension.getSender()
            .send(Mono.just(new OutboundMessage(EXCHANGE_NAME, ROUTING_KEY, message.getBytes(UTF_8))))
            .block();
    }

    private String createSettingsUpdateMessage(Username username,
                                               Map<String, String> settingsUpdatePayload,
                                               long version) {
        ImmutableMap<String, String> payload = ImmutableMap.<String, String>builder()
            .putAll(settingsUpdatePayload)
            .put("email", username.asString())
            .build();

        String payloadJson = payload.entrySet().stream()
            .map(entry -> "\"" + entry.getKey() + "\": \"" + entry.getValue() + "\"")
            .collect(Collectors.joining(",\n"));

        String template = """
            {
                "source": "twake-calendar",
                "nickname": "{NICK}",
                "request_id": "{REQ_ID}",
                "timestamp": {TIMESTAMP},
                "payload": {
                    {PAYLOAD}
                },
                "version": {VERSION}
            }
            """;

        return template
            .replace("{NICK}", username.asString())
            .replace("{REQ_ID}", UUID.randomUUID().toString())
            .replace("{TIMESTAMP}", String.valueOf(System.currentTimeMillis()))
            .replace("{PAYLOAD}", payloadJson)
            .replace("{VERSION}", String.valueOf(version));
    }
}
