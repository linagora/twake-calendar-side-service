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

import org.apache.james.core.Domain;

/**
 * The user cannot be provisioned because their domain is not provisioned in Calendar.
 */
public class DomainNotProvisionedException extends ForbiddenException {
    public static final String USER_MESSAGE = "Calendar is not enabled for your domain.";

    public DomainNotProvisionedException(Domain domain, Throwable cause) {
        super("Domain " + domain.asString() + " is not provisioned in Calendar", cause);
    }

    public ErrorResponse asErrorResponse() {
        return ErrorResponse.of(403, ErrorType.DOMAIN_NOT_PROVISIONED, USER_MESSAGE, getMessage());
    }
}
