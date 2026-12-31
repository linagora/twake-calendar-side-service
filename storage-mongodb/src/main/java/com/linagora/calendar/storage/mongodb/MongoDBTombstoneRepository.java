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

import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Updates.combine;
import static com.mongodb.client.model.Updates.setOnInsert;

import java.util.Date;
import java.util.concurrent.TimeUnit;

import jakarta.inject.Inject;

import org.bson.Document;

import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.TombstoneRepository;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.reactivestreams.client.MongoCollection;
import com.mongodb.reactivestreams.client.MongoDatabase;

import reactor.core.publisher.Mono;

public class MongoDBTombstoneRepository implements TombstoneRepository {
    public static final String COLLECTION = "tombstones";
    private static final String ID_FIELD = "_id";
    private static final String TYPE_FIELD = "type";
    private static final String KEY_FIELD = "key";
    private static final String DOMAIN_ID_FIELD = "domainId";
    private static final String DELETED_AT_FIELD = "deletedAt";
    private static final String ADDRESS_BOOK_TYPE = "ADDRESS_BOOK";
    private static final long TOMBSTONE_RETENTION_DAYS = 30;

    private final MongoCollection<Document> collection;

    @Inject
    public MongoDBTombstoneRepository(MongoDatabase database) {
        collection = database.getCollection(COLLECTION);
    }

    public static Mono<Void> declareIndex(MongoCollection<Document> collection) {
        return Mono.from(collection.createIndex(Indexes.ascending(DELETED_AT_FIELD),
            new IndexOptions().expireAfter(TOMBSTONE_RETENTION_DAYS, TimeUnit.DAYS))).then();
    }

    @Override
    public Mono<Void> save(Tombstone tombstone) {
        return Mono.defer(() -> save(tombstone, new Date()));
    }

    private Mono<Void> save(Tombstone tombstone, Date deletedAt) {
        return Mono.from(collection.updateOne(eq(ID_FIELD, mongoId(tombstone.key())),
            combine(setOnInsert(DOMAIN_ID_FIELD, tombstone.domainId().value()),
                setOnInsert(DELETED_AT_FIELD, deletedAt)),
            new UpdateOptions().upsert(true))).then();
    }

    @Override
    public Mono<Tombstone> find(Key key) {
        return Mono.from(collection.find(eq(ID_FIELD, mongoId(key))).first())
            .map(document -> fromDocument(document, key));
    }

    @Override
    public Mono<Void> remove(Key key) {
        return Mono.from(collection.deleteOne(eq(ID_FIELD, mongoId(key)))).then();
    }

    private Tombstone fromDocument(Document document, Key key) {
        return new Tombstone(key, new OpenPaaSId(document.getString(DOMAIN_ID_FIELD)));
    }

    private Document mongoId(Key key) {
        return switch (key) {
            case Key.AddressBook(var url) -> new Document(TYPE_FIELD, ADDRESS_BOOK_TYPE)
                .append(KEY_FIELD, url.asUri().toASCIIString());
        };
    }
}
