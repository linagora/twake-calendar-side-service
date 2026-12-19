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

package com.linagora.calendar.restapi.routes;

import java.util.Optional;

import org.apache.commons.configuration2.Configuration;

import com.google.common.base.Preconditions;

/**
 * @param maxSettings how many settings the REST API lets a user store or look up at most, {@link #UNLIMITED} for no limit
 */
public record UserSettingsConfiguration(int maxSettings) {
    public static final String MAX_SETTINGS_PROPERTY = "user.settings.max.count";
    public static final int DEFAULT_MAX_SETTINGS = 500;
    public static final int UNLIMITED = -1;

    public static final UserSettingsConfiguration DEFAULT = new UserSettingsConfiguration(DEFAULT_MAX_SETTINGS);

    public UserSettingsConfiguration {
        Preconditions.checkArgument(maxSettings > 0 || maxSettings == UNLIMITED,
            "'%s' must be positive, or %s for no limit", MAX_SETTINGS_PROPERTY, UNLIMITED);
    }

    public static UserSettingsConfiguration parse(Configuration configuration) {
        return new UserSettingsConfiguration(Optional.ofNullable(configuration.getInteger(MAX_SETTINGS_PROPERTY, null))
            .orElse(DEFAULT_MAX_SETTINGS));
    }

    boolean accepts(int settingCount) {
        return maxSettings == UNLIMITED || settingCount <= maxSettings;
    }

    /**
     * A user already beyond the limit can still save settings, as long as their count does not grow.
     */
    void checkStoredCount(int settingCount, int previousSettingCount) {
        if (!accepts(settingCount) && settingCount > previousSettingCount) {
            throw new IllegalArgumentException("Must not store more than " + maxSettings + " settings");
        }
    }

    void checkRequestedCount(int settingCount) {
        if (!accepts(settingCount)) {
            throw new IllegalArgumentException("Must not request more than " + maxSettings + " settings");
        }
    }
}
