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

package com.linagora.calendar.saas;

import org.apache.commons.configuration2.Configuration;

public record TWPMemberUpdateRabbitMQConfiguration(String exchange, String routingKey) {
    private static final String TWP_MEMBER_UPDATED_EXCHANGE_PROPERTY = "twp.member.updated.exchange";
    private static final String TWP_MEMBER_UPDATED_ROUTING_KEY_PROPERTY = "twp.member.updated.routingKey";
    public static final String TWP_MEMBER_UPDATED_EXCHANGE_DEFAULT = "b2b";
    public static final String TWP_MEMBER_UPDATED_ROUTING_KEY_DEFAULT = "b2b.member.updated";

    public static TWPMemberUpdateRabbitMQConfiguration from(Configuration rabbitMQConfiguration) {
        return new TWPMemberUpdateRabbitMQConfiguration(
            rabbitMQConfiguration.getString(TWP_MEMBER_UPDATED_EXCHANGE_PROPERTY, TWP_MEMBER_UPDATED_EXCHANGE_DEFAULT),
            rabbitMQConfiguration.getString(TWP_MEMBER_UPDATED_ROUTING_KEY_PROPERTY, TWP_MEMBER_UPDATED_ROUTING_KEY_DEFAULT));
    }
}
