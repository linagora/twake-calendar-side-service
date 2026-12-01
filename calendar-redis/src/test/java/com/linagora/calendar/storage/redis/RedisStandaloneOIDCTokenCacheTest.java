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

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Duration;

import org.apache.james.backends.redis.RedisConfiguration;
import org.apache.james.backends.redis.StandaloneRedisConfiguration;
import org.apache.james.jmap.exceptions.UnauthorizedException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.linagora.calendar.storage.configuration.OIDCTokenCacheConfiguration;

import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisCommandExecutionException;
import io.lettuce.core.api.reactive.RedisReactiveCommands;
import io.lettuce.core.codec.StringCodec;
import reactor.core.publisher.Mono;

public class RedisStandaloneOIDCTokenCacheTest extends RedisOIDCTokenCacheContract {

    @RegisterExtension
    static DockerRedisExtension redisExtension = new DockerRedisExtension();

    private RedisConfiguration redisConfiguration;

    @AfterEach
    void tearDown() {
        redisExtension.unPause();
    }

    @Override
    public RedisConfiguration redisConfiguration() {
        if (redisConfiguration == null) {
            redisConfiguration = StandaloneRedisConfiguration.from(redisExtension.redisURI().toString());
        }
        return redisConfiguration;
    }

    @Override
    public void pauseRedis() {
        redisExtension.pause();
    }

    @Test
    void cacheHitShouldBeRefusedWhenTheLogoutMissedTheToken() {
        RedisClient redisClient = RedisClient.create(redisExtension.redisURI());
        try {
            RedisReactiveCommands<String, String> commands = redisClient.connect(StringCodec.UTF8).reactive();
            // The token is cached but never indexed under its session: the logout cannot evict it
            RedisTokenCacheCommands notIndexingCommands = new RedisTokenCacheCommands(commands, commands, commands, commands) {
                @Override
                public Mono<Long> rpush(String key, String... values) {
                    return Mono.just(0L);
                }
            };
            RedisOIDCTokenCache cache = new RedisOIDCTokenCache(tokenInfoResolver, OIDCTokenCacheConfiguration.DEFAULT, notIndexingCommands);
            cache.associatedInformation(token).block();

            cache.invalidate(sid).block();

            assertThatThrownBy(() -> cache.associatedInformation(token).block())
                .isInstanceOf(UnauthorizedException.class);
        } finally {
            redisClient.shutdown();
        }
    }

    @Test
    void invalidateShouldEvictTokensWhenRecordingTheLogoutFails() {
        RedisClient redisClient = RedisClient.create(redisExtension.redisURI());
        try {
            RedisReactiveCommands<String, String> commands = redisClient.connect(StringCodec.UTF8).reactive();
            // Redis refuses the logout mark (e.g. maxmemory with noeviction, or a restrictive ACL) but serves the rest
            RedisTokenCacheCommands markRefusingCommands = new RedisTokenCacheCommands(commands, commands, commands, commands) {
                @Override
                public Mono<Void> set(String key, String value, Duration expiration) {
                    return Mono.error(new RedisCommandExecutionException("OOM command not allowed when used memory > 'maxmemory'."));
                }
            };
            RedisOIDCTokenCache cache = new RedisOIDCTokenCache(tokenInfoResolver, OIDCTokenCacheConfiguration.DEFAULT, markRefusingCommands);
            cache.associatedInformation(token).block();
            verify(tokenInfoResolver, times(1)).apply(token);

            cache.invalidate(sid).block();
            cache.associatedInformation(token).block();

            verify(tokenInfoResolver, times(2)).apply(token);
        } finally {
            redisClient.shutdown();
        }
    }
}
