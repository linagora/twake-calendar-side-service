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

package com.linagora.calendar.app;

import static com.linagora.calendar.saas.TWPCalendarSettingsModule.TWP_CALENDAR_SETTINGS_AGGREGATE_MODULE;
import static com.linagora.calendar.saas.TWPCalendarSubscriptionModule.TWP_CALENDAR_SUBSCRIPTION_AGGREGATE_MODULE;

import java.util.Optional;

import org.apache.james.ExtraProperties;
import org.apache.james.UserEntityValidator;
import org.apache.james.data.LdapUsersRepositoryModule;
import org.apache.james.events.EventBus;
import org.apache.james.events.EventDeadLetters;
import org.apache.james.events.InVMEventBus;
import org.apache.james.events.MemoryEventDeadLetters;
import org.apache.james.events.RetryBackoffConfiguration;
import org.apache.james.events.delivery.EventDelivery;
import org.apache.james.events.delivery.InVmEventDelivery;
import org.apache.james.json.DTOConverter;
import org.apache.james.mailbox.DelegatedSendAs;
import org.apache.james.modules.mailbox.OpenSearchMailboxConfigurationModule;
import org.apache.james.modules.server.DNSServiceModule;
import org.apache.james.modules.server.NoJwtModule;
import org.apache.james.modules.server.TaskManagerModule;
import org.apache.james.modules.server.WebAdminServerModule;
import org.apache.james.protocols.lib.netty.CertificateReloadable;
import org.apache.james.server.task.json.dto.AdditionalInformationDTO;
import org.apache.james.server.task.json.dto.AdditionalInformationDTOModule;
import org.apache.james.server.task.json.dto.TaskDTO;
import org.apache.james.server.task.json.dto.TaskDTOModule;
import org.apache.james.task.Task;
import org.apache.james.task.TaskExecutionDetails;
import org.apache.james.user.api.DeleteUserDataTaskStep;
import org.apache.james.webadmin.Routes;
import org.apache.james.webadmin.UserCondition;
import org.apache.james.webadmin.dropwizard.MetricsRoutes;
import org.apache.james.webadmin.routes.DomainsRoutes;
import org.apache.james.webadmin.routes.UserRoutes;

import com.google.common.collect.ImmutableList;
import com.google.inject.AbstractModule;
import com.google.inject.Module;
import com.google.inject.Scopes;
import com.google.inject.TypeLiteral;
import com.google.inject.multibindings.MapBinder;
import com.google.inject.multibindings.Multibinder;
import com.google.inject.multibindings.OptionalBinder;
import com.google.inject.name.Names;
import com.google.inject.util.Modules;
import com.linagora.calendar.amqp.CalendarAmqpModule;
import com.linagora.calendar.amqppublish.AmqpPublishApiModule;
import com.linagora.calendar.app.modules.AlarmEventModule;
import com.linagora.calendar.app.modules.CommonContactsModule;
import com.linagora.calendar.app.modules.DeleteUserDataRoutesModule;
import com.linagora.calendar.app.modules.MemoryAutoCompleteModule;
import com.linagora.calendar.app.modules.MemoryUserModule;
import com.linagora.calendar.app.modules.OpenSearchClientModule;
import com.linagora.calendar.app.modules.TwakeCalendarRabbitMQModule;
import com.linagora.calendar.commoncontacts.api.CommonContactsApiModule;
import com.linagora.calendar.dav.DavModule;
import com.linagora.calendar.restapi.MeetRestApiModule;
import com.linagora.calendar.restapi.RestApiModule;
import com.linagora.calendar.restapi.TDriveRestApiModule;
import com.linagora.calendar.saas.TWPCalendarMemberUpdateModule;
import com.linagora.calendar.saas.TWPCalendarUserCreationModule;
import com.linagora.calendar.saas.TWPCalendarUserDeletionModule;
import com.linagora.calendar.saas.drive.configuration.TDriveModule;
import com.linagora.calendar.saas.meet.MeetIntegrationModule;
import com.linagora.calendar.smtp.SmtpModule;
import com.linagora.calendar.storage.CaffeineOIDCTokenCache;
import com.linagora.calendar.storage.FileUploadConfigurationModule;
import com.linagora.calendar.storage.MemoryStorageModule;
import com.linagora.calendar.storage.OIDCTokenCache;
import com.linagora.calendar.storage.OIDCTokenCacheConfigurationModule;
import com.linagora.calendar.storage.OpenPaaSUserDeletionTaskStep;
import com.linagora.calendar.storage.TechnicalUserTokenModule;
import com.linagora.calendar.storage.booking.BookingLinkDeletionTaskStep;
import com.linagora.calendar.storage.configuration.ReadOnlyPropertyProviderModule;
import com.linagora.calendar.storage.configuration.UserConfigurationDeletionTaskStep;
import com.linagora.calendar.storage.eventsearch.CalendarSearchDeletionTaskStep;
import com.linagora.calendar.storage.eventsearch.MemoryCalendarSearchService;
import com.linagora.calendar.storage.ldap.LdapStorageModule;
import com.linagora.calendar.storage.mongodb.MongoDBStorageModule;
import com.linagora.calendar.storage.opensearch.ContactAutocompleteOpenSearchModule;
import com.linagora.calendar.storage.opensearch.OpensearchCalendarSearchModule;
import com.linagora.calendar.storage.redis.RedisCommonModule;
import com.linagora.calendar.storage.redis.RedisEventBusModule;
import com.linagora.calendar.storage.redis.RedisOIDCModule;
import com.linagora.calendar.storage.secretlink.SecretLinkDeletionTaskStep;
import com.linagora.calendar.storage.unsent.UnsentMailDeletionTaskStep;
import com.linagora.calendar.twakeactivity.TwakeActivityModule;
import com.linagora.calendar.twakespace.TwakeSpaceModule;
import com.linagora.calendar.webadmin.CalendarRoutesModule;
import com.linagora.calendar.webadmin.CommonContactRepublishRouteModule;
import com.linagora.calendar.webadmin.ContactAutocompleteRouteModule;
import com.linagora.calendar.webadmin.DomainMembersSyncRouteModule;
import com.linagora.calendar.webadmin.DomainTasksModule;
import com.linagora.calendar.webadmin.LdapUsersImportRouteModule;
import com.linagora.tmail.james.jmap.module.OSContactAutoCompleteModule;
import com.linagora.tmail.saas.rabbitmq.TWPRabbitMQModule;

public class TwakeCalendarMain {
    public static final Module WEBADMIN = Modules.combine(
        new WebAdminServerModule(),
        new NoJwtModule(),
        new CalendarRoutesModule(),
        new ContactAutocompleteRouteModule(),
        new DomainTasksModule(),
        new DeleteUserDataRoutesModule(),
        binder -> Multibinder.newSetBinder(binder, Routes.class).addBinding().to(MetricsRoutes.class),
        binder -> Multibinder.newSetBinder(binder, Routes.class).addBinding().to(DomainsRoutes.class),
        binder -> Multibinder.newSetBinder(binder, Routes.class).addBinding().to(UserRoutes.class),
        // UserRoutes needs this optional binding: James declares it in DataRoutesModules, which is not used here
        binder -> OptionalBinder.newOptionalBinder(binder, DelegatedSendAs.class),
        binder -> {
            Multibinder<DeleteUserDataTaskStep> multibinder = Multibinder.newSetBinder(binder, DeleteUserDataTaskStep.class);
            multibinder.addBinding().to(OpenPaaSUserDeletionTaskStep.class);
            multibinder.addBinding().to(CalendarSearchDeletionTaskStep.class);
            multibinder.addBinding().to(BookingLinkDeletionTaskStep.class);
            multibinder.addBinding().to(UserConfigurationDeletionTaskStep.class);
            multibinder.addBinding().to(SecretLinkDeletionTaskStep.class);
            multibinder.addBinding().to(UnsentMailDeletionTaskStep.class);
        },
        binder -> MapBinder.newMapBinder(binder, String.class, UserCondition.class),
        binder -> binder.bind(UserEntityValidator.class).toInstance(UserEntityValidator.NOOP),
        binder -> Multibinder.newSetBinder(binder, CertificateReloadable.Factory.class),
        binder -> Multibinder.newSetBinder(binder, new TypeLiteral<TaskDTOModule<? extends Task, ? extends TaskDTO>>() {}),
        binder -> Multibinder.newSetBinder(binder, new TypeLiteral<DTOConverter<TaskExecutionDetails.AdditionalInformation, AdditionalInformationDTO>>() {}),
        binder -> Multibinder.newSetBinder(binder, new TypeLiteral<AdditionalInformationDTOModule<? extends TaskExecutionDetails.AdditionalInformation, ? extends AdditionalInformationDTO>>() {}),
        binder -> Multibinder.newSetBinder(binder, new TypeLiteral<AdditionalInformationDTOModule<? extends TaskExecutionDetails.AdditionalInformation, ? extends AdditionalInformationDTO>>() {}, Names.named("webadmin-dto")));

    public static void main(String[] args) throws Exception {
        TwakeCalendarConfiguration build = TwakeCalendarConfiguration.builder()
            .useWorkingDirectoryEnvProperty()
            .build();
        TwakeCalendarGuiceServer server = createServer(build);
        main(server);
    }

    static void main(TwakeCalendarGuiceServer server) throws Exception {
        server.start();

        Runtime.getRuntime().addShutdownHook(new Thread(server::stop));
    }

    public static TwakeCalendarGuiceServer createServer(TwakeCalendarConfiguration configuration) {
        ExtraProperties.initialize();

        return TwakeCalendarGuiceServer.forConfiguration(configuration)
            .combineWith(Modules.combine(
                new DNSServiceModule(),
                chooseDb(configuration.dbChoice()),
                chooseAutoComplete(configuration.autoCompleteChoice())
                    .calendarEventSearch(configuration.calendarEventSearchChoice()),
                chooseUsersModule(configuration.userChoice()),
                chooseCacheAndPubSub(configuration.redisEnabled()),
                chooseTWPCalendarSetting(configuration.twpSettingEnabled()),
                chooseCommonContacts(configuration.commonContactsEnabled()),
                chooseSaaSSubscription(configuration.saasSubscriptionEnabled()),
                chooseMeet(configuration.meetEnabled()),
                chooseTDrive(configuration.tdriveEnabled()),
                chooseTwakeSpace(configuration.twakeSpaceEnabled(), configuration.dbChoice()),
                chooseTwakeActivity(configuration.twakeActivityEnabled()),
                new FileUploadConfigurationModule(),
                new RestApiModule(configuration.addressBookContactSearchEnabled()),
                new CommonContactsApiModule(),
                new AmqpPublishApiModule(),
                new TaskManagerModule(),
                new DavModule(),
                new CalendarAmqpModule(),
                new TwakeCalendarRabbitMQModule(),
                new TechnicalUserTokenModule(),
                new AlarmEventModule(),
                new SmtpModule(),
                WEBADMIN));
    }

    @FunctionalInterface
    private interface RequireCalendarEventSearchModule {
        Module calendarEventSearch(TwakeCalendarConfiguration.CalendarEventSearchChoice calendarEventSearchChoice);
    }

    private static RequireCalendarEventSearchModule chooseAutoComplete(TwakeCalendarConfiguration.AutoCompleteChoice autoCompleteChoice) {
        return calendarEventSearchChoice -> {

            boolean useOpenSearch = autoCompleteChoice == TwakeCalendarConfiguration.AutoCompleteChoice.OPENSEARCH
                || calendarEventSearchChoice == TwakeCalendarConfiguration.CalendarEventSearchChoice.OPENSEARCH;

            ImmutableList.Builder<Module> modules = ImmutableList.builder();

            if (useOpenSearch) {
                modules.add(new OpenSearchClientModule());
            }

            switch (autoCompleteChoice) {
                case MEMORY -> modules.add(new MemoryAutoCompleteModule());
                case OPENSEARCH -> modules.add(Modules.override(new MemoryAutoCompleteModule())
                    .with(new OSContactAutoCompleteModule(), new OpenSearchMailboxConfigurationModule(),
                        new ContactAutocompleteOpenSearchModule()));
            }

            switch (calendarEventSearchChoice) {
                case MEMORY -> modules.add(MemoryCalendarSearchService.MODULE);
                case OPENSEARCH -> {
                    modules.add(new OpensearchCalendarSearchModule());
                    if (autoCompleteChoice == TwakeCalendarConfiguration.AutoCompleteChoice.MEMORY) {
                        modules.add(OpensearchCalendarSearchModule.OPEN_SEARCH_CONFIGURATION_MODULE);
                    }
                }
            }

            return Modules.combine(modules.build());
        };
    }

    private static Module chooseDb(TwakeCalendarConfiguration.DbChoice autoCompleteChoice) {
        return switch (autoCompleteChoice) {
            case MEMORY -> new MemoryStorageModule();
            case MONGODB -> new MongoDBStorageModule();
        };
    }

    public static Module chooseUsersModule(TwakeCalendarConfiguration.UserChoice userChoice) {
        return switch (userChoice) {
            case MEMORY -> new MemoryUserModule();
            case LDAP -> Modules.combine(
                Modules.override(new MemoryUserModule())
                    .with(new LdapUsersRepositoryModule(), new LdapStorageModule()),
                new DomainMembersSyncRouteModule(), new LdapUsersImportRouteModule());
        };
    }

    public static Module chooseCacheAndPubSub(boolean redisEnabled) {
        if (redisEnabled) {
            return Modules.combine(new RedisCommonModule(),
                new OIDCTokenCacheConfigurationModule(),
                new RedisOIDCModule(),
                new RedisEventBusModule());
        }
        return new AbstractModule() {
            @Override
            protected void configure() {
                install(new OIDCTokenCacheConfigurationModule());
                bind(CaffeineOIDCTokenCache.class).in(Scopes.SINGLETON);
                bind(OIDCTokenCache.class).to(CaffeineOIDCTokenCache.class);
                bind(RetryBackoffConfiguration.class).toInstance(RetryBackoffConfiguration.DEFAULT);
                bind(EventBus.Configuration.class).toInstance(new EventBus.Configuration(EventBus.DEFAULT_MAX_CONCURRENCY, Optional.empty()));
                bind(EventDelivery.class).to(InVmEventDelivery.class);
                bind(EventDeadLetters.class).to(MemoryEventDeadLetters.class);
                bind(EventBus.class).to(InVMEventBus.class);
                bind(InVMEventBus.class).in(Scopes.SINGLETON);
                bind(MemoryEventDeadLetters.class).in(Scopes.SINGLETON);
            }
        };
    }

    public static Module chooseTWPCalendarSetting(boolean enabled) {
        if (enabled) {
            return Modules.combine(TWP_CALENDAR_SETTINGS_AGGREGATE_MODULE,
                new TWPRabbitMQModule(),
                new TWPCalendarUserCreationModule(),
                new TWPCalendarMemberUpdateModule(),
                new TWPCalendarUserDeletionModule(),
                ReadOnlyPropertyProviderModule.WITH_READ_ONLY_LANGUAGE);
        }

        return ReadOnlyPropertyProviderModule.EMPTY;
    }

    public static Module chooseCommonContacts(boolean enabled) {
        if (enabled) {
            return Modules.combine(new CommonContactsModule(), new CommonContactRepublishRouteModule());
        }
        return Modules.EMPTY_MODULE;
    }

    public static Module chooseMeet(boolean enabled) {
        if (enabled) {
            return Modules.combine(new MeetIntegrationModule(), new MeetRestApiModule());
        }
        return Modules.EMPTY_MODULE;
    }

    public static Module chooseTDrive(boolean enabled) {
        if (enabled) {
            return Modules.combine(new TDriveModule(), new TDriveRestApiModule());
        }
        return Modules.EMPTY_MODULE;
    }

    public static Module chooseTwakeSpace(boolean enabled, TwakeCalendarConfiguration.DbChoice dbChoice) {
        if (enabled) {
            return Modules.combine(new TwakeSpaceModule(), switch (dbChoice) {
                case MEMORY -> TwakeSpaceModule.MEMORY_STORAGE;
                case MONGODB -> TwakeSpaceModule.MONGODB_STORAGE;
            });
        }
        return Modules.EMPTY_MODULE;
    }

    public static Module chooseTwakeActivity(boolean enabled) {
        if (enabled) {
            return new TwakeActivityModule();
        }
        return Modules.EMPTY_MODULE;
    }

    public static Module chooseSaaSSubscription(boolean enabled) {
        if (enabled) {
            return TWP_CALENDAR_SUBSCRIPTION_AGGREGATE_MODULE;
        }
        return Modules.EMPTY_MODULE;
    }

}
