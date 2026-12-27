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

package com.linagora.calendar.webadmin;

import static com.linagora.calendar.webadmin.CalendarUserTaskRoutes.USER_TASKS;

import java.io.FileNotFoundException;

import jakarta.inject.Singleton;

import org.apache.commons.configuration2.ex.ConfigurationException;
import org.apache.james.server.task.json.dto.AdditionalInformationDTO;
import org.apache.james.server.task.json.dto.AdditionalInformationDTOModule;
import org.apache.james.task.MemoryTaskManager;
import org.apache.james.task.TaskExecutionDetails;
import org.apache.james.task.TaskManager;
import org.apache.james.utils.PropertiesProvider;
import org.apache.james.webadmin.Routes;
import org.apache.james.webadmin.dto.DTOModuleInjections;
import org.apache.james.webadmin.mdc.RequestLogger;
import org.apache.james.webadmin.tasks.TaskFromRequestRegistry;

import com.google.inject.AbstractModule;
import com.google.inject.Provides;
import com.google.inject.Scopes;
import com.google.inject.multibindings.Multibinder;
import com.google.inject.multibindings.OptionalBinder;
import com.google.inject.multibindings.ProvidesIntoSet;
import com.google.inject.name.Named;
import com.google.inject.name.Names;
import com.linagora.calendar.webadmin.service.DomainAddressBookCopyService;
import com.linagora.calendar.webadmin.task.AddMissingFieldsTaskAdditionalInformationDTO;
import com.linagora.calendar.webadmin.task.AddressBookImportTaskAdditionalInformationDTO;
import com.linagora.calendar.webadmin.task.AlarmScheduleTaskAdditionalInformationDTO;
import com.linagora.calendar.webadmin.task.BookingLinkEventDeletionTaskAdditionalInformationDTO;
import com.linagora.calendar.webadmin.task.CalendarArchivalTaskAdditionalInformationDTO;
import com.linagora.calendar.webadmin.task.CalendarEventsReindexTaskAdditionalInformationDTO;
import com.linagora.calendar.webadmin.task.CalendarImportTaskAdditionalInformationDTO;
import com.linagora.calendar.webadmin.task.DomainAddressBookClearTaskAdditionalInformationDTO;
import com.linagora.calendar.webadmin.task.DomainAddressBookImportTaskAdditionalInformationDTO;
import com.linagora.calendar.webadmin.task.DomainCalendarImportTaskAdditionalInformationDTO;
import com.linagora.calendar.webadmin.task.SyncChangeLogPruneTaskAdditionalInformationDTO;
import com.linagora.calendar.webadmin.task.UnsentMailDeletionTaskAdditionalInformationDTO;
import com.linagora.calendar.webadmin.task.UnsentMailPurgeTaskAdditionalInformationDTO;
import com.linagora.calendar.webadmin.task.UnsentMailResendTaskAdditionalInformationDTO;

public class CalendarRoutesModule extends AbstractModule {
    public static final String USER_CALENDAR_TASKS_KEY = "USER_CALENDAR";
    public static final String CALENDAR_TASKS_KEY = "CALENDAR";

    @Override
    protected void configure() {
        Multibinder<Routes> routesMultibinder = Multibinder.newSetBinder(binder(), Routes.class);
        routesMultibinder.addBinding().to(CalendarUserRoutes.class);
        routesMultibinder.addBinding().to(CalendarUserTaskRoutes.class);
        routesMultibinder.addBinding().to(CalendarChannelLogoutRoutes.class);
        routesMultibinder.addBinding().to(CalendarRoutes.class);
        routesMultibinder.addBinding().to(ResourceRoutes.class);
        routesMultibinder.addBinding().to(TeamCalendarRoutes.class);
        routesMultibinder.addBinding().to(TeamCalendarMemberRoutes.class);
        routesMultibinder.addBinding().to(TeamAddressBookRoutes.class);
        routesMultibinder.addBinding().to(DomainAdminRoutes.class);
        routesMultibinder.addBinding().to(DomainRegisteredUsersRoutes.class);
        routesMultibinder.addBinding().to(DomainSettingsRoutes.class);
        routesMultibinder.addBinding().to(UserCalendarRoutes.class);
        routesMultibinder.addBinding().to(UserAddressBookRoutes.class);
        routesMultibinder.addBinding().to(DomainAddressBookRoutes.class);
        routesMultibinder.addBinding().to(BookingLinkUserRoutes.class);
        routesMultibinder.addBinding().to(UnsentMailRoutes.class);
        routesMultibinder.addBinding().to(SyncChangeLogRoutes.class);

        Multibinder.newSetBinder(binder(), RequestLogger.class).addBinding().to(SensitiveRequestLogger.class);

        bind(MemoryTaskManager.class).in(Scopes.SINGLETON);
        bind(TaskManager.class).to(MemoryTaskManager.class);

        bind(CalendarRoutes.CalendarEventsReindexRequestToTask.class).in(Scopes.SINGLETON);
        bind(CalendarRoutes.AlarmScheduleRequestToTask.class).in(Scopes.SINGLETON);
        bind(CalendarRoutes.ArchiveRequestToTask.class).in(Scopes.SINGLETON);
        bind(CalendarRoutes.UserArchiveRequestToTask.class).in(Scopes.SINGLETON);

        Multibinder<TaskFromRequestRegistry.TaskRegistration> taskRegistrationMultibinder = Multibinder.newSetBinder(binder(), TaskFromRequestRegistry.TaskRegistration.class, Names.named(CALENDAR_TASKS_KEY));
        taskRegistrationMultibinder.addBinding().to(CalendarRoutes.CalendarEventsReindexRequestToTask.class);
        taskRegistrationMultibinder.addBinding().to(CalendarRoutes.AlarmScheduleRequestToTask.class);
        taskRegistrationMultibinder.addBinding().to(CalendarRoutes.ArchiveRequestToTask.class);

        Multibinder.newSetBinder(binder(), TaskFromRequestRegistry.TaskRegistration.class, Names.named(USER_TASKS));

        Multibinder<TaskFromRequestRegistry.TaskRegistration> userCalendarTaskRegistrationMultibinder = Multibinder.newSetBinder(binder(), TaskFromRequestRegistry.TaskRegistration.class, Names.named(USER_CALENDAR_TASKS_KEY));
        userCalendarTaskRegistrationMultibinder.addBinding().to(CalendarRoutes.UserArchiveRequestToTask.class);

        // Solely bound when relying on the LDAP users repository
        OptionalBinder.newOptionalBinder(binder(), DomainAddressBookCopyService.class);
    }

    @Provides
    @Singleton
    WebAdminImportConfiguration provideWebAdminImportConfiguration(PropertiesProvider propertiesProvider) throws ConfigurationException {
        try {
            return WebAdminImportConfiguration.parse(propertiesProvider.getConfiguration("configuration"));
        } catch (FileNotFoundException e) {
            return WebAdminImportConfiguration.DEFAULT;
        }
    }

    @Named(DTOModuleInjections.WEBADMIN_DTO)
    @ProvidesIntoSet
    public AdditionalInformationDTOModule<? extends TaskExecutionDetails.AdditionalInformation, ? extends AdditionalInformationDTO> calendarEventsReindexTaskAdditionalInformation() {
        return CalendarEventsReindexTaskAdditionalInformationDTO.module();
    }

    @Named(DTOModuleInjections.WEBADMIN_DTO)
    @ProvidesIntoSet
    public AdditionalInformationDTOModule<? extends TaskExecutionDetails.AdditionalInformation, ? extends AdditionalInformationDTO> alarmScheduleTaskAdditionalInformation() {
        return AlarmScheduleTaskAdditionalInformationDTO.module();
    }

    @Named(DTOModuleInjections.WEBADMIN_DTO)
    @ProvidesIntoSet
    public AdditionalInformationDTOModule<? extends TaskExecutionDetails.AdditionalInformation, ? extends AdditionalInformationDTO> addMissingFieldsTaskAdditionalInformation() {
        return AddMissingFieldsTaskAdditionalInformationDTO.module();
    }

    @Named(DTOModuleInjections.WEBADMIN_DTO)
    @ProvidesIntoSet
    public AdditionalInformationDTOModule<? extends TaskExecutionDetails.AdditionalInformation, ? extends AdditionalInformationDTO> calendarArchivalTaskAdditionalInformation() {
        return CalendarArchivalTaskAdditionalInformationDTO.module();
    }

    @Named(DTOModuleInjections.WEBADMIN_DTO)
    @ProvidesIntoSet
    public AdditionalInformationDTOModule<? extends TaskExecutionDetails.AdditionalInformation, ? extends AdditionalInformationDTO> bookingLinkEventDeletionTaskAdditionalInformation() {
        return BookingLinkEventDeletionTaskAdditionalInformationDTO.module();
    }

    @Named(DTOModuleInjections.WEBADMIN_DTO)
    @ProvidesIntoSet
    public AdditionalInformationDTOModule<? extends TaskExecutionDetails.AdditionalInformation, ? extends AdditionalInformationDTO> unsentMailResendTaskAdditionalInformation() {
        return UnsentMailResendTaskAdditionalInformationDTO.module();
    }

    @Named(DTOModuleInjections.WEBADMIN_DTO)
    @ProvidesIntoSet
    public AdditionalInformationDTOModule<? extends TaskExecutionDetails.AdditionalInformation, ? extends AdditionalInformationDTO> unsentMailDeletionTaskAdditionalInformation() {
        return UnsentMailDeletionTaskAdditionalInformationDTO.module();
    }

    @Named(DTOModuleInjections.WEBADMIN_DTO)
    @ProvidesIntoSet
    public AdditionalInformationDTOModule<? extends TaskExecutionDetails.AdditionalInformation, ? extends AdditionalInformationDTO> unsentMailPurgeTaskAdditionalInformation() {
        return UnsentMailPurgeTaskAdditionalInformationDTO.module();
    }

    @Named(DTOModuleInjections.WEBADMIN_DTO)
    @ProvidesIntoSet
    public AdditionalInformationDTOModule<? extends TaskExecutionDetails.AdditionalInformation, ? extends AdditionalInformationDTO> syncChangeLogPruneTaskAdditionalInformation() {
        return SyncChangeLogPruneTaskAdditionalInformationDTO.module();
    }

    @Named(DTOModuleInjections.WEBADMIN_DTO)
    @ProvidesIntoSet
    public AdditionalInformationDTOModule<? extends TaskExecutionDetails.AdditionalInformation, ? extends AdditionalInformationDTO> calendarImportTaskAdditionalInformation() {
        return CalendarImportTaskAdditionalInformationDTO.module();
    }

    @Named(DTOModuleInjections.WEBADMIN_DTO)
    @ProvidesIntoSet
    public AdditionalInformationDTOModule<? extends TaskExecutionDetails.AdditionalInformation, ? extends AdditionalInformationDTO> addressBookImportTaskAdditionalInformation() {
        return AddressBookImportTaskAdditionalInformationDTO.module();
    }

    @Named(DTOModuleInjections.WEBADMIN_DTO)
    @ProvidesIntoSet
    public AdditionalInformationDTOModule<? extends TaskExecutionDetails.AdditionalInformation, ? extends AdditionalInformationDTO> domainCalendarImportTaskAdditionalInformation() {
        return DomainCalendarImportTaskAdditionalInformationDTO.module();
    }

    @Named(DTOModuleInjections.WEBADMIN_DTO)
    @ProvidesIntoSet
    public AdditionalInformationDTOModule<? extends TaskExecutionDetails.AdditionalInformation, ? extends AdditionalInformationDTO> domainAddressBookImportTaskAdditionalInformation() {
        return DomainAddressBookImportTaskAdditionalInformationDTO.module();
    }

    @Named(DTOModuleInjections.WEBADMIN_DTO)
    @ProvidesIntoSet
    public AdditionalInformationDTOModule<? extends TaskExecutionDetails.AdditionalInformation, ? extends AdditionalInformationDTO> domainAddressBookClearTaskAdditionalInformation() {
        return DomainAddressBookClearTaskAdditionalInformationDTO.module();
    }
}
