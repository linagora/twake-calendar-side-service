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

package com.linagora.calendar.storage;

import java.io.FileNotFoundException;

import org.apache.james.core.Domain;
import org.apache.james.core.healthcheck.HealthCheck;
import org.apache.james.domainlist.api.DomainList;
import org.apache.james.events.EventBus;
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
import com.linagora.calendar.storage.booking.BookingLinkDAO;
import com.linagora.calendar.storage.booking.BookingSlotClaimDAO;
import com.linagora.calendar.storage.booking.EventBusBookingLinkDAO;
import com.linagora.calendar.storage.booking.MemoryBookingLinkDAO;
import com.linagora.calendar.storage.booking.MemoryBookingSlotClaimDAO;
import com.linagora.calendar.storage.configuration.UserConfigurationDAO;
import com.linagora.calendar.storage.eventsearch.CalendarSearchService;
import com.linagora.calendar.storage.eventsearch.MemoryCalendarSearchService;
import com.linagora.calendar.storage.eventtoken.EventTokenDAO;
import com.linagora.calendar.storage.eventtoken.MemoryEventTokenDAO;
import com.linagora.calendar.storage.secretlink.MemorySecretLinkStore;
import com.linagora.calendar.storage.secretlink.SecretLinkStore;
import com.linagora.calendar.storage.unsent.MemoryUnsentMailRepository;
import com.linagora.calendar.storage.unsent.UnsentMailHealthCheck;
import com.linagora.calendar.storage.unsent.UnsentMailRepository;
import com.linagora.tmail.james.jmap.ticket.MemoryTicketStore;
import com.linagora.tmail.james.jmap.ticket.TicketStore;

public class MemoryStorageModule extends AbstractModule {
    @Override
    protected void configure() {
        bind(MemoryOpenPaaSUserDAO.class).in(Scopes.SINGLETON);
        bind(MemoryOpenPaaSDomainDAO.class).in(Scopes.SINGLETON);
        bind(MemoryUserConfigurationDAO.class).in(Scopes.SINGLETON);
        bind(MemoryOpenPaaSDomainAdminDAO.class).in(Scopes.SINGLETON);

        bind(OpenPaaSDomainDAO.class).to(MemoryOpenPaaSDomainDAO.class);
        bind(OpenPaaSUserDAO.class).to(MemoryOpenPaaSUserDAO.class);
        bind(OpenPaaSDomainAdminDAO.class).to(MemoryOpenPaaSDomainAdminDAO.class);

        bind(OpenPaaSDomainList.class).in(Scopes.SINGLETON);
        bind(DomainList.class).to(OpenPaaSDomainList.class);

        bind(UserConfigurationDAO.class).to(MemoryUserConfigurationDAO.class);

        bind(MemoryUploadedFileDAO.class).in(Scopes.SINGLETON);
        bind(UploadedFileDAO.class).to(MemoryUploadedFileDAO.class);

        bind(MemorySecretLinkStore.class).in(Scopes.SINGLETON);
        bind(SecretLinkStore.class).to(MemorySecretLinkStore.class);

        bind(MemoryCalendarSearchService.class).in(Scopes.SINGLETON);
        bind(CalendarSearchService.class).to(MemoryCalendarSearchService.class);

        bind(MemoryAlarmEventDAO.class).in(Scopes.SINGLETON);
        bind(AlarmEventDAO.class).to(MemoryAlarmEventDAO.class);

        bind(AlarmEventLeaseProvider.class).toInstance(AlarmEventLeaseProvider.NOOP);

        bind(MemoryResourceDAO.class).in(Scopes.SINGLETON);
        bind(ResourceDAO.class).to(MemoryResourceDAO.class);

        bind(MemoryTeamCalendarRepository.class).in(Scopes.SINGLETON);
        bind(TeamCalendarRepository.class).to(MemoryTeamCalendarRepository.class);

        bind(MemoryTeamAddressBookRepository.class).in(Scopes.SINGLETON);
        bind(TeamAddressBookRepository.class).to(MemoryTeamAddressBookRepository.class);

        bind(MemoryTombstoneRepository.class).in(Scopes.SINGLETON);
        bind(TombstoneRepository.class).to(MemoryTombstoneRepository.class);

        bind(MemoryBookingLinkDAO.class).in(Scopes.SINGLETON);

        bind(MemoryEventTokenDAO.class).in(Scopes.SINGLETON);
        bind(EventTokenDAO.class).to(MemoryEventTokenDAO.class);

        bind(MemoryBookingSlotClaimDAO.class).in(Scopes.SINGLETON);
        bind(BookingSlotClaimDAO.class).to(MemoryBookingSlotClaimDAO.class);

        bind(MemoryTicketStore.class).in(Scopes.SINGLETON);
        bind(TicketStore.class).to(MemoryTicketStore.class);

        bind(MemoryDomainSettingsDAO.class).in(Scopes.SINGLETON);
        bind(DomainSettingsDAO.class).to(MemoryDomainSettingsDAO.class);

        bind(MemoryUnsentMailRepository.class).in(Scopes.SINGLETON);
        bind(UnsentMailRepository.class).to(MemoryUnsentMailRepository.class);

        Multibinder.newSetBinder(binder(), HealthCheck.class)
            .addBinding()
            .to(UnsentMailHealthCheck.class);
    }

    @Provides
    @Singleton
    BookingLinkDAO bookingLinkDAO(MemoryBookingLinkDAO delegate, EventBus eventBus) {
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

    @ProvidesIntoSet
    InitializationOperation addDomains(DomainConfiguration domainConfiguration, OpenPaaSDomainList domainList) {
        return InitilizationOperationBuilder
            .forClass(OpenPaaSDomainList.class)
            .init(() -> domainConfiguration.getDomains().forEach(domainList::addDomainLenient));
    }
}
