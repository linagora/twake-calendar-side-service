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
        // When a line is posted
        given()
            .body("""
                {"exchange":"test:amqp-publish-api","body":{"eventPath":"/calendars/abc/def/event.ics","event":["vcalendar",[],[]]}}
                """)
        .when()
            .post()
        // Then it is accepted and its body is published to its exchange, with an empty routing key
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
        // When three lines are posted
        given()
            .body("""
                {"exchange":"test:amqp-publish-api","body":{"n":1}}
                {"exchange":"test:amqp-publish-api","body":{"n":2}}
                {"exchange":"test:amqp-publish-api","body":{"n":3}}
                """)
        .when()
            .post()
        // Then they are accepted and published in the order of the body
        .then()
            .statusCode(HttpStatus.SC_ACCEPTED);

        assertThat(new String(awaitMessage().getBody(), StandardCharsets.UTF_8)).isEqualTo("{\"n\":1}");
        assertThat(new String(awaitMessage().getBody(), StandardCharsets.UTF_8)).isEqualTo("{\"n\":2}");
        assertThat(new String(awaitMessage().getBody(), StandardCharsets.UTF_8)).isEqualTo("{\"n\":3}");
    }

    @Test
    void shouldPublishTheBodyAsWrittenInTheLine() throws Exception {
        // When a line whose body has spaces and escaped characters is posted
        given()
            .body("""
                {"routingKey":"","body":{ "summary" : "Réunion \\u00e9t\\u00e9" , "attendees":[1, 2] },"exchange":"test:amqp-publish-api"}
                """)
        .when()
            .post()
        // Then the body is published with the very bytes it has in the line
        .then()
            .statusCode(HttpStatus.SC_ACCEPTED);

        assertThat(new String(awaitMessage().getBody(), StandardCharsets.UTF_8))
            .isEqualTo("""
                { "summary" : "Réunion \\u00e9t\\u00e9" , "attendees":[1, 2] }""");
    }

    @Test
    void shouldAcceptALastLineWithoutLineBreak() throws Exception {
        // When the last line has no line break
        given()
            .body("{\"exchange\":\"test:amqp-publish-api\",\"body\":{\"last\":true}}")
        .when()
            .post()
        // Then it is published nevertheless
        .then()
            .statusCode(HttpStatus.SC_ACCEPTED);

        assertThat(new String(awaitMessage().getBody(), StandardCharsets.UTF_8)).isEqualTo("{\"last\":true}");
    }

    @Test
    void shouldPublishWithTheGivenRoutingKey() throws Exception {
        // When a line names a routing key
        given()
            .body("""
                {"exchange":"test:amqp-publish-api","routingKey":"some-key","body":{}}
                """)
        .when()
            .post()
        // Then the message is published with it
        .then()
            .statusCode(HttpStatus.SC_ACCEPTED);

        assertThat(awaitMessage().getEnvelope().getRoutingKey()).isEqualTo("some-key");
    }

    @Test
    void aChannelClosedByRabbitMQShouldNotBreakLaterRequests() throws Exception {
        // Given requests published to 'unknown:exchange', allowed by the configuration but not declared on RabbitMQ,
        // which closes their channel after the answer; several of them, to close several channels of the pool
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

        // When a message is posted to an existing exchange
        given()
            .body("""
                {"exchange":"test:amqp-publish-api","body":{"after":"unknown"}}
                """)
        .when()
            .post()
        // Then it is published, the closed channels not being reused
        .then()
            .statusCode(HttpStatus.SC_ACCEPTED);

        assertThat(new String(awaitMessage().getBody(), StandardCharsets.UTF_8)).isEqualTo("{\"after\":\"unknown\"}");
    }

    @Test
    void shouldAcceptEveryConfiguredSecret() throws Exception {
        // When a request carries the second configured secret
        given()
            .header("Authorization", "Bearer " + SECRET_2)
            .body("""
                {"exchange":"test:amqp-publish-api","body":{}}
                """)
        .when()
            .post()
        // Then it is accepted and published
        .then()
            .statusCode(HttpStatus.SC_ACCEPTED);

        assertThat(new String(awaitMessage().getBody(), StandardCharsets.UTF_8)).isEqualTo("{}");
    }

    @Test
    void shouldRejectRequestsWithoutToken() {
        // When a request carries no token
        given()
            .header("Authorization", "")
            .body("""
                {"exchange":"test:amqp-publish-api","body":{}}
                """)
        .when()
            .post()
        // Then it is rejected and the Bearer scheme is announced
        .then()
            .statusCode(HttpStatus.SC_UNAUTHORIZED)
            .header("WWW-Authenticate", equalTo("Bearer"));
    }

    @Test
    void shouldRejectUnknownToken() {
        // When a request carries an unknown token
        given()
            .header("Authorization", "Bearer unknown")
            .body("""
                {"exchange":"test:amqp-publish-api","body":{}}
                """)
        .when()
            .post()
        // Then it is rejected
        .then()
            .statusCode(HttpStatus.SC_UNAUTHORIZED);
    }

    @Test
    void shouldAuthenticateBeforeRouting() {
        // When an unknown route is requested with an unknown token
        given()
            .header("Authorization", "Bearer unknown")
            .basePath("/other")
        .when()
            .post()
        // Then the request is rejected as unauthorized rather than not found
        .then()
            .statusCode(HttpStatus.SC_UNAUTHORIZED);
    }

    @Test
    void shouldReturnNotFoundOnOtherPaths() {
        // When another path is requested
        given()
            .basePath("/other")
            .body("""
                {"exchange":"test:amqp-publish-api","body":{}}
                """)
        .when()
            .post()
        // Then it is not found
        .then()
            .statusCode(HttpStatus.SC_NOT_FOUND);
    }

    @Test
    void shouldReturnNotFoundOnOtherMethods() {
        // When the publish path is requested with GET
        given()
        .when()
            .get()
        // Then it is not found
        .then()
            .statusCode(HttpStatus.SC_NOT_FOUND);
    }

    @Test
    void shouldPublishTheValidLinesAndNameTheInvalidOnes() throws Exception {
        // When valid and invalid lines are posted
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
        // Then the invalid lines are named in a 400 and the valid ones are published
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
        // When a line names an exchange that is not allowed, between two allowed ones
        String response = given()
            .body("""
                {"exchange":"test:amqp-publish-api","body":{"n":1}}
                {"exchange":"test:not-allowed","body":{"n":"not allowed"}}
                {"exchange":"test:amqp-publish-api","body":{"n":2}}
                """)
        .when()
            .post()
        // Then that line is named in a 400 and only the allowed ones are published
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
        // When a body of blank lines is posted
        String response = given()
            .body("\n\n")
        .when()
            .post()
        // Then it is rejected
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
    void shouldRejectALineAboveTenMB() {
        // When a line above 10 MiB is posted
        String response = given()
            .body("{\"exchange\":\"test:amqp-publish-api\",\"body\":{\"big\":\"" + "x".repeat(10 * 1024 * 1024) + "\"}}\n")
        .when()
            .post()
        // Then it is rejected as too large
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
