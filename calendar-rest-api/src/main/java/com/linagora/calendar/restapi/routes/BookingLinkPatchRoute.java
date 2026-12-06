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

import static com.linagora.calendar.restapi.RestApiConstants.OBJECT_MAPPER_DEFAULT;
import static com.linagora.calendar.restapi.RestApiConstants.OBJECT_MAPPER_STRICT_SCALARS;

import java.time.Duration;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.inject.Inject;
import jakarta.inject.Named;

import org.apache.james.jmap.Endpoint;
import org.apache.james.jmap.http.Authenticator;
import org.apache.james.mailbox.MailboxSession;
import org.apache.james.metrics.api.MetricFactory;
import org.apache.james.util.ValuePatch;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.google.common.base.Preconditions;
import com.linagora.calendar.api.booking.AvailabilityRules;
import com.linagora.calendar.dav.CalDavClient;
import com.linagora.calendar.restapi.ForbiddenException;
import com.linagora.calendar.restapi.routes.dto.AvailabilityRuleDTO;
import com.linagora.calendar.restapi.routes.dto.BookingLinkAlarmDTO;
import com.linagora.calendar.storage.CalendarURL;
import com.linagora.calendar.storage.booking.BookingLinkAlarm;
import com.linagora.calendar.storage.booking.BookingLinkColorUtil;
import com.linagora.calendar.storage.booking.BookingLinkDAO;
import com.linagora.calendar.storage.booking.BookingLinkExtraAttendeeUtil;
import com.linagora.calendar.storage.booking.BookingLinkNotFoundException;
import com.linagora.calendar.storage.booking.BookingLinkPatchRequest;
import com.linagora.calendar.storage.booking.BookingLinkPublicId;
import com.linagora.calendar.storage.booking.BookingLinkResourceUtil;
import com.linagora.calendar.storage.booking.EventTransparency;
import com.linagora.calendar.storage.booking.EventVisibility;
import com.linagora.calendar.storage.booking.ExtraAttendees;
import com.linagora.calendar.storage.configuration.resolver.SettingsBasedResolver;
import com.linagora.calendar.storage.model.ResourceId;

import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpResponseStatus;
import reactor.core.publisher.Mono;
import reactor.netty.http.server.HttpServerRequest;
import reactor.netty.http.server.HttpServerResponse;

public class BookingLinkPatchRoute extends CalendarRoute {

    private static final String PUBLIC_ID_PARAM = "bookingLinkPublicId";
    private static final String FIELD_CALENDAR_URL = "calendarUrl";
    private static final String FIELD_DURATION_MINUTES = "durationMinutes";
    private static final String FIELD_ACTIVE = "active";
    private static final String FIELD_AUTO_ACCEPT = "autoAccept";
    private static final String FIELD_AVAILABILITY_RULES = "availabilityRules";
    private static final String FIELD_EXTRA_ATTENDEES = "extraAttendees";
    private static final String FIELD_NAME = "name";
    private static final String FIELD_DESCRIPTION = "description";
    private static final String FIELD_COLOR = "color";
    private static final String FIELD_LOCATION = "location";
    private static final String FIELD_VISIBILITY = "visibility";
    private static final String FIELD_TRANSPARENCY = "transparency";
    private static final String FIELD_RESOURCES = "resources";
    private static final String FIELD_ALARM = "alarm";

    public record PatchDto(@JsonProperty(FIELD_CALENDAR_URL) Optional<String> calendarUrl,
                           @JsonProperty(FIELD_DURATION_MINUTES) Optional<Integer> durationMinutes,
                           @JsonProperty(FIELD_ACTIVE) Optional<Boolean> active,
                           @JsonProperty(FIELD_AUTO_ACCEPT) Optional<Boolean> autoAccept,
                           @JsonProperty(FIELD_AVAILABILITY_RULES) Optional<List<AvailabilityRuleDTO>> availabilityRules,
                           @JsonProperty(FIELD_EXTRA_ATTENDEES) Optional<JsonNode> extraAttendees,
                           @JsonProperty(FIELD_NAME) Optional<String> name,
                           @JsonProperty(FIELD_DESCRIPTION) Optional<String> description,
                           @JsonProperty(FIELD_COLOR) Optional<String> color,
                           @JsonProperty(FIELD_LOCATION) Optional<String> location,
                           @JsonProperty(FIELD_VISIBILITY) Optional<String> visibility,
                           @JsonProperty(FIELD_TRANSPARENCY) Optional<String> transparency,
                           @JsonProperty(FIELD_RESOURCES) Optional<List<String>> resources,
                           @JsonProperty(FIELD_ALARM) Optional<List<BookingLinkAlarmDTO>> alarm) {
    }

    private final BookingLinkDAO bookingLinkDAO;
    private final CalDavClient calDavClient;
    private final SettingsBasedResolver settingsResolver;
    private final BookingLinkExtraAttendeeResolver extraAttendeeResolver;
    private final BookingLinkResourceResolver resourceResolver;

    @Inject
    public BookingLinkPatchRoute(Authenticator authenticator,
                                 MetricFactory metricFactory,
                                 BookingLinkDAO bookingLinkDAO,
                                 CalDavClient calDavClient,
                                 @Named("businessHours") SettingsBasedResolver settingsResolver,
                                 BookingLinkExtraAttendeeResolver extraAttendeeResolver,
                                 BookingLinkResourceResolver resourceResolver) {
        super(authenticator, metricFactory);
        this.bookingLinkDAO = bookingLinkDAO;
        this.calDavClient = calDavClient;
        this.settingsResolver = settingsResolver;
        this.extraAttendeeResolver = extraAttendeeResolver;
        this.resourceResolver = resourceResolver;
    }

    @Override
    Endpoint endpoint() {
        return new Endpoint(HttpMethod.PATCH, "/api/booking-links/{" + PUBLIC_ID_PARAM + "}");
    }

    @Override
    Mono<Void> handleRequest(HttpServerRequest request, HttpServerResponse response, MailboxSession session) {
        BookingLinkPublicId publicId = new BookingLinkPublicId(UUID.fromString(request.param(PUBLIC_ID_PARAM)));

        return BoundedRequestBody.AUTHENTICATED_JSON.readNonEmpty(request)
            .switchIfEmpty(Mono.error(new IllegalArgumentException("Request body must not be empty")))
            .flatMap(body -> settingsResolver.resolveOrDefault(session.getUser())
                .map(resolvedSettings -> parsePatchRequest(body, resolvedSettings.zoneId())))
            .flatMap(patchRequest ->
                patchRequest.calendarUrl().toOptional().map(calendarURL ->
                    validateCalendarAccess(calendarURL, session).thenReturn(patchRequest)).orElse(Mono.just(patchRequest)))
            .flatMap(patchRequest -> extraAttendeeResolver.validate(session.getUser(),
                    patchRequest.extraAttendees().getOrElse(ExtraAttendees.NONE).participants())
                .thenReturn(patchRequest))
            .flatMap(patchRequest -> resourceResolver.validate(session.getUser(),
                    patchRequest.resources().getOrElse(List.of()))
                .thenReturn(patchRequest))
            .flatMap(patchRequest -> bookingLinkDAO.update(session.getUser(), publicId, patchRequest))
            .then(response.status(HttpResponseStatus.NO_CONTENT).send().then())
            .onErrorResume(BookingLinkNotFoundException.class, e ->
                response.status(HttpResponseStatus.NOT_FOUND).send().then());
    }

    private Mono<Void> validateCalendarAccess(CalendarURL calendarURL, MailboxSession session) {
        return calDavClient.resolveCalendarAccess(session.getUser(), calendarURL)
            .flatMap(access -> switch (access) {
                case WRITABLE -> Mono.<Void>empty();
                case READ_ONLY -> Mono.error(new ForbiddenException("User does not have write access to calendar: " + calendarURL.asUri()));
                case NOT_FOUND -> Mono.error(new IllegalArgumentException("Calendar not found or access denied: " + calendarURL.asUri()));
            });
    }

    private BookingLinkPatchRequest parsePatchRequest(byte[] body, ZoneId defaultTimeZone) {
        try {
            JsonNode node = OBJECT_MAPPER_DEFAULT.readTree(body);
            PatchDto dto = parseJSONtoPatchDto(body);
            return new BookingLinkPatchRequest(
                parseCalendarUrl(node, dto),
                parseDuration(node, dto),
                parseActive(node, dto),
                parseAutoAccept(node, dto),
                parseAvailabilityRules(node, dto, defaultTimeZone),
                parseExtraAttendees(node, dto),
                parseName(node, dto),
                parseDescription(node, dto),
                parseColor(node, dto),
                parseLocation(node, dto),
                parseVisibility(node, dto),
                parseTransparency(node, dto),
                parseResources(node, dto),
                parseAlarm(node, dto));
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid request body", e);
        }
    }

    private PatchDto parseJSONtoPatchDto(byte[] body) {
        try {
            return OBJECT_MAPPER_STRICT_SCALARS.readValue(body, PatchDto.class);
        } catch (Exception e) {
            if (e.getCause() instanceof IllegalArgumentException) {
                throw (IllegalArgumentException) e.getCause();
            }
            throw new IllegalArgumentException("Invalid request body", e);
        }
    }

    private ValuePatch<CalendarURL> parseCalendarUrl(JsonNode node, PatchDto dto) {
        if (!node.has(FIELD_CALENDAR_URL)) {
            return ValuePatch.keep();
        }
        return dto.calendarUrl.map(CalendarURL::parse)
            .map(ValuePatch::modifyTo)
            .orElseThrow(() -> new IllegalArgumentException("'calendarUrl' cannot be removed"));
    }

    private ValuePatch<Duration> parseDuration(JsonNode node, PatchDto dto) {
        if (!node.has(FIELD_DURATION_MINUTES)) {
            return ValuePatch.keep();
        }
        return dto.durationMinutes.map(durationMinutes -> {
                Preconditions.checkArgument(durationMinutes > 0, "'durationMinutes' must be positive");
                return Duration.ofMinutes(durationMinutes);
            }).map(ValuePatch::modifyTo)
            .orElseThrow(() -> new IllegalArgumentException("'durationMinutes' cannot be removed"));
    }

    private ValuePatch<Boolean> parseActive(JsonNode node, PatchDto dto) {
        if (!node.has(FIELD_ACTIVE)) {
            return ValuePatch.keep();
        }
        return dto.active.map(ValuePatch::modifyTo).orElseThrow(() -> new IllegalArgumentException("'active' cannot be removed"));
    }

    private ValuePatch<Boolean> parseAutoAccept(JsonNode node, PatchDto dto) {
        if (!node.has(FIELD_AUTO_ACCEPT)) {
            return ValuePatch.keep();
        }
        return dto.autoAccept.map(ValuePatch::modifyTo).orElseThrow(() -> new IllegalArgumentException("'autoAccept' cannot be removed"));
    }

    private ValuePatch<AvailabilityRules> parseAvailabilityRules(JsonNode node, PatchDto dto, ZoneId defaultTimeZone) {
        if (!node.has(FIELD_AVAILABILITY_RULES)) {
            return ValuePatch.keep();
        }
        return dto.availabilityRules.map(rules -> AvailabilityRuleDTO.toAvailabilityRules(rules, defaultTimeZone))
            .map(ruleList -> {
                Preconditions.checkArgument(!ruleList.isEmpty(), "'availabilityRules' cannot be empty if provided");
                return new AvailabilityRules(ruleList);
            })
            .map(ValuePatch::modifyTo)
            .orElseGet(ValuePatch::remove);
    }

    private ValuePatch<ExtraAttendees> parseExtraAttendees(JsonNode node, PatchDto dto) {
        if (!node.has(FIELD_EXTRA_ATTENDEES)) {
            return ValuePatch.keep();
        }
        return BookingLinkExtraAttendeeUtil.parsePatch(dto.extraAttendees());
    }

    private ValuePatch<String> parseName(JsonNode node, PatchDto dto) {
        if (!node.has(FIELD_NAME)) {
            return ValuePatch.keep();
        }
        return dto.name().map(String::trim).filter(name -> !name.isEmpty())
            .map(ValuePatch::modifyTo)
            .orElseGet(ValuePatch::remove);
    }

    private ValuePatch<String> parseDescription(JsonNode node, PatchDto dto) {
        if (!node.has(FIELD_DESCRIPTION)) {
            return ValuePatch.keep();
        }
        return dto.description().map(String::trim).filter(description -> !description.isEmpty())
            .map(ValuePatch::modifyTo)
            .orElseGet(ValuePatch::remove);
    }

    private ValuePatch<String> parseColor(JsonNode node, PatchDto dto) {
        if (!node.has(FIELD_COLOR)) {
            return ValuePatch.keep();
        }
        return BookingLinkColorUtil.sanitize(dto.color())
            .map(ValuePatch::modifyTo)
            .orElseGet(ValuePatch::remove);
    }

    private ValuePatch<String> parseLocation(JsonNode node, PatchDto dto) {
        if (!node.has(FIELD_LOCATION)) {
            return ValuePatch.keep();
        }
        return dto.location().map(String::trim).filter(location -> !location.isEmpty())
            .map(ValuePatch::modifyTo)
            .orElseGet(ValuePatch::remove);
    }

    private ValuePatch<EventVisibility> parseVisibility(JsonNode node, PatchDto dto) {
        if (!node.has(FIELD_VISIBILITY)) {
            return ValuePatch.keep();
        }
        return dto.visibility().map(String::trim).filter(visibility -> !visibility.isEmpty())
            .map(EventVisibility::fromString)
            .map(ValuePatch::modifyTo)
            .orElseGet(ValuePatch::remove);
    }

    private ValuePatch<EventTransparency> parseTransparency(JsonNode node, PatchDto dto) {
        if (!node.has(FIELD_TRANSPARENCY)) {
            return ValuePatch.keep();
        }
        return dto.transparency().map(String::trim).filter(transparency -> !transparency.isEmpty())
            .map(EventTransparency::fromString)
            .map(ValuePatch::modifyTo)
            .orElseGet(ValuePatch::remove);
    }

    private ValuePatch<List<ResourceId>> parseResources(JsonNode node, PatchDto dto) {
        if (!node.has(FIELD_RESOURCES)) {
            return ValuePatch.keep();
        }
        return BookingLinkResourceUtil.parsePatch(dto.resources());
    }

    private ValuePatch<List<BookingLinkAlarm>> parseAlarm(JsonNode node, PatchDto dto) {
        if (!node.has(FIELD_ALARM)) {
            return ValuePatch.keep();
        }
        return dto.alarm()
            .map(BookingLinkAlarmDTO::toBookingLinkAlarms)
            .filter(alarms -> !alarms.isEmpty())
            .map(ValuePatch::modifyTo)
            .orElseGet(ValuePatch::remove);
    }
}
