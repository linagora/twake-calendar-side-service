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

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.apache.http.HttpStatus;
import org.apache.james.core.Username;

import com.linagora.calendar.dav.CalDavClient;
import com.linagora.calendar.dav.CalendarNotFoundException;
import com.linagora.calendar.dav.DavResponseException;
import com.linagora.calendar.dav.dto.CalendarMirrorSource;
import com.linagora.calendar.restapi.ForbiddenException;
import com.linagora.calendar.restapi.NotFoundException;
import com.linagora.calendar.smtp.MailUsernames;
import com.linagora.calendar.storage.CalendarURL;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.OpenPaaSUserDAO;
import com.linagora.calendar.storage.event.EventParseUtils;
import com.linagora.calendar.storage.eventtoken.EventTokenId;
import com.linagora.calendar.storage.eventtoken.EventTokenRight;

import io.netty.handler.codec.http.QueryStringDecoder;
import net.fortuna.ical4j.model.Calendar;
import net.fortuna.ical4j.model.Component;
import net.fortuna.ical4j.model.Property;
import net.fortuna.ical4j.model.component.VEvent;
import reactor.core.publisher.Mono;
import reactor.netty.http.server.HttpServerRequest;

/**
 * An event token acts on behalf of its creator: it never grants more than the rights the creator holds on the event,
 * which the DAV server enforces whenever the token is used.
 */
public class EventTokenSharing {

    public static final String EVENT_TOKEN_PARAM = "eventToken";

    private static final Set<String> PRIVATE_CLASSIFICATIONS = Set.of("PRIVATE", "CONFIDENTIAL");

    public static URI eventHref(CalendarURL calendarURL, String eventId) {
        return URI.create(calendarURL.asUri() + "/" + eventId + CalDavClient.ICS_EXTENSION);
    }

    public static EventTokenId eventTokenFromQuery(HttpServerRequest request) {
        return new QueryStringDecoder(request.uri()).parameters()
            .getOrDefault(EVENT_TOKEN_PARAM, List.of())
            .stream()
            .filter(StringUtils::isNotBlank)
            .findAny()
            .map(EventTokenId::from)
            .orElseThrow(() -> new IllegalArgumentException("Missing '" + EVENT_TOKEN_PARAM + "' query parameter"));
    }

    /**
     * The DAV server refusing to act on behalf of the creator of a token: the creator no longer holds the rights the
     * token needs.
     */
    public static Throwable davRefusal(DavResponseException exception) {
        if (exception.statusCode() == HttpStatus.SC_UNAUTHORIZED || exception.statusCode() == HttpStatus.SC_FORBIDDEN) {
            return new ForbiddenException("The creator of the event token is not allowed to do that");
        }
        return exception;
    }

    private final CalDavClient calDavClient;
    private final OpenPaaSUserDAO openPaaSUserDAO;

    @Inject
    public EventTokenSharing(CalDavClient calDavClient, OpenPaaSUserDAO openPaaSUserDAO) {
        this.calDavClient = calDavClient;
        this.openPaaSUserDAO = openPaaSUserDAO;
    }

    /**
     * The creator needs to read the event to share it, and to write it for its token to add attendees. Only a meeting
     * organized by the owner of the calendar can be shared: on any other copy, the DAV server would not invite the
     * attendees added through the token. Only the owner of the calendar can share a private or confidential event, which
     * the DAV server hands anyone else reduced to its time slot.
     */
    public Mono<Void> assertMayCreate(Username creator, CalendarURL calendarURL, String eventId, EventTokenRight right) {
        URI eventHref = eventHref(calendarURL, eventId);
        return calDavClient.resolveCalendarObjectAccess(creator, eventHref)
            .flatMap(access -> switch (access) {
                case NOT_FOUND -> Mono.error(new NotFoundException());
                case READ_ONLY -> right == EventTokenRight.ADD_ATTENDEE
                    ? Mono.error(new ForbiddenException("Adding attendees requires to be allowed to write the event"))
                    : Mono.empty();
                case WRITABLE -> Mono.empty();
            })
            .then(assertShareable(creator, calendarURL, eventHref));
    }

    private Mono<Void> assertShareable(Username creator, CalendarURL calendarURL, URI eventHref) {
        return calDavClient.fetchCalendarEvent(creator, eventHref)
            .switchIfEmpty(Mono.error(NotFoundException::new))
            .flatMap(event -> calendarOwner(creator, calendarURL)
                .switchIfEmpty(Mono.error(EventTokenSharing::notOrganizedByTheOwner))
                .flatMap(owner -> assertShareable(event.calendarData(), creator, owner)));
    }

    private Mono<Void> assertShareable(Calendar calendar, Username creator, OpenPaaSUser owner) {
        if (isPrivate(calendar) && !creator.equals(owner.username())) {
            return Mono.error(new ForbiddenException("Only the owner of the calendar can share a private or confidential event"));
        }
        if (!isOrganizedBy(calendar, owner)) {
            return Mono.error(notOrganizedByTheOwner());
        }
        return Mono.empty();
    }

    private static ForbiddenException notOrganizedByTheOwner() {
        return new ForbiddenException("Only a meeting organized by the owner of the calendar can be shared");
    }

    /**
     * The creator may reach the calendar through its own instance of a calendar delegated or subscribed to, which
     * points back to the calendar of the owner.
     */
    private Mono<OpenPaaSUser> calendarOwner(Username creator, CalendarURL calendarURL) {
        return calDavClient.fetchCalendarMetadata(creator, calendarURL)
            .map(CalendarMirrorSource::parse)
            .map(mirrorSource -> mirrorSource.sourceCalendarURL().orElse(calendarURL))
            .flatMap(sourceCalendarURL -> openPaaSUserDAO.retrieve(sourceCalendarURL.base()))
            .onErrorMap(CalendarNotFoundException.class, e -> new NotFoundException());
    }

    /**
     * Any VEVENT: a private occurrence of a public series is private too. The reduced copy the DAV server hands to
     * whoever may not read the details of the event is still PRIVATE.
     */
    private static boolean isPrivate(Calendar calendar) {
        return calendar.<VEvent>getComponents(Component.VEVENT).stream()
            .flatMap(vEvent -> vEvent.getProperty(Property.CLASS).stream())
            .map(clazz -> clazz.getValue().toUpperCase(Locale.US))
            .anyMatch(PRIVATE_CLASSIFICATIONS::contains);
    }

    private static boolean isOrganizedBy(Calendar calendar, OpenPaaSUser owner) {
        return calendar.<VEvent>getComponents(Component.VEVENT).stream()
            .findFirst()
            .flatMap(EventParseUtils::getOrganizer)
            .flatMap(organizer -> MailUsernames.asUsername(organizer.email()))
            .filter(owner.username()::equals)
            .isPresent();
    }
}
