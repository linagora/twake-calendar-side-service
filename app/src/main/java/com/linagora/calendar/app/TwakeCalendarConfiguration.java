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

import java.io.File;
import java.io.FileNotFoundException;
import java.util.Optional;

import org.apache.commons.configuration2.ex.ConfigurationException;
import org.apache.james.filesystem.api.FileSystem;
import org.apache.james.filesystem.api.JamesDirectoriesProvider;
import org.apache.james.server.core.JamesServerResourceLoader;
import org.apache.james.server.core.MissingArgumentException;
import org.apache.james.server.core.configuration.Configuration;
import org.apache.james.server.core.configuration.FileConfigurationProvider;
import org.apache.james.server.core.filesystem.FileSystemImpl;
import org.apache.james.utils.PropertiesProvider;

import com.github.fge.lambdas.Throwing;
import com.google.common.base.Preconditions;
import com.linagora.calendar.saas.drive.configuration.TDriveConfiguration;
import com.linagora.calendar.saas.meet.MeetConfiguration;
import com.linagora.calendar.twakeactivity.TwakeActivityConfiguration;
import com.linagora.calendar.twakespace.TwakeSpaceConfiguration;

public record TwakeCalendarConfiguration(ConfigurationPath configurationPath, JamesDirectoriesProvider directories,
                                         UserChoice userChoice, DbChoice dbChoice, AutoCompleteChoice autoCompleteChoice,
                                         boolean addressBookContactSearchEnabled, CalendarEventSearchChoice calendarEventSearchChoice,
                                         boolean redisEnabled,
                                         boolean twpSettingEnabled,
                                         boolean commonContactsEnabled,
                                         boolean saasSubscriptionEnabled,
                                         boolean meetEnabled,
                                         boolean tdriveEnabled,
                                         boolean twakeSpaceEnabled,
                                         boolean twakeActivityEnabled) implements Configuration {

    public static final boolean ENABLED = true;

    public static class Builder {
        private Optional<String> rootDirectory;
        private Optional<ConfigurationPath> configurationPath;
        private Optional<UserChoice> userChoice;
        private Optional<DbChoice> dbChoice;
        private Optional<AutoCompleteChoice> autoCompleteChoice;
        private Optional<Boolean> addressBookContactSearchEnabled;
        private Optional<Boolean> redisEnabled;
        private Optional<Boolean> twpSettingEnabled;
        private Optional<Boolean> commonContactsEnabled;
        private Optional<Boolean> saasSubscriptionEnabled;
        private Optional<Boolean> meetEnabled;
        private Optional<Boolean> tdriveEnabled;
        private Optional<Boolean> twakeSpaceEnabled;
        private Optional<Boolean> twakeActivityEnabled;
        private Optional<CalendarEventSearchChoice> calendarEventSearchChoice;

        private Builder() {
            rootDirectory = Optional.empty();
            configurationPath = Optional.empty();
            userChoice = Optional.empty();
            dbChoice = Optional.empty();
            autoCompleteChoice = Optional.empty();
            addressBookContactSearchEnabled = Optional.empty();
            redisEnabled = Optional.empty();
            twpSettingEnabled = Optional.empty();
            commonContactsEnabled = Optional.empty();
            saasSubscriptionEnabled = Optional.empty();
            meetEnabled = Optional.empty();
            tdriveEnabled = Optional.empty();
            twakeSpaceEnabled = Optional.empty();
            twakeActivityEnabled = Optional.empty();
            calendarEventSearchChoice = Optional.empty();
        }

        public Builder workingDirectory(String path) {
            rootDirectory = Optional.of(path);
            return this;
        }

        public Builder workingDirectory(File file) {
            rootDirectory = Optional.of(file.getAbsolutePath());
            return this;
        }

        public Builder userChoice(UserChoice choice) {
            userChoice = Optional.of(choice);
            return this;
        }

        public Builder dbChoice(DbChoice choice) {
            dbChoice = Optional.of(choice);
            return this;
        }

        public Builder autoCompleteChoice(AutoCompleteChoice choice) {
            autoCompleteChoice = Optional.of(choice);
            return this;
        }

        public Builder addressBookContactSearch(boolean enabled) {
            addressBookContactSearchEnabled = Optional.of(enabled);
            return this;
        }

        public Builder enableRedis() {
            redisEnabled = Optional.of(true);
            return this;
        }

        public Builder enableTwpSetting() {
            twpSettingEnabled = Optional.of(true);
            return this;
        }

        public Builder enableCommonContacts() {
            commonContactsEnabled = Optional.of(true);
            return this;
        }

        public Builder enableSaasSubscription() {
            saasSubscriptionEnabled = Optional.of(true);
            return this;
        }

        public Builder enableMeet() {
            meetEnabled = Optional.of(true);
            return this;
        }

        public Builder enableTDrive() {
            tdriveEnabled = Optional.of(true);
            return this;
        }

        public Builder enableTwakeSpace() {
            twakeSpaceEnabled = Optional.of(true);
            return this;
        }

        public Builder enableTwakeActivity() {
            twakeActivityEnabled = Optional.of(true);
            return this;
        }

        public Builder calendarEventSearchChoice(CalendarEventSearchChoice choice) {
            calendarEventSearchChoice = Optional.of(choice);
            return this;
        }

        public Builder useWorkingDirectoryEnvProperty() {
            rootDirectory = Optional.ofNullable(System.getProperty(WORKING_DIRECTORY));
            if (rootDirectory.isEmpty()) {
                throw new MissingArgumentException("Server needs a working.directory env entry");
            }
            return this;
        }

        public Builder configurationPath(ConfigurationPath path) {
            configurationPath = Optional.of(path);
            return this;
        }

        public Builder configurationFromClasspath() {
            configurationPath = Optional.of(new ConfigurationPath(FileSystem.CLASSPATH_PROTOCOL));
            return this;
        }

        public TwakeCalendarConfiguration build() {
            ConfigurationPath configurationPath = this.configurationPath.orElse(new ConfigurationPath(FileSystem.FILE_PROTOCOL_AND_CONF));
            JamesServerResourceLoader directories = new JamesServerResourceLoader(rootDirectory
                .orElseThrow(() -> new MissingArgumentException("Server needs a working.directory env entry")));
            FileSystemImpl fileSystem = new FileSystemImpl(directories);
            PropertiesProvider propertiesProvider = new PropertiesProvider(fileSystem, configurationPath);
            FileConfigurationProvider configurationProvider = new FileConfigurationProvider(fileSystem, Basic.builder()
                .configurationPath(configurationPath)
                .workingDirectory(directories.getRootDirectory())
                .build());
            UserChoice userChoice = this.userChoice.orElseGet(Throwing.supplier(() -> {
                var configuration = configurationProvider.getConfiguration("usersrepository");
                if (configuration.isEmpty()) {
                    return UserChoice.MEMORY;
                }
                return UserChoice.LDAP;
            }));
            DbChoice dbChoice = this.dbChoice.orElseGet(Throwing.supplier(() -> {
                var configuration = propertiesProvider.getConfiguration("configuration");
                if (Optional.ofNullable(configuration.getString("mongo.url", null)).isEmpty()) {
                    return DbChoice.MEMORY;
                }
                return DbChoice.MONGODB;
            }));
            AutoCompleteChoice autoCompleteChoice = this.autoCompleteChoice.orElseGet(Throwing.supplier(() -> {
                try {
                    propertiesProvider.getConfiguration("opensearch");
                    return AutoCompleteChoice.OPENSEARCH;
                } catch (FileNotFoundException e) {
                    return AutoCompleteChoice.MEMORY;
                }
            }));
            boolean addressBookContactSearchEnabled = this.addressBookContactSearchEnabled.orElseGet(Throwing.supplier(() -> {
                var configuration = propertiesProvider.getConfiguration("configuration");
                String strategy = configuration.getString("contact.search.strategy", "legacy").trim();
                Preconditions.checkArgument(strategy.equals("legacy") || strategy.equals("address-book"),
                    "Invalid contact.search.strategy: %s", strategy);
                return strategy.equals("address-book");
            }));

            boolean redisEnabledValue = redisEnabled.orElseGet(Throwing.supplier(() -> redisConfigurationFileExists(propertiesProvider)));

            boolean twpSettingEnabledValue = this.twpSettingEnabled.orElseGet(Throwing.supplier(() -> {
                var configuration = propertiesProvider.getConfiguration("configuration");
                return configuration.getBoolean("twp.settings.enabled", !ENABLED);
            }));

            boolean commonContactsEnabledValue = this.commonContactsEnabled.orElseGet(Throwing.supplier(() -> {
                var configuration = propertiesProvider.getConfiguration("configuration");
                return configuration.getBoolean("common.contacts.enabled", !ENABLED);
            }));

            boolean saasSubscriptionEnabledValue = this.saasSubscriptionEnabled.orElseGet(Throwing.supplier(() -> {
                var configuration = propertiesProvider.getConfiguration("configuration");
                return configuration.getBoolean("saas.subscription.enabled", !ENABLED);
            }));

            boolean meetEnabledValue = this.meetEnabled.orElseGet(Throwing.supplier(() -> {
                var configuration = propertiesProvider.getConfiguration("configuration");
                return configuration.getBoolean(MeetConfiguration.MEET_ENABLED_PROPERTY, !ENABLED);
            }));

            boolean tdriveEnabledValue = this.tdriveEnabled.orElseGet(Throwing.supplier(() -> {
                var configuration = propertiesProvider.getConfiguration("configuration");
                return configuration.getBoolean(TDriveConfiguration.ENABLED_PROPERTY, !ENABLED);
            }));

            boolean twakeSpaceEnabledValue = this.twakeSpaceEnabled.orElseGet(Throwing.supplier(() -> {
                var configuration = propertiesProvider.getConfiguration("configuration");
                return configuration.getBoolean(TwakeSpaceConfiguration.ENABLED_PROPERTY, !ENABLED);
            }));

            boolean twakeActivityEnabledValue = this.twakeActivityEnabled.orElseGet(Throwing.supplier(() -> {
                var configuration = propertiesProvider.getConfiguration("configuration");
                return configuration.getBoolean(TwakeActivityConfiguration.ENABLED_PROPERTY, !ENABLED);
            }));

            if (!twpSettingEnabledValue && twakeActivityEnabledValue) {
                throw new IllegalArgumentException("TWP Setting must be enabled when Twake activity is enabled");
            }

            if (!twpSettingEnabledValue && twakeSpaceEnabledValue) {
                throw new IllegalArgumentException("TWP Setting must be enabled when TwakeSpace is enabled");
            }

            if (!meetEnabledValue && twakeSpaceEnabledValue) {
                throw new IllegalArgumentException("Meet must be enabled when TwakeSpace is enabled");
            }

            if (!twpSettingEnabledValue && saasSubscriptionEnabledValue) {
                throw new IllegalArgumentException("TWP Setting must be enabled when SaaS Subscription is enabled");
            }

            if (!twpSettingEnabledValue && commonContactsEnabledValue) {
                throw new IllegalArgumentException("TWP Setting must be enabled when Common Contacts is enabled");
            }

            CalendarEventSearchChoice calendarEventSearchChoice = this.calendarEventSearchChoice.orElseGet(Throwing.supplier(() -> {
                try {
                    propertiesProvider.getConfiguration("opensearch");
                    return CalendarEventSearchChoice.OPENSEARCH;
                } catch (FileNotFoundException e) {
                    return CalendarEventSearchChoice.MEMORY;
                }
            }));

            return new TwakeCalendarConfiguration(
                configurationPath,
                directories,
                userChoice,
                dbChoice,
                autoCompleteChoice,
                addressBookContactSearchEnabled,
                calendarEventSearchChoice,
                redisEnabledValue,
                twpSettingEnabledValue,
                commonContactsEnabledValue,
                saasSubscriptionEnabledValue,
                meetEnabledValue,
                tdriveEnabledValue,
                twakeSpaceEnabledValue,
                twakeActivityEnabledValue);
        }

        private boolean redisConfigurationFileExists(PropertiesProvider propertiesProvider) throws ConfigurationException {
            try {
                propertiesProvider.getConfiguration("redis");
                return true;
            } catch (FileNotFoundException e) {
                return false;
            }
        }
    }

    public enum UserChoice {
        LDAP,
        MEMORY
    }

    public enum DbChoice {
        MONGODB,
        MEMORY
    }

    public enum AutoCompleteChoice {
        OPENSEARCH,
        MEMORY
    }

    public enum CalendarEventSearchChoice {
        OPENSEARCH,
        MEMORY
    }

    public static Builder builder() {
        return new Builder();
    }

}
