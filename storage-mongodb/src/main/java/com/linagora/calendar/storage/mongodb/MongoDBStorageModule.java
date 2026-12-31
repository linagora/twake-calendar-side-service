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

import java.io.FileNotFoundException;

import org.apache.james.core.Domain;
import org.apache.james.core.healthcheck.HealthCheck;
import org.apache.james.domainlist.api.DomainList;
import org.apache.james.events.EventBus;
import org.apache.james.metrics.api.MetricFactory;
import org.apache.james.utils.InitializationOperation;
import org.apache.james.utils.InitilizationOperationBuilder;
import org.apache.james.utils.PropertiesProvider;

import com.google.common.collect.ImmutableList;
import com.google.inject.AbstractModule;
import com.google.inject.Provides;
import com.google.inject.Scopes;
import com.google.inject.Singleton;
import com.google.inject.multibindings.Multibinder;
import com.google.inject.multibindings.ProvidesIntoSet;
import com.linagora.calendar.storage.AlarmEventDAO;
import com.linagora.calendar.storage.AlarmEventLeaseProvider;
import com.linagora.calendar.storage.DomainConfiguration;
import com.linagora.calendar.storage.DomainSettingsDAO;
import com.linagora.calendar.storage.OpenPaaSDomainAdminDAO;
import com.linagora.calendar.storage.OpenPaaSDomainDAO;
import com.linagora.calendar.storage.OpenPaaSDomainList;
import com.linagora.calendar.storage.OpenPaaSUserDAO;
import com.linagora.calendar.storage.ResourceDAO;
import com.linagora.calendar.storage.TeamAddressBookRepository;
import com.linagora.calendar.storage.TeamCalendarRepository;
import com.linagora.calendar.storage.TombstoneRepository;
import com.linagora.calendar.storage.UploadedFileDAO;
import com.linagora.calendar.storage.booking.BookingLinkDAO;
import com.linagora.calendar.storage.booking.BookingSlotClaimDAO;
import com.linagora.calendar.storage.booking.EventBusBookingLinkDAO;
import com.linagora.calendar.storage.configuration.UserConfigurationDAO;
import com.linagora.calendar.storage.eventtoken.EventTokenDAO;
import com.linagora.calendar.storage.secretlink.SecretLinkStore;
import com.linagora.calendar.storage.unsent.UnsentMailHealthCheck;
import com.linagora.calendar.storage.unsent.UnsentMailRepository;
import com.linagora.tmail.james.jmap.ticket.TicketStore;
import com.mongodb.reactivestreams.client.MongoDatabase;

public class MongoDBStorageModule extends AbstractModule {
    @Override
    protected void configure() {
        bind(MongoDBOpenPaaSUserDAO.class).in(Scopes.SINGLETON);
        bind(MongoDBOpenPaaSDomainDAO.class).in(Scopes.SINGLETON);

        bind(OpenPaaSDomainDAO.class).to(MongoDBOpenPaaSDomainDAO.class);
        bind(OpenPaaSDomainAdminDAO.class).to(MongoDBOpenPaaSDomainDAO.class);
        bind(OpenPaaSUserDAO.class).to(MongoDBOpenPaaSUserDAO.class);

        bind(OpenPaaSDomainList.class).in(Scopes.SINGLETON);
        bind(DomainList.class).to(OpenPaaSDomainList.class);

        bind(UserConfigurationDAO.class).to(MongoDBUserConfigurationDAO.class);

        bind(MongoDBUploadedFileDAO.class).in(Scopes.SINGLETON);
        bind(UploadedFileDAO.class).to(MongoDBUploadedFileDAO.class);

        bind(MongoDBSecretLinkStore.class).in(Scopes.SINGLETON);
        bind(SecretLinkStore.class).to(MongoDBSecretLinkStore.class);

        bind(MongoDBAlarmEventDAO.class).in(Scopes.SINGLETON);
        bind(AlarmEventDAO.class).to(MongoDBAlarmEventDAO.class);
        bind(MongoDBAlarmEventLedgerDAO.class).in(Scopes.SINGLETON);
        bind(MongoAlarmEventLeaseProvider.class).in(Scopes.SINGLETON);
        bind(AlarmEventLeaseProvider.class).to(MongoAlarmEventLeaseProvider.class);

        bind(ResourceDAO.class).to(MongoDBResourceDAO.class);

        bind(MongoDBTeamCalendarRepository.class).in(Scopes.SINGLETON);
        bind(TeamCalendarRepository.class).to(MongoDBTeamCalendarRepository.class);

        bind(MongoDBTeamAddressBookRepository.class).in(Scopes.SINGLETON);
        bind(TeamAddressBookRepository.class).to(MongoDBTeamAddressBookRepository.class);

        bind(MongoDBTombstoneRepository.class).in(Scopes.SINGLETON);
        bind(TombstoneRepository.class).to(MongoDBTombstoneRepository.class);

        bind(MongoDBTicketDAO.class).in(Scopes.SINGLETON);
        bind(TicketStore.class).to(MongoDBTicketDAO.class);

        bind(MongoDBBookingLinkDAO.class).in(Scopes.SINGLETON);

        bind(MongoDBEventTokenDAO.class).in(Scopes.SINGLETON);
        bind(EventTokenDAO.class).to(MongoDBEventTokenDAO.class);

        bind(MongoDBBookingSlotClaimDAO.class).in(Scopes.SINGLETON);
        bind(BookingSlotClaimDAO.class).to(MongoDBBookingSlotClaimDAO.class);

        bind(MongoDBDomainSettingsDAO.class).in(Scopes.SINGLETON);
        bind(DomainSettingsDAO.class).to(MongoDBDomainSettingsDAO.class);

        bind(MongoDBUnsentMailRepository.class).in(Scopes.SINGLETON);
        bind(UnsentMailRepository.class).to(MongoDBUnsentMailRepository.class);

        Multibinder<HealthCheck> healthCheckMultibinder = Multibinder.newSetBinder(binder(), HealthCheck.class);
        healthCheckMultibinder.addBinding().to(MongoDBHealthCheck.class);
        healthCheckMultibinder.addBinding().to(UnsentMailHealthCheck.class);
    }

    @Provides
    @Singleton
    BookingLinkDAO bookingLinkDAO(MongoDBBookingLinkDAO delegate, EventBus eventBus) {
        return new EventBusBookingLinkDAO(delegate, eventBus);
    }

    @Provides
    @Singleton
    DomainConfiguration domainConfiguration(PropertiesProvider propertiesProvider) throws Exception {
        try {
            return DomainConfiguration.parseConfiguration(propertiesProvider.getConfiguration("configuration"));
        } catch (FileNotFoundException e) {
            return new DomainConfiguration(ImmutableList.of(Domain.of("linagora.com")));
        }
    }

    @Provides
    @Singleton
    MongoDBConfiguration mongoConfiguration(PropertiesProvider propertiesProvider) throws Exception {
        try {
            return MongoDBConfiguration.parse(propertiesProvider.getConfiguration("configuration"));
        } catch (FileNotFoundException e) {
            return new MongoDBConfiguration("dummy", "ignored");
        }
    }

    @ProvidesIntoSet
    InitializationOperation addDomains(DomainConfiguration domainConfiguration, OpenPaaSDomainList domainList) {
        return InitilizationOperationBuilder
            .forClass(OpenPaaSDomainList.class)
            .init(() -> domainConfiguration.getDomains().forEach(domainList::addDomainLenient));
    }

    @Provides
    @Singleton
    MongoDatabase dataBase(MongoDBConfiguration configuration, MetricFactory metricFactory) {
        return MongoDBConnectionFactory.instantiateDB(configuration, metricFactory);
    }

    @ProvidesIntoSet
    InitializationOperation createCollectionsAndIndexes(MongoDBCollectionInitializer instance) {
        return InitilizationOperationBuilder
            .forClass(MongoDBCollectionInitializer.class)
            .init(instance::start);
    }
}
