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

package com.linagora.calendar.dav;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockserver.model.HttpRequest.request;
import static org.mockserver.model.HttpResponse.response;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;

import org.apache.http.auth.UsernamePasswordCredentials;
import org.apache.james.core.Username;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockserver.integration.ClientAndServer;
import org.mockserver.model.Parameter;

import com.linagora.calendar.dav.SyncChangeLogClient.ChangeLogCleanup;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.TechnicalTokenService;

class SyncChangeLogClientTest {
    private static final Username USERNAME = Username.of("bob@linagora.com");
    private static final OpenPaaSId USER_ID = new OpenPaaSId("659387b9d486dc0046aeff21");
    private static final String IMPERSONATION = "Basic " + Base64.getEncoder()
        .encodeToString("admin&bob@linagora.com:secret".getBytes(StandardCharsets.UTF_8));
    private static final String ADMIN = "Basic " + Base64.getEncoder()
        .encodeToString("admin:secret".getBytes(StandardCharsets.UTF_8));
    private static final String BODY = """
        {"calendarChangesDeleted": 3, "addressBookChangesDeleted": 2}""";

    private ClientAndServer mockServer;
    private SyncChangeLogClient testee;

    @BeforeEach
    void setUp() throws Exception {
        mockServer = ClientAndServer.startClientAndServer(0);
        testee = new SyncChangeLogClient(new DavConfiguration(new UsernamePasswordCredentials("admin", "secret"),
                URI.create("http://localhost:" + mockServer.getLocalPort()), Optional.empty(), Optional.empty(), Optional.empty()),
            new TechnicalTokenService.Impl("technicalTokenSecret", Duration.ofSeconds(120)));
    }

    @AfterEach
    void tearDown() {
        mockServer.stop();
    }

    @Test
    void pruneShouldCallSabreWithTheAdminCredentials() {
        mockServer.when(request().withMethod("POST")
                .withPath("/changelogs")
                .withQueryStringParameter(Parameter.param("action", "prune"))
                .withHeader("Authorization", ADMIN))
            .respond(response().withStatusCode(200).withBody(BODY));

        assertThat(testee.prune().block())
            .isEqualTo(new ChangeLogCleanup(3, 2));
    }

    @Test
    void clearShouldCallSabreImpersonatingTheUser() {
        mockServer.when(request().withMethod("DELETE")
                .withPath("/changelogs/" + USER_ID.value())
                .withHeader("Authorization", IMPERSONATION))
            .respond(response().withStatusCode(200).withBody(BODY));

        assertThat(testee.clear(USERNAME, USER_ID).block())
            .isEqualTo(new ChangeLogCleanup(3, 2));
    }

    @Test
    void pruneShouldFailUponUnexpectedStatus() {
        mockServer.when(request().withPath("/changelogs"))
            .respond(response().withStatusCode(401));

        assertThatThrownBy(() -> testee.prune().block())
            .isInstanceOf(DavResponseException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{}", "[]", "{\"calendarChangesDeleted\": 3}", "{\"calendarChangesDeleted\": \"3\", \"addressBookChangesDeleted\": 2}"})
    void pruneShouldFailUponAnUnexpectedBody(String body) {
        mockServer.when(request().withPath("/changelogs"))
            .respond(response().withStatusCode(200).withBody(body));

        assertThatThrownBy(() -> testee.prune().block())
            .isInstanceOf(DavClientException.class);
    }

    @Test
    void clearShouldFailUponNotFound() {
        // An esn-sabre version without the route: the cleanup must not be reported as done
        mockServer.when(request().withPath("/changelogs/" + USER_ID.value()))
            .respond(response().withStatusCode(404));

        assertThatThrownBy(() -> testee.clear(USERNAME, USER_ID).block())
            .isInstanceOf(DavResponseException.class);
    }
}
