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
 * @param maxConnections how many websocket connections a user can have open at once on a node, {@link #UNLIMITED} for no limit
 */
public record WebsocketConnectionConfiguration(int maxConnections) {
    public static final String MAX_CONNECTIONS_PROPERTY = "websocket.user.max.connections.per.node";
    public static final int DEFAULT_MAX_CONNECTIONS = 50;
    public static final int UNLIMITED = -1;

    public WebsocketConnectionConfiguration {
        Preconditions.checkArgument(maxConnections > 0 || maxConnections == UNLIMITED,
            "'%s' must be positive, or %s for no limit", MAX_CONNECTIONS_PROPERTY, UNLIMITED);
    }

    public static WebsocketConnectionConfiguration parse(Configuration configuration) {
        return new WebsocketConnectionConfiguration(Optional.ofNullable(configuration.getInteger(MAX_CONNECTIONS_PROPERTY, null))
            .orElse(DEFAULT_MAX_CONNECTIONS));
    }

    boolean accepts(int connectionCount) {
        return maxConnections == UNLIMITED || connectionCount <= maxConnections;
    }
}
