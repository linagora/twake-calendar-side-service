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

package com.linagora.calendar.restapi;

import java.io.File;
import java.io.FileNotFoundException;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import jakarta.inject.Named;

import org.apache.commons.configuration2.Configuration;
import org.apache.commons.configuration2.ex.ConfigurationException;
import org.apache.commons.io.IOUtils;
import org.apache.james.core.Username;
import org.apache.james.filesystem.api.FileSystem;
import org.apache.james.jmap.JMAPRoutes;
import org.apache.james.jmap.http.AuthenticationStrategy;
import org.apache.james.jmap.http.Authenticator;
import org.apache.james.jwt.JwtConfiguration;
import org.apache.james.jwt.introspection.IntrospectionEndpoint;
import org.apache.james.mailbox.Authorizator;
import org.apache.james.mailbox.MailboxSession;
import org.apache.james.mailbox.SessionProvider;
import org.apache.james.metrics.api.MetricFactory;
import org.apache.james.utils.GuiceProbe;
import org.apache.james.utils.InitializationOperation;
import org.apache.james.utils.InitilizationOperationBuilder;
import org.apache.james.utils.PropertiesProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.github.fge.lambdas.Throwing;
import com.google.inject.AbstractModule;
import com.google.inject.Provides;
import com.google.inject.Scopes;
import com.google.inject.Singleton;
import com.google.inject.multibindings.Multibinder;
import com.google.inject.multibindings.OptionalBinder;
import com.google.inject.multibindings.ProvidesIntoSet;
import com.linagora.calendar.api.BookedEventTokenSigner;
import com.linagora.calendar.api.JwtSigner;
import com.linagora.calendar.api.JwtVerifier;
import com.linagora.calendar.api.MeetingConferenceLinkGenerator;
import com.linagora.calendar.api.ParticipationTokenSigner;
import com.linagora.calendar.restapi.auth.BasicAuthenticationStrategy;
import com.linagora.calendar.restapi.auth.JwtAuthenticationStrategy;
import com.linagora.calendar.restapi.auth.LemonCookieAuthenticationStrategy;
import com.linagora.calendar.restapi.auth.LemonCookieAuthenticationStrategy.ResolutionConfiguration;
import com.linagora.calendar.restapi.auth.OidcAuthenticationStrategy;
import com.linagora.calendar.restapi.auth.OidcEndpointsInfoResolver;
import com.linagora.calendar.restapi.auth.OidcFallbackCookieAuthenticationStrategy;
import com.linagora.calendar.restapi.auth.TrustedOrigins;
import com.linagora.calendar.restapi.routes.AvatarRoute;
import com.linagora.calendar.restapi.routes.BookedEventCancelRoute;
import com.linagora.calendar.restapi.routes.BookedEventGetRoute;
import com.linagora.calendar.restapi.routes.BookingLinkCreateRoute;
import com.linagora.calendar.restapi.routes.BookingLinkDeleteRoute;
import com.linagora.calendar.restapi.routes.BookingLinkGetRoute;
import com.linagora.calendar.restapi.routes.BookingLinkListRoute;
import com.linagora.calendar.restapi.routes.BookingLinkPatchRoute;
import com.linagora.calendar.restapi.routes.BookingLinkRequestAcknowledgementNotifier;
import com.linagora.calendar.restapi.routes.BookingLinkReservationRoute;
import com.linagora.calendar.restapi.routes.BookingLinkResetPublicIdRoute;
import com.linagora.calendar.restapi.routes.BookingLinkSlotsRoute;
import com.linagora.calendar.restapi.routes.BookingLinkSlotsService;
import com.linagora.calendar.restapi.routes.CalendarSearchConfiguration;
import com.linagora.calendar.restapi.routes.CalendarSearchRoute;
import com.linagora.calendar.restapi.routes.CalendarTicketRoutes;
import com.linagora.calendar.restapi.routes.CheckTechnicalUserTokenRoute;
import com.linagora.calendar.restapi.routes.ConfigurationRoute;
import com.linagora.calendar.restapi.routes.ContactSearchConfiguration;
import com.linagora.calendar.restapi.routes.ContactSearchRoute;
import com.linagora.calendar.restapi.routes.DavDiscoveryRoute;
import com.linagora.calendar.restapi.routes.DomainRoute;
import com.linagora.calendar.restapi.routes.DomainSettingsRoute;
import com.linagora.calendar.restapi.routes.DownloadCalendarRoute;
import com.linagora.calendar.restapi.routes.EntityRoute;
import com.linagora.calendar.restapi.routes.EventParticipationRoute;
import com.linagora.calendar.restapi.routes.EventTokenAddAttendeeRoute;
import com.linagora.calendar.restapi.routes.EventTokenConfiguration;
import com.linagora.calendar.restapi.routes.EventTokenCreateRoute;
import com.linagora.calendar.restapi.routes.EventTokenDeleteRoute;
import com.linagora.calendar.restapi.routes.EventTokenEventGetRoute;
import com.linagora.calendar.restapi.routes.EventTokenGetRoute;
import com.linagora.calendar.restapi.routes.EventTokenListRoute;
import com.linagora.calendar.restapi.routes.FileUploadRoute;
import com.linagora.calendar.restapi.routes.ImportIcsRewriter;
import com.linagora.calendar.restapi.routes.ImportResultNotifier;
import com.linagora.calendar.restapi.routes.ImportResultNotifier.ImportWebSocketNotifier;
import com.linagora.calendar.restapi.routes.ImportResultNotifier.SendMailNotifier;
import com.linagora.calendar.restapi.routes.ImportRoute;
import com.linagora.calendar.restapi.routes.JwtRoutes;
import com.linagora.calendar.restapi.routes.LegacyRoutes;
import com.linagora.calendar.restapi.routes.LogoRoute;
import com.linagora.calendar.restapi.routes.PeopleSearchRoute;
import com.linagora.calendar.restapi.routes.ProfileAvatarRoute;
import com.linagora.calendar.restapi.routes.ProfileUpdateRoute;
import com.linagora.calendar.restapi.routes.PublicAgendaCancellationNotifier;
import com.linagora.calendar.restapi.routes.PublicAgendaProposalNotifier;
import com.linagora.calendar.restapi.routes.ResourceIconRoute;
import com.linagora.calendar.restapi.routes.ResourceParticipationRoute;
import com.linagora.calendar.restapi.routes.ResourceRoute;
import com.linagora.calendar.restapi.routes.SecretLinkDownloadConfiguration;
import com.linagora.calendar.restapi.routes.SecretLinkResetRoute;
import com.linagora.calendar.restapi.routes.SecretLinkRoute;
import com.linagora.calendar.restapi.routes.TeamCalendarRoute;
import com.linagora.calendar.restapi.routes.ThemeRoute;
import com.linagora.calendar.restapi.routes.UserConfigurationPatchRoute;
import com.linagora.calendar.restapi.routes.UserConfigurationsRoute;
import com.linagora.calendar.restapi.routes.UserProfileRoute;
import com.linagora.calendar.restapi.routes.UserRoute;
import com.linagora.calendar.restapi.routes.UserSettingsConfiguration;
import com.linagora.calendar.restapi.routes.UsersRoute;
import com.linagora.calendar.restapi.routes.VisioMeetLinkGenerator;
import com.linagora.calendar.restapi.routes.WebsocketRoute;
import com.linagora.calendar.restapi.routes.configuration.FileConfigurationEntryResolver;
import com.linagora.calendar.restapi.routes.configuration.StoredConfigurationEntryResolver;
import com.linagora.calendar.restapi.routes.people.search.AddressBookContactSearchProvider;
import com.linagora.calendar.restapi.routes.people.search.ContactSearchProvider;
import com.linagora.calendar.restapi.routes.people.search.PeopleSearchProvider;
import com.linagora.calendar.restapi.routes.people.search.ResourceSearchProvider;
import com.linagora.calendar.restapi.routes.people.search.TeamCalendarSearchProvider;
import com.linagora.calendar.restapi.routes.people.search.UserSearchProvider;
import com.linagora.calendar.storage.SimpleSessionProvider;
import com.linagora.calendar.storage.TokenInfoResolver;
import com.linagora.calendar.storage.configuration.resolver.BusinessHoursSettingReader;
import com.linagora.calendar.storage.configuration.resolver.ConfigurationEntryResolver;
import com.linagora.calendar.storage.configuration.resolver.ConfigurationResolver;
import com.linagora.calendar.storage.configuration.resolver.ConstantConfigurationEntryResolver;
import com.linagora.calendar.storage.configuration.resolver.SettingsBasedResolver;
import com.linagora.calendar.storage.model.Aud;
import com.linagora.calendar.storage.secretlink.SecretLinkPermissionChecker;
import com.linagora.tmail.james.jmap.ticket.TicketAuthenticationStrategy;
import com.linagora.tmail.james.jmap.ticket.TicketManager;
import com.linagora.tmail.james.jmap.ticket.TicketStore;

public class RestApiModule extends AbstractModule {
    public static final Logger LOGGER = LoggerFactory.getLogger(RestApiModule.class);

    private static final boolean TICKET_IP_VALIDATION_DISABLED = false;
    private static final String TICKET_AUTHENTICATION_CHALLENGE_REALM = "ws";

    private final boolean addressBookContactSearchEnabled;

    public RestApiModule() {
        this(false);
    }

    public RestApiModule(boolean addressBookContactSearchEnabled) {
        this.addressBookContactSearchEnabled = addressBookContactSearchEnabled;
    }

    public interface Audiences {
        List<Aud> get();
    }

    @Override
    protected void configure() {
        install(new AssetModule());
        install(ResourceIconLoader.MODULE);
        install(LegacyRoutes.MODULE);
        Multibinder.newSetBinder(binder(), GuiceProbe.class).addBinding().to(RestApiServerProbe.class);
        bind(CalendarRestApiServer.class).in(Scopes.SINGLETON);

        OptionalBinder.newOptionalBinder(binder(), MeetingConferenceLinkGenerator.class)
            .setDefault().to(VisioMeetLinkGenerator.class);
        OptionalBinder.newOptionalBinder(binder(), ImportIcsRewriter.class)
            .setDefault().toInstance(ImportIcsRewriter.UNCHANGED);

        Multibinder<JMAPRoutes> routes = Multibinder.newSetBinder(binder(), JMAPRoutes.class);
        routes.addBinding().to(AvatarRoute.class);
        routes.addBinding().to(BookedEventCancelRoute.class);
        routes.addBinding().to(BookedEventGetRoute.class);
        routes.addBinding().to(BookingLinkCreateRoute.class);
        routes.addBinding().to(BookingLinkDeleteRoute.class);
        routes.addBinding().to(BookingLinkGetRoute.class);
        routes.addBinding().to(BookingLinkListRoute.class);
        routes.addBinding().to(BookingLinkPatchRoute.class);
        routes.addBinding().to(BookingLinkResetPublicIdRoute.class);
        routes.addBinding().to(BookingLinkSlotsRoute.class);
        routes.addBinding().to(BookingLinkReservationRoute.class);
        routes.addBinding().to(DavDiscoveryRoute.class);
        routes.addBinding().to(DomainRoute.class);
        routes.addBinding().to(DomainSettingsRoute.class);
        routes.addBinding().to(EntityRoute.class);
        routes.addBinding().to(EventTokenAddAttendeeRoute.class);
        routes.addBinding().to(EventTokenCreateRoute.class);
        routes.addBinding().to(EventTokenDeleteRoute.class);
        routes.addBinding().to(EventTokenEventGetRoute.class);
        routes.addBinding().to(EventTokenGetRoute.class);
        routes.addBinding().to(EventTokenListRoute.class);
        routes.addBinding().to(ThemeRoute.class);
        routes.addBinding().to(LogoRoute.class);
        routes.addBinding().to(JwtRoutes.class);
        routes.addBinding().to(ConfigurationRoute.class);
        routes.addBinding().to(PeopleSearchRoute.class);
        routes.addBinding().to(ProfileAvatarRoute.class);
        routes.addBinding().to(ProfileUpdateRoute.class);
        routes.addBinding().to(UserRoute.class);
        routes.addBinding().to(UserProfileRoute.class);
        routes.addBinding().to(UsersRoute.class);
        routes.addBinding().to(UserConfigurationsRoute.class);
        routes.addBinding().to(UserConfigurationPatchRoute.class);
        routes.addBinding().to(SecretLinkRoute.class);
        routes.addBinding().to(SecretLinkResetRoute.class);
        routes.addBinding().to(FileUploadRoute.class);
        routes.addBinding().to(DownloadCalendarRoute.class);
        routes.addBinding().to(ImportRoute.class);
        routes.addBinding().to(CalendarSearchRoute.class);
        routes.addBinding().to(ContactSearchRoute.class);
        routes.addBinding().to(CheckTechnicalUserTokenRoute.class);
        routes.addBinding().to(EventParticipationRoute.class);
        routes.addBinding().to(ResourceIconRoute.class);
        routes.addBinding().to(ResourceParticipationRoute.class);
        routes.addBinding().to(ResourceRoute.class);
        routes.addBinding().to(TeamCalendarRoute.class);
        routes.addBinding().to(CalendarTicketRoutes.class);
        routes.addBinding().to(WebsocketRoute.class);

        Multibinder<AuthenticationStrategy> authenticationStrategies = Multibinder.newSetBinder(binder(), AuthenticationStrategy.class);
        authenticationStrategies.addBinding().to(BasicAuthenticationStrategy.class);
        authenticationStrategies.addBinding().to(JwtAuthenticationStrategy.class);

        Multibinder<ConfigurationEntryResolver> configurationEntryResolvers = Multibinder.newSetBinder(binder(), ConfigurationEntryResolver.class);
        configurationEntryResolvers.addBinding().to(FileConfigurationEntryResolver.class);
        configurationEntryResolvers.addBinding().to(ConstantConfigurationEntryResolver.class);
        configurationEntryResolvers.addBinding().to(StoredConfigurationEntryResolver.class);

        bind(TokenInfoResolver.class).to(OidcEndpointsInfoResolver.class);

        bind(SecretLinkPermissionChecker.class).to(DavSecretLinkPermissionChecker.class);

        bind(ParticipationTokenSigner.class).to(ParticipationTokenSigner.Default.class);
        bind(BookedEventTokenSigner.class).to(BookedEventTokenSigner.Default.class);

        Multibinder<PeopleSearchProvider> peopleSearchProviderMultibinder = Multibinder.newSetBinder(binder(), PeopleSearchProvider.class);
        if (addressBookContactSearchEnabled) {
            peopleSearchProviderMultibinder.addBinding().to(AddressBookContactSearchProvider.class);
        } else {
            peopleSearchProviderMultibinder.addBinding().to(ContactSearchProvider.class);
        }
        peopleSearchProviderMultibinder.addBinding().to(ResourceSearchProvider.class);
        peopleSearchProviderMultibinder.addBinding().to(UserSearchProvider.class);
        peopleSearchProviderMultibinder.addBinding().to(TeamCalendarSearchProvider.class);

        bind(ImportWebSocketNotifier.class).in(Scopes.SINGLETON);
        bind(SendMailNotifier.class).in(Scopes.SINGLETON);
        bind(BookingLinkSlotsService.class).in(Scopes.SINGLETON);
        bind(PublicAgendaProposalNotifier.class).in(Scopes.SINGLETON);
        bind(BookingLinkRequestAcknowledgementNotifier.class).in(Scopes.SINGLETON);
        bind(PublicAgendaCancellationNotifier.class).in(Scopes.SINGLETON);

        Multibinder<ImportResultNotifier> importResultNotifierMultibinder = Multibinder.newSetBinder(binder(), ImportResultNotifier.class);
        importResultNotifierMultibinder.addBinding().to(ImportWebSocketNotifier.class);
        importResultNotifierMultibinder.addBinding().to(SendMailNotifier.class);
    }

    @Provides
    @Singleton
    Authenticator provideAuth(MetricFactory metricFactory, Set<AuthenticationStrategy> authenticationStrategies) {
        return Authenticator.of(metricFactory, authenticationStrategies);
    }

    @Provides
    @Singleton
    RestApiConfiguration provideConf(PropertiesProvider propertiesProvider) throws ConfigurationException, FileNotFoundException {
        return RestApiConfiguration.parseConfiguration(propertiesProvider);
    }

    @Provides
    @Singleton
    EventTokenConfiguration provideEventTokenConfiguration(PropertiesProvider propertiesProvider) throws ConfigurationException {
        try {
            return EventTokenConfiguration.parse(propertiesProvider.getConfiguration("configuration"));
        } catch (FileNotFoundException e) {
            return EventTokenConfiguration.DEFAULT;
        }
    }

    @Provides
    @Singleton
    SecretLinkDownloadConfiguration provideSecretLinkDownloadConfiguration(PropertiesProvider propertiesProvider) throws ConfigurationException {
        try {
            return SecretLinkDownloadConfiguration.parse(propertiesProvider.getConfiguration("configuration"));
        } catch (FileNotFoundException e) {
            return SecretLinkDownloadConfiguration.DEFAULT;
        }
    }

    @Provides
    @Singleton
    CalendarSearchConfiguration provideCalendarSearchConfiguration(PropertiesProvider propertiesProvider) throws ConfigurationException {
        try {
            return CalendarSearchConfiguration.parse(propertiesProvider.getConfiguration("configuration"));
        } catch (FileNotFoundException e) {
            return CalendarSearchConfiguration.DEFAULT;
        }
    }

    @Provides
    @Singleton
    ContactSearchConfiguration provideContactSearchConfiguration(PropertiesProvider propertiesProvider) throws ConfigurationException {
        try {
            return ContactSearchConfiguration.parse(propertiesProvider.getConfiguration("configuration"));
        } catch (FileNotFoundException e) {
            return ContactSearchConfiguration.DEFAULT;
        }
    }

    @Provides
    @Singleton
    UserSettingsConfiguration provideUserSettingsConfiguration(PropertiesProvider propertiesProvider) throws ConfigurationException {
        try {
            return UserSettingsConfiguration.parse(propertiesProvider.getConfiguration("configuration"));
        } catch (FileNotFoundException e) {
            return UserSettingsConfiguration.DEFAULT;
        }
    }

    @ProvidesIntoSet
    InitializationOperation startJmap(CalendarRestApiServer server) {
        return InitilizationOperationBuilder
            .forClass(CalendarRestApiServer.class)
            .init(server::start);
    }

    @Provides
    @Named("userInfo")
    URL provideUserInfoEndpoint(RestApiConfiguration configuration) {
        return configuration.getOidcUserInfoUrl();
    }

    @Provides
    IntrospectionEndpoint provideIntrospectionEndpoint(RestApiConfiguration configuration) {
        return configuration.getIntrospectionEndpoint();
    }


    @Provides
    Audiences provideAudience(RestApiConfiguration configuration) {
        return configuration::getAud;
    }

    @Provides
    @Singleton
    JwtSigner provideJwtSigner(FileSystem fileSystem,
                               RestApiConfiguration configuration,
                               Clock clock,
                               MetricFactory metricFactory) throws Exception {
        File privateKeyPath = fileSystem.getFile(configuration.getJwtPrivatePath());
        JwtSigner.Factory jwtSigerFactory = new JwtSigner.Factory(clock, Optional.of(configuration.getJwtValidity()),
            privateKeyPath.toPath(), metricFactory);
        return jwtSigerFactory.instantiate();
    }

    @Provides
    @Singleton
    @Named("participationActionLinks")
    JwtSigner provideJwtSignerForParticipationActionLinks(FileSystem fileSystem,
                                                          RestApiConfiguration configuration,
                                                          Clock clock,
                                                          MetricFactory metricFactory) throws Exception {
        File privateKeyPath = fileSystem.getFile(configuration.getJwtPrivatePath());
        JwtSigner.Factory jwtSigerFactory = new JwtSigner.Factory(clock, Optional.empty(),
            privateKeyPath.toPath(), metricFactory);
        return jwtSigerFactory.instantiate();
    }

    @Provides
    @Singleton
    JwtVerifier provideJwtVerifier(RestApiConfiguration configuration,
                                   FileSystem fileSystem) {
        List<String> loadedKeys = configuration.getJwtPublicPath()
            .stream()
            .map(Throwing.function(path -> IOUtils.toString(fileSystem.getResource(path), StandardCharsets.UTF_8)))
            .toList();
        return JwtVerifier.create(new JwtConfiguration(loadedKeys));
    }

    @ProvidesIntoSet
    AuthenticationStrategy oidcFallbackCookieAuthenticationStrategy(@Named("oidcAuthenticationStrategy") AuthenticationStrategy oidcAuthenticationStrategy) {
        return oidcAuthenticationStrategy;
    }

    @Provides
    @Named("oidcAuthenticationStrategy")
    AuthenticationStrategy provideOidcAuthenticationStrategy(OidcAuthenticationStrategy oidcAuthenticationStrategy,
                                                             SimpleSessionProvider sessionProvider,
                                                             RestApiConfiguration restApiConfiguration,
                                                             PropertiesProvider propertiesProvider) throws ConfigurationException {
        try {
            Configuration configuration = propertiesProvider.getConfiguration("configuration");

            return ResolutionConfiguration.maybeFrom(configuration)
                .<AuthenticationStrategy>map(resolutionConfig ->
                    new OidcFallbackCookieAuthenticationStrategy(oidcAuthenticationStrategy,
                        new LemonCookieAuthenticationStrategy(resolutionConfig, sessionProvider,
                            TrustedOrigins.from(restApiConfiguration, configuration))))
                .orElse(oidcAuthenticationStrategy);
        } catch (FileNotFoundException e) {
            return oidcAuthenticationStrategy;
        }
    }

    @Provides
    @Singleton
    @Named("spaCalendarUrl")
    URL provideSpaCalendarUrl(PropertiesProvider propertiesProvider) throws ConfigurationException, FileNotFoundException {
        return getURLFromConfiguration(propertiesProvider, "spa.calendar.url");
    }

    @Provides
    @Singleton
    @Named("spaContactsUrl")
    URL provideSpaContactsUrl(RestApiConfiguration configuration) {
        return configuration.getContactSpaUrl();
    }

    @Provides
    @Singleton
    @Named("spaExcalUrl")
    URL provideSpaExcalUrl(PropertiesProvider propertiesProvider) throws ConfigurationException, FileNotFoundException {
        return getURLFromConfiguration(propertiesProvider, "spa.excal.url");
    }

    @Provides
    @Singleton
    @Named("selfUrl")
    URL provideSelfUrl(RestApiConfiguration restApiConfiguration) {
        return restApiConfiguration.getSelfUrl();
    }

    private URL getURLFromConfiguration(PropertiesProvider propertiesProvider, String propertyName) throws ConfigurationException, FileNotFoundException {
        Configuration config = propertiesProvider.getConfiguration("configuration");
        return Optional.ofNullable(config.getString(propertyName))
            .map(Throwing.function(url -> URI.create(url).toURL()))
            .orElseThrow(() -> new FileNotFoundException(
                "Missing configuration for '" + propertyName + "'"));
    }

    @Provides
    @Singleton
    @Named("language")
    SettingsBasedResolver provideLocaleResolver(ConfigurationResolver configurationResolver, SimpleSessionProvider sessionProvider) {
        return SettingsBasedResolver.of(configurationResolver, sessionProvider, Set.of(SettingsBasedResolver.LanguageSettingReader.INSTANCE));
    }

    @Provides
    @Singleton
    @Named("timezone")
    SettingsBasedResolver provideTimeZoneResolver(ConfigurationResolver configurationResolver, SimpleSessionProvider sessionProvider) {
        return SettingsBasedResolver.of(configurationResolver, sessionProvider, Set.of(SettingsBasedResolver.TimeZoneSettingReader.INSTANCE));
    }

    @Provides
    @Singleton
    @Named("businessHours")
    SettingsBasedResolver provideBusinessHourResolver(ConfigurationResolver configurationResolver, SimpleSessionProvider sessionProvider) {
        return SettingsBasedResolver.of(configurationResolver, sessionProvider, Set.of(SettingsBasedResolver.TimeZoneSettingReader.INSTANCE, new BusinessHoursSettingReader()));
    }

    @Provides
    @Singleton
    TicketManager provideTicketManager(Clock clock, TicketStore ticketStore) {
        return new TicketManager(clock, ticketStore, TICKET_IP_VALIDATION_DISABLED);
    }

    @ProvidesIntoSet
    public AuthenticationStrategy provideAuthenticationStrategy(TicketAuthenticationStrategy ticketAuthenticationStrategy) {
        return ticketAuthenticationStrategy;
    }

    @Provides
    @Singleton
    public TicketAuthenticationStrategy provideTicketAuthenticationStrategy(TicketManager ticketManager,
                                                                            SimpleSessionProvider sessionProvider) {
        return new TicketAuthenticationStrategy(ticketManager, provideSessionProvider(sessionProvider), TICKET_AUTHENTICATION_CHALLENGE_REALM);
    }

    public SessionProvider provideSessionProvider(SimpleSessionProvider simpleSessionProvider) {
        return new SessionProvider() {
            @Override
            public MailboxSession createSystemSession(Username userName) {
                return simpleSessionProvider.createSession(userName);
            }

            @Override
            public AuthorizationStep authenticate(Username givenUserid, String passwd) {
                throw new UnsupportedOperationException("Not supported");
            }

            @Override
            public AuthorizationStep authenticate(Username givenUserid) {
                throw new UnsupportedOperationException("Not supported");
            }

            @Override
            public SessionProvider withExtraAuthorizator(Authorizator authorizator) {
                throw new UnsupportedOperationException("Not supported");
            }
        };
    }
}
