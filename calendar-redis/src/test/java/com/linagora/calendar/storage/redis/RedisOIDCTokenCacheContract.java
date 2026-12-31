/****************************************************************
 * Licensed to the Apache Software Foundation (ASF) under one   *
 * or more contributor license agreements.  See the NOTICE file *
 * distributed with this work for additional information        *
 * regarding copyright ownership.  The ASF licenses this file   *
 * to you under the Apache License, Version 2.0 (the            *
 * "License"); you may not use this file except in compliance   *
 * with the License.  You may obtain a copy of the License at   *
 *                                                              *
 *   http://www.apache.org/licenses/LICENSE-2.0                 *
 *                                                              *
 * Unless required by applicable law or agreed to in writing,   *
 * software distributed under the License is distributed on an  *
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY       *
 * KIND, either express or implied.  See the License for the    *
 * specific language governing permissions and limitations      *
 * under the License.                                           *
 ****************************************************************/

package com.linagora.calendar.storage.redis;

import static org.assertj.core.api.AssertionsForClassTypes.assertThat;
import static org.assertj.core.api.AssertionsForClassTypes.assertThatCode;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.nio.charset.StandardCharsets;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import org.apache.james.backends.redis.RedisClientFactory;
import org.apache.james.backends.redis.RedisConfiguration;
import org.apache.james.core.Username;
import org.apache.james.server.core.filesystem.FileSystemImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.google.common.collect.ImmutableMap;
import com.google.common.hash.Hashing;
import com.linagora.calendar.storage.OIDCTokenCache;
import com.linagora.calendar.storage.OIDCTokenCacheContract;
import com.linagora.calendar.storage.configuration.OIDCTokenCacheConfiguration;
import com.linagora.calendar.storage.model.Aud;
import com.linagora.calendar.storage.model.Token;
import com.linagora.calendar.storage.model.TokenInfo;

public abstract class RedisOIDCTokenCacheContract extends OIDCTokenCacheContract {

    public abstract void pauseRedis();

    private RedisOIDCTokenCache redisOIDCTokenCache;
    private RedisTokenCacheCommands redisCommands;

    @BeforeEach
    void setUp() {
        RedisConfiguration redisConfiguration = redisConfiguration();
        RedisClientFactory redisClientFactory = new RedisClientFactory(FileSystemImpl.forTesting(), redisConfiguration);
        redisCommands = RedisOIDCModule.redisTokenCacheCommands(redisClientFactory, redisConfiguration);
        redisOIDCTokenCache = new RedisOIDCTokenCache(tokenInfoResolver, OIDCTokenCacheConfiguration.DEFAULT, redisCommands);
    }

    @Override
    public OIDCTokenCache testee() {
        return redisOIDCTokenCache;
    }

    public abstract RedisConfiguration redisConfiguration();

    @Override
    public Optional<Username> getUsernameFromCache(Token token) {
        return redisOIDCTokenCache.getTokenInfoFromCache(tokenRedisKey(token))
            .map(TokenInfo::email)
            .map(Username::of)
            .blockOptional();
    }

    private static String tokenRedisKey(Token token) {
        return "tcal_oidc_hash_" + Hashing.sha512().hashString(token.value(), StandardCharsets.UTF_8);
    }

    private TokenInfo tokenInfoWithAudiences(List<Aud> audiences) {
        // The cache stores the expiration in seconds
        return new TokenInfo(EMAIL, Optional.of(sid), EXPIRES_AT.truncatedTo(ChronoUnit.SECONDS), audiences);
    }

    private void assertAudiencesReadBackFromCache(List<Aud> audiences) {
        TokenInfo expected = tokenInfoWithAudiences(audiences);
        mockTokenInfoResolverSuccess(token, expected);

        testee().associatedInformation(token).block();

        assertThat(testee().associatedInformation(token).block())
            .isEqualTo(expected);
        verify(tokenInfoResolver, times(1)).apply(token);
    }

    @Test
    public void audienceContainingTheDelimiterShouldReadBackAsASingleAudience() {
        assertAudiencesReadBackFromCache(List.of(new Aud("other;tcalendar")));
    }

    @Test
    public void severalAudiencesShouldReadBackFromCache() {
        assertAudiencesReadBackFromCache(List.of(new Aud("tcalendar"), new Aud("other"), new Aud("a%3Bb c+d")));
    }

    @Test
    public void emptyAudienceShouldReadBackFromCache() {
        assertAudiencesReadBackFromCache(List.of(new Aud("")));
    }

    @Test
    public void emptyAudienceListShouldReadBackFromCache() {
        assertAudiencesReadBackFromCache(List.of());
    }

    @Test
    public void entryInTheFormerFormatShouldBeACacheMiss() {
        TokenInfo expected = tokenInfoWithAudiences(List.of(new Aud("other;tcalendar")));
        mockTokenInfoResolverSuccess(token, expected);
        redisCommands.hset(tokenRedisKey(token), ImmutableMap.of(
                "email", EMAIL,
                "exp", String.valueOf(EXPIRES_AT.getEpochSecond()),
                "aud", "other;tcalendar",
                "sid", sid.value()))
            .block();

        assertThat(testee().associatedInformation(token).block())
            .isEqualTo(expected);
        verify(tokenInfoResolver, times(1)).apply(token);
    }

    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    @Test
    public void associatedUsernameShouldStillReturnValueWhenRedisIsDown() {
        mockTokenInfoResolverSuccess(token, tokenInfo);

        pauseRedis();

        assertThat(testee().associatedInformation(token).block())
            .isEqualTo(tokenInfo);
    }

    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    @Test
    public void invalidateShouldSwallowRedisError() {
        pauseRedis();
        assertThatCode(() -> testee().invalidate(sid).block())
            .doesNotThrowAnyException();
    }

    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    @Test
    public void shouldFallbackGracefullyWhenRedisIsDown() {
        mockTokenInfoResolverSuccess(token, tokenInfo);
        testee().associatedInformation(token).block();

        pauseRedis();

        // Another session: a logout recorded in Redis refuses the tokens of its own session
        assertThatCode(() -> testee().invalidate(sid2).block())
            .doesNotThrowAnyException();

        assertThat(testee().associatedInformation(token).block().email())
            .isEqualTo(EMAIL);
    }
}
