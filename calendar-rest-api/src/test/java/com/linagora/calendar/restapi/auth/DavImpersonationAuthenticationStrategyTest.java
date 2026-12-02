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

package com.linagora.calendar.restapi.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;

import org.apache.http.auth.UsernamePasswordCredentials;
import org.apache.james.core.Username;
import org.apache.james.jmap.exceptions.UnauthorizedException;
import org.apache.james.mailbox.store.RandomMailboxSessionIdGenerator;
import org.apache.james.user.api.UsersRepository;
import org.apache.james.user.api.UsersRepositoryException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.linagora.calendar.dav.DavConfiguration;
import com.linagora.calendar.storage.SimpleSessionProvider;

import io.netty.handler.codec.http.DefaultHttpHeaders;
import reactor.netty.http.server.HttpServerRequest;

class DavImpersonationAuthenticationStrategyTest {
    private static final String DAV_ADMIN = "admin@open-paas.org";
    private static final String DAV_ADMIN_PASSWORD = "secret123";
    private static final Username BOB = Username.of("bob@domain.tld");

    private DavImpersonationAuthenticationStrategy testee;

    @BeforeEach
    void setUp() throws UsersRepositoryException {
        DavConfiguration davConfiguration = new DavConfiguration(new UsernamePasswordCredentials(DAV_ADMIN, DAV_ADMIN_PASSWORD),
            URI.create("http://localhost:8080"), Optional.empty(), Optional.empty(), Optional.empty());
        UsersRepository usersRepository = mock(UsersRepository.class);
        when(usersRepository.contains(BOB)).thenReturn(true);
        testee = new DavImpersonationAuthenticationStrategy(davConfiguration, usersRepository,
            new SimpleSessionProvider(new RandomMailboxSessionIdGenerator()));
    }

    @Test
    void shouldAuthenticateTheImpersonatedUser() {
        assertThat(testee.createMailboxSession(basic(DAV_ADMIN + "&" + BOB.asString(), DAV_ADMIN_PASSWORD)).block().getUser())
            .isEqualTo(BOB);
    }

    @Test
    void shouldRejectWrongDavAdminPassword() {
        assertThatThrownBy(() -> testee.createMailboxSession(basic(DAV_ADMIN + "&" + BOB.asString(), "wrong")).block())
            .isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void shouldRejectUnknownImpersonatedUser() {
        assertThatThrownBy(() -> testee.createMailboxSession(basic(DAV_ADMIN + "&alice@domain.tld", DAV_ADMIN_PASSWORD)).block())
            .isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void shouldRejectInvalidImpersonatedUser() {
        assertThatThrownBy(() -> testee.createMailboxSession(basic(DAV_ADMIN + "&a@b@c", DAV_ADMIN_PASSWORD)).block())
            .isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void shouldIgnoreOtherAdminLogins() {
        assertThat(testee.createMailboxSession(basic("other&" + BOB.asString(), DAV_ADMIN_PASSWORD)).blockOptional())
            .isEmpty();
    }

    @Test
    void shouldIgnoreRegularBasicCredentials() {
        assertThat(testee.createMailboxSession(basic(BOB.asString(), "password")).blockOptional())
            .isEmpty();
    }

    @Test
    void shouldIgnoreBearerTokens() {
        assertThat(testee.createMailboxSession(requestWithAuthorization("Bearer token")).blockOptional())
            .isEmpty();
    }

    private static HttpServerRequest basic(String login, String password) {
        return requestWithAuthorization("Basic " + Base64.getEncoder()
            .encodeToString((login + ":" + password).getBytes(StandardCharsets.UTF_8)));
    }

    private static HttpServerRequest requestWithAuthorization(String authorization) {
        HttpServerRequest request = mock(HttpServerRequest.class);
        when(request.requestHeaders()).thenReturn(new DefaultHttpHeaders().add("Authorization", authorization));
        return request;
    }
}
