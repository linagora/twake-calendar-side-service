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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.linagora.calendar.dav.CalDavEventRepository;
import com.linagora.calendar.dav.CalendarEventModifier;
import com.linagora.calendar.dav.CalendarEventNotFoundException;
import com.linagora.calendar.dav.CalendarEventUpdatePatch.AddAttendeePatch;
import com.linagora.calendar.dav.DavResponseException;
import com.linagora.calendar.restapi.ForbiddenException;
import com.linagora.calendar.restapi.NotFoundException;
import com.linagora.calendar.storage.OpenPaaSDomainDAO;
import com.linagora.calendar.storage.eventtoken.EventToken;
import com.linagora.calendar.storage.eventtoken.EventTokenDAO;
import com.linagora.calendar.storage.eventtoken.EventTokenId;
import com.linagora.calendar.storage.eventtoken.EventTokenRight;

import net.fortuna.ical4j.model.parameter.PartStat;
import reactor.core.publisher.Mono;

/**
 * Adds attendees to the event an event token points to, on behalf of the creator of the token: the DAV server checks
 * the creator may still write the event, then invites the new attendees. At most
 * {@link EventTokenConfiguration#maxAddedAttendees()} attendees are added through a token.
 *
 * <p>Nothing proves the caller owns the address they add. An address of a domain hosted by the platform (a user or a
 * resource) is therefore always added as needing action, whatever participation status is requested: only its owner
 * answers for it, through the invitation they are mailed.
 */
public class EventTokenAttendees {

    private static final Logger LOGGER = LoggerFactory.getLogger(EventTokenAttendees.class);

    private final EventTokenDAO eventTokenDAO;
    private final CalDavEventRepository calDavEventRepository;
    private final EventTokenConfiguration configuration;
    private final OpenPaaSDomainDAO domainDAO;

    @Inject
    public EventTokenAttendees(EventTokenDAO eventTokenDAO,
                               CalDavEventRepository calDavEventRepository,
                               EventTokenConfiguration configuration,
                               OpenPaaSDomainDAO domainDAO) {
        this.eventTokenDAO = eventTokenDAO;
        this.calDavEventRepository = calDavEventRepository;
        this.configuration = configuration;
        this.domainDAO = domainDAO;
    }

    public Mono<Void> add(EventTokenId id, MailAddress email, Optional<String> displayName, PartStat requestedPartStat) {
        return eventTokenDAO.findById(id)
            .switchIfEmpty(Mono.error(NotFoundException::new))
            .filter(eventToken -> eventToken.right() == EventTokenRight.ADD_ATTENDEE)
            .switchIfEmpty(Mono.error(() -> new ForbiddenException("Event token does not allow to add attendees")))
            .flatMap(eventToken -> grantablePartStat(email, requestedPartStat)
                .flatMap(partStat -> addCountedAttendee(eventToken, new AddAttendeePatch(email, displayName, partStat))))
            .onErrorMap(CalendarEventNotFoundException.class, e -> new NotFoundException())
            .onErrorMap(DavResponseException.class, EventTokenSharing::davRefusal);
    }

    private Mono<PartStat> grantablePartStat(MailAddress email, PartStat requestedPartStat) {
        return domainDAO.retrieve(email.getDomain())
            .map(hostedDomain -> PartStat.NEEDS_ACTION)
            .defaultIfEmpty(requestedPartStat);
    }

    /**
     * The count of added attendees is incremented before the event is updated, so that concurrent requests can not go
     * past the limit together, and decremented when the attendee ends up not being added: the update failed, or the
     * address already attended.
     */
    private Mono<Void> addCountedAttendee(EventToken eventToken, AddAttendeePatch patch) {
        int maxAddedAttendees = configuration.maxAddedAttendees();
        return eventTokenDAO.incrementAddedAttendeeCount(eventToken.id(), maxAddedAttendees)
            .filter(Boolean::booleanValue)
            .switchIfEmpty(Mono.error(() -> new ForbiddenException("The event token reached its limit of " + maxAddedAttendees + " added attendees")))
            .flatMap(incremented -> addAttendee(eventToken, patch)
                .onErrorResume(error -> decrementAddedAttendeeCount(eventToken).then(Mono.error(error))))
            .flatMap(added -> added ? Mono.empty() : decrementAddedAttendeeCount(eventToken));
    }

    /**
     * @return whether the event was updated: false when the address already attended
     */
    private Mono<Boolean> addAttendee(EventToken eventToken, AddAttendeePatch patch) {
        return calDavEventRepository.updateEvent(eventToken.creator(),
                EventTokenSharing.eventHref(eventToken.calendarURL(), eventToken.eventId()), CalendarEventModifier.of(patch))
            .hasElement();
    }

    private Mono<Void> decrementAddedAttendeeCount(EventToken eventToken) {
        return eventTokenDAO.decrementAddedAttendeeCount(eventToken.id())
            .onErrorResume(error -> {
                LOGGER.warn("Failed to decrement the count of attendees added through a token of event {} of calendar {}",
                    eventToken.eventId(), eventToken.calendarURL().asUri(), error);
                return Mono.empty();
            });
    }
}
