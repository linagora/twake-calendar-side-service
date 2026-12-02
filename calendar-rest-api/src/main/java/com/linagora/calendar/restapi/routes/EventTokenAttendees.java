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

import jakarta.inject.Inject;

import org.apache.james.core.MailAddress;

import com.linagora.calendar.dav.CalDavEventRepository;
import com.linagora.calendar.dav.CalendarEventModifier;
import com.linagora.calendar.dav.CalendarEventNotFoundException;
import com.linagora.calendar.dav.CalendarEventUpdatePatch.AddAttendeePatch;
import com.linagora.calendar.dav.DavResponseException;
import com.linagora.calendar.restapi.ForbiddenException;
import com.linagora.calendar.restapi.NotFoundException;
import com.linagora.calendar.storage.eventtoken.EventToken;
import com.linagora.calendar.storage.eventtoken.EventTokenDAO;
import com.linagora.calendar.storage.eventtoken.EventTokenId;
import com.linagora.calendar.storage.eventtoken.EventTokenRight;

import net.fortuna.ical4j.model.parameter.PartStat;
import reactor.core.publisher.Mono;

/**
 * Adds attendees to the event an event token points to, on behalf of the creator of the token: the DAV server checks
 * the creator may still write the event, then invites the new attendees.
 */
public class EventTokenAttendees {

    private final EventTokenDAO eventTokenDAO;
    private final CalDavEventRepository calDavEventRepository;

    @Inject
    public EventTokenAttendees(EventTokenDAO eventTokenDAO,
                               CalDavEventRepository calDavEventRepository) {
        this.eventTokenDAO = eventTokenDAO;
        this.calDavEventRepository = calDavEventRepository;
    }

    public Mono<Void> add(EventTokenId id, MailAddress email, Optional<String> displayName, PartStat partStat) {
        return eventTokenDAO.findById(id)
            .switchIfEmpty(Mono.error(NotFoundException::new))
            .filter(eventToken -> eventToken.right() == EventTokenRight.ADD_ATTENDEE)
            .switchIfEmpty(Mono.error(() -> new ForbiddenException("Event token does not allow to add attendees")))
            .flatMap(eventToken -> addAttendee(eventToken, new AddAttendeePatch(email, displayName, partStat)))
            .onErrorMap(CalendarEventNotFoundException.class, e -> new NotFoundException())
            .onErrorMap(DavResponseException.class, EventTokenSharing::davRefusal);
    }

    private Mono<Void> addAttendee(EventToken eventToken, AddAttendeePatch patch) {
        return calDavEventRepository.updateEvent(eventToken.creator(),
                EventTokenSharing.eventHref(eventToken.calendarURL(), eventToken.eventId()), CalendarEventModifier.of(patch))
            .then();
    }
}
