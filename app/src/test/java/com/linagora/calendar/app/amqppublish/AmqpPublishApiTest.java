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


package com.linagora.calendar.app.amqppublish;

import static io.restassured.RestAssured.given;
import static io.restassured.config.EncoderConfig.encoderConfig;
import static io.restassured.config.HeaderConfig.headerConfig;
import static io.restassured.config.RestAssuredConfig.newConfig;
import static net.javacrumbs.jsonunit.assertj.JsonAssertions.assertThatJson;
import static org.apache.james.backends.rabbitmq.RabbitMQExtension.IsolationPolicy.WEAK;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import org.apache.http.HttpStatus;
import org.apache.james.backends.rabbitmq.RabbitMQExtension;
import org.awaitility.Awaitility;
import org.awaitility.core.ConditionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.linagora.calendar.app.AppTestHelper;
import com.linagora.calendar.app.TwakeCalendarConfiguration;
import com.linagora.calendar.app.TwakeCalendarExtension;
import com.linagora.calendar.app.TwakeCalendarGuiceServer;
import com.linagora.calendar.amqppublish.AmqpPublishApiConfiguration;
import com.linagora.calendar.amqppublish.AmqpPublishApiConfiguration.Secret;
import com.linagora.calendar.amqppublish.AmqpPublishApiServerProbe;
import com.rabbitmq.client.BuiltinExchangeType;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.GetResponse;

import io.restassured.RestAssured;
import io.restassured.builder.RequestSpecBuilder;
import io.restassured.http.ContentType;

class AmqpPublishApiTest {
    private static final String SECRET_1 = "abcdef";
    private static final String SECRET_2 = "ghijz";
    private static final String EXCHANGE = "test:amqp-publish-api";
    private static final String NOT_ALLOWED_EXCHANGE = "test:not-allowed";
    private static final String TEST_QUEUE = "test:amqp-publish-api";
    private static final ConditionFactory AWAIT = Awaitility.await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(200));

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
        binder -> binder.bind(AmqpPublishApiConfiguration.class)
            .toInstance(new AmqpPublishApiConfiguration(Optional.of(AmqpPublishApiConfiguration.RANDOM_PORT),
                Set.of(new Secret(SECRET_1), new Secret(SECRET_2)),
                Set.of(EXCHANGE, "unknown:exchange"))));

    @AfterAll
    static void afterAll() {
        RestAssured.reset();
    }

    @BeforeEach
    void setUp(TwakeCalendarGuiceServer server) throws Exception {
        try (Connection connection = rabbitMQExtension.getRabbitMQ().connectionFactory().newConnection();
             Channel channel = connection.createChannel()) {
            channel.exchangeDeclare(EXCHANGE, BuiltinExchangeType.FANOUT, true);
            channel.queueDeclare(TEST_QUEUE, false, false, false, null);
            channel.queueBind(TEST_QUEUE, EXCHANGE, "");
            channel.exchangeDeclare(NOT_ALLOWED_EXCHANGE, BuiltinExchangeType.FANOUT, true);
            channel.queueBind(TEST_QUEUE, NOT_ALLOWED_EXCHANGE, "");
        }

        RestAssured.requestSpecification = new RequestSpecBuilder()
            .setContentType("application/x-ndjson")
            .setConfig(newConfig().encoderConfig(encoderConfig().defaultContentCharset(StandardCharsets.UTF_8)
                    .encodeContentTypeAs("application/x-ndjson", ContentType.TEXT))
                .headerConfig(headerConfig().overwriteHeadersWithName("Authorization")))
            .setPort(server.getProbe(AmqpPublishApiServerProbe.class).getPort().getValue())
            .setBasePath("/publish")
            .addHeader("Authorization", "Bearer " + SECRET_1)
            .build();
    }

    @AfterEach
    void tearDown() throws Exception {
        try (Connection connection = rabbitMQExtension.getRabbitMQ().connectionFactory().newConnection();
             Channel channel = connection.createChannel()) {
            channel.queueDelete(TEST_QUEUE);
            channel.exchangeDelete(EXCHANGE);
            channel.exchangeDelete(NOT_ALLOWED_EXCHANGE);
        }
    }

    @Test
    void shouldPublishTheBodyOfTheLineToItsExchange() throws Exception {
        given()
            .body("""
                {"exchange":"test:amqp-publish-api","body":{"eventPath":"/calendars/abc/def/event.ics","event":["vcalendar",[],[]]}}
                """)
        .when()
            .post()
        .then()
            .statusCode(HttpStatus.SC_ACCEPTED);

        GetResponse message = awaitMessage();
        assertThat(new String(message.getBody(), StandardCharsets.UTF_8))
            .isEqualTo("""
                {"eventPath":"/calendars/abc/def/event.ics","event":["vcalendar",[],[]]}""");
        assertThat(message.getEnvelope().getExchange()).isEqualTo(EXCHANGE);
        assertThat(message.getEnvelope().getRoutingKey()).isEmpty();
    }

    @Test
    void shouldPublishEveryLineInTheOrderOfTheBody() throws Exception {
        given()
            .body("""
                {"exchange":"test:amqp-publish-api","body":{"n":1}}
                {"exchange":"test:amqp-publish-api","body":{"n":2}}
                {"exchange":"test:amqp-publish-api","body":{"n":3}}
                """)
        .when()
            .post()
        .then()
            .statusCode(HttpStatus.SC_ACCEPTED);

        assertThat(new String(awaitMessage().getBody(), StandardCharsets.UTF_8)).isEqualTo("{\"n\":1}");
        assertThat(new String(awaitMessage().getBody(), StandardCharsets.UTF_8)).isEqualTo("{\"n\":2}");
        assertThat(new String(awaitMessage().getBody(), StandardCharsets.UTF_8)).isEqualTo("{\"n\":3}");
    }

    @Test
    void shouldPublishTheBodyAsWrittenInTheLine() throws Exception {
        given()
            .body("""
                {"routingKey":"","body":{ "summary" : "Réunion \\u00e9t\\u00e9" , "attendees":[1, 2] },"exchange":"test:amqp-publish-api"}
                """)
        .when()
            .post()
        .then()
            .statusCode(HttpStatus.SC_ACCEPTED);

        assertThat(new String(awaitMessage().getBody(), StandardCharsets.UTF_8))
            .isEqualTo("""
                { "summary" : "Réunion \\u00e9t\\u00e9" , "attendees":[1, 2] }""");
    }

    @Test
    void shouldAcceptALastLineWithoutLineBreak() throws Exception {
        given()
            .body("{\"exchange\":\"test:amqp-publish-api\",\"body\":{\"last\":true}}")
        .when()
            .post()
        .then()
            .statusCode(HttpStatus.SC_ACCEPTED);

        assertThat(new String(awaitMessage().getBody(), StandardCharsets.UTF_8)).isEqualTo("{\"last\":true}");
    }

    @Test
    void shouldPublishWithTheGivenRoutingKey() throws Exception {
        given()
            .body("""
                {"exchange":"test:amqp-publish-api","routingKey":"some-key","body":{}}
                """)
        .when()
            .post()
        .then()
            .statusCode(HttpStatus.SC_ACCEPTED);

        assertThat(awaitMessage().getEnvelope().getRoutingKey()).isEqualTo("some-key");
    }

    @Test
    void unknownExchangeShouldNotPreventLaterPublishes() throws Exception {
        for (int i = 0; i < 5; i++) {
            given()
                .body("""
                    {"exchange":"unknown:exchange","body":{}}
                    """)
            .when()
                .post()
            .then()
                .statusCode(HttpStatus.SC_ACCEPTED);
        }

        given()
            .body("""
                {"exchange":"test:amqp-publish-api","body":{"after":"unknown"}}
                """)
        .when()
            .post()
        .then()
            .statusCode(HttpStatus.SC_ACCEPTED);

        assertThat(new String(awaitMessage().getBody(), StandardCharsets.UTF_8)).isEqualTo("{\"after\":\"unknown\"}");
    }

    @Test
    void shouldAcceptEveryConfiguredSecret() throws Exception {
        given()
            .header("Authorization", "Bearer " + SECRET_2)
            .body("""
                {"exchange":"test:amqp-publish-api","body":{}}
                """)
        .when()
            .post()
        .then()
            .statusCode(HttpStatus.SC_ACCEPTED);

        assertThat(new String(awaitMessage().getBody(), StandardCharsets.UTF_8)).isEqualTo("{}");
    }

    @Test
    void shouldRejectRequestsWithoutToken() {
        given()
            .header("Authorization", "")
            .body("""
                {"exchange":"test:amqp-publish-api","body":{}}
                """)
        .when()
            .post()
        .then()
            .statusCode(HttpStatus.SC_UNAUTHORIZED)
            .header("WWW-Authenticate", equalTo("Bearer"));
    }

    @Test
    void shouldRejectUnknownToken() {
        given()
            .header("Authorization", "Bearer unknown")
            .body("""
                {"exchange":"test:amqp-publish-api","body":{}}
                """)
        .when()
            .post()
        .then()
            .statusCode(HttpStatus.SC_UNAUTHORIZED);
    }

    @Test
    void shouldAuthenticateBeforeRouting() {
        given()
            .header("Authorization", "Bearer unknown")
            .basePath("/other")
        .when()
            .post()
        .then()
            .statusCode(HttpStatus.SC_UNAUTHORIZED);
    }

    @Test
    void shouldReturnNotFoundOnOtherPaths() {
        given()
            .basePath("/other")
            .body("""
                {"exchange":"test:amqp-publish-api","body":{}}
                """)
        .when()
            .post()
        .then()
            .statusCode(HttpStatus.SC_NOT_FOUND);
    }

    @Test
    void shouldReturnNotFoundOnOtherMethods() {
        given()
        .when()
            .get()
        .then()
            .statusCode(HttpStatus.SC_NOT_FOUND);
    }

    @Test
    void shouldPublishTheValidLinesAndNameTheInvalidOnes() throws Exception {
        String response = given()
            .body("""
                {"exchange":"test:amqp-publish-api","body":{"n":1}}
                {"body":{"n":"no exchange"}}
                {"exchange":"test:amqp-publish-api","body":"not an object"}

                [1]
                {"exchange":"test:amqp-publish-api","body":{"n":2}}
                """)
        .when()
            .post()
        .then()
            .statusCode(HttpStatus.SC_BAD_REQUEST)
            .extract()
            .body()
            .asString();

        assertThatJson(response).isEqualTo("""
            {
              "error": {
                "code": 400,
                "type": "BadRequest",
                "message": "Bad request",
                "details": "3 lines were not published, the others were: line 2: 'exchange' is required; line 3: 'body' must be a JSON object; line 5: not a JSON object"
              }
            }""");
        assertThat(new String(awaitMessage().getBody(), StandardCharsets.UTF_8)).isEqualTo("{\"n\":1}");
        assertThat(new String(awaitMessage().getBody(), StandardCharsets.UTF_8)).isEqualTo("{\"n\":2}");
    }

    @Test
    void shouldNotPublishOnTheExchangesThatAreNotAllowed() throws Exception {
        String response = given()
            .body("""
                {"exchange":"test:amqp-publish-api","body":{"n":1}}
                {"exchange":"test:not-allowed","body":{"n":"not allowed"}}
                {"exchange":"test:amqp-publish-api","body":{"n":2}}
                """)
        .when()
            .post()
        .then()
            .statusCode(HttpStatus.SC_BAD_REQUEST)
            .extract()
            .body()
            .asString();

        assertThatJson(response).isEqualTo("""
            {
              "error": {
                "code": 400,
                "type": "BadRequest",
                "message": "Bad request",
                "details": "1 line was not published, the others were: line 2: exchange 'test:not-allowed' is not allowed"
              }
            }""");
        // The queue is bound to both exchanges and the lines are published in order: n 2 comes right after n 1
        assertThat(new String(awaitMessage().getBody(), StandardCharsets.UTF_8)).isEqualTo("{\"n\":1}");
        assertThat(new String(awaitMessage().getBody(), StandardCharsets.UTF_8)).isEqualTo("{\"n\":2}");
    }

    @Test
    void shouldRejectABodyWithoutMessage() {
        String response = given()
            .body("\n\n")
        .when()
            .post()
        .then()
            .statusCode(HttpStatus.SC_BAD_REQUEST)
            .extract()
            .body()
            .asString();

        assertThatJson(response).isEqualTo("""
            {
              "error": {
                "code": 400,
                "type": "BadRequest",
                "message": "Bad request",
                "details": "The body must hold at least one message"
              }
            }""");
    }

    @Test
    void shouldRejectALineAboveTenMebibytes() {
        String response = given()
            .body("{\"exchange\":\"test:amqp-publish-api\",\"body\":{\"big\":\"" + "x".repeat(10 * 1024 * 1024) + "\"}}\n")
        .when()
            .post()
        .then()
            .statusCode(HttpStatus.SC_REQUEST_TOO_LONG)
            .extract()
            .body()
            .asString();

        assertThatJson(response).isEqualTo("""
            {
              "error": {
                "code": 413,
                "type": "PayloadTooLarge",
                "message": "Request Entity Too Large",
                "details": "A line must not exceed 10485760 bytes"
              }
            }""");
    }

    private GetResponse awaitMessage() {
        return AWAIT.until(() -> {
            try (Connection connection = rabbitMQExtension.getRabbitMQ().connectionFactory().newConnection();
                 Channel channel = connection.createChannel()) {
                return channel.basicGet(TEST_QUEUE, true);
            }
        }, Objects::nonNull);
    }
}
