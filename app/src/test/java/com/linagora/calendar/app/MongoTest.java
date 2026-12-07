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
import static net.javacrumbs.jsonunit.assertj.JsonAssertions.assertThatJson;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;

import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;

import org.apache.james.core.Domain;
import org.apache.james.core.Username;
import org.apache.james.jwt.introspection.IntrospectionEndpoint;
import org.apache.james.util.Port;
import org.apache.james.utils.WebAdminGuiceProbe;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockserver.integration.ClientAndServer;
import org.mockserver.model.HttpRequest;
import org.mockserver.model.HttpResponse;

import com.google.inject.name.Names;
import com.linagora.calendar.app.modules.CalendarDataProbe;
import com.linagora.calendar.dav.DavModuleTestHelper;
import com.linagora.calendar.dav.SabreDavExtension;
import com.linagora.calendar.restapi.RestApiServerProbe;
import com.linagora.calendar.storage.OpenPaaSId;

import io.restassured.RestAssured;
import io.restassured.builder.RequestSpecBuilder;
import io.restassured.http.ContentType;

class MongoTest {
    public static final Domain DOMAIN = Domain.of("linagora.com");
    public static final String PASSWORD = "secret";
    public static final Username USERNAME = Username.of("btellier@linagora.com");
    private static final String USERINFO_TOKEN_URI_PATH = "/token/introspect";
    private static final String INTROSPECT_TOKEN_URI_PATH = "/oauth2/introspect";

    private static ClientAndServer mockServer = ClientAndServer.startClientAndServer(0);

    private static URL getUserInfoTokenEndpoint() {
        try {
            return new URI(String.format("http://127.0.0.1:%s%s", mockServer.getLocalPort(), USERINFO_TOKEN_URI_PATH)).toURL();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static IntrospectionEndpoint getIntrospectionEndpoint() {
        try {
            return new IntrospectionEndpoint(new URI(String.format("http://127.0.0.1:%s%s", mockServer.getLocalPort(), INTROSPECT_TOKEN_URI_PATH)).toURL(), Optional.empty());
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private OpenPaaSId userId;

    @RegisterExtension
    static SabreDavExtension sabreDavExtension = SabreDavExtension.perClass();

    @RegisterExtension
    TwakeCalendarExtension twakeCalendarExtension = new TwakeCalendarExtension(TwakeCalendarConfiguration.builder()
        .configurationFromClasspath()
        .userChoice(TwakeCalendarConfiguration.UserChoice.MEMORY)
        .dbChoice(TwakeCalendarConfiguration.DbChoice.MONGODB),
        DavModuleTestHelper.FROM_SABRE_EXTENSION.apply(sabreDavExtension),
        binder -> binder.bind(URL.class).annotatedWith(Names.named("userInfo"))
            .toProvider(MongoTest::getUserInfoTokenEndpoint),
        binder -> binder.bind(IntrospectionEndpoint.class).toProvider(MongoTest::getIntrospectionEndpoint));

    @BeforeEach
    void setUp(TwakeCalendarGuiceServer server) {
        mockServer.reset();
        Port port = server.getProbe(WebAdminGuiceProbe.class).getWebAdminPort();

        RestAssured.requestSpecification =  new RequestSpecBuilder()
            .setContentType(ContentType.JSON)
            .setAccept(ContentType.JSON)
            .setConfig(newConfig().encoderConfig(encoderConfig().defaultContentCharset(StandardCharsets.UTF_8)))
            .setPort(port.getValue())
            .setBasePath("/")
            .build();

        userId = server.getProbe(CalendarDataProbe.class)
            .addUser(USERNAME, PASSWORD);
    }

    @Test
    void shouldSupportProfileAvatar(TwakeCalendarGuiceServer server) {
        targetRestAPI(server);

        given()
            .redirects().follow(false)
            .auth().preemptive().basic(USERNAME.asString(), PASSWORD)
        .when()
            .get("/api/users/" + userId.value() + "/profile/avatar")
        .then()
            .statusCode(302)
            .header("Location", "https://twcalendar.linagora.com/api/avatars?email=btellier@linagora.com");
    }

    @Test
    void oidcAuthenticationShouldBeForbiddenWhenTheDomainIsNotProvisioned(TwakeCalendarGuiceServer server) {
        targetRestAPI(server);
        mockOidcProvider("alice@not-provisioned.org");

        String body = given()
            .header("Authorization", "Bearer oidc_token_of_not_provisioned_domain")
        .when()
            .get("/api/themes/anything")
        .then()
            .statusCode(403)
            .extract()
            .body()
            .asString();

        assertThatJson(body).isEqualTo("""
            {
                "error": {
                    "code": 403,
                    "type": "DomainNotProvisioned",
                    "message": "Calendar is not enabled for your domain.",
                    "details": "Domain not-provisioned.org is not provisioned in Calendar"
                }
            }""");
    }

    @Test
    void oidcAuthenticationShouldProvisionUsersOfAProvisionedDomain(TwakeCalendarGuiceServer server) {
        targetRestAPI(server);
        mockOidcProvider("alice@linagora.com");

        given()
            .header("Authorization", "Bearer oidc_token_of_provisioned_domain")
        .when()
            .get("/api/themes/anything")
        .then()
            .statusCode(200);
    }

    @Test
    void ticketCreationShouldBeForbiddenWhenTheDomainIsNotProvisioned(TwakeCalendarGuiceServer server) {
        targetRestAPI(server);
        mockOidcProvider("alice@not-provisioned.org");

        String body = given()
            .header("Authorization", "Bearer ticket_oidc_token_of_not_provisioned_domain")
        .when()
            .post("/ws/ticket")
        .then()
            .statusCode(403)
            .extract()
            .body()
            .asString();

        assertThatJson(body).isEqualTo("""
            {
                "error": {
                    "code": 403,
                    "type": "DomainNotProvisioned",
                    "message": "Calendar is not enabled for your domain.",
                    "details": "Domain not-provisioned.org is not provisioned in Calendar"
                }
            }""");
    }

    @Test
    void ticketCreationShouldNotProvisionTheDomain(TwakeCalendarGuiceServer server) {
        targetRestAPI(server);
        mockOidcProvider("alice@not-provisioned.org");

        given()
            .header("Authorization", "Bearer ticket_oidc_token_of_not_provisioned_domain_2")
        .when()
            .post("/ws/ticket")
        .then()
            .statusCode(403);

        given()
            .header("Authorization", "Bearer ticket_oidc_token_of_not_provisioned_domain_2")
        .when()
            .post("/ws/ticket")
        .then()
            .statusCode(403);
    }

    @Test
    void ticketCreationShouldSucceedForUsersOfAProvisionedDomain(TwakeCalendarGuiceServer server) {
        targetRestAPI(server);
        mockOidcProvider("alice@linagora.com");

        given()
            .header("Authorization", "Bearer ticket_oidc_token_of_provisioned_domain")
        .when()
            .post("/ws/ticket")
        .then()
            .statusCode(200)
            .body("username", equalTo("alice@linagora.com"));
    }

    @Test
    void webadminShouldExposeMongodbMetric(TwakeCalendarGuiceServer server) {
        String response = given(new RequestSpecBuilder()
            .setConfig(newConfig().encoderConfig(encoderConfig().defaultContentCharset(StandardCharsets.UTF_8)))
            .setPort(server.getProbe(WebAdminGuiceProbe.class).getWebAdminPort().getValue())
            .build())
        .when()
            .get("/metrics")
        .then()
            .statusCode(200)
            .extract()
            .body().asString();

        assertThat(response).contains("mongodb_command_");
    }

    @Test
    void shouldExposeWebAdminHealthcheck() {
        String body = given()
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
                      "componentName" : "Guice application lifecycle",
                      "escapedComponentName" : "Guice%20application%20lifecycle",
                      "status" : "healthy",
                      "cause" : null
                    }
                    """))
            .anySatisfy(node ->
                assertThatJson(node).isEqualTo("""
                    {
                      "componentName" : "MongoDB",
                      "escapedComponentName" : "MongoDB",
                      "status" : "healthy",
                      "cause" : null
                    }
                    """));
    }

    private static void mockOidcProvider(String email) {
        mockServer
            .when(HttpRequest.request().withPath(USERINFO_TOKEN_URI_PATH))
            .respond(HttpResponse.response().withStatusCode(200)
                .withHeader("Content-Type", "application/json")
                .withBody("""
                    {
                        "sub": "alice",
                        "email": "%s",
                        "sid": "alice-sid"
                    }""".formatted(email), StandardCharsets.UTF_8));
        mockServer
            .when(HttpRequest.request().withPath(INTROSPECT_TOKEN_URI_PATH))
            .respond(HttpResponse.response().withStatusCode(200)
                .withHeader("Content-Type", "application/json")
                .withBody("""
                    {
                        "exp": %d,
                        "active": true,
                        "aud": "tcalendar",
                        "sid": "alice-sid"
                    }""".formatted(Clock.systemUTC().instant().plus(Duration.ofHours(1)).getEpochSecond()), StandardCharsets.UTF_8));
    }

    private static void targetRestAPI(TwakeCalendarGuiceServer server) {
        RestAssured.requestSpecification =  new RequestSpecBuilder()
            .setContentType(ContentType.JSON)
            .setAccept(ContentType.JSON)
            .setConfig(newConfig().encoderConfig(encoderConfig().defaultContentCharset(StandardCharsets.UTF_8)))
            .setPort(server.getProbe(RestApiServerProbe.class).getPort().getValue())
            .setBasePath("/")
            .build();
    }
}
