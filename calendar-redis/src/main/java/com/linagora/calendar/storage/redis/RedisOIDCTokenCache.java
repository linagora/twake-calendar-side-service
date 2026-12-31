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

package com.linagora.calendar.storage.redis;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;
import org.apache.james.jmap.exceptions.UnauthorizedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.common.base.Splitter;
import com.google.common.collect.ImmutableMap;
import com.google.common.hash.Hashing;
import com.linagora.calendar.storage.OIDCTokenCache;
import com.linagora.calendar.storage.TokenInfoResolver;
import com.linagora.calendar.storage.configuration.OIDCTokenCacheConfiguration;
import com.linagora.calendar.storage.model.Aud;
import com.linagora.calendar.storage.model.Sid;
import com.linagora.calendar.storage.model.Token;
import com.linagora.calendar.storage.model.TokenInfo;

import io.lettuce.core.KeyValue;
import reactor.core.publisher.Mono;

public class RedisOIDCTokenCache implements OIDCTokenCache {
    public static class TokenParseException extends RuntimeException {
        public TokenParseException(String message, Throwable cause) {
            super(message, cause);
        }

        public TokenParseException(String message) {
            super(message);
        }
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(RedisOIDCTokenCache.class);

    private static final String TOKEN_CACHE_PREFIX = "tcal_oidc_hash_";
    private static final String SID_CACHE_PREFIX = "tcal_oidc_sid_";
    private static final String LOGGED_OUT_SID_PREFIX = "tcal_oidc_logged_out_sid_";
    private static final String AUD_DELIMITER = ";";

    public interface TokenFields {
        String EMAIL = "email";
        String EXP = "exp";
        // Each audience URL-encoded and prefixed by AUD_DELIMITER. Replaces the former "aud" field, joined without
        // encoding: entries holding only "aud" are cache misses.
        String AUD_LIST = "aud-list";
        String SID = "sid";
    }

    private final RedisTokenCacheCommands redisCommand;
    private final TokenInfoResolver tokenInfoResolver;
    private final OIDCTokenCacheConfiguration tokenCacheConfiguration;

    public RedisOIDCTokenCache(TokenInfoResolver tokenInfoResolver,
                               OIDCTokenCacheConfiguration oidcTokenCacheConfiguration,
                               RedisTokenCacheCommands redisCommand) {
        this.tokenInfoResolver = tokenInfoResolver;
        this.tokenCacheConfiguration = oidcTokenCacheConfiguration;
        this.redisCommand = redisCommand;
    }

    @Override
    public Mono<Void> invalidate(Sid sid) {
        String sidRedisKey = resolveSidRedisKey(sid);
        // The mark is written before the sid list is read, and a token is pushed to the sid list before its mark is
        // checked: a token missed by this read is refused by associatedInformation.
        // A failure to write the mark must not prevent the eviction of the tokens already indexed.
        return markLoggedOut(sid)
            .then(evictIndexedTokens(sidRedisKey))
            .onErrorResume(error -> {
                LOGGER.warn("Failed to evict the cached tokens of a logged out OIDC session", error);
                return Mono.empty();
            });
    }

    private Mono<Void> markLoggedOut(Sid sid) {
        return redisCommand.set(resolveLoggedOutSidRedisKey(sid), "1", tokenCacheConfiguration.expiration())
            .onErrorResume(error -> {
                LOGGER.warn("Failed to record the logout of an OIDC session", error);
                return Mono.empty();
            });
    }

    private Mono<Void> evictIndexedTokens(String sidRedisKey) {
        return redisCommand.lrange(sidRedisKey)
            .collectList()
            .filter(tokenRedisKeyList -> !tokenRedisKeyList.isEmpty())
            .flatMap(tokenRedisKeyList -> redisCommand.del(tokenRedisKeyList.toArray(String[]::new)))
            .then(redisCommand.del(sidRedisKey));
    }

    @Override
    public Mono<TokenInfo> associatedInformation(Token token) {
        return Mono.fromCallable(() -> resolveTokenRedisKey(token))
            .flatMap(tokenRedisKey -> getTokenInfoFromCache(tokenRedisKey)
                .onErrorResume(error -> {
                    LOGGER.warn("Failed to get username from cache for OIDC token", error);
                    return Mono.empty();
                })
                .switchIfEmpty(Mono.defer(() -> resolveTokenInfoAndCache(token, tokenRedisKey)))
                // Checked on cache hits too: a token cached but missed by the logout (not yet indexed, or whose
                // eviction failed) stays refused for the logout window.
                .flatMap(tokenInfo -> refuseIfLoggedOut(tokenRedisKey, tokenInfo)
                    .thenReturn(tokenInfo)));
    }

    public Mono<TokenInfo> getTokenInfoFromCache(String tokenRedisKey) {
        return redisCommand.hgetall(tokenRedisKey)
            .collectMap(KeyValue::getKey, KeyValue::getValue)
            .filter(mapData -> mapData.containsKey(TokenFields.AUD_LIST))
            .map(this::parseTokenInfo);
    }

    private TokenInfo parseTokenInfo(Map<String, String> mapData) throws TokenParseException {
        String rawEmail = mapData.get(TokenFields.EMAIL);
        String rawSid = mapData.get(TokenFields.SID);
        String rawExp = mapData.get(TokenFields.EXP);
        String rawAud = mapData.get(TokenFields.AUD_LIST);

        if (StringUtils.isBlank(rawEmail) || StringUtils.isBlank(rawExp) || rawAud == null) {
            throw new TokenParseException("Missing required fields in token data, among " + TokenFields.EMAIL + ", " + TokenFields.EXP + " and " + TokenFields.AUD_LIST);
        }
        try {
            Optional<Sid> sid = Optional.ofNullable(rawSid)
                .filter(StringUtils::isNotBlank)
                .map(Sid::new);
            Instant exp = Instant.ofEpochSecond(Long.parseLong(rawExp));

            return new TokenInfo(rawEmail, sid, exp, parseAudList(rawAud));
        } catch (Exception e) {
            throw new TokenParseException("Failed to parse token fields from cache", e);
        }
    }

    private Mono<TokenInfo> resolveTokenInfoAndCache(Token token, String tokenRedisKey) {
        return tokenInfoResolver.apply(token)
            .flatMap(tokenInfo -> cacheTokenInfo(tokenRedisKey, tokenInfo)
                .thenReturn(tokenInfo));
    }

    private Mono<Void> refuseIfLoggedOut(String tokenRedisKey, TokenInfo tokenInfo) {
        return Mono.justOrEmpty(tokenInfo.sid())
            .flatMap(sid -> redisCommand.exists(resolveLoggedOutSidRedisKey(sid))
                .onErrorResume(error -> {
                    LOGGER.warn("Failed to check whether an OIDC session was logged out", error);
                    return Mono.just(false);
                }))
            .filter(loggedOut -> loggedOut)
            .flatMap(loggedOut -> redisCommand.del(tokenRedisKey)
                .onErrorResume(error -> {
                    LOGGER.warn("Failed to evict the token of a logged out OIDC session from the cache", error);
                    return Mono.empty();
                })
                .then(Mono.error(new UnauthorizedException("The OIDC session of this token was logged out"))));
    }

    private Mono<Void> cacheTokenInfo(String tokenRedisKey, TokenInfo tokenInfo) {
        return cacheAssociatedInformation(tokenRedisKey, tokenInfo)
            .then(Mono.justOrEmpty(tokenInfo.sid())
                .flatMap(sidValue -> cacheSidInfo(sidValue, tokenRedisKey)))
            .then()
            .onErrorResume(error -> {
                LOGGER.warn("Failed to cache token info: {}", tokenInfo.asString(), error);
                return Mono.empty();
            });
    }

    private Mono<Void> cacheAssociatedInformation(String tokenRedisKey, TokenInfo tokenInfo) {
        Map<String, String> mapData = ImmutableMap.of(
            TokenFields.EMAIL, tokenInfo.email(),
            TokenFields.EXP, String.valueOf(tokenInfo.exp().getEpochSecond()),
            TokenFields.AUD_LIST, serializeAudList(tokenInfo.aud()),
            TokenFields.SID, tokenInfo.sid().map(Sid::value).orElse(StringUtils.EMPTY));

        return redisCommand.hset(tokenRedisKey, mapData)
            .then(redisCommand.expire(tokenRedisKey, tokenCacheConfiguration.expiration()));
    }

    private static String serializeAudList(List<Aud> audiences) {
        return audiences.stream()
            .map(Aud::value)
            .filter(Objects::nonNull)
            .map(value -> AUD_DELIMITER + URLEncoder.encode(value, StandardCharsets.UTF_8))
            .collect(Collectors.joining());
    }

    private static List<Aud> parseAudList(String rawAud) {
        if (rawAud.isEmpty()) {
            return List.of();
        }
        if (!rawAud.startsWith(AUD_DELIMITER)) {
            throw new IllegalArgumentException("Invalid audience list");
        }
        return Splitter.on(AUD_DELIMITER)
            .splitToStream(rawAud.substring(AUD_DELIMITER.length()))
            .map(value -> new Aud(URLDecoder.decode(value, StandardCharsets.UTF_8)))
            .toList();
    }

    private Mono<String> cacheSidInfo(Sid sid, String tokenRedisKey) {
        return Mono.just(resolveSidRedisKey(sid))
            .flatMap(sidRedisKey -> redisCommand.rpush(sidRedisKey, tokenRedisKey)
                .then(redisCommand.expire(sidRedisKey, tokenCacheConfiguration.expiration()))
                .thenReturn(sidRedisKey));
    }

    private String resolveTokenRedisKey(Token token) {
        return TOKEN_CACHE_PREFIX + Hashing.sha512().hashString(token.value(), StandardCharsets.UTF_8);
    }

    private String resolveSidRedisKey(Sid sid) {
        return SID_CACHE_PREFIX + sid.value();
    }

    private String resolveLoggedOutSidRedisKey(Sid sid) {
        return LOGGED_OUT_SID_PREFIX + sid.value();
    }
}
