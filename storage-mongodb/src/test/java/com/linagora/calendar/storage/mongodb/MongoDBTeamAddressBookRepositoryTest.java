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
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.TeamAddressBookNotFoundException;
import com.linagora.calendar.storage.TeamAddressBookRepository;
import com.linagora.calendar.storage.TeamAddressBookRepositoryContract;
import com.linagora.calendar.storage.model.TeamAddressBook;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public class MongoDBTeamAddressBookRepositoryTest implements TeamAddressBookRepositoryContract {
    @RegisterExtension
    static DockerMongoDBExtension mongo = new DockerMongoDBExtension(List.of(MongoDBTeamAddressBookRepository.COLLECTION));

    private MongoDBTeamAddressBookRepository repository;

    @BeforeEach
    void setUp() {
        repository = new MongoDBTeamAddressBookRepository(mongo.getDb());
    }

    @Override
    public TeamAddressBookRepository testee() {
        return repository;
    }

    @Test
    void createShouldStoreExactlyTheExpectedBsonShape() {
        TeamAddressBook book = repository.create(DOMAIN_ID, DISPLAY_NAME).block();

        assertThat(book.id().value()).matches("[0-9a-f]{24}");

        Document stored = Mono.from(mongo.getDb().getCollection(MongoDBTeamAddressBookRepository.COLLECTION).find().first()).block();

        assertThat(stored).isEqualTo(new Document("_id", new ObjectId(book.id().value()))
            .append("domainId", new ObjectId(DOMAIN_ID.value()))
            .append("displayName", DISPLAY_NAME));
    }

    @Test
    void deleteShouldAddTheDeletedFlagAndTimestamp() {
        TeamAddressBook book = repository.create(DOMAIN_ID, DISPLAY_NAME).block();

        repository.delete(book.id()).block();

        Document stored = Mono.from(mongo.getDb().getCollection(MongoDBTeamAddressBookRepository.COLLECTION).find().first()).block();

        assertThat(stored).isEqualTo(new Document("_id", new ObjectId(book.id().value()))
            .append("domainId", new ObjectId(DOMAIN_ID.value()))
            .append("displayName", DISPLAY_NAME)
            .append("deleted", true)
            .append("deletedAt", stored.getDate("deletedAt")));
    }

    @Test
    void updateShouldPreserveTheExactBsonShape() {
        TeamAddressBook book = repository.create(DOMAIN_ID, DISPLAY_NAME).block();
        repository.updateDisplayName(book.id(), "Updated").block();

        Document stored = Mono.from(mongo.getDb().getCollection(MongoDBTeamAddressBookRepository.COLLECTION).find().first()).block();

        assertThat(stored).isEqualTo(new Document("_id", new ObjectId(book.id().value()))
            .append("domainId", new ObjectId(DOMAIN_ID.value()))
            .append("displayName", "Updated"));
    }

    @Test
    void collectionFactoryShouldInitializeIndexes() {
        List<Document> indexes = Flux.from(mongo.getDb().getCollection(MongoDBTeamAddressBookRepository.COLLECTION).listIndexes())
            .collectList().block();

        assertThat(indexes).extracting(index -> index.getString("name")).containsExactlyInAnyOrder(
            "_id_", "domainId_1", "team_addressbooks_deleted_at_ttl");
        assertThat(indexes).extracting(index -> index.get("key", Document.class))
            .containsExactlyInAnyOrder(new Document("_id", 1), new Document("domainId", 1), new Document("deletedAt", 1));
    }

    @Test
    void invalidIdsShouldBeSafeForLookupsAndDeletion() {
        OpenPaaSId invalidId = new OpenPaaSId("not-an-object-id");
        TeamAddressBook book = repository.create(DOMAIN_ID, DISPLAY_NAME).block();

        assertThat(repository.retrieve(invalidId).blockOptional()).isEmpty();
        assertThat(repository.listByDomain(invalidId).collectList().block()).isEmpty();
        assertThatCode(() -> repository.delete(invalidId).block()).doesNotThrowAnyException();
        assertThatCode(() -> repository.delete(invalidId).block()).doesNotThrowAnyException();
        assertThatThrownBy(() -> repository.updateDisplayName(invalidId, "Updated").block())
            .isInstanceOfSatisfying(TeamAddressBookNotFoundException.class, e -> assertThat(e.id()).isEqualTo(invalidId));
        assertThat(repository.retrieve(book.id()).block()).isEqualTo(book);
    }
}
