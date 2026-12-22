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

import static java.time.format.DateTimeFormatter.ISO_INSTANT;

import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import jakarta.inject.Inject;
import jakarta.mail.internet.AddressException;

import org.apache.commons.lang3.StringUtils;
import org.apache.james.core.MailAddress;
import org.apache.james.jmap.Endpoint;
import org.apache.james.jmap.http.Authenticator;
import org.apache.james.mailbox.MailboxSession;
import org.apache.james.metrics.api.MetricFactory;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import com.fasterxml.jackson.databind.exc.PropertyBindingException;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.type.LogicalType;
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
import com.github.fge.lambdas.Throwing;
import com.linagora.calendar.dav.CalendarSearchSourceResolver;
import com.linagora.calendar.storage.CalendarURL;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.OpenPaaSUserDAO;
import com.linagora.calendar.storage.booking.BookingLinkPublicId;
import com.linagora.calendar.storage.event.EventFields;
import com.linagora.calendar.storage.eventsearch.CalendarSearchService;
import com.linagora.calendar.storage.eventsearch.EventSearchQuery;

import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.QueryStringDecoder;
import reactor.core.publisher.Mono;
import reactor.netty.http.server.HttpServerRequest;
import reactor.netty.http.server.HttpServerResponse;

public class CalendarSearchRoute extends CalendarRoute {

    public record SearchRequest(List<CalendarRef> calendars, String query, List<String> organizers,
                                List<String> attendees, String bookingLink) {
        @JsonCreator
        public SearchRequest(@JsonProperty("calendars") List<CalendarRef> calendars,
                             @JsonProperty("query") String query,
                             @JsonProperty("organizers") List<String> organizers,
                             @JsonProperty("attendees") List<String> attendees,
                             @JsonProperty("bookingLink") String bookingLink) {
            this.calendars = calendars;
            this.query = query;
            this.organizers = organizers;
            this.attendees = attendees;
            this.bookingLink = bookingLink;
        }

        public record CalendarRef(String userId, String calendarId) implements Comparable<CalendarRef> {
            // Consistent with equals
            private static final Comparator<CalendarRef> ORDER = Comparator
                .comparing(CalendarRef::userId, Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(CalendarRef::calendarId, Comparator.nullsFirst(Comparator.naturalOrder()));

            @JsonCreator
            public CalendarRef(@JsonProperty("userId") String userId,
                               @JsonProperty("calendarId") String calendarId) {
                this.userId = userId;
                this.calendarId = calendarId;
            }

            @Override
            public int compareTo(CalendarRef other) {
                return ORDER.compare(this, other);
            }
        }
    }

    public record SearchResponse(@JsonProperty("_links") CalendarSearchRoute.SearchResponse.Links links,
                                 @JsonProperty("_total_hits") int totalHits,
                                 @JsonProperty("_embedded") CalendarSearchRoute.SearchResponse.Embedded embedded) {
        public SearchResponse(Links links, int totalHits, Embedded embedded) {
            this.links = links;
            this.totalHits = totalHits;
            this.embedded = embedded;
        }

        public static SearchResponse from(List<EventFields> events, int limit, int offset, String uri) {
            List<EventResource> eventResources = events.stream()
                .map(EventResource::from)
                .collect(Collectors.toList());
            return new SearchResponse(new Links(new Link(uri + "?limit=" + limit + "&offset=" + offset)),
                events.size(),
                new Embedded(eventResources));
        }

        public record Links(@JsonProperty("self") Link self) {
            public Links(Link self) {
                this.self = self;
            }
        }

        public record Link(@JsonProperty("href") String href) {
            public Link(String href) {
                this.href = href;
            }
        }

        public record Embedded(@JsonProperty("events") List<EventResource> events) {
            public Embedded(List<EventResource> events) {
                this.events = events;
            }
        }

        public record EventResource(@JsonProperty("_links") Links links,
                                    @JsonProperty("data") SearchResponse.EventResource.Data data) {
            public EventResource(Links links, Data data) {
                this.links = links;
                this.data = data;
            }

            public static EventResource from(EventFields event) {
                String userId = event.calendarURL().base().value();
                String calendarId = event.calendarURL().calendarId().value();
                String filename = event.resourceName().orElse(event.uid().value() + ".ics");
                String href = "/calendars/" + userId + "/" + calendarId + "/" + filename;
                return new EventResource(new Links(new Link(href)),
                    Data.from(event, userId, calendarId));
            }

            public record Data(String uid, Optional<String> summary, Optional<String> location, Optional<String> description,
                               Optional<String> start, Optional<String> end,
                               @JsonProperty("class") String clazz, Boolean allDay, Boolean hasResources,
                               Integer durationInDays, Boolean isRecurrentMaster, List<Attendee> attendees,
                               EventResource.Data.Organizer organizer, List<Resource> resources,
                               @JsonProperty("x-openpaas-videoconference") Optional<String> videoconferenceUrl,
                               @JsonProperty("x-openpaas-booking-link") Optional<String> bookingLinkId,
                               String userId, String calendarId, String dtstamp) {
                public Data(String uid, Optional<String> summary, Optional<String> location, Optional<String> description,
                            Optional<String> start, Optional<String> end, String clazz,
                            Boolean allDay, Boolean hasResources, Integer durationInDays, Boolean isRecurrentMaster,
                            List<Attendee> attendees, Organizer organizer, List<Resource> resources,
                            Optional<String> videoconferenceUrl, Optional<String> bookingLinkId, String userId, String calendarId, String dtstamp) {
                    this.uid = uid;
                    this.summary = summary;
                    this.location = location;
                    this.description = description;
                    this.start = start;
                    this.end = end;
                    this.clazz = clazz;
                    this.allDay = allDay;
                    this.hasResources = hasResources;
                    this.durationInDays = durationInDays;
                    this.isRecurrentMaster = isRecurrentMaster;
                    this.attendees = attendees;
                    this.organizer = organizer;
                    this.resources = resources;
                    this.videoconferenceUrl = videoconferenceUrl;
                    this.bookingLinkId = bookingLinkId;
                    this.userId = userId;
                    this.calendarId = calendarId;
                    this.dtstamp = dtstamp;
                }

                public static Data from(EventFields event, String userId, String calendarId) {
                    List<Attendee> attendees = event.attendees().stream()
                        .map(person -> new Attendee(Optional.ofNullable(person.email())
                            .map(MailAddress::asString),
                            Optional.ofNullable(person.cn())))
                        .collect(Collectors.toList());
                    Organizer organizer = new Organizer(Optional.ofNullable(event.organizer())
                        .flatMap(person -> Optional.ofNullable(person.email()))
                    .map(MailAddress::asString),
                        Optional.ofNullable(event.organizer())
                            .flatMap(p -> Optional.ofNullable(p.cn())));
                    List<Resource> resources = event.resources().stream()
                        .map(resource -> new Resource(Optional.ofNullable(resource.email())
                            .map(MailAddress::asString),
                            Optional.ofNullable(resource.cn())))
                        .toList();

                    return new Data(event.uid().value(),
                        Optional.ofNullable(event.summary()),
                        Optional.ofNullable(event.location()),
                        Optional.ofNullable(event.description()),
                        Optional.ofNullable(event.start()).map(ISO_INSTANT::format),
                        Optional.ofNullable(event.end()).map(ISO_INSTANT::format),
                        event.clazz(),
                        event.allDay(),
                        event.hasResources(),
                        event.durationInDays(),
                        event.isRecurrentMaster(),
                        attendees,
                        organizer,
                        resources,
                        Optional.ofNullable(event.videoconferenceUrl()),
                        Optional.ofNullable(event.bookingLinkId()),
                        userId,
                        calendarId,
                        ISO_INSTANT.format(event.dtStamp()));
                }

                public record Attendee(Optional<String> email, Optional<String> cn) {
                }

                public record Organizer(Optional<String> email, Optional<String> cn) {
                }

                public record Resource(Optional<String> email, Optional<String> cn) {
                }
            }
        }
    }

    public static final String LIMIT_PARAM = "limit";
    public static final String OFFSET_PARAM = "offset";
    public static final int DEFAULT_LIMIT = 30;
    public static final int DEFAULT_OFFSET = 0;
    private static final String INVALID_BODY_PREFIX = "Invalid request body: ";
    private static final String MISSING_BODY_MESSAGE = INVALID_BODY_PREFIX + "a JSON body is required";

    private static final ObjectMapper OBJECT_MAPPER = JsonMapper.builder()
        .addModule(new Jdk8Module())
        .withCoercionConfig(LogicalType.Textual, config -> config
            .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
            .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
            .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
        .build();

    private final CalendarSearchService searchService;
    private final OpenPaaSUserDAO openPaaSUserDAO;
    private final CalendarSearchSourceResolver calendarSearchSourceResolver;
    private final CalendarSearchConfiguration configuration;

    @Inject
    public CalendarSearchRoute(Authenticator authenticator,
                               MetricFactory metricFactory,
                               CalendarSearchService searchService,
                               OpenPaaSUserDAO openPaaSUserDAO,
                               CalendarSearchSourceResolver calendarSearchSourceResolver,
                               CalendarSearchConfiguration configuration) {
        super(authenticator, metricFactory);
        this.searchService = searchService;
        this.openPaaSUserDAO = openPaaSUserDAO;
        this.calendarSearchSourceResolver = calendarSearchSourceResolver;
        this.configuration = configuration;
    }

    @Override
    Endpoint endpoint() {
        return new Endpoint(HttpMethod.POST, "/calendar/api/events/search");
    }

    @Override
    Mono<Void> handleRequest(HttpServerRequest request, HttpServerResponse response, MailboxSession session) {
        QueryStringDecoder queryStringDecoder = new QueryStringDecoder(request.uri());
        int limit = extractLimit(queryStringDecoder);
        int offset = extractOffset(queryStringDecoder);

        return BoundedRequestBody.AUTHENTICATED_JSON.readNonEmpty(request)
            .map(body -> new String(body, StandardCharsets.UTF_8))
            .filter(StringUtils::isNotBlank)
            .flatMap(this::parseSearchRequest)
            .switchIfEmpty(Mono.error(() -> new IllegalArgumentException(MISSING_BODY_MESSAGE)))
            .flatMap(searchRequest -> {
                List<CalendarURL> requestedCalendars = extractCalendarUrls(searchRequest);
                checkCalendarCount(requestedCalendars);

                return resolveSearchSourceCalendars(session, requestedCalendars)
                    .map(searchSources -> toEventSearchQuery(searchRequest, searchSources, limit, offset))
                    .flatMapMany(searchService::search)
                    .collectList()
                    .map(Throwing.function(events -> OBJECT_MAPPER.writeValueAsString(SearchResponse.from(events, limit, offset, queryStringDecoder.path()))))
                    .flatMap(responseBody -> response.status(200)
                        .header("Content-Type", "application/json")
                        .sendString(Mono.just(responseBody))
                        .then());
            });
    }

    private void checkCalendarCount(List<CalendarURL> requestedCalendars) {
        if (!configuration.accepts(requestedCalendars.size())) {
            throw new IllegalArgumentException("Must not request more than " + configuration.maxCalendars() + " calendars");
        }
    }

    private Mono<SearchRequest> parseSearchRequest(String payload) {
        return Mono.fromCallable(() -> OBJECT_MAPPER.readValue(payload, SearchRequest.class))
            .onErrorMap(JsonProcessingException.class, error -> new IllegalArgumentException(INVALID_BODY_PREFIX + describe(error), error))
            .doOnNext(CalendarSearchRoute::rejectNullElements);
    }

    // Jackson accepts a JSON null as a list element: refuse it here, as the other malformed elements are.
    private static void rejectNullElements(SearchRequest searchRequest) {
        rejectNullElements(searchRequest.calendars, "calendars", "a JSON object");
        rejectNullElements(searchRequest.organizers, "organizers", "a string");
        rejectNullElements(searchRequest.attendees, "attendees", "a string");
    }

    private static void rejectNullElements(List<?> elements, String field, String expectedType) {
        if (elements == null) {
            return;
        }
        for (int index = 0; index < elements.size(); index++) {
            if (elements.get(index) == null) {
                throw new IllegalArgumentException(INVALID_BODY_PREFIX + "'" + field + "[" + index + "]' must be " + expectedType);
            }
        }
    }

    private String describe(JsonProcessingException error) {
        if (error instanceof PropertyBindingException propertyBindingError) {
            return "unknown field '" + propertyBindingError.getPropertyName() + "'";
        }
        if (error instanceof MismatchedInputException mismatchedInputError) {
            return describeMismatch(mismatchedInputError);
        }
        return error.getOriginalMessage();
    }

    private String describeMismatch(MismatchedInputException error) {
        String expectedType = describeExpectedType(error.getTargetType());
        if (error.getPath().isEmpty()) {
            return "the body must be " + expectedType;
        }
        return "'" + describePath(error.getPath()) + "' must be " + expectedType;
    }

    private String describePath(List<JsonMappingException.Reference> path) {
        return path.stream()
            .map(reference -> Optional.ofNullable(reference.getFieldName())
                .map(fieldName -> "." + fieldName)
                .orElseGet(() -> "[" + reference.getIndex() + "]"))
            .collect(Collectors.joining())
            .replaceFirst("^\\.", "");
    }

    private String describeExpectedType(Class<?> targetType) {
        if (targetType != null && CharSequence.class.isAssignableFrom(targetType)) {
            return "a string";
        }
        if (targetType != null && (Collection.class.isAssignableFrom(targetType) || targetType.isArray())) {
            return "an array";
        }
        return "a JSON object";
    }

    private Mono<List<CalendarSearchSourceResolver.SearchSource>> resolveSearchSourceCalendars(MailboxSession session, List<CalendarURL> requestedCalendars) {
        if (requestedCalendars.isEmpty()) {
            return Mono.just(List.of());
        }

        return openPaaSUserDAO.retrieve(session.getUser())
            .flatMap(requester -> calendarSearchSourceResolver.resolveSearchSources(requester, requestedCalendars))
            .defaultIfEmpty(List.of());
    }

    private EventSearchQuery toEventSearchQuery(SearchRequest searchRequest,
                                                List<CalendarSearchSourceResolver.SearchSource> searchSources,
                                                int limit,
                                                int offset) {
        EventSearchQuery.Builder queryBuilder = EventSearchQuery.builder()
            .query(Optional.ofNullable(searchRequest.query).orElse(""))
            .calendars(searchSources.stream()
                .map(CalendarSearchSourceResolver.SearchSource::calendar)
                .toList())
            .calendarsHidingPrivateEvents(searchSources.stream()
                .filter(CalendarSearchSourceResolver.SearchSource::hidesPrivateEvents)
                .map(CalendarSearchSourceResolver.SearchSource::calendar)
                .collect(Collectors.toSet()))
            .limit(limit)
            .offset(offset);
        extractOrganizers(searchRequest).ifPresent(queryBuilder::organizers);
        extractAttendees(searchRequest).ifPresent(queryBuilder::attendees);
        extractBookingLink(searchRequest).ifPresent(queryBuilder::bookingLink);
        return queryBuilder.build();
    }

    private int extractLimit(QueryStringDecoder queryStringDecoder) {
        return queryStringDecoder.parameters().getOrDefault(LIMIT_PARAM, List.of())
            .stream()
            .filter(s -> !s.isBlank())
            .findAny()
            .map(s -> {
                try {
                    int i = Integer.parseInt(s);
                    if (i <= 0) {
                        throw new IllegalArgumentException("limit param must be positive");
                    }
                    return i;
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("Invalid limit param: " + s);
                }
            }).orElse(DEFAULT_LIMIT);
    }

    private int extractOffset(QueryStringDecoder queryStringDecoder) {
        return queryStringDecoder.parameters().getOrDefault(OFFSET_PARAM, List.of())
            .stream()
            .filter(s -> !s.isBlank())
            .findAny()
            .map(s -> {
                try {
                    int i = Integer.parseInt(s);
                    if (i < 0) {
                        throw new IllegalArgumentException("offset param must be non-negative");
                    }
                    return i;
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("Invalid offset param: " + s);
                }
            }).orElse(DEFAULT_OFFSET);
    }

    private List<CalendarURL> extractCalendarUrls(SearchRequest searchRequest) {
        return Optional.ofNullable(searchRequest.calendars)
            .map(calendars -> calendars.stream()
                .distinct()
                .map(calendarRef -> {
                    if (StringUtils.isBlank(calendarRef.userId)) {
                        throw new IllegalArgumentException("userId field is missing");
                    }
                    if (StringUtils.isBlank(calendarRef.calendarId)) {
                        throw new IllegalArgumentException("calendarId field is missing");
                    }
                    return new CalendarURL(new OpenPaaSId(calendarRef.userId), new OpenPaaSId(calendarRef.calendarId));
                })
                .collect(Collectors.toList()))
            .orElse(List.of());
    }

    private Optional<BookingLinkPublicId> extractBookingLink(SearchRequest searchRequest) {
        return Optional.ofNullable(searchRequest.bookingLink)
            .filter(bookingLink -> !bookingLink.isBlank())
            .map(bookingLink -> {
                try {
                    return BookingLinkPublicId.from(bookingLink);
                } catch (IllegalArgumentException e) {
                    throw new IllegalArgumentException("Invalid bookingLink: " + bookingLink, e);
                }
            });
    }

    private Optional<List<MailAddress>> extractOrganizers(SearchRequest searchRequest) {
        return Optional.ofNullable(searchRequest.organizers)
            .filter(organizers -> !organizers.isEmpty())
            .map(organizers -> organizers.stream()
                .map(organizer -> {
                    try {
                        return new MailAddress(organizer);
                    } catch (AddressException e) {
                        throw new IllegalArgumentException("Invalid organizer email address", e);
                    }
                })
                .collect(Collectors.toList()));
    }

    private Optional<List<MailAddress>> extractAttendees(SearchRequest searchRequest) {
        return Optional.ofNullable(searchRequest.attendees)
            .filter(attendees -> !attendees.isEmpty())
            .map(attendees -> attendees.stream()
                .map(attendee -> {
                    try {
                        return new MailAddress(attendee);
                    } catch (AddressException e) {
                        throw new IllegalArgumentException("Invalid attendee email address", e);
                    }
                })
                .collect(Collectors.toList()));
    }
}
