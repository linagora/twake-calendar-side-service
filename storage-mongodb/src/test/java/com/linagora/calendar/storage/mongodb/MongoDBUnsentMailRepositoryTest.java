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


package com.linagora.calendar.storage.mongodb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;

import org.apache.james.utils.UpdatableTickingClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.google.common.collect.ImmutableList;
import com.linagora.calendar.storage.unsent.UnsentMailRepository;
import com.linagora.calendar.storage.unsent.UnsentMailRepositoryContract;
import com.linagora.calendar.storage.unsent.UnsentMailRetentionConfiguration;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public class MongoDBUnsentMailRepositoryTest implements UnsentMailRepositoryContract {
    // The TTL monitor compares to the real time while the test clock starts in the past: a long retention keeps
    // it from deleting the mails of the contract tests.
    private static final Duration RETENTION = Duration.ofDays(3650);

    @RegisterExtension
    static DockerMongoDBExtension mongo = new DockerMongoDBExtension();

    private MongoDBUnsentMailRepository testee;
    private UpdatableTickingClock clock;

    @BeforeEach
    void setUp() {
        clock = new UpdatableTickingClock(NOW);
        testee = new MongoDBUnsentMailRepository(mongo.getDb(), clock, UnsentMailRetentionConfiguration.of(RETENTION));
    }

    @Override
    public UnsentMailRepository testee() {
        return testee;
    }

    @Override
    public UpdatableTickingClock clock() {
        return clock;
    }

    @Override
    public Duration retention() {
        return RETENTION;
    }

    @Test
    void createdAtIndexShouldExpireAfterTheRetention() {
        assertThat(createdAtIndexExpireAfterSeconds()).contains(RETENTION.toSeconds());
    }

    @Test
    void restartingWithAnotherRetentionShouldUpdateTheIndex() {
        restartWith(UnsentMailRetentionConfiguration.of(Duration.ofDays(7)));

        assertThat(createdAtIndexExpireAfterSeconds()).contains(Duration.ofDays(7).toSeconds());
    }

    @Test
    void restartingWithADisabledRetentionShouldRemoveTheExpiry() {
        restartWith(UnsentMailRetentionConfiguration.DISABLED);

        assertThat(createdAtIndexExpireAfterSeconds()).isEmpty();
    }

    @Test
    void restartingWithARetentionShouldAddTheExpiryToAPlainIndex() {
        restartWith(UnsentMailRetentionConfiguration.DISABLED);

        restartWith(UnsentMailRetentionConfiguration.of(Duration.ofDays(7)));

        assertThat(createdAtIndexExpireAfterSeconds()).contains(Duration.ofDays(7).toSeconds());
    }

    @Test
    void restartingWithTheSameRetentionShouldKeepTheIndex() {
        restartWith(UnsentMailRetentionConfiguration.of(RETENTION));

        assertThat(createdAtIndexExpireAfterSeconds()).contains(RETENTION.toSeconds());
    }

    @Test
    void mongoDBShouldDeleteMailsExceedingTheRetention() {
        MongoDBUnsentMailRepository repository = new MongoDBUnsentMailRepository(mongo.getDb(), Clock.systemUTC(),
            UnsentMailRetentionConfiguration.of(Duration.ofSeconds(1)));
        repository.store(Optional.empty(), ImmutableList.of(UnsentMailRepositoryContract.mailAddress("recipient@linagora.com")),
            MIME_MESSAGE, trial("Connection refused")).block();

        // ttlMonitorSleepSecs is lowered to 5 seconds by DockerMongoDBExtension
        await().atMost(Duration.ofSeconds(30))
            .untilAsserted(() -> assertThat(Mono.from(mongo.getDb().getCollection(MongoDBUnsentMailRepository.COLLECTION)
                .countDocuments()).block()).isZero());
    }

    private void restartWith(UnsentMailRetentionConfiguration retentionConfiguration) {
        new MongoDBUnsentMailRepository(mongo.getDb(), clock, retentionConfiguration);
    }

    private Optional<Long> createdAtIndexExpireAfterSeconds() {
        return Flux.from(mongo.getDb().getCollection(MongoDBUnsentMailRepository.COLLECTION).listIndexes())
            .filter(index -> MongoDBUnsentMailRepository.CREATED_AT_INDEX.equals(index.getString("name")))
            .next()
            .blockOptional()
            .flatMap(index -> Optional.ofNullable(index.get("expireAfterSeconds", Number.class)))
            .map(Number::longValue);
    }
}
