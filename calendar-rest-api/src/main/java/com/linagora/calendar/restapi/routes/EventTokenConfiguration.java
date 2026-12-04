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
 * @param maxAddedAttendees how many attendees can be added through an event token at most
 */
public record EventTokenConfiguration(int maxAddedAttendees) {
    public static final String MAX_ADDED_ATTENDEES_PROPERTY = "event.token.max.added.attendees";
    public static final int DEFAULT_MAX_ADDED_ATTENDEES = 16;

    public static final EventTokenConfiguration DEFAULT = new EventTokenConfiguration(DEFAULT_MAX_ADDED_ATTENDEES);

    public EventTokenConfiguration {
        Preconditions.checkArgument(maxAddedAttendees > 0, "'%s' must be positive", MAX_ADDED_ATTENDEES_PROPERTY);
    }

    public static EventTokenConfiguration parse(Configuration configuration) {
        return new EventTokenConfiguration(Optional.ofNullable(configuration.getInteger(MAX_ADDED_ATTENDEES_PROPERTY, null))
            .orElse(DEFAULT_MAX_ADDED_ATTENDEES));
    }
}
