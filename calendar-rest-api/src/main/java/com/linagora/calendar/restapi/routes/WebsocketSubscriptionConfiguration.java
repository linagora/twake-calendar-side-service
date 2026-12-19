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
 * @param maxSubscriptions how many calendars and address books a websocket message can hold at most, and a connection can be
 *                         registered to at most, {@link #UNLIMITED} for no limit
 */
public record WebsocketSubscriptionConfiguration(int maxSubscriptions) {
    public static final String MAX_SUBSCRIPTIONS_PROPERTY = "websocket.max.subscriptions";
    public static final int DEFAULT_MAX_SUBSCRIPTIONS = 512;
    public static final int UNLIMITED = -1;

    public static final WebsocketSubscriptionConfiguration DEFAULT = new WebsocketSubscriptionConfiguration(DEFAULT_MAX_SUBSCRIPTIONS);

    public WebsocketSubscriptionConfiguration {
        Preconditions.checkArgument(maxSubscriptions > 0 || maxSubscriptions == UNLIMITED,
            "'%s' must be positive, or %s for no limit", MAX_SUBSCRIPTIONS_PROPERTY, UNLIMITED);
    }

    public static WebsocketSubscriptionConfiguration parse(Configuration configuration) {
        return new WebsocketSubscriptionConfiguration(Optional.ofNullable(configuration.getInteger(MAX_SUBSCRIPTIONS_PROPERTY, null))
            .orElse(DEFAULT_MAX_SUBSCRIPTIONS));
    }

    boolean accepts(int subscriptionCount) {
        return maxSubscriptions == UNLIMITED || subscriptionCount <= maxSubscriptions;
    }
}
