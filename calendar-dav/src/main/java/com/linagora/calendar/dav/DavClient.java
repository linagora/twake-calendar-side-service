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

import java.time.Duration;

import javax.net.ssl.SSLException;

import org.apache.http.auth.UsernamePasswordCredentials;
import org.apache.james.core.Username;

import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.TechnicalTokenService;

import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.ssl.SslContext;
import io.netty.handler.ssl.SslContextBuilder;
import io.netty.handler.ssl.util.InsecureTrustManagerFactory;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;
import reactor.netty.resources.ConnectionProvider;

public abstract class DavClient {
    protected static final Duration DEFAULT_RESPONSE_TIMEOUT = Duration.ofSeconds(10);
    protected static final String TWAKE_CALENDAR_TOKEN_HEADER_NAME = "TwakeCalendarToken";
    private static final String USER_AGENT = "twake-calendar-side-service " + HttpClient.USER_AGENT;

    protected final HttpClient client;
    protected final DavConfiguration config;
    protected final TechnicalTokenService technicalTokenService;

    protected DavClient(DavConfiguration config, TechnicalTokenService technicalTokenService) throws SSLException {
        this(config, technicalTokenService, USER_AGENT);
    }

    protected DavClient(DavConfiguration config, TechnicalTokenService technicalTokenService, String userAgent) throws SSLException {
        this.config = config;
        this.client = createHttpClient(config.trustAllSslCerts().orElse(false), userAgent);
        this.technicalTokenService = technicalTokenService;
    }

    protected HttpClient createHttpClient(boolean trustAllSslCerts, String userAgent) throws SSLException {
        return configure(config.connectionPool()
            .map(DavConnectionPoolConfiguration::asConnectionProvider)
            .map(HttpClient::create)
            .orElseGet(HttpClient::create), trustAllSslCerts, userAgent);
    }

    /**
     * Same as the default client, with connections of its own.
     */
    protected HttpClient createHttpClient(ConnectionProvider connectionProvider) throws SSLException {
        return configure(HttpClient.create(connectionProvider), config.trustAllSslCerts().orElse(false), USER_AGENT);
    }

    private HttpClient configure(HttpClient httpClient, boolean trustAllSslCerts, String userAgent) throws SSLException {
        HttpClient client = httpClient
            .baseUrl(config.baseUrl().toString())
            .responseTimeout(config.responseTimeout().orElse(DEFAULT_RESPONSE_TIMEOUT))
            .headers(headers -> headers.set(HttpHeaderNames.USER_AGENT, userAgent));
        if (trustAllSslCerts) {
            SslContext sslContext = SslContextBuilder.forClient().trustManager(InsecureTrustManagerFactory.INSTANCE).build();
            return client.secure(sslContextSpec -> sslContextSpec.sslContext(sslContext));
        }
        return client;
    }

    private String authenticationToken(String username) {
        return HttpUtils.createBasicAuthenticationToken(new UsernamePasswordCredentials(
            config.adminCredential().getUserName() + "&" + username,
            config.adminCredential().getPassword()));
    }

    protected HttpClient httpClientWithImpersonation(Username username) {
        return withImpersonation(client, username);
    }

    protected HttpClient withImpersonation(HttpClient httpClient, Username username) {
        return httpClient.headers(headers ->
            headers.add(HttpHeaderNames.AUTHORIZATION, authenticationToken(username.asString())));
    }

    /**
     * Authenticated with the admin credentials alone, without impersonating anybody: only the Sabre routes
     * reserved to the admin accept it.
     */
    protected HttpClient httpClientWithAdminCredentials() {
        return client.headers(headers -> headers.add(HttpHeaderNames.AUTHORIZATION,
            HttpUtils.createBasicAuthenticationToken(config.adminCredential())));
    }

    protected Mono<HttpClient> httpClientWithTechnicalToken(OpenPaaSId domainId) {
        return technicalTokenService.generate(domainId)
            .map(token -> client.headers(headers -> headers
                .add(TWAKE_CALENDAR_TOKEN_HEADER_NAME, token.value())));
    }
}