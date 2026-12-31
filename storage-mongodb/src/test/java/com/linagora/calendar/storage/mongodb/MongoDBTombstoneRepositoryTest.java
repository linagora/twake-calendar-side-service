/********************************************************************
 *  As a subpart of Twake Mail, this file is edited by Linagora.    *
 *                                                                  *
 *  https://twake-mail.com/                                         *
 *  https://linagora.com                                            *
 *                                                                  *
 *  This file is subject to The Affero Gnu Public License           *
 *  version 3.                                                      *
 ********************************************************************/

package com.linagora.calendar.storage.mongodb;

import static org.assertj.core.api.Assertions.assertThat;

import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.TombstoneRepository;
import com.linagora.calendar.storage.TombstoneRepository.Tombstone;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

class MongoDBTombstoneRepositoryTest {
    private static final Tombstone BOOK = Tombstone.addressBook(
        new AddressBookURL(new OpenPaaSId("owner"), "contacts"), new OpenPaaSId("domain"));

    @RegisterExtension
    static DockerMongoDBExtension mongo = new DockerMongoDBExtension();

    private TombstoneRepository testee() {
        return new MongoDBTombstoneRepository(mongo.getDb());
    }

    @Test
    void shouldExpireTombstonesAfterThirtyDays() {
        assertThat(Flux.from(mongo.getDb().getCollection(MongoDBTombstoneRepository.COLLECTION).listIndexes())
            .filter(index -> index.get("key").equals(new Document("deletedAt", 1)))
            .map(index -> index.get("expireAfterSeconds", Number.class).longValue())
            .single().block()).isEqualTo(2592000L);
    }

    @Test
    void shouldSaveAndRemoveAddressBookTombstone() {
        testee().save(BOOK).block();
        assertThat(testee().find(BOOK.key()).block()).isEqualTo(BOOK);

        testee().remove(BOOK.key()).block();

        assertThat(testee().find(BOOK.key()).blockOptional()).isEmpty();
    }
}
