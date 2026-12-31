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

import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.reactivestreams.client.MongoDatabase;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public class MongoDBCollectionFactory {
    private static final Logger LOGGER = LoggerFactory.getLogger(MongoDBCollectionFactory.class);

    public static final String USERS = MongoDBOpenPaaSUserDAO.COLLECTION;
    public static final String DOMAINS = MongoDBOpenPaaSDomainDAO.COLLECTION;
    public static final String SECRETLINKS = MongoDBSecretLinkStore.COLLECTION;
    public static final String ALARM_EVENT_LEDGE = MongoDBAlarmEventLedgerDAO.COLLECTION;
    public static final String AUTH_TICKETS = MongoDBTicketDAO.COLLECTION;
    public static final String BOOKING_LINKS = MongoDBBookingLinkDAO.COLLECTION;
    public static final String DOMAIN_SETTINGS = MongoDBDomainSettingsDAO.COLLECTION;
    public static final String TEAM_CALENDAR = MongoDBTeamCalendarRepository.COLLECTION;
    public static final String TEAM_ADDRESS_BOOK = MongoDBTeamAddressBookRepository.COLLECTION;
    public static final String TOMBSTONES = MongoDBTombstoneRepository.COLLECTION;
    public static final String BOOKING_SLOT_CLAIMS = MongoDBBookingSlotClaimDAO.COLLECTION;
    public static final String EVENT_TOKENS = MongoDBEventTokenDAO.COLLECTION;
    static final String SEARCH_INDEX_PREFIX = "search_";
    static final List<String> SEARCH_INDEXED_USER_FIELDS = List.of("accounts.emails", "firstname", "lastname", "firstnames");

    public static void initialize(MongoDatabase database) {
        createUsersCollection(database);
        createDomainsCollection(database);
        createSecretLinksCollection(database);
        createAlarmEventLedgeCollection(database);
        createAuthTicketsCollection(database);
        createBookingLinksCollection(database);
        createBookingSlotClaimsCollection(database);
        createDomainSettingsCollection(database);
        createTeamCalendarCollection(database);
        createTeamAddressBookCollection(database);
        createTombstonesCollection(database);
        createEventTokensCollection(database);
    }

    private static void createUsersCollection(MongoDatabase database) {
        if (!collectionExists(database, USERS)) {
            Mono.from(database.createCollection(USERS))
                .block();
        }

        Mono.from(database.getCollection(USERS)
                .createIndex(new Document("email", 1),
                    new IndexOptions()
                        .unique(true)
                        .partialFilterExpression(new Document("email", new Document("$exists", true)))))
            .block();

        Mono.from(database.getCollection(USERS)
                .createIndex(new Document("firstname", 1)))
            .block();

        Mono.from(database.getCollection(USERS)
                .createIndex(new Document("lastname", 1)))
            .block();

        Mono.from(database.getCollection(USERS)
                .createIndex(new Document("firstnames", 1)))
            .block();

        try {
            Mono.from(database.getCollection(USERS)
                    .createIndex(new Document("accounts.emails", 1)))
                .block();
        } catch (Exception e) {
            // ESN migration trick
            LOGGER.warn("Incorrect index positioned on accounts.emails. Ignoring.", e);
        }

        Mono.from(database.getCollection(USERS)
                .createIndex(new Document("domains.domain_id", 1)))
            .block();

        SEARCH_INDEXED_USER_FIELDS.forEach(field -> Mono.from(database.getCollection(USERS)
                .createIndex(new Document(field, 1), new IndexOptions()
                    .name(SEARCH_INDEX_PREFIX + field)
                    .collation(CollatedPrefixSearch.COLLATION)))
            .block());
    }

    private static void createDomainsCollection(MongoDatabase database) {
        if (!collectionExists(database, DOMAINS)) {
            Mono.from(database.createCollection(DOMAINS))
                .block();
        }

        Mono.from(database.getCollection(DOMAINS)
            .createIndex(new Document("name", 1), new IndexOptions().unique(true)))
            .block();
    }

    private static void createSecretLinksCollection(MongoDatabase database) {
        if (!collectionExists(database, SECRETLINKS)) {
            Mono.from(database.createCollection(SECRETLINKS))
                .block();
        }

        Mono.from(database.getCollection(SECRETLINKS)
                .createIndex(Indexes.ascending(MongoDBSecretLinkStore.FIELD_USER_ID,
                    MongoDBSecretLinkStore.FIELD_CALENDAR_HOME_ID,
                    MongoDBSecretLinkStore.FIELD_CALENDAR_ID), new IndexOptions().unique(true)))
            .block();

        Mono.from(database.getCollection(SECRETLINKS)
                .createIndex(Indexes.ascending(MongoDBSecretLinkStore.FIELD_TOKEN,
                    MongoDBSecretLinkStore.FIELD_CALENDAR_HOME_ID,
                    MongoDBSecretLinkStore.FIELD_CALENDAR_ID), new IndexOptions().unique(true)))
            .block();
    }

    private static void createAlarmEventLedgeCollection(MongoDatabase database) {
        if (!collectionExists(database, ALARM_EVENT_LEDGE)) {
            Mono.from(database.createCollection(ALARM_EVENT_LEDGE)).block();
        }
        MongoDBAlarmEventLedgerDAO.declareIndex(database.getCollection(ALARM_EVENT_LEDGE)).block();
    }

    private static void createAuthTicketsCollection(MongoDatabase database) {
        if (!collectionExists(database, AUTH_TICKETS)) {
            Mono.from(database.createCollection(AUTH_TICKETS)).block();
        }
        MongoDBTicketDAO.declareIndex(database.getCollection(AUTH_TICKETS)).block();
    }

    private static void createBookingLinksCollection(MongoDatabase database) {
        if (!collectionExists(database, BOOKING_LINKS)) {
            Mono.from(database.createCollection(BOOKING_LINKS)).block();
        }
        MongoDBBookingLinkDAO.declareIndex(database.getCollection(BOOKING_LINKS)).block();
    }

    private static void createBookingSlotClaimsCollection(MongoDatabase database) {
        if (!collectionExists(database, BOOKING_SLOT_CLAIMS)) {
            Mono.from(database.createCollection(BOOKING_SLOT_CLAIMS)).block();
        }
        MongoDBBookingSlotClaimDAO.declareIndex(database.getCollection(BOOKING_SLOT_CLAIMS)).block();
    }

    private static void createDomainSettingsCollection(MongoDatabase database) {
        if (!collectionExists(database, DOMAIN_SETTINGS)) {
            Mono.from(database.createCollection(DOMAIN_SETTINGS)).block();
        }
        MongoDBDomainSettingsDAO.declareIndex(database.getCollection(DOMAIN_SETTINGS)).block();
    }

    private static void createTeamCalendarCollection(MongoDatabase database) {
        if (!collectionExists(database, TEAM_CALENDAR)) {
            Mono.from(database.createCollection(TEAM_CALENDAR)).block();
        }
        MongoDBTeamCalendarRepository.declareIndex(database.getCollection(TEAM_CALENDAR)).block();
    }

    private static void createTeamAddressBookCollection(MongoDatabase database) {
        if (!collectionExists(database, TEAM_ADDRESS_BOOK)) {
            Mono.from(database.createCollection(TEAM_ADDRESS_BOOK)).block();
        }
        MongoDBTeamAddressBookRepository.declareIndex(database.getCollection(TEAM_ADDRESS_BOOK)).block();
    }

    private static void createTombstonesCollection(MongoDatabase database) {
        if (!collectionExists(database, TOMBSTONES)) {
            Mono.from(database.createCollection(TOMBSTONES)).block();
        }
        MongoDBTombstoneRepository.declareIndex(database.getCollection(TOMBSTONES)).block();
    }

    private static void createEventTokensCollection(MongoDatabase database) {
        if (!collectionExists(database, EVENT_TOKENS)) {
            Mono.from(database.createCollection(EVENT_TOKENS)).block();
        }
        MongoDBEventTokenDAO.declareIndex(database.getCollection(EVENT_TOKENS)).block();
    }

    private static boolean collectionExists(MongoDatabase database, String collectionName) {
        return Flux.from(database.listCollectionNames())
            .filter(collectionName::equals)
            .next()
            .blockOptional()
            .isPresent();
    }
}
