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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Optional;

import jakarta.inject.Inject;

import org.apache.james.core.Username;
import org.apache.james.jmap.exceptions.UnauthorizedException;
import org.apache.james.jmap.http.AuthenticationChallenge;
import org.apache.james.jmap.http.AuthenticationScheme;
import org.apache.james.jmap.http.AuthenticationStrategy;
import org.apache.james.mailbox.MailboxSession;
import org.apache.james.user.api.UsersRepository;
import org.apache.james.util.ReactorUtils;

import com.google.common.collect.ImmutableMap;
import com.linagora.calendar.dav.DavConfiguration;
import com.linagora.calendar.restapi.auth.BasicAuthenticationStrategy.RawCredentials;
import com.linagora.calendar.storage.SimpleSessionProvider;

import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import reactor.netty.http.server.HttpServerRequest;

/**
 * Accepts the Basic credentials the side service uses to impersonate a user on Sabre:
 * {@code <dav.admin.user>&<user>:<dav.admin.password>}. Sabre forwards them unchanged
 * when it calls the side service back on behalf of that user (binary attachment offload).
 */
public class DavImpersonationAuthenticationStrategy implements AuthenticationStrategy {
    private static final char IMPERSONATION_SEPARATOR = '&';

    private record ImpersonationRequest(String adminUsername, String impersonatedUser, String password) {
        static Optional<ImpersonationRequest> from(RawCredentials credentials) {
            int separatorIndex = credentials.login().indexOf(IMPERSONATION_SEPARATOR);
            if (separatorIndex < 0) {
                return Optional.empty();
            }
            return Optional.of(new ImpersonationRequest(
                credentials.login().substring(0, separatorIndex),
                credentials.login().substring(separatorIndex + 1),
                credentials.password()));
        }
    }

    private final DavConfiguration davConfiguration;
    private final UsersRepository usersRepository;
    private final SimpleSessionProvider sessionProvider;

    @Inject
    public DavImpersonationAuthenticationStrategy(DavConfiguration davConfiguration, UsersRepository usersRepository,
                                                  SimpleSessionProvider sessionProvider) {
        this.davConfiguration = davConfiguration;
        this.usersRepository = usersRepository;
        this.sessionProvider = sessionProvider;
    }

    @Override
    public Mono<MailboxSession> createMailboxSession(HttpServerRequest httpRequest) {
        return Mono.fromCallable(() -> authHeaders(httpRequest))
            .map(BasicAuthenticationStrategy::parseRawCredentials)
            .handle(ReactorUtils.publishIfPresent())
            .map(ImpersonationRequest::from)
            .handle(ReactorUtils.publishIfPresent())
            .filter(this::targetsDavAdmin)
            .flatMap(this::authenticate)
            .map(sessionProvider::createSession);
    }

    private boolean targetsDavAdmin(ImpersonationRequest request) {
        return request.adminUsername().equals(davConfiguration.adminCredential().getUserName());
    }

    private Mono<Username> authenticate(ImpersonationRequest request) {
        if (!hasDavAdminPassword(request)) {
            return Mono.error(new UnauthorizedException("Wrong credentials provided"));
        }
        return Mono.fromCallable(() -> Username.of(request.impersonatedUser()))
            .onErrorMap(IllegalArgumentException.class, e -> new UnauthorizedException("Invalid impersonated user"))
            .filterWhen(this::exists)
            .switchIfEmpty(Mono.error(() -> new UnauthorizedException("Impersonated user does not exist")));
    }

    private boolean hasDavAdminPassword(ImpersonationRequest request) {
        return MessageDigest.isEqual(
            request.password().getBytes(StandardCharsets.UTF_8),
            davConfiguration.adminCredential().getPassword().getBytes(StandardCharsets.UTF_8));
    }

    private Mono<Boolean> exists(Username username) {
        return Mono.fromCallable(() -> usersRepository.contains(username))
            .subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public AuthenticationChallenge correspondingChallenge() {
        return AuthenticationChallenge.of(AuthenticationScheme.of("Basic"), ImmutableMap.of("realm", "simple"));
    }
}
