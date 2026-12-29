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

import static com.mongodb.client.model.Filters.and;
import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Filters.ne;

import java.util.Date;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.bson.Document;
import org.bson.types.ObjectId;

import com.google.common.base.Preconditions;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.TeamAddressBookNotFoundException;
import com.linagora.calendar.storage.TeamAddressBookRepository;
import com.linagora.calendar.storage.model.TeamAddressBook;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.ReturnDocument;
import com.mongodb.client.model.Updates;
import com.mongodb.reactivestreams.client.MongoCollection;
import com.mongodb.reactivestreams.client.MongoDatabase;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public class MongoDBTeamAddressBookRepository implements TeamAddressBookRepository {
    public static final String COLLECTION = "team_addressbooks";

    private static final String ID_FIELD = "_id";
    private static final String DOMAIN_ID_FIELD = "domainId";
    private static final String DISPLAY_NAME_FIELD = "displayName";
    private static final String DELETED_FIELD = "deleted";
    private static final String DELETED_AT_FIELD = "deletedAt";
    private static final long TOMBSTONE_RETENTION_DAYS = 30;

    private final MongoCollection<Document> collection;

    @Inject
    public MongoDBTeamAddressBookRepository(MongoDatabase database) {
        this.collection = database.getCollection(COLLECTION);
    }

    public static Mono<Void> declareIndex(MongoCollection<Document> collection) {
        return Mono.from(collection.createIndex(Indexes.ascending(DOMAIN_ID_FIELD)))
            .then(Mono.from(collection.createIndex(Indexes.ascending(DELETED_AT_FIELD),
                new IndexOptions()
                    .expireAfter(TOMBSTONE_RETENTION_DAYS, TimeUnit.DAYS)
                    .name("team_addressbooks_deleted_at_ttl"))))
            .then();
    }

    @Override
    public Mono<TeamAddressBook> create(OpenPaaSId domainId, String displayName) {
        return Mono.fromCallable(() -> new TeamAddressBook(new OpenPaaSId(new ObjectId().toHexString()), domainId, displayName))
            .flatMap(teamAddressBook -> Mono.from(collection.insertOne(toDocument(teamAddressBook)))
                .thenReturn(teamAddressBook));
    }

    @Override
    public Mono<Void> delete(OpenPaaSId id) {
        return Mono.justOrEmpty(asObjectId(id))
            .flatMap(objectId -> Mono.from(collection.updateOne(
                and(eq(ID_FIELD, objectId), ne(DELETED_FIELD, true)),
                Updates.combine(
                    Updates.set(DELETED_FIELD, true),
                    Updates.set(DELETED_AT_FIELD, new Date())))))
            .then();
    }

    @Override
    public Mono<TeamAddressBook> retrieve(OpenPaaSId id) {
        return Mono.justOrEmpty(asObjectId(id))
            .flatMap(objectId -> Mono.from(collection.find(eq(ID_FIELD, objectId)).first()))
            .map(this::fromDocument);
    }

    @Override
    public Flux<TeamAddressBook> listByDomain(OpenPaaSId domainId) {
        return Mono.justOrEmpty(asObjectId(domainId))
            .flatMapMany(objectId -> Flux.from(collection.find(and(
                eq(DOMAIN_ID_FIELD, objectId),
                ne(DELETED_FIELD, true)))))
            .map(this::fromDocument);
    }

    @Override
    public Mono<TeamAddressBook> updateDisplayName(OpenPaaSId id, String displayName) {
        return Mono.justOrEmpty(asObjectId(id))
            .flatMap(objectId -> {
                Preconditions.checkArgument(StringUtils.isNotBlank(displayName), "team address book displayName must not be blank");
                return Mono.from(collection.findOneAndUpdate(and(eq(ID_FIELD, objectId), ne(DELETED_FIELD, true)),
                    Updates.set(DISPLAY_NAME_FIELD, displayName),
                    new FindOneAndUpdateOptions().returnDocument(ReturnDocument.AFTER)));
            })
            .switchIfEmpty(Mono.error(() -> new TeamAddressBookNotFoundException(id)))
            .map(this::fromDocument);
    }

    private Optional<ObjectId> asObjectId(OpenPaaSId id) {
        try {
            return Optional.of(new ObjectId(id.value()));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private Document toDocument(TeamAddressBook teamAddressBook) {
        Document document = new Document(ID_FIELD, new ObjectId(teamAddressBook.id().value()))
            .append(DOMAIN_ID_FIELD, new ObjectId(teamAddressBook.domainId().value()))
            .append(DISPLAY_NAME_FIELD, teamAddressBook.displayName());
        if (teamAddressBook.deleted()) {
            document.append(DELETED_FIELD, true);
            if (teamAddressBook.deletedAt() != null) {
                document.append(DELETED_AT_FIELD, Date.from(teamAddressBook.deletedAt()));
            }
        }
        return document;
    }

    private TeamAddressBook fromDocument(Document document) {
        return new TeamAddressBook(new OpenPaaSId(document.getObjectId(ID_FIELD).toHexString()),
            new OpenPaaSId(document.getObjectId(DOMAIN_ID_FIELD).toHexString()),
            document.getString(DISPLAY_NAME_FIELD),
            document.getBoolean(DELETED_FIELD, false),
            Optional.ofNullable(document.getDate(DELETED_AT_FIELD)).map(Date::toInstant).orElse(null));
    }
}
