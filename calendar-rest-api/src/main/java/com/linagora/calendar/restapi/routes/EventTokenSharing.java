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
import java.util.Optional;
import java.util.Set;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.apache.http.HttpStatus;
import org.apache.james.core.Username;

import com.linagora.calendar.dav.CalDavClient;
import com.linagora.calendar.dav.CalendarNotFoundException;
import com.linagora.calendar.dav.DavResponseException;
import com.linagora.calendar.dav.TeamCalendarMemberService;
import com.linagora.calendar.dav.TeamCalendarMemberService.TeamCalendarMember;
import com.linagora.calendar.dav.TeamCalendarMemberService.TeamCalendarRole;
import com.linagora.calendar.dav.dto.CalendarMirrorSource;
import com.linagora.calendar.restapi.ForbiddenException;
import com.linagora.calendar.restapi.NotFoundException;
import com.linagora.calendar.smtp.MailUsernames;
import com.linagora.calendar.storage.CalendarURL;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.OpenPaaSUserDAO;
import com.linagora.calendar.storage.TeamCalendarRepository;
import com.linagora.calendar.storage.event.EventParseUtils;
import com.linagora.calendar.storage.eventtoken.EventTokenId;
import com.linagora.calendar.storage.eventtoken.EventTokenRight;
import com.linagora.calendar.storage.model.TeamCalendarId;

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
    private static final Set<TeamCalendarRole> WRITE_ENABLED_TEAM_CALENDAR_ROLES = Set.of(TeamCalendarRole.MEMBER, TeamCalendarRole.MANAGER);

    /**
     * Who the calendar an event token is created on belongs to: a user, or a team calendar, which no user owns.
     */
    private sealed interface CalendarOwner {
        record User(OpenPaaSUser user) implements CalendarOwner {
        }

        record Team(List<TeamCalendarMember> members) implements CalendarOwner {
        }
    }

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
    private final TeamCalendarRepository teamCalendarRepository;
    private final TeamCalendarMemberService teamCalendarMemberService;

    @Inject
    public EventTokenSharing(CalDavClient calDavClient,
                             OpenPaaSUserDAO openPaaSUserDAO,
                             TeamCalendarRepository teamCalendarRepository,
                             TeamCalendarMemberService teamCalendarMemberService) {
        this.calDavClient = calDavClient;
        this.openPaaSUserDAO = openPaaSUserDAO;
        this.teamCalendarRepository = teamCalendarRepository;
        this.teamCalendarMemberService = teamCalendarMemberService;
    }

    /**
     * The creator needs to read the event to share it, and to write it for its token to add attendees. A token adding
     * attendees is only created on a meeting the DAV server schedules from this calendar, otherwise it would not invite
     * them: in a user calendar, a meeting organized by its owner; in a team calendar, a meeting organized by a member
     * allowed to write it. Any event the creator reads can be viewed through a token, an attendee copy included.
     *
     * <p>The DAV server hands a private or confidential event reduced to its time slot to whoever may not read it: in
     * a user calendar anyone but its owner, in a team calendar anyone but its members reading it otherwise than
     * through a subscription. Only those who read it in full can share it.</p>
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
            .then(assertShareable(creator, calendarURL, eventHref, right));
    }

    private Mono<Void> assertShareable(Username creator, CalendarURL calendarURL, URI eventHref, EventTokenRight right) {
        return calDavClient.fetchCalendarEvent(creator, eventHref)
            .switchIfEmpty(Mono.error(NotFoundException::new))
            .flatMap(event -> mirrorSource(creator, calendarURL)
                .flatMap(mirrorSource -> calendarOwner(mirrorSource.sourceCalendarURL().orElse(calendarURL))
                    .switchIfEmpty(Mono.error(() -> new ForbiddenException("Only events of a user calendar or of a team calendar can be shared")))
                    .flatMap(owner -> switch (owner) {
                        case CalendarOwner.User user -> assertShareable(event.calendarData(), creator, user.user(), right);
                        case CalendarOwner.Team team -> assertShareable(event.calendarData(), team.members(),
                            readsPrivateEventsInFull(team.members(), creator, mirrorSource.subscribedSource().isPresent()), right);
                    })));
    }

    private static Mono<Void> assertShareable(Calendar calendar, Username creator, OpenPaaSUser owner, EventTokenRight right) {
        if (isPrivate(calendar) && !creator.equals(owner.username())) {
            return Mono.error(new ForbiddenException("Only the owner of the calendar can share a private or confidential event"));
        }
        if (right == EventTokenRight.ADD_ATTENDEE && organizer(calendar).filter(owner.username()::equals).isEmpty()) {
            return Mono.error(new ForbiddenException("Adding attendees requires a meeting organized by the owner of the calendar"));
        }
        return Mono.empty();
    }

    private static Mono<Void> assertShareable(Calendar calendar, List<TeamCalendarMember> members,
                                              boolean creatorReadsPrivateEventsInFull, EventTokenRight right) {
        if (isPrivate(calendar) && !creatorReadsPrivateEventsInFull) {
            return Mono.error(new ForbiddenException("Only a member of the team calendar can share a private or confidential event, and not through a subscription"));
        }
        if (right == EventTokenRight.ADD_ATTENDEE && organizer(calendar).filter(organizer -> isWriteEnabledMember(members, organizer)).isEmpty()) {
            return Mono.error(new ForbiddenException("Adding attendees requires a meeting organized by a member allowed to write the team calendar"));
        }
        return Mono.empty();
    }

    /**
     * The DAV server shows the private events of a team calendar in full to its members, but reduces them to their time
     * slot for everyone reading them through a subscription, members included.
     */
    private static boolean readsPrivateEventsInFull(List<TeamCalendarMember> members, Username username, boolean throughSubscription) {
        return !throughSubscription && isMember(members, username);
    }

    private static boolean isMember(List<TeamCalendarMember> members, Username username) {
        return members.stream().anyMatch(member -> member.username().equals(username));
    }

    private static boolean isWriteEnabledMember(List<TeamCalendarMember> members, Username username) {
        return members.stream()
            .anyMatch(member -> member.username().equals(username) && WRITE_ENABLED_TEAM_CALENDAR_ROLES.contains(member.role()));
    }

    /**
     * The creator may reach the calendar through its own instance of a calendar delegated or subscribed to, which
     * points back to the source calendar.
     */
    private Mono<CalendarMirrorSource> mirrorSource(Username creator, CalendarURL calendarURL) {
        return calDavClient.fetchCalendarMetadata(creator, calendarURL)
            .map(CalendarMirrorSource::parse)
            .onErrorMap(CalendarNotFoundException.class, e -> new NotFoundException());
    }

    /**
     * The home of a source calendar is the one of a user, or the one of a team calendar.
     */
    private Mono<CalendarOwner> calendarOwner(CalendarURL sourceCalendarURL) {
        return openPaaSUserDAO.retrieve(sourceCalendarURL.base())
            .<CalendarOwner>map(CalendarOwner.User::new)
            .switchIfEmpty(Mono.defer(() -> teamCalendarRepository.retrieve(TeamCalendarId.from(sourceCalendarURL.base()))
                .flatMap(teamCalendar -> teamCalendarMemberService.list(teamCalendar.domainId(), teamCalendar.id()).collectList())
                .map(CalendarOwner.Team::new)));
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

    private static Optional<Username> organizer(Calendar calendar) {
        return calendar.<VEvent>getComponents(Component.VEVENT).stream()
            .findFirst()
            .flatMap(EventParseUtils::getOrganizer)
            .flatMap(organizer -> MailUsernames.asUsername(organizer.email()));
    }
}
