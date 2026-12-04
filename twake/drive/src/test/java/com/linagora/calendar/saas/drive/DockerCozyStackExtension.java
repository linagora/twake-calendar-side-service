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

package com.linagora.calendar.saas.drive;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.apache.james.core.Username;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.linagora.calendar.saas.drive.configuration.TDriveConfiguration;
import com.linagora.calendar.saas.drive.configuration.TDriveConfiguration.InstanceResolver;
import com.linagora.calendar.saas.drive.tdrive.LocalPartTDriveInstanceResolver;
import com.linagora.calendar.saas.drive.tdrive.TDriveAttachmentStore;

import reactor.core.publisher.Mono;
import reactor.netty.DisposableServer;
import reactor.netty.http.client.HttpClient;
import reactor.netty.http.server.HttpServer;

/**
 * A real Drive backend with a fresh Alice instance for every test.
 * Only the external Cloudery token broker is replaced; its token is issued by cozy-stack.
 * Containers belong to this extension, so separate test classes do not share mutable state.
 */
public class DockerCozyStackExtension implements BeforeAllCallback, BeforeEachCallback, AfterEachCallback, AfterAllCallback {
    public static final Username ALICE = Username.of("alice@cozy.localhost");
    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public record SharedFile(String id, String name, String contentType, byte[] content, List<String> verbs) {
    }

    private final Network network = Network.newNetwork();
    private final GenericContainer<?> couchdb = new GenericContainer<>(DockerImageName.parse("couchdb:3.5.2"))
        .withNetwork(network)
        .withNetworkAliases("couchdb")
        .withEnv("COUCHDB_USER", "admin")
        .withEnv("COUCHDB_PASSWORD", "password")
        .withExposedPorts(5984)
        .waitingFor(Wait.forHttp("/_up").forPort(5984).forStatusCode(200));
    private final GenericContainer<?> stack = new GenericContainer<>(DockerImageName.parse(
        "cozy/cozy-stack@sha256:b1c463121ab4da3dad4608e2e7195e89235defb504229b029cff61478b768d11"))
        .withNetwork(network)
        .dependsOn(couchdb)
        .withEnv("COZY_ADMIN_PASSPHRASE", "cozy")
        .withEnv("COZY_COUCHDB_URL", "http://admin:password@couchdb:5984/")
        .withEnv("COZY_FS_URL", "file:///var/lib/cozy/storage")
        .withEnv("COZY_HOST", "0.0.0.0")
        .withEnv("COZY_PORT", "8080")
        .withEnv("COZY_ADMIN_HOST", "127.0.0.1")
        .withEnv("COZY_SUBDOMAINS", "flat")
        .withCommand("cozy-stack", "serve")
        .withExposedPorts(8080)
        .waitingFor(Wait.forHttp("/version").forPort(8080).forStatusCode(200));

    private URI endpoint;
    private String filesToken;
    private DisposableServer broker;

    @Override
    public void beforeAll(ExtensionContext context) {
        try {
            stack.start();
            // The instance must match the Host header sent to the mapped Docker endpoint.
            endpoint = URI.create("http://" + stack.getHost() + ":" + stack.getMappedPort(8080));
            broker = HttpServer.create().host("127.0.0.1").port(0)
                .route(routes -> routes.post("/instances/alice.cozy.localhost/token", (request, response) -> {
                    assertThat(request.requestHeaders().get("Authorization")).isEqualTo("Bearer issuer-secret");
                    return response.header("Content-Type", "application/json")
                        .sendString(Mono.just("{\"token\":\"" + filesToken + "\"}"));
                })).bindNow();
        } catch (RuntimeException | Error error) {
            afterAll(context);
            throw error;
        }
    }

    @Override
    public void beforeEach(ExtensionContext context) throws Exception {
        cli("instances", "add", endpoint.getAuthority(), "--passphrase", "alice1234", "--email", ALICE.asString());
        filesToken = cli("instances", "token-cli", endpoint.getAuthority(), "io.cozy.files", "io.cozy.permissions").strip();
    }

    @Override
    public void afterEach(ExtensionContext context) throws Exception {
        try {
            cli("instances", "destroy", endpoint.getAuthority(), "--force");
        } finally {
            filesToken = null;
        }
    }

    @Override
    public void afterAll(ExtensionContext context) {
        try {
            if (broker != null) {
                broker.disposeNow();
            }
        } finally {
            try {
                stack.stop();
            } finally {
                try {
                    couchdb.stop();
                } finally {
                    network.close();
                }
            }
        }
    }

    public TDriveConfiguration configuration() {
        return new TDriveConfiguration(true, Optional.of("cozy.localhost"),
            "http://127.0.0.1:" + broker.port() + "/instances/{fqdn}/token", "issuer-secret",
            "Calendar attachments", "https://alice-drive.cozy.localhost/public?sharecode={sharecode}#/",
            TIMEOUT, false, Optional.empty(), InstanceResolver.LOCAL_PART);
    }

    public TDriveAttachmentStore attachmentStore() {
        TDriveConfiguration configuration = configuration();
        return new TDriveAttachmentStore(configuration,
            new LocalPartTDriveInstanceResolver(configuration.localPartDomain()), ignored -> endpoint);
    }

    private String cli(String... arguments) throws Exception {
        String[] command = new String[arguments.length + 5];
        System.arraycopy(new String[] {"env", "COZY_ADMIN_PASSWORD=cozy", "cozy-stack", "--admin-port", "6060"}, 0, command, 0, 5);
        System.arraycopy(arguments, 0, command, 5, arguments.length);
        var result = stack.execInContainer(command);
        assertThat(result.getExitCode()).as(result.getStderr()).isZero();
        return result.getStdout();
    }

    /** Reads using only the public sharecode, never the instance owner's token. */
    public SharedFile readSharedFile(URI publicUri) throws Exception {
        String code = sharecode(publicUri);
        JsonNode permission = MAPPER.readTree(get("/permissions/self", code));
        JsonNode rule = permission.path("data").path("attributes").path("permissions").path("files");
        String fileId = rule.path("values").get(0).asText();
        JsonNode attributes = MAPPER.readTree(get("/files/" + fileId, code)).path("data").path("attributes");
        return new SharedFile(fileId, attributes.path("name").asText(), attributes.path("mime").asText(),
            get("/files/download/" + fileId, code), List.of(MAPPER.convertValue(rule.path("verbs"), String[].class)));
    }

    public int deleteSharedFile(URI publicUri, String fileId) {
        return HttpClient.create().headers(headers -> headers.set("Authorization", "Bearer " + sharecode(publicUri)))
            .delete().uri(endpoint + "/files/" + fileId)
            .responseSingle((response, body) -> body.thenReturn(response.status().code()))
            .block(TIMEOUT);
    }

    private static String sharecode(URI publicUri) {
        return URLDecoder.decode(publicUri.getRawQuery().substring("sharecode=".length()), StandardCharsets.UTF_8);
    }

    private byte[] get(String path, String token) {
        return HttpClient.create().headers(headers -> headers.set("Authorization", "Bearer " + token))
            .get().uri(endpoint + path)
            .responseSingle((response, body) -> {
                assertThat(response.status().code()).isEqualTo(200);
                return body.asByteArray().defaultIfEmpty(new byte[0]);
            }).block(TIMEOUT);
    }
}
