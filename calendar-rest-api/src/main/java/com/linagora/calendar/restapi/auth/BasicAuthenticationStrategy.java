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
import java.util.Base64;
import java.util.Optional;

import jakarta.inject.Inject;

import org.apache.james.core.Username;
import org.apache.james.jmap.exceptions.UnauthorizedException;
import org.apache.james.jmap.http.AuthenticationChallenge;
import org.apache.james.jmap.http.AuthenticationScheme;
import org.apache.james.jmap.http.AuthenticationStrategy;
import org.apache.james.mailbox.MailboxSession;
import org.apache.james.metrics.api.MetricFactory;
import org.apache.james.user.api.UsersRepository;
import org.apache.james.util.ReactorUtils;

import com.google.common.base.CharMatcher;
import com.google.common.base.Preconditions;
import com.google.common.collect.ImmutableMap;
import com.linagora.calendar.restapi.RestApiConfiguration;
import com.linagora.calendar.storage.SimpleSessionProvider;

import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import reactor.netty.http.server.HttpServerRequest;

// Duplicated not to depend on JMAP RFC-8620 module of James
public class BasicAuthenticationStrategy implements AuthenticationStrategy {
    public record UserCredentials(Username username, String password) {

    }

    private static final CharMatcher CHAR_MATCHER = CharMatcher.inRange('a', 'z')
        .or(CharMatcher.inRange('0', '9'))
        .or(CharMatcher.inRange('A', 'Z'))
        .or(CharMatcher.is('+'))
        .or(CharMatcher.is('/'))
        .or(CharMatcher.is('='));

    record RawCredentials(String login, String password) {

    }

    static Optional<RawCredentials> parseRawCredentials(String authHeader) {
        if (authHeader.startsWith("Basic ")) {
            String base64 = authHeader.substring(6);
            Preconditions.checkArgument(CHAR_MATCHER.matchesAllOf(base64), "Invalid char in basic auth string");
            String decoded = new String(Base64.getDecoder().decode(base64), StandardCharsets.UTF_8);
            Preconditions.checkArgument(decoded.contains(":"), "Invalid decoded basic auth token: it must contain ':'");
            int partSeparatorIndex = decoded.indexOf(':');
            return Optional.of(new RawCredentials(decoded.substring(0, partSeparatorIndex), decoded.substring(partSeparatorIndex + 1)));
        }
        return Optional.empty();
    }

    private static Optional<UserCredentials> parseUserCredentials(String authHeader) {
        return parseRawCredentials(authHeader)
            .map(credentials -> new UserCredentials(parseUsername(credentials.login()), credentials.password()));
    }

    private static Username parseUsername(String login) {
        try {
            return Username.of(login);
        } catch (IllegalArgumentException e) {
            // The message of the cause quotes the login, chosen by anyone and written to the log
            throw new UnauthorizedException("Invalid username in basic auth credentials");
        }
    }

    private final RestApiConfiguration restApiConfiguration;
    private final UsersRepository usersRepository;
    private final SimpleSessionProvider sessionProvider;
    private final MetricFactory metricFactory;

    @Inject
    public BasicAuthenticationStrategy(RestApiConfiguration restApiConfiguration, UsersRepository usersRepository, SimpleSessionProvider sessionProvider, MetricFactory metricFactory) {
        this.restApiConfiguration = restApiConfiguration;
        this.usersRepository = usersRepository;
        this.sessionProvider = sessionProvider;
        this.metricFactory = metricFactory;
    }

    @Override
    public Mono<MailboxSession> createMailboxSession(HttpServerRequest httpRequest) {
        return Mono.fromCallable(() -> authHeaders(httpRequest))
            .map(BasicAuthenticationStrategy::parseUserCredentials)
            .handle(ReactorUtils.publishIfPresent())
            .flatMap(this::authenticate)
            .map(sessionProvider::createSession);
    }

    private Mono<Username> authenticate(UserCredentials creds) {
        if (creds.username.asString().equals(restApiConfiguration.getAdminUsername())
            && creds.password.equals(restApiConfiguration.getAdminPassword())) {
            return Mono.just(Username.of(restApiConfiguration.getAdminUsername()));
        }
        if (restApiConfiguration.basicAuthEnabled()) {
            return Mono.from(metricFactory.decoratePublisherWithTimerMetric("basic-auth",
                Mono.fromCallable(() -> usersRepository.test(creds.username(), creds.password())
                        .orElseThrow(() -> new UnauthorizedException("Wrong credentials provided")))
                    .subscribeOn(Schedulers.boundedElastic())));
        }
        return Mono.empty();
    }

    @Override
    public AuthenticationChallenge correspondingChallenge() {
        return AuthenticationChallenge.of(AuthenticationScheme.of("Basic"), ImmutableMap.of("realm", "simple"));
    }
}
