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

import java.util.List;
import java.util.UUID;

import org.bson.Document;
import org.bson.UuidRepresentation;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.testcontainers.containers.MongoDBContainer;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.reactivestreams.client.MongoClient;
import com.mongodb.reactivestreams.client.MongoClients;
import com.mongodb.reactivestreams.client.MongoDatabase;

import reactor.core.publisher.Mono;

public class DockerMongoDBExtension implements BeforeAllCallback, AfterAllCallback, AfterEachCallback {
    public static final MongoDBContainer mongoDBContainer = new MongoDBContainer("mongo:9.0.8")
        .withCreateContainerCmdModifier(createContainerCmd -> createContainerCmd.withName("tcalendar-mongo-test-" + UUID.randomUUID().toString().substring(0, 8)))
        .withCommand("--replSet", "docker-rs", "--setParameter", "ttlMonitorSleepSecs=5");
    public static final List<String> CLEANUP_COLLECTIONS = List.of(MongoDBOpenPaaSDomainDAO.COLLECTION,
        MongoDBOpenPaaSUserDAO.COLLECTION,
        MongoDBUploadedFileDAO.COLLECTION,
        MongoDBAlarmEventDAO.COLLECTION,
        MongoDBResourceDAO.COLLECTION,
        MongoDBTeamCalendarRepository.COLLECTION,
        MongoDBTeamAddressBookRepository.COLLECTION,
        MongoDBTombstoneRepository.COLLECTION,
        MongoDBDomainSettingsDAO.COLLECTION,
        MongoDBUnsentMailRepository.COLLECTION);

    private static MongoDBConfiguration mongoDBConfiguration;

    private final List<String> cleanupCollections;

    public DockerMongoDBExtension(List<String> cleanupCollections) {
        this.cleanupCollections = cleanupCollections;
    }

    public DockerMongoDBExtension() {
        this(CLEANUP_COLLECTIONS);
    }

    @Override
    public void beforeAll(ExtensionContext extensionContext) throws Exception {
        mongoDBContainer.start();
        init();
    }

    @Override
    public void afterAll(ExtensionContext extensionContext) throws Exception {
        if (mongoClient != null) {
            mongoClient.close();
        }
        mongoDBContainer.stop();
    }

    @Override
    public void afterEach(ExtensionContext extensionContext) {
        for (String collection : cleanupCollections) {
            Mono.from(db.getCollection(collection).deleteMany(new Document())).block();
        }
    }

    public void pause() {
        mongoDBContainer.getDockerClient().pauseContainerCmd(mongoDBContainer.getContainerId())
            .exec();
    }

    public void unpause() {
        mongoDBContainer.getDockerClient().unpauseContainerCmd(mongoDBContainer.getContainerId())
            .exec();
    }

    private static MongoDatabase db;
    private static MongoClient mongoClient;

    static void init() {
        mongoDBConfiguration = new MongoDBConfiguration(mongoDBContainer.getConnectionString() + "/?socketTimeoutMS=3000", "esn_docker");
        mongoClient = instantiateClient(mongoDBConfiguration);
        db = mongoClient.getDatabase(mongoDBConfiguration.database());
        MongoDBCollectionFactory.initialize(db);
    }

    private static MongoClient instantiateClient(MongoDBConfiguration configuration) {
        MongoClientSettings settings = MongoClientSettings.builder()
            .applyConnectionString(new ConnectionString(configuration.mongoURL()))
            .uuidRepresentation(UuidRepresentation.STANDARD)
            .build();

        return MongoClients.create(settings);
    }

    public static MongoDBConfiguration getMongoDBConfiguration() {
        return mongoDBConfiguration;
    }

    public MongoDatabase getDb() {
        return db;
    }
}
