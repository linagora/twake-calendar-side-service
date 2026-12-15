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

import jakarta.inject.Inject;

import org.apache.james.core.MailAddress;

import com.linagora.calendar.storage.OpenPaaSDomainDAO;

import net.fortuna.ical4j.model.parameter.PartStat;
import reactor.core.publisher.Mono;

/**
 * The participation status an anonymous caller may write for an attendee address they name without proving they own
 * it (event token, booking link).
 *
 * <p>An address of a domain hosted by the platform (a user or a resource) always gets
 * {@link PartStat#NEEDS_ACTION}: only its owner answers for it, through the invitation. Other addresses keep the
 * requested status: the platform holds no calendar of theirs.
 */
public class AnonymousAttendeePartStat {

    private final OpenPaaSDomainDAO domainDAO;

    @Inject
    public AnonymousAttendeePartStat(OpenPaaSDomainDAO domainDAO) {
        this.domainDAO = domainDAO;
    }

    public Mono<PartStat> grantable(MailAddress email, PartStat requestedPartStat) {
        return domainDAO.retrieve(email.getDomain())
            .map(hostedDomain -> PartStat.NEEDS_ACTION)
            .defaultIfEmpty(requestedPartStat);
    }
}
