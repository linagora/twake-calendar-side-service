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


package com.linagora.calendar.amqppublish;

import jakarta.inject.Inject;

import org.apache.james.util.Port;
import org.apache.james.utils.GuiceProbe;

public class AmqpPublishApiServerProbe implements GuiceProbe {
    private final AmqpPublishApiServer server;

    @Inject
    public AmqpPublishApiServerProbe(AmqpPublishApiServer server) {
        this.server = server;
    }

    public Port getPort() {
        return server.getPort();
    }
}
