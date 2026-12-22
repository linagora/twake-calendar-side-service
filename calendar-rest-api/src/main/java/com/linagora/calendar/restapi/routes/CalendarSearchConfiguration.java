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
 * @param maxCalendars how many distinct calendars an event search can request at most, {@link #UNLIMITED} for no limit
 */
public record CalendarSearchConfiguration(int maxCalendars) {
    public static final String MAX_CALENDARS_PROPERTY = "calendar.search.max.calendars";
    public static final int DEFAULT_MAX_CALENDARS = 256;
    public static final int UNLIMITED = -1;

    public static final CalendarSearchConfiguration DEFAULT = new CalendarSearchConfiguration(DEFAULT_MAX_CALENDARS);

    public CalendarSearchConfiguration {
        Preconditions.checkArgument(maxCalendars > 0 || maxCalendars == UNLIMITED,
            "'%s' must be positive, or %s for no limit", MAX_CALENDARS_PROPERTY, UNLIMITED);
    }

    public static CalendarSearchConfiguration parse(Configuration configuration) {
        return new CalendarSearchConfiguration(Optional.ofNullable(configuration.getInteger(MAX_CALENDARS_PROPERTY, null))
            .orElse(DEFAULT_MAX_CALENDARS));
    }

    boolean accepts(int calendarCount) {
        return maxCalendars == UNLIMITED || calendarCount <= maxCalendars;
    }
}
