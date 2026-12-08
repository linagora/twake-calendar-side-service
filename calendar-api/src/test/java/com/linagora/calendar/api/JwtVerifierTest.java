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

package com.linagora.calendar.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.apache.commons.io.IOUtils;
import org.apache.james.jwt.JwtConfiguration;
import org.apache.james.metrics.tests.RecordingMetricFactory;
import org.apache.james.server.core.filesystem.FileSystemImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.google.common.io.BaseEncoding;

import io.jsonwebtoken.JwtException;

class JwtVerifierTest {

    private JwtVerifier testee;
    private JwtSigner jwtSigner;

    @BeforeEach
    void setUp() throws Exception {
        FileSystemImpl fileSystem = FileSystemImpl.forTesting();
        Path privateKeyPath = fileSystem.getFile("classpath://privatekey").toPath().toAbsolutePath();
        Path publicKeyPath = fileSystem.getFile("classpath://publickey").toPath().toAbsolutePath();
        String publicKey = IOUtils.toString(publicKeyPath.toUri(), StandardCharsets.UTF_8);

        jwtSigner = new JwtSigner.Factory(Clock.systemUTC(), Duration.ofHours(1), privateKeyPath, new RecordingMetricFactory())
            .instantiate();
        testee = JwtVerifier.create(new JwtConfiguration(List.of(publicKey)));
    }

    @Test
    void verifyShouldReturnTheClaimsOfASignedToken() {
        String jwt = jwtSigner.generate(Map.of("key", "value")).block();

        assertThat(testee.verify(jwt).get("key", String.class)).isEqualTo("value");
    }

    @Test
    void verifyShouldNotCopyAForgedTokenIntoTheMessage() {
        String forgedHeader = BaseEncoding.base64Url().omitPadding()
            .encode("x\r\nFAKE LOG LINE\u001B[31m".getBytes(StandardCharsets.UTF_8));
        String forgedToken = forgedHeader + ".e30.c2ln";

        assertThatThrownBy(() -> testee.verify(forgedToken))
            .isInstanceOf(JwtException.class)
            .hasMessage(JwtVerifier.INVALID_JWT_MESSAGE)
            .hasNoCause();
    }

    @Test
    void verifyShouldNotCopyATamperedTokenIntoTheMessage() {
        String jwt = jwtSigner.generate(Map.of("key", "value")).block();
        String tamperedToken = jwt.substring(0, jwt.length() - 4) + "AAAA";

        assertThatThrownBy(() -> testee.verify(tamperedToken))
            .isInstanceOf(JwtException.class)
            .hasMessage(JwtVerifier.INVALID_JWT_MESSAGE)
            .hasNoCause();
    }
}
