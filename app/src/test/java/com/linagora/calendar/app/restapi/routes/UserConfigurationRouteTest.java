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
import static io.restassured.http.ContentType.JSON;
import static net.javacrumbs.jsonunit.assertj.JsonAssertions.assertThatJson;
import static org.apache.james.backends.rabbitmq.RabbitMQExtension.IsolationPolicy.WEAK;
import static org.assertj.core.api.AssertionsForInterfaceTypes.assertThat;
import static org.hamcrest.Matchers.equalTo;

import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.List;

import org.apache.http.HttpStatus;
import org.apache.james.backends.rabbitmq.RabbitMQExtension;
import org.apache.james.core.Domain;
import org.apache.james.core.Username;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.BooleanNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.linagora.calendar.app.AppTestHelper;
import com.linagora.calendar.app.TwakeCalendarConfiguration;
import com.linagora.calendar.app.TwakeCalendarExtension;
import com.linagora.calendar.app.TwakeCalendarGuiceServer;
import com.linagora.calendar.app.modules.CalendarDataProbe;
import com.linagora.calendar.restapi.RestApiServerProbe;
import com.linagora.calendar.storage.MailboxSessionUtil;
import com.linagora.calendar.storage.configuration.ConfigurationEntry;

import io.restassured.RestAssured;
import io.restassured.authentication.PreemptiveBasicAuthScheme;
import io.restassured.builder.RequestSpecBuilder;
import net.javacrumbs.jsonunit.core.Option;

class UserConfigurationRouteTest {

    private static final String DOMAIN = "open-paas.ltd";
    private static final String PASSWORD = "secret";
    private static final Username USERNAME = Username.fromLocalPartWithDomain("bob", DOMAIN);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @RegisterExtension
    @Order(1)
    private static RabbitMQExtension rabbitMQExtension = RabbitMQExtension.singletonRabbitMQ()
        .isolationPolicy(WEAK);

    @RegisterExtension
    @Order(2)
    static TwakeCalendarExtension twakeCalendarExtension = new TwakeCalendarExtension(
        TwakeCalendarConfiguration.builder()
            .configurationFromClasspath()
            .userChoice(TwakeCalendarConfiguration.UserChoice.MEMORY)
            .dbChoice(TwakeCalendarConfiguration.DbChoice.MEMORY),
        AppTestHelper.BY_PASS_MODULE.apply(rabbitMQExtension));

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
            .setContentType(JSON)
            .setAccept(JSON)
            .setConfig(newConfig().encoderConfig(encoderConfig().defaultContentCharset(StandardCharsets.UTF_8)))
            .setPort(server.getProbe(RestApiServerProbe.class).getPort().getValue())
            .setBasePath("")
            .setAuth(basicAuthScheme)
            .build();

        server.getProbe(CalendarDataProbe.class)
            .addUser(USERNAME, PASSWORD);
    }

    @Test
    void putShouldReturn204WhenValidRequest() {
        given()
            .body("""
                [
                  {
                    "name": "core",
                    "configurations": [
                      {
                        "name": "homePage",
                        "value": "unifiedinbox"
                      },
                      {
                        "name": "businessHours",
                        "value": [
                          {
                            "start": "09:00",
                            "end": "17:05",
                            "daysOfWeek": [1, 2, 3, 4, 5]
                          }
                        ]
                      },
                      {
                        "name": "datetime",
                        "value": {
                          "timeZone": "Asia/Ho_Chi_Minh",
                          "use24hourFormat": true
                        }
                      },
                      {
                        "name": "language",
                        "value": "vi"
                      }
                    ]
                  },
                  {
                    "name": "linagora.esn.unifiedinbox",
                    "configurations": [
                      {
                        "name": "useEmailLinks",
                        "value": true
                      }
                    ]
                  }
                ]
                """)
        .when()
            .put("/api/configurations?scope=user")
        .then()
            .statusCode(HttpStatus.SC_NO_CONTENT);
    }

    @Test
    void putShouldSaveUserConfigurationWhenSuccessful() {
        String configuration = """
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
            """;

        given()
            .body(configuration)
        .when()
            .put("/api/configurations?scope=user")
        .then()
            .statusCode(HttpStatus.SC_NO_CONTENT);

        String body = given()
            .auth().preemptive().basic(USERNAME.asString(), PASSWORD)
            .body("""
                [ {
                  "name" : "core",
                  "keys" : [ "language" ]
                } ]""")
        .when()
            .post("/api/configurations")
        .then()
            .statusCode(200)
            .contentType(JSON)
            .extract()
            .body()
            .asString();

        assertThatJson(body).isEqualTo("""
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
            ]""");
    }

    @Test
    void putShouldSaveUserConfigurationWhenComplexRequest(TwakeCalendarGuiceServer server) {
        given()
            .body("""
                [
                  {
                    "name": "core",
                    "configurations": [
                      {
                        "name": "homePage",
                        "value": "unifiedinbox"
                      },
                      {
                        "name": "businessHours",
                        "value": [
                          {
                            "start": "09:00",
                            "end": "17:05",
                            "daysOfWeek": [1, 2, 3, 4, 5]
                          }
                        ]
                      },
                      {
                        "name": "datetime",
                        "value": {
                          "timeZone": "Asia/Ho_Chi_Minh",
                          "use24hourFormat": true
                        }
                      },
                      {
                        "name": "language",
                        "value": "vi"
                      }
                    ]
                  },
                  {
                    "name": "linagora.esn.unifiedinbox",
                    "configurations": [
                      {
                        "name": "useEmailLinks",
                        "value": true
                      }
                    ]
                  }
                ]
                """)
        .when()
            .put("/api/configurations?scope=user")
        .then()
            .statusCode(HttpStatus.SC_NO_CONTENT);

        List<ConfigurationEntry> configurationEntries = server.getProbe(CalendarDataProbe.class).
            retrieveConfiguration(MailboxSessionUtil.create(USERNAME));

        assertThat(configurationEntries)
            .usingElementComparator(Comparator.comparing(Object::toString))
            .contains(
                ConfigurationEntry.of("linagora.esn.unifiedinbox", "useEmailLinks", BooleanNode.TRUE),
                ConfigurationEntry.of("core", "homePage", new TextNode("unifiedinbox")),
                ConfigurationEntry.of("core", "language", new TextNode("vi")),
                ConfigurationEntry.of("core", "datetime", toJsonNode("""
                    {
                         "timeZone": "Asia/Ho_Chi_Minh",
                         "use24hourFormat": true
                     }""")),
                ConfigurationEntry.of("core", "businessHours", toJsonNode("""
                    [{
                        "start": "09:00",
                        "end": "17:05",
                        "daysOfWeek": [1, 2, 3, 4, 5]
                      }]""")));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "/api/configurations",  // Missing scope
        "/api/configurations?scope=invalid", // Invalid scope
        "/api/configurations?scope=", // Invalid scope
    })
    void putShouldReturn400WhenInvalidScopeParameter(String invalidUrl) {
        given()
            .body("""
                [
                  {
                    "name": "core",
                    "configurations": [
                      {
                        "name": "homePage",
                        "value": "unifiedinbox"
                      }
                    ]
                  }
                ]
                """)
        .when()
            .put(invalidUrl)
        .then()
            .statusCode(HttpStatus.SC_BAD_REQUEST);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "[{\"name\": \"core\" }]",  // Missing configurations
        "[{\"configurations\": [{\"name\": \"language\", \"value\": \"en\"}]}]", // Missing name
        "[{\"name\": \"core\", \"configurations\": [{\"name\": \"language\"}]}]",  // Missing value for 'language'
        "[{\"name\": \"core\", \"configurations\": [{\"value\": \"language\"}]}]",  // Missing key for 'language'
        "[null]", // Null module
        "[{\"name\": \"core\", \"configurations\": [null]}]", // Null configuration entry
        "null",
        "invalid_json",
        "{}",
        ""
    })
    void putShouldReturn400WhenInvalidRequest(String bodyRequest) {
        String response = given()
            .body(bodyRequest)
        .when()
            .put("/api/configurations?scope=user")
        .then()
            .statusCode(HttpStatus.SC_BAD_REQUEST)
            .contentType(JSON)
            .extract()
            .body()
            .asString();

        assertThatJson(response).isEqualTo("""
            {
                 "error": {
                     "code": 400,
                     "type": "BadRequest",
                     "message": "Bad request",
                     "details": "Invalid request body"
                 }
             }
            """);
    }

    @Test
    void putShouldSaveDisplayWeekNumbersConfiguration() {
        String configuration = """
            [
              {
                "name": "calendar",
                "configurations": [
                  {
                    "name": "displayWeekNumbers",
                    "value": false
                  }
                ]
              }
            ]
            """;

        given()
            .body(configuration)
        .when()
            .put("/api/configurations?scope=user")
        .then()
            .statusCode(HttpStatus.SC_NO_CONTENT);

        String body = given()
            .auth().preemptive().basic(USERNAME.asString(), PASSWORD)
            .body("""
                [ {
                  "name" : "calendar",
                  "keys" : [ "displayWeekNumbers" ]
                } ]""")
        .when()
            .post("/api/configurations")
        .then()
            .statusCode(200)
            .extract()
            .body()
            .asString();

        assertThatJson(body).isEqualTo("""
            [
                {
                    "name": "calendar",
                    "configurations": [
                        {
                            "name": "displayWeekNumbers",
                            "value": false
                        }
                    ]
                }
            ]""");
    }

    @ParameterizedTest
    @ValueSource(strings = {"theme", "highContrastMode"})
    void postShouldReturnNullForThemeSettingsWhenNotConfigured(String key) {
        String body = given()
            .auth().preemptive().basic(USERNAME.asString(), PASSWORD)
            .body(String.format("""
                [ {
                  "name" : "core",
                  "keys" : [ "%s" ]
                } ]""", key))
        .when()
            .post("/api/configurations")
        .then()
            .statusCode(200)
            .extract()
            .body()
            .asString();

        assertThatJson(body).isEqualTo(String.format("""
            [
                {
                    "name": "core",
                    "configurations": [
                        {
                            "name": "%s",
                            "value": null
                        }
                    ]
                }
            ]""", key));
    }

    @Test
    void putShouldSaveHighContrastMode() {
        putAndAssertCoreSetting("highContrastMode", "true");
    }

    @ParameterizedTest
    @ValueSource(strings = {"dark", "light", "auto", "solarized"})
    void putShouldSaveTheme(String theme) {
        putAndAssertCoreSetting("theme", "\"" + theme + "\"");
    }

    private void putAndAssertCoreSetting(String key, String jsonValue) {
        given()
            .body(String.format("""
                [
                  {
                    "name": "core",
                    "configurations": [
                      {
                        "name": "%s",
                        "value": %s
                      }
                    ]
                  }
                ]""", key, jsonValue))
        .when()
            .put("/api/configurations?scope=user")
        .then()
            .statusCode(HttpStatus.SC_NO_CONTENT);

        String body = given()
            .auth().preemptive().basic(USERNAME.asString(), PASSWORD)
            .body(String.format("""
                [ {
                  "name" : "core",
                  "keys" : [ "%s" ]
                } ]""", key))
        .when()
            .post("/api/configurations")
        .then()
            .statusCode(200)
            .extract()
            .body()
            .asString();

        assertThatJson(body).isEqualTo(String.format("""
            [
                {
                    "name": "core",
                    "configurations": [
                        {
                            "name": "%s",
                            "value": %s
                        }
                    ]
                }
            ]""", key, jsonValue));
    }

    @Test
    void postShouldReturnDefaultTrueForDisplayWeekNumbersWhenNotConfigured() {
        String body = given()
            .auth().preemptive().basic(USERNAME.asString(), PASSWORD)
            .body("""
                [ {
                  "name" : "calendar",
                  "keys" : [ "displayWeekNumbers" ]
                } ]""")
        .when()
            .post("/api/configurations")
        .then()
            .statusCode(200)
            .extract()
            .body()
            .asString();

        assertThatJson(body).isEqualTo("""
            [
                {
                    "name": "calendar",
                    "configurations": [
                        {
                            "name": "displayWeekNumbers",
                            "value": true
                        }
                    ]
                }
            ]""");
    }

    @Test
    void postShouldReturnDefaultTrueForAlarmEmailsWhenNotConfigured() {
        String body = given()
            .auth().preemptive().basic(USERNAME.asString(), PASSWORD)
            .body("""
                [ {
                  "name" : "calendar",
                  "keys" : [ "alarmEmails" ]
                } ]""")
        .when()
            .post("/api/configurations")
        .then()
            .statusCode(200)
            .extract()
            .body()
            .asString();

        assertThatJson(body).isEqualTo("""
            [
                {
                    "name": "calendar",
                    "configurations": [
                        {
                            "name": "alarmEmails",
                            "value": true
                        }
                    ]
                }
            ]""");
    }

    @Test
    void postShouldReturnFalseForAlarmEmailsWhenConfiguredFalse() {
        // Save user configuration with alarmEmails = false
        given()
            .body("""
                [
                  {
                    "name": "calendar",
                    "configurations": [
                      {
                        "name": "alarmEmails",
                        "value": false
                      }
                    ]
                  }
                ]
                """)
        .when()
            .put("/api/configurations?scope=user")
        .then()
            .statusCode(HttpStatus.SC_NO_CONTENT);

        // Then
        String body = given()
            .auth().preemptive().basic(USERNAME.asString(), PASSWORD)
            .body("""
                [ {
                  "name" : "calendar",
                  "keys" : [ "alarmEmails" ]
                } ]""")
        .when()
            .post("/api/configurations")
        .then()
            .statusCode(200)
            .extract()
            .body()
            .asString();

        assertThatJson(body).isEqualTo("""
            [
                {
                    "name": "calendar",
                    "configurations": [
                        {
                            "name": "alarmEmails",
                            "value": false
                        }
                    ]
                }
            ]""");
    }

    @Test
    void patchShouldReturn204WhenValidRequest() {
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
            .statusCode(HttpStatus.SC_NO_CONTENT);
    }

    @Test
    void patchShouldReturn413WhenBodyExceedsMaxSize() {
        given()
            .body(oversizedLanguageBody())
        .when()
            .patch("/api/configurations")
        .then()
            .statusCode(HttpStatus.SC_REQUEST_TOO_LONG)
            .body("error.type", equalTo("PayloadTooLarge"))
            .body("error.details", equalTo("Request body must not exceed 1048576 bytes"));
    }

    @Test
    void putShouldReturn413WhenBodyExceedsMaxSize() {
        given()
            .body(oversizedLanguageBody())
        .when()
            .put("/api/configurations?scope=user")
        .then()
            .statusCode(HttpStatus.SC_REQUEST_TOO_LONG);
    }

    private String oversizedLanguageBody() {
        return """
            [
              {
                "name": "core",
                "configurations": [
                  {
                    "name": "language",
                    "value": "%s"
                  }
                ]
              }
            ]
            """.formatted("x".repeat(1024 * 1024));
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "fr", "vi", "ru"})
    void putShouldKeepTheLastValueOfARepeatedKey(String lastLanguage) {
        given()
            .body(repeatedLanguageBody(lastLanguage))
        .when()
            .put("/api/configurations?scope=user")
        .then()
            .statusCode(HttpStatus.SC_NO_CONTENT);

        assertLanguage(lastLanguage);
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "fr", "vi", "ru"})
    void patchShouldKeepTheLastValueOfARepeatedKey(String lastLanguage) {
        given()
            .body(repeatedLanguageBody(lastLanguage))
        .when()
            .patch("/api/configurations")
        .then()
            .statusCode(HttpStatus.SC_NO_CONTENT);

        assertLanguage(lastLanguage);
    }

    private String repeatedLanguageBody(String lastLanguage) {
        return String.format("""
            [
              {
                "name": "core",
                "configurations": [
                  { "name": "language", "value": "fr" },
                  { "name": "language", "value": "de" },
                  { "name": "language", "value": "%s" }
                ]
              }
            ]""", lastLanguage);
    }

    private void assertLanguage(String expectedLanguage) {
        String body = given()
            .auth().preemptive().basic(USERNAME.asString(), PASSWORD)
            .body("""
                [ {
                  "name" : "core",
                  "keys" : [ "language" ]
                } ]""")
        .when()
            .post("/api/configurations")
        .then()
            .statusCode(200)
            .extract()
            .body()
            .asString();

        assertThatJson(body).isEqualTo(String.format("""
            [
                {
                    "name": "core",
                    "configurations": [
                        {
                            "name": "language",
                            "value": "%s"
                        }
                    ]
                }
            ]""", expectedLanguage));
    }

    @Test
    void patchShouldMergeWithExistingConfiguration() {
        given()
            .body("""
                [
                  {
                    "name": "core",
                    "configurations": [
                      {
                        "name": "language",
                        "value": "en"
                      },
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
            .put("/api/configurations?scope=user")
        .then()
            .statusCode(HttpStatus.SC_NO_CONTENT);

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
            .statusCode(HttpStatus.SC_NO_CONTENT);

        String body = given()
            .body("""
                [ {
                  "name" : "core",
                  "keys" : [ "language", "datetime" ]
                } ]""")
        .when()
            .post("/api/configurations")
        .then()
            .statusCode(200)
            .extract()
            .body()
            .asString();

        assertThatJson(body)
            .withOptions(Option.IGNORING_ARRAY_ORDER)
            .isEqualTo("""
            [
                {
                    "name": "core",
                    "configurations": [
                        {
                            "name": "language",
                            "value": "vi"
                        },
                        {
                          "name": "datetime",
                          "value": {
                            "timeZone": "Asia/Ho_Chi_Minh",
                            "use24hourFormat": true
                          }
                        }
                    ]
                }
            ]""");
    }

    @Test
    void patchShouldAddNewModule() {
        // First, create initial configuration with one module
        given()
            .body("""
                [
                  {
                    "name": "core",
                    "configurations": [
                      {
                        "name": "language",
                        "value": "en"
                      }
                    ]
                  }
                ]
                """)
        .when()
            .put("/api/configurations?scope=user")
        .then()
            .statusCode(HttpStatus.SC_NO_CONTENT);

        // PATCH to add a new module
        given()
            .body("""
            [
                {
                    "name": "calendar",
                    "configurations": [
                        {
                            "name": "displayWeekNumbers",
                            "value": false
                        }
                    ]
                }
            ]""")
        .when()
            .patch("/api/configurations")
        .then()
            .statusCode(HttpStatus.SC_NO_CONTENT);

        // Verify both modules exist
        String body = given()
            .body("""
                [
                  {
                    "name" : "core",
                    "keys" : [ "language" ]
                  },
                  {
                    "name" : "calendar",
                    "keys" : [ "displayWeekNumbers" ]
                  }
                ]""")
        .when()
            .post("/api/configurations")
        .then()
            .statusCode(200)
            .extract()
            .body()
            .asString();

        assertThatJson(body).isEqualTo("""
            [
                {
                    "name": "core",
                    "configurations": [
                        {
                            "name": "language",
                            "value": "en"
                        }
                    ]
                },
                {
                    "name": "calendar",
                    "configurations": [
                        {
                            "name": "displayWeekNumbers",
                            "value": false
                        }
                    ]
                }
            ]""");
    }

    @Test
    void patchShouldWorkWithComplexConfiguration(TwakeCalendarGuiceServer server) {
        // Setup initial configuration
        given()
            .body("""
                [
                  {
                    "name": "core",
                    "configurations": [
                      {
                        "name": "language",
                        "value": "en"
                      },
                      {
                        "name": "datetime",
                        "value": {
                          "timeZone": "UTC",
                          "use24hourFormat": false
                        }
                      }
                    ]
                  }
                ]
                """)
        .when()
            .put("/api/configurations?scope=user")
        .then()
            .statusCode(HttpStatus.SC_NO_CONTENT);

        // PATCH to update datetime configuration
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
            .patch("/api/configurations")
        .then()
            .statusCode(HttpStatus.SC_NO_CONTENT);

        List<ConfigurationEntry> configurationEntries = server.getProbe(CalendarDataProbe.class).
            retrieveConfiguration(MailboxSessionUtil.create(USERNAME));

        assertThat(configurationEntries)
            .usingElementComparator(Comparator.comparing(Object::toString))
            .contains(
                ConfigurationEntry.of("core", "language", new TextNode("en")),
                ConfigurationEntry.of("core", "datetime", toJsonNode("""
                    {
                         "timeZone": "Asia/Ho_Chi_Minh",
                         "use24hourFormat": true
                     }""")));
    }

    @Test
    void patchShouldAllowSetTimezoneToNull(TwakeCalendarGuiceServer server) {
        // Setup initial configuration
        given()
            .body("""
                [
                  {
                    "name": "core",
                    "configurations": [
                      {
                        "name": "datetime",
                        "value": {
                          "timeZone": "UTC",
                          "use24hourFormat": false
                        }
                      }
                    ]
                  }
                ]
                """)
        .when()
            .put("/api/configurations?scope=user")
        .then()
            .statusCode(HttpStatus.SC_NO_CONTENT);

        // PATCH to update datetime configuration
        given()
            .body("""
                [
                  {
                    "name": "core",
                    "configurations": [
                      {
                        "name": "datetime",
                        "value": {
                          "timeZone": null,
                          "use24hourFormat": true
                        }
                      }
                    ]
                  }
                ]
                """)
        .when()
            .patch("/api/configurations")
        .then()
            .statusCode(HttpStatus.SC_NO_CONTENT);

        List<ConfigurationEntry> configurationEntries = server.getProbe(CalendarDataProbe.class).
            retrieveConfiguration(MailboxSessionUtil.create(USERNAME));

        assertThat(configurationEntries)
            .usingElementComparator(Comparator.comparing(Object::toString))
            .contains(ConfigurationEntry.of("core", "datetime", toJsonNode("""
                    {
                         "timeZone": null,
                         "use24hourFormat": true
                     }""")));
    }

    @Test
    void postShouldReturnAutoDetectTrueWhenDatetimeNotConfigured() {
        String body = given()
            .body("""
                [ {
                  "name" : "core",
                  "keys" : [ "datetime" ]
                } ]""")
        .when()
            .post("/api/configurations")
        .then()
            .statusCode(200)
            .extract()
            .body()
            .asString();

        assertThatJson(body).isEqualTo("""
            [
                {
                    "name": "core",
                    "configurations": [
                        {
                            "name": "datetime",
                            "value": {
                                "timeZone": "Europe/Paris",
                                "use24hourFormat": true,
                                "autoDetect": true
                            }
                        }
                    ]
                }
            ]""");
    }

    @Test
    void putShouldPreserveAutoDetect() {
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
                          "use24hourFormat": true,
                          "autoDetect": false
                        }
                      }
                    ]
                  }
                ]
                """)
        .when()
            .put("/api/configurations?scope=user")
        .then()
            .statusCode(HttpStatus.SC_NO_CONTENT);

        String body = given()
            .body("""
                [ {
                  "name" : "core",
                  "keys" : [ "datetime" ]
                } ]""")
        .when()
            .post("/api/configurations")
        .then()
            .statusCode(200)
            .extract()
            .body()
            .asString();

        assertThatJson(body).isEqualTo("""
            [
                {
                    "name": "core",
                    "configurations": [
                        {
                            "name": "datetime",
                            "value": {
                                "timeZone": "Asia/Ho_Chi_Minh",
                                "use24hourFormat": true,
                                "autoDetect": false
                            }
                        }
                    ]
                }
            ]""");
    }

    @Test
    void patchShouldPreserveAutoDetect() {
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
                          "use24hourFormat": true,
                          "autoDetect": false
                        }
                      }
                    ]
                  }
                ]
                """)
        .when()
            .put("/api/configurations?scope=user")
        .then()
            .statusCode(HttpStatus.SC_NO_CONTENT);

        given()
            .body("""
                [
                  {
                    "name": "core",
                    "configurations": [
                      {
                        "name": "datetime",
                        "value": {
                          "timeZone": "Europe/Paris",
                          "use24hourFormat": true,
                          "autoDetect": true
                        }
                      }
                    ]
                  }
                ]
                """)
        .when()
            .patch("/api/configurations?scope=user")
        .then()
            .statusCode(HttpStatus.SC_NO_CONTENT);

        String body = given()
            .body("""
                [ {
                  "name" : "core",
                  "keys" : [ "datetime" ]
                } ]""")
        .when()
            .post("/api/configurations")
        .then()
            .statusCode(200)
            .extract()
            .body()
            .asString();

        assertThatJson(body).isEqualTo("""
            [
                {
                    "name": "core",
                    "configurations": [
                        {
                            "name": "datetime",
                            "value": {
                                "timeZone": "Europe/Paris",
                                "use24hourFormat": true,
                                "autoDetect": true
                            }
                        }
                    ]
                }
            ]""");
    }

    @Test
    void patchShouldReturn400WhenInvalidRequestBody() {
        given()
            .body("invalid json")
        .when()
            .patch("/api/configurations")
        .then()
            .statusCode(HttpStatus.SC_BAD_REQUEST);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"a\":18446744073709551616}", "9223372036854775808", "[4, 50000000000000000000]", "[1e4007]"})
    void putShouldReturn400WhenValueHoldsANumberThatCannotBeStored(String value) {
        given()
            .body("[{\"name\":\"core\",\"configurations\":[{\"name\":\"k\",\"value\":" + value + "}]}]")
        .when()
            .put("/api/configurations?scope=user")
        .then()
            .statusCode(HttpStatus.SC_BAD_REQUEST);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"a\":18446744073709551616}", "9223372036854775808", "[4, 50000000000000000000]", "[1e4007]"})
    void patchShouldReturn400WhenValueHoldsANumberThatCannotBeStored(String value) {
        given()
            .body("[{\"name\":\"core\",\"configurations\":[{\"name\":\"k\",\"value\":" + value + "}]}]")
        .when()
            .patch("/api/configurations")
        .then()
            .statusCode(HttpStatus.SC_BAD_REQUEST);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "[null]", // Null module
        "[{\"name\": \"core\", \"configurations\": [null]}]", // Null configuration entry
        "null"
    })
    void patchShouldReturn400WhenBodyHasNullElement(String bodyRequest) {
        given()
            .body(bodyRequest)
        .when()
            .patch("/api/configurations")
        .then()
            .statusCode(HttpStatus.SC_BAD_REQUEST);
    }

    @Test
    void patchShouldReturn400WhenEmptyBody() {
        given()
            .body("")
        .when()
            .patch("/api/configurations")
        .then()
            .statusCode(HttpStatus.SC_BAD_REQUEST);
    }

    JsonNode toJsonNode(String json) {
        try {
            return MAPPER.readTree(json);
        } catch (Exception e) {
            throw new RuntimeException("Failed to deserialize JSON", e);
        }
    }

}
