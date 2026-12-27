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

package com.linagora.calendar.dav;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import javax.net.ssl.SSLException;

import org.apache.commons.lang3.StringUtils;
import org.apache.http.HttpStatus;
import org.apache.http.client.utils.URIBuilder;
import org.apache.james.core.Username;
import org.apache.james.mailbox.MailboxSession;
import org.apache.james.util.ReactorUtils;
import org.reactivestreams.Publisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.google.common.base.Preconditions;
import com.google.common.xml.XmlEscapers;
import com.linagora.calendar.api.CalendarUtil;
import com.linagora.calendar.dav.CalendarSharingUpdate.RemoveSharee;
import com.linagora.calendar.dav.dto.CalendarDetailsResponse;
import com.linagora.calendar.dav.dto.CalendarDetailsResponse.CalendarInvite;
import com.linagora.calendar.dav.dto.CalendarListResponse;
import com.linagora.calendar.dav.dto.CalendarMultiGetEntry;
import com.linagora.calendar.dav.dto.CalendarReportJsonResponse;
import com.linagora.calendar.dav.dto.CalendarReportXmlResponse;
import com.linagora.calendar.dav.dto.FreeBusyBulkResponse;
import com.linagora.calendar.dav.dto.FreeBusyBulkResponse.BusyInterval;
import com.linagora.calendar.dav.model.CalendarQuery;
import com.linagora.calendar.storage.CalendarURL;
import com.linagora.calendar.storage.MailtoUri;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.TechnicalTokenService;
import com.linagora.calendar.storage.model.ResourceId;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.util.AsciiString;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import reactor.netty.ByteBufFlux;
import reactor.netty.ByteBufMono;
import reactor.netty.http.client.HttpClient;
import reactor.netty.resources.ConnectionProvider;

public class CalDavClient extends DavClient {

    public enum PublicRight {
        READ("{DAV:}read"),
        FREE_BUSY("{urn:ietf:params:xml:ns:caldav}read-free-busy"),
        HIDE_ALL_EVENT("");

        private final String value;

        PublicRight(String value) {
            this.value = value;
        }

        public String getValue() {
            return value;
        }
    }

    public static final String ICS_EXTENSION = ".ics";
    public static final String JSON_CHARSET_UTF_8 = "application/json;charset=UTF-8";
    public static final String DEFAULT_JSON_ACCEPT = "application/json, text/plain, */*";

    private static final String SYNC_TOKEN_PROPERTY = "calendarserver:ctag";

    public record NewCalendar(@JsonProperty("id") String id,
                              @JsonProperty("dav:name") String davName,
                              @JsonProperty("apple:color") String appleColor,
                              @JsonProperty("caldav:description") String caldavDescription) {
    }

    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    public record CalendarPropertiesUpdate(@JsonProperty("dav:name") Optional<String> name,
                                           @JsonProperty("apple:color") Optional<String> color,
                                           @JsonProperty("caldav:description") Optional<String> description) {
        public CalendarPropertiesUpdate {
            Preconditions.checkArgument(name.isPresent() || color.isPresent() || description.isPresent(),
                "At least one of 'dav:name', 'apple:color', 'caldav:description' must be provided");
            Preconditions.checkArgument(name.map(StringUtils::isNotBlank).orElse(true), "'dav:name' must not be blank");
        }

        public static CalendarPropertiesUpdate withName(String name) {
            return new CalendarPropertiesUpdate(Optional.of(name), Optional.empty(), Optional.empty());
        }
    }

    public static final Map<String, String> DEFAULT_FIND_USER_CALENDARS_PARAMS = Map.of(
        "personal", "true",
        "sharedDelegationStatus", "accepted",
        "sharedPublicSubscription", "true",
        "withRights", "true");

    private static final Logger LOGGER = LoggerFactory.getLogger(CalDavClient.class);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper()
        .registerModule(new Jdk8Module())
        .registerModule(new JavaTimeModule());

    public static class CalDavExportException extends DavClientException {
        public CalDavExportException(URI calendarUri, String requester, String davResponse) {
            super("Failed to export calendar. URL: " + calendarUri.toASCIIString() + ", User: " + requester +
                "\nDav Response: " + davResponse);
        }
    }

    public static class RetriableDavClientException extends DavClientException {
        public RetriableDavClientException(String message) {
            super(message);
        }
    }

    private static final String CONTENT_TYPE_XML = "application/xml";
    private static final String CONTENT_TYPE_JSON = "application/json";
    private static final String CONTENT_TYPE_JCAL = "application/calendar+json";
    private static final HttpMethod REPORT_METHOD = HttpMethod.valueOf("REPORT");
    private static final AsciiString HEADER_DEPTH = AsciiString.cached("Depth");
    private static final String FREE_BUSY_BULK_PATH = CalendarURL.CALENDAR_URL_PATH_PREFIX + "/freebusy";

    /**
     * Only the {@code DAV:href} of each calendar object is needed to derive its event id. Asking for the single
     * cheapest property keeps the multistatus answer small, where an implicit {@code DAV:allprop} would make the
     * calendar server compute and serialize every property of every event.
     */
    private static final String EVENT_IDS_PROPFIND_BODY = """
        <?xml version="1.0" encoding="utf-8" ?>
        <d:propfind xmlns:d="DAV:">
          <d:prop>
            <d:resourcetype/>
          </d:prop>
        </d:propfind>""";

    /**
     * 'uids' names the events to leave out of the answer. It is sent empty rather than omitted: the calendar
     * server only rebuilds a proper JSON array of busy periods when that filter is present.
     */
    private record FreeBusyBulkRequest(@JsonProperty("start")
                                       @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyyMMdd'T'HHmmss'Z'", timezone = "UTC") Instant start,
                                       @JsonProperty("end")
                                       @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyyMMdd'T'HHmmss'Z'", timezone = "UTC") Instant end,
                                       @JsonProperty("users") List<String> users,
                                       @JsonProperty("uids") List<String> uids,
                                       @JsonProperty("timezone") ZoneId timezone) {
        public byte[] serializeAsByte() throws JsonProcessingException {
            return OBJECT_MAPPER.writeValueAsBytes(this);
        }
    }

    private static final int MAX_STREAMED_EXPORTS = 50;
    private static final Duration STREAMED_EXPORT_READ_TIMEOUT = Duration.ofMinutes(1);

    private final HttpClient streamingClient;

    public CalDavClient(DavConfiguration config, TechnicalTokenService technicalTokenService) throws SSLException {
        super(config, technicalTokenService);
        this.streamingClient = createHttpClient(ConnectionProvider.builder("dav-streamed-exports")
                .maxConnections(MAX_STREAMED_EXPORTS)
                .build())
            .responseTimeout(Collections.max(List.of(STREAMED_EXPORT_READ_TIMEOUT, config.responseTimeout().orElse(DEFAULT_RESPONSE_TIMEOUT))));
    }

    public Mono<byte[]> export(CalendarURL calendarURL, MailboxSession session) {
        return export(calendarURL, session.getUser());
    }

    public Mono<byte[]> export(CalendarURL calendarURL, Username username) {
        return export(username, calendarURL.asUri());
    }

    public Mono<byte[]> export(Username username, URI calendarURI) {
        return export(Mono.just(httpClientWithImpersonation(username)), calendarURI, username.asString());
    }

    /**
     * Exports a domain scoped calendar - a team calendar or a resource calendar - which no user owns, relying
     * on the technical token of its domain.
     */
    public Mono<byte[]> export(OpenPaaSId domainId, CalendarURL calendarURL) {
        return export(httpClientWithTechnicalToken(domainId), calendarURL.asUri(), domainId.value());
    }

    /**
     * Exports a calendar without holding it in memory: the exported content is read as fast as {@code consumer} asks for it.
     *
     * <p>A consumer can thus hold its connection to the DAV server for long: these exports have their own connections, for the
     * other requests not to wait for them, and a longer timeout, as it also runs while the consumer asks for nothing.
     *
     * @param consumer receives the content once the calendar is known to be exported. The buffers are released once consumed.
     */
    public Mono<Void> export(Username username, URI calendarURI, Function<ByteBufFlux, Publisher<Void>> consumer) {
        return export(Mono.just(withImpersonation(streamingClient, username)), calendarURI, username.asString(), consumer)
            .then();
    }

    private Mono<byte[]> export(Mono<HttpClient> httpClientPublisher, URI calendarURI, String requester) {
        return export(httpClientPublisher, calendarURI, requester, content -> content.aggregate().asByteArray())
            .next();
    }

    private <T> Flux<T> export(Mono<HttpClient> httpClientPublisher, URI calendarURI, String requester,
                               Function<ByteBufFlux, Publisher<T>> consumer) {
        return httpClientPublisher.flatMapMany(client -> client.headers(headers ->
                headers.add(HttpHeaderNames.ACCEPT, CONTENT_TYPE_XML))
            .request(HttpMethod.GET)
            .uri(calendarURI.toString() + "?export")
            .response((response, content) -> {
                if (response.status().code() == HttpStatus.SC_OK) {
                    return consumer.apply(content);
                }
                if (response.status().code() == HttpStatus.SC_NOT_IMPLEMENTED) {
                    LOGGER.info("Could not export for {} calendar {}", requester, calendarURI.toASCIIString());
                    return Flux.empty();
                }
                return content.aggregate()
                    .asString(StandardCharsets.UTF_8)
                    .flatMapMany(errorBody -> Flux.error(new CalDavExportException(calendarURI, requester, "Response status: " + response.status().code() + " - " + errorBody)));
            }));
    }

    public Mono<Void> importCalendar(CalendarURL calendarURL, String eventId, Username username, byte[] calendarData) {
        return importCalendar(Mono.just(httpClientWithImpersonation(username)), calendarURL, eventId, calendarData);
    }

    /**
     * Imports into a domain scoped calendar - a team calendar or a resource calendar - which no user owns,
     * relying on the technical token of its domain.
     */
    public Mono<Void> importCalendar(OpenPaaSId domainId, CalendarURL calendarURL, String eventId, byte[] calendarData) {
        return importCalendar(httpClientWithTechnicalToken(domainId), calendarURL, eventId, calendarData);
    }

    private Mono<Void> importCalendar(Mono<HttpClient> httpClientPublisher, CalendarURL calendarURL, String eventId, byte[] calendarData) {
        String uri = calendarURL.asUri() + "/" + eventId + ICS_EXTENSION + "?import";
        return httpClientPublisher.flatMap(client -> client.headers(headers ->
                headers.add(HttpHeaderNames.CONTENT_TYPE, "text/plain"))
            .request(HttpMethod.PUT)
            .uri(uri)
            .send(Mono.just(Unpooled.wrappedBuffer(calendarData)))
            .responseSingle((response, responseContent) -> {
                switch (response.status().code()) {
                    // Sabre returns 201 for a new event and 204 when the import updates an existing event.
                    case HttpStatus.SC_CREATED, HttpStatus.SC_NO_CONTENT:
                        return ReactorUtils.logAsMono(() -> LOGGER.info("Calendar object '{}' imported successfully.", uri));
                    default:
                        return responseContent.asString(StandardCharsets.UTF_8)
                            .defaultIfEmpty(StringUtils.EMPTY)
                            .flatMap(responseBody -> Mono.error(new DavClientException("""
                                Unexpected status code: %d when create calendar object '%s'
                                %s
                                """.formatted(response.status().code(), uri.toString(), responseBody))));

                }
            }));
    }

    /**
     * Writes a new event as the user, as a client does: unlike an import, sabre schedules and publishes it as any
     * other write. False when the calendar already holds an object at that event id.
     */
    public Mono<Boolean> createCalendarEvent(Username username, CalendarURL calendarURL, String eventId, byte[] calendarData) {
        String uri = calendarURL.asUri() + "/" + eventId + ICS_EXTENSION;
        return httpClientWithImpersonation(username)
            .headers(headers -> headers.add(HttpHeaderNames.CONTENT_TYPE, "text/calendar; charset=utf-8")
                .add(HttpHeaderNames.IF_NONE_MATCH, "*"))
            .request(HttpMethod.PUT)
            .uri(uri)
            .send(Mono.just(Unpooled.wrappedBuffer(calendarData)))
            .responseSingle((response, responseContent) -> switch (response.status().code()) {
                case HttpStatus.SC_CREATED -> Mono.just(true);
                case HttpStatus.SC_PRECONDITION_FAILED -> Mono.just(false);
                default -> responseContent.asString(StandardCharsets.UTF_8)
                    .defaultIfEmpty(StringUtils.EMPTY)
                    .flatMap(responseBody -> Mono.error(new DavClientException("""
                        Unexpected status code: %d when creating calendar object '%s'
                        %s
                        """.formatted(response.status().code(), uri, responseBody))));
            });
    }

    public Flux<CalendarURL> findUserCalendars(Username user, OpenPaaSId userId) {
        return findUserCalendars(user, userId, DEFAULT_FIND_USER_CALENDARS_PARAMS)
            .flatMapIterable(response -> response.calendars().keySet());
    }

    public Mono<CalendarListResponse> findUserCalendarList(OpenPaaSUser user) {
        return findUserCalendars(user.username(), user.id(), DEFAULT_FIND_USER_CALENDARS_PARAMS);
    }

    public Mono<CalendarListResponse> findUserCalendars(Username userRequest, OpenPaaSId userId, Map<String, String> queryParams) {
        return findUserCalendarsAsBytes(userRequest, userId, queryParams)
            .map(CalendarListResponse::parse);
    }

    public Mono<byte[]> findUserCalendarsAsBytes(Username userRequest, OpenPaaSId userId, Map<String, String> queryParams) {
        Preconditions.checkArgument(userRequest != null, "userRequest must not be null");
        Preconditions.checkArgument(userId != null, "userId must not be null");
        Preconditions.checkArgument(queryParams != null, "queryParams must not be null");

        URIBuilder uriBuilder = new URIBuilder()
            .setPath(CalendarURL.CALENDAR_URL_PATH_PREFIX + "/" + userId.value());

        queryParams.forEach(uriBuilder::addParameter);

        String uriRequest = uriBuilder.toString();

        return httpClientWithImpersonation(userRequest)
            .headers(headers -> headers.add(HttpHeaderNames.ACCEPT, CONTENT_TYPE_JSON))
            .request(HttpMethod.GET)
            .uri(uriRequest)
            .responseSingle((response, responseContent) -> {
                if (response.status().code() == HttpStatus.SC_OK) {
                    return responseContent.asByteArray();
                }

                return responseBodyAsString(responseContent)
                    .flatMap(errorBody -> Mono.error(new DavClientException("""
                        Unexpected status code: %d while retrieving calendars for user '%s'
                        Response body:
                        %s
                        """.formatted(response.status().code(), userId.value(), errorBody))));
            });
    }

    public Mono<CalendarDetailsResponse> fetchCalendarDetails(Mono<HttpClient> httpClientPublisher,
                                                              CalendarURL calendarURL,
                                                              Map<String, String> queryParams) {
        Preconditions.checkArgument(httpClientPublisher != null, "httpClientPublisher must not be null");
        Preconditions.checkArgument(calendarURL != null, "calendarURL must not be null");
        Preconditions.checkArgument(queryParams != null, "queryParams must not be null");

        URIBuilder uriBuilder = new URIBuilder().setPath(calendarURL.asUri().getPath());
        queryParams.forEach(uriBuilder::addParameter);

        return httpClientPublisher.flatMap(client -> client
            .headers(headers -> headers.add(HttpHeaderNames.ACCEPT, CONTENT_TYPE_JSON))
            .request(HttpMethod.GET)
            .uri(uriBuilder.toString())
            .responseSingle((response, responseContent) -> switch (response.status().code()) {
                case HttpStatus.SC_OK -> responseContent.asByteArray()
                    .map(CalendarDetailsResponse::parse);
                case HttpStatus.SC_NOT_FOUND -> Mono.error(new CalendarNotFoundException(calendarURL));
                default -> responseBodyAsString(responseContent)
                    .flatMap(errorBody -> Mono.error(new DavClientException("""
                        Unexpected status code: %d while retrieving calendar '%s'
                        Response body:
                        %s
                        """.formatted(response.status().code(), calendarURL.asUri(), errorBody))));
            }));
    }

    public Mono<CalendarDetailsResponse> fetchCalendarDetails(OpenPaaSId domainId,
                                                              CalendarURL calendarURL,
                                                              Map<String, String> queryParams) {
        return fetchCalendarDetails(httpClientWithTechnicalToken(domainId), calendarURL, queryParams);
    }

    public Mono<CalendarDetailsResponse> fetchCalendarDetails(Username username,
                                                              CalendarURL calendarURL,
                                                              Map<String, String> queryParams) {
        return fetchCalendarDetails(Mono.just(httpClientWithImpersonation(username)), calendarURL, queryParams);
    }

    public Flux<String> findUserCalendarEventIds(Username username, CalendarURL calendarURL) {
        return findCalendarEventIds(Mono.just(httpClientWithImpersonation(username)), calendarURL);
    }

    /**
     * Lists the event ids of a domain scoped calendar - a team calendar or a resource calendar - which no user
     * owns, relying on the technical token of its domain.
     */
    public Flux<String> findCalendarEventIds(OpenPaaSId domainId, CalendarURL calendarURL) {
        return findCalendarEventIds(httpClientWithTechnicalToken(domainId), calendarURL);
    }

    public Flux<String> findCalendarEventIds(Mono<HttpClient> httpClientPublisher, CalendarURL calendarURL) {
        return httpClientPublisher.flatMapMany(client ->
            client.headers(headers -> headers.add(HttpHeaderNames.CONTENT_TYPE, CONTENT_TYPE_XML)
                    .add(HEADER_DEPTH, "1"))
                .request(HttpMethod.valueOf("PROPFIND"))
                .uri(calendarURL.asUri().toString())
                .send(Mono.fromCallable(() -> Unpooled.wrappedBuffer(EVENT_IDS_PROPFIND_BODY.getBytes(StandardCharsets.UTF_8))))
                .responseSingle((response, responseContent) -> {
                    if (response.status().code() == 207) {
                        return responseContent.asByteArray();
                    } else {
                        return responseContent.asString(StandardCharsets.UTF_8)
                            .defaultIfEmpty(StringUtils.EMPTY)
                            .flatMap(errorBody -> Mono.error(new DavClientException("""
                                Unexpected status code: %d when finding user calendar event ids in calendar '%s'
                                %s
                                """.formatted(response.status().code(), calendarURL.asUri(), errorBody))));
                    }
                })
                .flatMapIterable(bytes -> {
                    try {
                        return XMLUtil.extractEventIdsFromXml(bytes);
                    } catch (Exception e) {
                        throw new DavClientException("Failed to parse XML response of finding user calendar event ids in calendar " + calendarURL.asUri(), e);
                    }
                })
        );
    }

    public Mono<Void> deleteCalendarEvent(Username username, CalendarURL calendarURL, String eventId) {
        String uri = calendarURL.asUri() + "/" + eventId + ICS_EXTENSION;
        return httpClientWithImpersonation(username)
            .headers(headers -> headers.add(HttpHeaderNames.CONTENT_TYPE, "text/plain"))
            .request(HttpMethod.DELETE)
            .uri(uri)
            .responseSingle((response, responseContent) ->
                switch (response.status().code()) {
                    case 204 -> Mono.empty();
                    case 404 -> ReactorUtils.logAsMono(() -> LOGGER.info("Calendar object '{}' not found, nothing to delete.", uri));
                    default -> responseContent.asString(StandardCharsets.UTF_8)
                        .defaultIfEmpty(StringUtils.EMPTY)
                        .flatMap(responseBody -> Mono.error(new DavClientException("""
                            Unexpected status code: %d when deleting calendar object '%s'
                            %s
                            """.formatted(response.status().code(), uri, responseBody))));
            });
    }

    public Mono<Void> deleteCalendar(Username username, CalendarURL calendarURL) {
        String uri = calendarURL.asUri().toString();
        return httpClientWithImpersonation(username)
            .headers(headers -> headers.add(HttpHeaderNames.CONTENT_TYPE, CONTENT_TYPE_JSON))
            .request(HttpMethod.DELETE)
            .uri(uri)
            .responseSingle((response, responseContent) -> {
                if (response.status().code() == HttpStatus.SC_NO_CONTENT) {
                    return Mono.empty();
                } else {
                    if (response.status().code() == HttpStatus.SC_NOT_IMPLEMENTED) {
                        LOGGER.info("Could not delete user {}'s calendar {}", username.asString(), calendarURL.serialize());
                        return Mono.empty();
                    }
                    return responseContent.asString(StandardCharsets.UTF_8)
                        .defaultIfEmpty(StringUtils.EMPTY)
                        .flatMap(responseBody -> Mono.error(new DavResponseException(response.status().code(),
                            "deleting calendar '%s'".formatted(uri), responseBody)));
                }
            });
    }

    public Mono<Void> deleteCalendarHome(OpenPaaSId domainId, OpenPaaSId calendarHomeId) {
        return deleteCalendarHome(httpClientWithTechnicalToken(domainId), calendarHomeId);
    }

    public Mono<Void> deleteCalendarHome(Mono<HttpClient> httpClientPublisher, OpenPaaSId calendarHomeId) {
        Preconditions.checkArgument(httpClientPublisher != null, "httpClientPublisher must not be null");
        Preconditions.checkArgument(calendarHomeId != null, "calendarHomeId must not be null");

        String uri = CalendarURL.CALENDAR_URL_PATH_PREFIX + "/" + calendarHomeId.value();
        return httpClientPublisher.flatMap(client -> client
            .headers(headers -> headers.add(HttpHeaderNames.CONTENT_TYPE, CONTENT_TYPE_JSON))
            .request(HttpMethod.DELETE)
            .uri(uri)
            .responseSingle((response, responseContent) -> {
                if (response.status().code() == HttpStatus.SC_NO_CONTENT || response.status().code() == HttpStatus.SC_NOT_FOUND) {
                    return Mono.empty();
                } else {
                    if (response.status().code() == HttpStatus.SC_NOT_IMPLEMENTED) {
                        LOGGER.info("Could not delete calendar home {}", calendarHomeId.value());
                        return Mono.empty();
                    }
                    return responseContent.asString(StandardCharsets.UTF_8)
                        .defaultIfEmpty(StringUtils.EMPTY)
                        .flatMap(responseBody -> Mono.error(new DavClientException("""
                                Unexpected status code: %d when deleting calendar home '%s'
                                %s
                                """.formatted(response.status().code(), uri, responseBody))));
                }
            }));
    }

    public Mono<Void> createNewCalendar(Username username, OpenPaaSId userId, NewCalendar newCalendar) {
        String uri = CalendarURL.CALENDAR_URL_PATH_PREFIX + "/" + userId.value();
        return httpClientWithImpersonation(username)
            .headers(headers -> headers.add(HttpHeaderNames.CONTENT_TYPE, CONTENT_TYPE_JSON)
                .add(HttpHeaderNames.ACCEPT, CONTENT_TYPE_JSON))
            .request(HttpMethod.POST)
            .uri(uri)
            .send(Mono.fromCallable(() -> Unpooled.wrappedBuffer(OBJECT_MAPPER.writeValueAsBytes(newCalendar))))
            .responseSingle((response, responseContent) -> {
                if (response.status().code() == HttpStatus.SC_CREATED) {
                    return Mono.empty();
                } else {
                    return responseContent.asString(StandardCharsets.UTF_8)
                        .defaultIfEmpty(StringUtils.EMPTY)
                        .flatMap(responseBody -> Mono.error(new DavResponseException(response.status().code(),
                            "create new calendar directory '%s' in '%s'".formatted(newCalendar.id(), uri), responseBody)));
                }
            });
    }

    public Mono<CalendarReportJsonResponse> calendarReportByUid(Username username, OpenPaaSId calendarId, String eventUid) {
        Preconditions.checkArgument(StringUtils.isNotEmpty(eventUid), "eventUid must not be empty");
        Preconditions.checkArgument(calendarId != null, "calendarId must not be null");
        Preconditions.checkArgument(username != null, "username must not be null");

        String uri = CalendarURL.CALENDAR_URL_PATH_PREFIX + "/" + calendarId.value();

        return httpClientWithImpersonation(username)
            .headers(headers -> headers.add(HttpHeaderNames.CONTENT_TYPE, CONTENT_TYPE_JSON)
                .add(HttpHeaderNames.ACCEPT, CONTENT_TYPE_JSON))
            .request(REPORT_METHOD)
            .uri(uri)
            .send(Mono.fromCallable(() -> Unpooled.wrappedBuffer(OBJECT_MAPPER.writeValueAsBytes(Map.of("uid", eventUid)))))
            .responseSingle((response, content) -> {
                int statusCode = response.status().code();

                return content.asString(StandardCharsets.UTF_8)
                    .defaultIfEmpty(StringUtils.EMPTY)
                    .flatMap(responseAsString -> {
                        if (statusCode == HttpStatus.SC_OK) {
                            if (StringUtils.isBlank(responseAsString)) {
                                LOGGER.info("No calendar event found for user '{}' with calendarId '{}' and uid '{}'",
                                    username.asString(), calendarId.value(), eventUid);
                                return Mono.empty();
                            }
                            return Mono.fromCallable(() -> CalendarReportJsonResponse.from(responseAsString));
                        }
                        if (statusCode == HttpStatus.SC_NOT_FOUND) {
                            LOGGER.info("No calendar event found for user '{}' with calendarId '{}' and uid '{}'",
                                username.asString(), calendarId.value(), eventUid);
                            return Mono.empty();
                        }

                        return Mono.error(new DavClientException("""
                            Unexpected response when get report calendar for user '%s' with calendarId %s and uid '%s',
                            Status code: %d, content body: %s"""
                            .formatted(username.asString(), calendarId.value(), eventUid, response.status().code(), responseAsString)));
                    });
            });
    }

    public Mono<CalendarReportJsonResponse> queryTeamCalendarEventsByUid(Username username, OpenPaaSId userId, String eventUid) {
        Preconditions.checkArgument(StringUtils.isNotEmpty(eventUid), "eventUid must not be empty");

        return queryCalendarEvents(username, userId,
            Map.of(
                "ownCalendar", false,
                "teamCalendars", true,
                "publicSubscriptions", false,
                "sharedCalendars", false,
                "resourceCalendars", false),
            Map.of("uid", eventUid));
    }

    public Mono<CalendarReportJsonResponse> queryCalendarEvents(Username username, OpenPaaSId userId,
                                                              Map<String, Boolean> sourceSelectors, Map<String, Object> filters) {
        Preconditions.checkArgument(username != null, "username must not be null");
        Preconditions.checkArgument(userId != null, "userId must not be null");
        Preconditions.checkArgument(sourceSelectors != null, "sourceSelectors must not be null");
        Preconditions.checkArgument(filters != null, "filters must not be null");

        URIBuilder uriBuilder = new URIBuilder()
            .setPath(CalendarURL.CALENDAR_URL_PATH_PREFIX + "/" + userId.value() + "/events");
        sourceSelectors.forEach((source, selected) -> uriBuilder.addParameter(source, selected.toString()));

        return httpClientWithImpersonation(username)
            .headers(headers -> headers.add(HttpHeaderNames.CONTENT_TYPE, CONTENT_TYPE_JSON)
                .add(HttpHeaderNames.ACCEPT, CONTENT_TYPE_JSON))
            .post()
            .uri(uriBuilder.toString())
            .send(Mono.fromCallable(() -> Unpooled.wrappedBuffer(
                OBJECT_MAPPER.writeValueAsBytes(filters))))
            .responseSingle((response, content) -> responseBodyAsString(content)
                .flatMap(body -> {
                    if (response.status().code() == HttpStatus.SC_OK) {
                        return Mono.fromCallable(() -> CalendarReportJsonResponse.from(body));
                    }
                    return Mono.error(new DavClientException("""
                        Unexpected status code: %d while querying calendar events for user '%s' with sources %s and filters %s
                        Response body: %s
                        """.formatted(response.status().code(), userId.value(), sourceSelectors, filters, body)));
                }));
    }

    protected Mono<Void> updateCalendarEvent(Mono<HttpClient> httpClientPublisher, DavCalendarObject updatedCalendarObject) {
        return httpClientPublisher.flatMap(httpClient ->
            httpClient.headers(headers ->
                    headers.add(HttpHeaderNames.ACCEPT, CONTENT_TYPE_XML)
                        .add(HttpHeaderNames.IF_MATCH, updatedCalendarObject.eTag()))
                .request(HttpMethod.PUT)
                .uri(updatedCalendarObject.uri().toString())
                .send(Mono.just(Unpooled.wrappedBuffer(
                    updatedCalendarObject.calendarData().toString().getBytes(StandardCharsets.UTF_8))))
                .responseSingle((response, responseContent) -> {
                    HttpResponseStatus status = response.status();
                    if (status.equals(HttpResponseStatus.NO_CONTENT)) {
                        return ReactorUtils.logAsMono(() ->
                            LOGGER.info("Calendar object '{}' updated successfully.", updatedCalendarObject.uri()));
                    } else if (status.equals(HttpResponseStatus.PRECONDITION_FAILED)) {
                        return Mono.error(new RetriableDavClientException(String.format(
                            "Precondition failed (ETag mismatch) when updating calendar object '%s'. Retry may be needed.",
                            updatedCalendarObject.uri())));
                    } else {
                        return responseBodyAsString(responseContent)
                            .flatMap(body -> Mono.error(new DavResponseException(status.code(),
                                "updating calendar object '%s'".formatted(updatedCalendarObject.uri()), body)));
                    }
                })
        );
    }

    public Mono<Void> updateCalendarEvent(Username username, DavCalendarObject updatedCalendarObject) {
        return updateCalendarEvent(Mono.just(httpClientWithImpersonation(username)), updatedCalendarObject);
    }

    public Mono<DavCalendarObject> fetchCalendarEvent(Username username, URI calendarEventHref) {
        return fetchCalendarEvent(Mono.just(httpClientWithImpersonation(username)), calendarEventHref);
    }

    public Mono<DavCalendarObject> fetchCalendarEvent(Mono<HttpClient> httpClientPublisher, URI calendarEventHref) {
        return httpClientPublisher.flatMap(httpClient ->
            httpClient.get()
                .uri(calendarEventHref.toString())
                .responseSingle((response, content) -> {
                    int statusCode = response.status().code();

                    if (statusCode == HttpStatus.SC_OK) {
                        return content.asByteArray()
                            .flatMap(bytes -> Mono.fromCallable(() -> CalendarUtil.parseIcs(bytes)))
                            .map(ics -> new DavCalendarObject(calendarEventHref, ics, response.responseHeaders().get("ETag")));
                    }

                    if (statusCode == HttpStatus.SC_NOT_FOUND) {
                        LOGGER.info("No calendar event found for calendarHref '{}'", calendarEventHref);
                        return Mono.empty();
                    }

                    return content.asString(StandardCharsets.UTF_8)
                        .defaultIfEmpty(StringUtils.EMPTY)
                        .flatMap(body -> Mono.error(new DavResponseException(statusCode,
                            "getting calendar event '%s'".formatted(calendarEventHref), body)));
                })
        );
    }

    /**
     * Fetches a calendar object in jCal (RFC 7265) form, which the DAV server produces when asked for 'application/calendar+json'.
     */
    public Mono<JsonNode> fetchCalendarEventAsJCal(Username username, URI calendarEventHref) {
        return httpClientWithImpersonation(username)
            .headers(headers -> headers.add(HttpHeaderNames.ACCEPT, CONTENT_TYPE_JCAL))
            .get()
            .uri(calendarEventHref.toString())
            .responseSingle((response, content) -> {
                int statusCode = response.status().code();

                if (statusCode == HttpStatus.SC_OK) {
                    return content.asByteArray()
                        .flatMap(bytes -> Mono.fromCallable(() -> OBJECT_MAPPER.readTree(bytes)));
                }

                if (statusCode == HttpStatus.SC_NOT_FOUND) {
                    LOGGER.info("No calendar event found for calendarHref '{}'", calendarEventHref);
                    return Mono.empty();
                }

                return content.asString(StandardCharsets.UTF_8)
                    .switchIfEmpty(Mono.just(StringUtils.EMPTY))
                    .flatMap(body -> Mono.error(new DavResponseException(statusCode,
                        "getting calendar event '%s' as jCal".formatted(calendarEventHref), body)));
            });
    }

    public Mono<JsonNode> fetchCalendarMetadata(Username username, CalendarURL calendarURL) {
        String uri = calendarURL.asUri().toString();

        return httpClientWithImpersonation(username)
            .headers(headers -> headers.add(HttpHeaderNames.ACCEPT, CONTENT_TYPE_JSON))
            .request(HttpMethod.GET)
            .uri(uri)
            .responseSingle((response, content) -> {
                int statusCode = response.status().code();

                return content.asString(StandardCharsets.UTF_8)
                    .defaultIfEmpty(StringUtils.EMPTY)
                    .flatMap(body -> {
                        if (statusCode == HttpStatus.SC_OK) {
                            return Mono.fromCallable(() -> OBJECT_MAPPER.readTree(body))
                                .onErrorResume(error -> Mono.error(new DavClientException(
                                    "Failed to parse calendar metadata JSON for '" + uri + "'", error)));
                        }
                        if (statusCode == HttpStatus.SC_NOT_FOUND) {
                            return Mono.error(new CalendarNotFoundException(calendarURL));
                        }
                        return Mono.error(new DavClientException("""
                                Unexpected response when fetching calendar metadata for '%s'
                                Status code: %d
                                Body: %s
                                """.formatted(uri, statusCode, body)));
                    });
            });
    }

    public Mono<Void> updateCalendarAcl(OpenPaaSUser user, PublicRight publicRight) {
        return updateCalendarAcl(user.username(), CalendarURL.from(user.id()), publicRight);
    }

    public Mono<Void> updateCalendarAcl(Username username, CalendarURL calendarURL, PublicRight publicRight) {
        return updateCalendarAcl(Mono.just(httpClientWithImpersonation(username)), calendarURL, publicRight);
    }

    /**
     * Updates the public visibility of a domain scoped calendar - a team calendar or a resource calendar - which
     * no user owns, relying on the technical token of its domain.
     */
    public Mono<Void> updateCalendarAcl(OpenPaaSId domainId, CalendarURL calendarURL, PublicRight publicRight) {
        return updateCalendarAcl(httpClientWithTechnicalToken(domainId), calendarURL, publicRight);
    }

    private Mono<Void> updateCalendarAcl(Mono<HttpClient> httpClientPublisher, CalendarURL calendarURL, PublicRight publicRight) {
        String uri = calendarURL.asUri().toString();
        String payload = """
            {
              "public_right":"%s"
            }
            """.formatted(publicRight.getValue());

        return httpClientPublisher.flatMap(client -> client
            .headers(headers -> headers.add(HttpHeaderNames.ACCEPT, "application/json, text/plain, */*")
                .add(HttpHeaderNames.CONTENT_TYPE, "application/json"))
            .request(HttpMethod.valueOf("ACL"))
            .uri(uri)
            .send(Mono.just(Unpooled.wrappedBuffer(payload.getBytes(StandardCharsets.UTF_8))))
            .responseSingle((response, responseContent) -> {
                if (response.status().code() == 200) {
                    return Mono.empty();
                }
                return responseContent.asString(StandardCharsets.UTF_8)
                    .defaultIfEmpty(StringUtils.EMPTY)
                    .flatMap(errorBody -> Mono.error(new DavResponseException(response.status().code(),
                        "updating ACL for calendar '%s'".formatted(uri), errorBody)));
            }));
    }

    /**
     * Updates calendar properties ({@code dav:name}, {@code apple:color}, {@code caldav:description})
     * through a PROPPATCH on the calendar JSON endpoint.
     */
    public Mono<Void> updateCalendarProperties(Username username, CalendarURL calendarURL, CalendarPropertiesUpdate update) {
        return updateCalendarProperties(Mono.just(httpClientWithImpersonation(username)), calendarURL, update);
    }

    public Mono<Void> updateCalendarProperties(OpenPaaSId domainId, CalendarURL calendarURL, CalendarPropertiesUpdate update) {
        return updateCalendarProperties(httpClientWithTechnicalToken(domainId), calendarURL, update);
    }

    public Mono<Void> updateCalendarProperties(Mono<HttpClient> httpClientPublisher,
                                               CalendarURL calendarURL,
                                               CalendarPropertiesUpdate update) {
        String uri = calendarURL.asUri().toString();
        return httpClientPublisher.flatMap(client -> client
            .headers(headers -> headers.add(HttpHeaderNames.CONTENT_TYPE, JSON_CHARSET_UTF_8)
                .add(HttpHeaderNames.ACCEPT, DEFAULT_JSON_ACCEPT))
            .request(HttpMethod.valueOf("PROPPATCH"))
            .uri(uri)
            .send(Mono.fromCallable(() -> Unpooled.wrappedBuffer(OBJECT_MAPPER.writeValueAsBytes(update))))
            .responseSingle((response, responseContent) -> switch (response.status().code()) {
                case 200, 204, 207 -> Mono.empty();
                case 404 -> Mono.error(new CalendarNotFoundException(calendarURL));
                default -> responseBodyAsString(responseContent)
                    .flatMap(errorBody -> Mono.error(new DavResponseException(response.status().code(),
                        "updating properties of calendar '%s'".formatted(uri), errorBody)));
            }));
    }

    /**
     * Updates the sharees of a calendar, following the Sabre JSON sharing format:
     * {@code {"share":{"set":[{"dav:href":"mailto:...","dav:read":true}],"remove":[{"dav:href":"mailto:..."}]}}}
     */
    public Mono<Void> updateCalendarShares(Username username, CalendarURL calendarURL, CalendarSharingUpdate sharingUpdate) {
        return updateCalendarShares(Mono.just(httpClientWithImpersonation(username)), calendarURL, sharingUpdate);
    }

    public Mono<Void> updateCalendarShares(OpenPaaSId domainId, CalendarURL calendarURL, CalendarSharingUpdate sharingUpdate) {
        return updateCalendarShares(httpClientWithTechnicalToken(domainId), calendarURL, sharingUpdate);
    }

    /**
     * Sharees keep a mirror of the calendar in their own calendar home: revoking their rights is what tears those mirrors down.
     */
    public Mono<Void> revokeAllSharees(Username owner, CalendarURL calendarURL) {
        return fetchCalendarDetails(owner, calendarURL, Map.of("withRights", "true"))
            .map(calendarDetails -> calendarDetails.invites().stream()
                .filter(CalDavClient::isSharee)
                .map(invite -> RemoveSharee.of(Username.of(MailtoUri.stripMailtoPrefix(invite.href()))))
                .toList())
            .filter(sharees -> !sharees.isEmpty())
            .flatMap(sharees -> updateCalendarShares(owner, calendarURL, CalendarSharingUpdate.builder().revokeAll(sharees).build()));
    }

    private static boolean isSharee(CalendarInvite invite) {
        return MailtoUri.hasMailtoPrefix(invite.href())
            && invite.access().flatMap(DavRight::fromAccess).isPresent();
    }

    public Mono<Void> updateCalendarShares(Mono<HttpClient> httpClientPublisher,
                                           CalendarURL calendarURL,
                                           CalendarSharingUpdate sharingUpdate) {
        String uri = calendarURL.asUri().toString();
        return httpClientPublisher.flatMap(client -> client
            .headers(headers -> headers.add(HttpHeaderNames.CONTENT_TYPE, JSON_CHARSET_UTF_8)
                .add(HttpHeaderNames.ACCEPT, DEFAULT_JSON_ACCEPT))
            .request(HttpMethod.POST)
            .uri(uri)
            .send(Mono.fromCallable(() -> Unpooled.wrappedBuffer(OBJECT_MAPPER.writeValueAsBytes(sharingUpdate))))
            .responseSingle((response, responseContent) -> switch (response.status().code()) {
                case 200, 204 -> Mono.empty();
                case 404 -> Mono.error(new CalendarNotFoundException(calendarURL));
                default -> responseBodyAsString(responseContent)
                    .flatMap(errorBody -> Mono.error(new DavResponseException(response.status().code(),
                        "updating shares of calendar '%s'".formatted(uri), errorBody)));
            }));
    }

    /**
     * Submits an iTIP message to Sabre's {@code POST /itip} endpoint, impersonating the
     * recipient.
     *
     * @return {@code true} when the recipient is local (HTTP 204), {@code false} when the
     *         recipient is not locally known (HTTP 400 — external attendee).
     * @throws DavClientException on any 5xx response, causing the AMQP message to be dead-lettered.
     */
    public Mono<Boolean> sendItip(Username recipient, ItipRequest itipRequest) {
        return httpClientWithImpersonation(recipient)
            .headers(headers -> headers
                .add(HttpHeaderNames.CONTENT_TYPE, CONTENT_TYPE_JSON)
                .add(HttpHeaderNames.ACCEPT, CONTENT_TYPE_JSON))
            .request(HttpMethod.POST)
            .uri("/itip")
            .send(Mono.fromCallable(() -> Unpooled.wrappedBuffer(OBJECT_MAPPER.writeValueAsBytes(itipRequest))))
            .responseSingle((response, responseContent) -> {
                int status = response.status().code();
                if (status == 204) {
                    LOGGER.debug("ITIP delivered locally for uid {} to {}", itipRequest.uid(), itipRequest.recipient());
                    return Mono.just(true);
                }
                if (status == 400) {
                    LOGGER.debug("ITIP recipient {} not locally known (external) for uid {}", itipRequest.recipient(), itipRequest.uid());
                    return Mono.just(false);
                }
                return responseContent.asString(StandardCharsets.UTF_8)
                    .defaultIfEmpty(StringUtils.EMPTY)
                    .flatMap(body -> Mono.error(new DavClientException("""
                        Unexpected status %d from POST /itip for uid '%s' recipient '%s'
                        %s
                        """.formatted(status, itipRequest.uid(), itipRequest.recipient(), body))));
            });
    }

    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    public record ItipRequest(@JsonProperty("uid") String uid,
                              @JsonProperty("sender") String sender,
                              @JsonProperty("recipient") String recipient,
                              @JsonProperty("ical") String ical,
                              @JsonProperty("method") String method,
                              @JsonProperty("sequence") Optional<Integer> sequence) {
    }

    private byte[] buildPatchDelegationBodyRequest(Collection<Username> addOrUpdateAdmins, Collection<Username> revokeAdmins) {
        try {
            ObjectNode share = OBJECT_MAPPER.createObjectNode();
            share.set("set", rightsToAddAsJson(addOrUpdateAdmins));
            share.set("remove", rightsToRemoveAsJson(revokeAdmins));

            ObjectNode body = OBJECT_MAPPER.createObjectNode().set("share", share);
            return OBJECT_MAPPER.writeValueAsBytes(body);
        } catch (JsonProcessingException e) {
            throw new DavClientException("Failed to serialize JSON for patching read/write delegations", e);
        }
    }

    private ArrayNode rightsToRemoveAsJson(Collection<Username> revokeAdmins) {
        return revokeAdmins.stream()
            .map(this::toRemoveAdminNode)
            .collect(OBJECT_MAPPER::createArrayNode, ArrayNode::add, ArrayNode::addAll);
    }

    private ObjectNode toRemoveAdminNode(Username admin) {
        return OBJECT_MAPPER.createObjectNode()
            .put("dav:href", "mailto:" + admin.asString());
    }

    private ObjectNode toReadWriteAdminNode(Username admin) {
        return OBJECT_MAPPER.createObjectNode()
            .put("dav:href", "mailto:" + admin.asString())
            .put("dav:read-write", true);
    }

    private ArrayNode rightsToAddAsJson(Collection<Username> addAdmins) {
        return addAdmins.stream()
            .map(this::toReadWriteAdminNode)
            .collect(OBJECT_MAPPER::createArrayNode, ArrayNode::add, ArrayNode::addAll);
    }

    public Mono<Void> patchReadWriteDelegations(OpenPaaSId domainId,
                                                CalendarURL calendarURL,
                                                Collection<Username> addOrUpdateAdmins,
                                                Collection<Username> revokeAdmins) {
        if (addOrUpdateAdmins.isEmpty() && revokeAdmins.isEmpty()) {
            LOGGER.debug("No add or revoke admins found for '{}'", calendarURL);
            return Mono.empty();
        }

        return httpClientWithTechnicalToken(domainId)
            .flatMap(client -> client
                .headers(headers -> headers.add(HttpHeaderNames.CONTENT_TYPE, JSON_CHARSET_UTF_8)
                    .add(HttpHeaderNames.ACCEPT, DEFAULT_JSON_ACCEPT))
                .request(HttpMethod.POST)
                .uri(calendarURL.asUri().toString())
                .send(Mono.fromCallable(() -> Unpooled.wrappedBuffer(buildPatchDelegationBodyRequest(addOrUpdateAdmins, revokeAdmins))))
                .responseSingle((response, responseContent) -> {
                    int status = response.status().code();
                    if (status == 200 || status == 204) {
                        return Mono.empty();
                    } else {
                        return responseContent.asString(StandardCharsets.UTF_8)
                            .defaultIfEmpty(StringUtils.EMPTY)
                            .flatMap(body -> Mono.error(new DavClientException("Failed to patch read/write delegations. Status: " + status + ", body: " + body)));
                    }
                })
                .then());
    }

    public Mono<Void> grantReadWriteRights(OpenPaaSId domainId, ResourceId resourceId, Collection<Username> administrators) {
        CalendarURL calendarURL = CalendarURL.from(resourceId.asOpenPaaSId());
        return patchReadWriteDelegations(domainId, calendarURL, administrators, List.of());
    }

    public Mono<Void> revokeWriteRights(OpenPaaSId domainId, ResourceId resourceId, List<Username> administrators) {
        CalendarURL calendarURL = CalendarURL.from(resourceId.asOpenPaaSId());
        return patchReadWriteDelegations(domainId, calendarURL, List.of(), administrators);
    }

    public Mono<SyncToken> retrieveSyncToken(Username username, CalendarURL calendarUrl) {
        String uri = calendarUrl.asUri().toString();

        return httpClientWithImpersonation(username)
            .headers(headers -> headers.add(HttpHeaderNames.ACCEPT, CONTENT_TYPE_JSON))
            .request(HttpMethod.GET)
            .uri(uri)
            .responseSingle((response, content) -> {
                int status = response.status().code();
                return content.asString(StandardCharsets.UTF_8)
                    .defaultIfEmpty(StringUtils.EMPTY)
                    .flatMap(body -> switch (status) {
                        case HttpStatus.SC_OK -> parseSyncToken(body, uri);
                        case HttpStatus.SC_NOT_FOUND -> Mono.error(new CalendarNotFoundException(calendarUrl));
                        case HttpStatus.SC_FORBIDDEN -> {
                            LOGGER.debug("User {} has no rights to read calendar {}", username.asString(), uri);
                            yield Mono.empty();
                        }
                        default -> Mono.error(() -> new DavClientException("""
                            Unexpected response when retrieving sync-token for '%s'
                            Status: %d
                            Body: %s
                            """.formatted(uri, status, body)));
                    });
            });
    }

    public Mono<Boolean> calendarExists(Username user, CalendarURL calendarUrl) {
        String uri = calendarUrl.asUri().toString();

        return httpClientWithImpersonation(user)
            .headers(headers -> headers.add(HttpHeaderNames.ACCEPT, CONTENT_TYPE_JSON))
            .request(HttpMethod.GET)
            .uri(uri)
            .responseSingle((response, content) -> {
                int status = response.status().code();
                return content.asString(StandardCharsets.UTF_8)
                    .defaultIfEmpty(StringUtils.EMPTY)
                    .flatMap(body -> switch (status) {
                        case HttpStatus.SC_OK -> Mono.fromCallable(() -> {
                            JsonNode jsonNode = OBJECT_MAPPER.readTree(body);
                            String href = jsonNode.path("_links").path("self").path("href").asText("");
                            return StringUtils.removeEnd(href, ".json").equals(uri);
                        });
                        case HttpStatus.SC_UNAUTHORIZED, HttpStatus.SC_FORBIDDEN, HttpStatus.SC_NOT_FOUND -> Mono.just(false);
                        default -> Mono.error(new DavClientException("""
                            Unexpected response when checking calendar existence for '%s'
                            Status: %d
                            Body: %s
                            """.formatted(uri, status, body)));
                    });
            });
    }

    public Mono<byte[]> propfindCalendarCollection(OpenPaaSId domainId, CalendarURL calendarUrl) {
        return propfindCalendarCollection(httpClientWithTechnicalToken(domainId), calendarUrl);
    }

    public Mono<byte[]> propfindCalendarCollection(Mono<HttpClient> httpClientPublisher, CalendarURL calendarUrl) {
        String uri = calendarUrl.asUri().toString();

        return httpClientPublisher.flatMap(client -> client
            .headers(headers -> headers.add("Depth", "0"))
            .request(HttpMethod.valueOf("PROPFIND"))
            .uri(uri)
            .responseSingle((response, content) -> {
                int status = response.status().code();
                return content.asByteArray()
                    .defaultIfEmpty(new byte[0])
                    .flatMap(body -> switch (status) {
                        case 207 -> Mono.just(body);
                        case HttpStatus.SC_NOT_FOUND -> Mono.error(new CalendarNotFoundException(calendarUrl));
                        default -> Mono.error(new DavClientException("""
                            Unexpected response when PROPFIND calendar collection '%s'
                            Status: %d
                            Body: %s
                            """.formatted(uri, status, new String(body, StandardCharsets.UTF_8))));
                    });
            }));
    }

    /**
     * Access level the (impersonated) user holds on a calendar, resolved in a single
     * {@code PROPFIND} on {@code DAV:current-user-privilege-set}.
     */
    public enum CalendarAccess {
        /** The calendar does not exist, or the user may not even see it. */
        NOT_FOUND,
        /** The calendar is visible to the user, but grants no write-like privilege. */
        READ_ONLY,
        /** The user holds a write-like privilege on the calendar. */
        WRITABLE
    }

    public Mono<CalendarAccess> resolveCalendarAccess(Username user, CalendarURL calendarUrl) {
        return resolveAccess(user, calendarUrl.asUri().toString());
    }

    /**
     * Access level the (impersonated) user holds on a calendar object. Unlike the one of its calendar, it accounts for
     * the rights granted on the object itself, such as through a subscription.
     */
    public Mono<CalendarAccess> resolveCalendarObjectAccess(Username user, URI calendarObjectHref) {
        return resolveAccess(user, calendarObjectHref.toString());
    }

    private Mono<CalendarAccess> resolveAccess(Username user, String uri) {
        String requestBody = """
            <?xml version="1.0" encoding="utf-8" ?>
            <d:propfind xmlns:d="DAV:">
              <d:prop>
                <d:current-user-privilege-set/>
              </d:prop>
            </d:propfind>""";

        return httpClientWithImpersonation(user)
            .headers(headers -> headers.add(HttpHeaderNames.CONTENT_TYPE, "application/xml")
                .add("Depth", "0"))
            .request(HttpMethod.valueOf("PROPFIND"))
            .uri(uri)
            .send(Mono.fromCallable(() -> Unpooled.wrappedBuffer(requestBody.getBytes(StandardCharsets.UTF_8))))
            .responseSingle((response, content) -> {
                int status = response.status().code();
                return content.asByteArray()
                    .defaultIfEmpty(new byte[0])
                    .flatMap(bytes -> switch (status) {
                        case 207 -> Mono.fromCallable(() -> XMLUtil.hasWritePrivilege(bytes)
                            ? CalendarAccess.WRITABLE
                            : CalendarAccess.READ_ONLY);
                        case HttpStatus.SC_UNAUTHORIZED, HttpStatus.SC_FORBIDDEN, HttpStatus.SC_NOT_FOUND -> Mono.just(CalendarAccess.NOT_FOUND);
                        default -> Mono.error(new DavClientException("""
                            Unexpected response when resolving calendar access for '%s'
                            Status: %d
                            Body: %s
                            """.formatted(uri, status, new String(bytes, StandardCharsets.UTF_8))));
                    });
            });
    }

    private Mono<SyncToken> parseSyncToken(String body, String uri) {
        return Mono.fromCallable(() -> OBJECT_MAPPER.readTree(body))
            .flatMap(jsonNode -> Mono.justOrEmpty(jsonNode.path(SYNC_TOKEN_PROPERTY).asText(null)))
            .filter(StringUtils::isNotEmpty)
            .map(SyncToken::new)
            .switchIfEmpty(Mono.error(() -> new DavClientException("Missing '%s' when retrieving sync token for: %s".formatted(SYNC_TOKEN_PROPERTY, uri))));
    }

    public Mono<CalendarReportXmlResponse> calendarQueryReportXml(Username username, CalendarURL calendarURL, CalendarQuery calendarQuery) {
        Preconditions.checkArgument(username != null, "username must not be null");
        return calendarQueryReportXml(Mono.just(httpClientWithImpersonation(username)), calendarURL, calendarQuery);
    }

    // Use a domain technical token for resource calendars
    public Mono<CalendarReportXmlResponse> calendarQueryReportXml(OpenPaaSId domainId, CalendarURL calendarURL, CalendarQuery calendarQuery) {
        Preconditions.checkArgument(domainId != null, "domainId must not be null");
        return calendarQueryReportXml(httpClientWithTechnicalToken(domainId), calendarURL, calendarQuery);
    }

    private Mono<CalendarReportXmlResponse> calendarQueryReportXml(Mono<HttpClient> httpClientPublisher, CalendarURL calendarURL, CalendarQuery calendarQuery) {
        Preconditions.checkArgument(httpClientPublisher != null, "httpClientPublisher must not be null");
        Preconditions.checkArgument(calendarURL != null, "calendarURL must not be null");
        Preconditions.checkArgument(calendarQuery != null, "calendarQuery must not be null");

        return httpClientPublisher.flatMap(client ->
            client.headers(headers -> {
                    headers.add(HttpHeaderNames.CONTENT_TYPE, CONTENT_TYPE_XML);
                    headers.add(HEADER_DEPTH, "1");
                })
                .request(REPORT_METHOD)
                .uri(calendarURL.asUri().toASCIIString())
                .send(ByteBufMono.fromString(Mono.fromCallable(calendarQuery::toCalendarQueryReport)))
                .responseSingle((response, body) -> {
                    int statusCode = response.status().code();

                    if (statusCode == HttpStatus.SC_MULTI_STATUS) {
                        return body.asByteArray()
                            .map(CalendarReportXmlResponse::new);
                    }

                    return body.asString(StandardCharsets.UTF_8)
                        .defaultIfEmpty(StringUtils.EMPTY)
                        .flatMap(errorBody -> Mono.error(new DavClientException("""
                            Unexpected status code: %d when executing RFC 4791 calendar-query REPORT on '%s'
                            %s
                            """.formatted(
                            statusCode,
                            calendarURL.asUri().toASCIIString(),
                            errorBody))));
                }));
    }

    public Mono<List<CalendarMultiGetEntry>> calendarMultiGet(Username username, CalendarURL calendarURL, List<URI> hrefs) {
        return calendarMultiGet(Mono.just(httpClientWithImpersonation(username)), calendarURL, hrefs);
    }

    public Mono<List<CalendarMultiGetEntry>> calendarMultiGet(OpenPaaSId domainId, CalendarURL calendarURL, List<URI> hrefs) {
        return calendarMultiGet(httpClientWithTechnicalToken(domainId), calendarURL, hrefs);
    }

    private Mono<List<CalendarMultiGetEntry>> calendarMultiGet(Mono<HttpClient> httpClientPublisher, CalendarURL calendarURL, List<URI> hrefs) {
        Preconditions.checkArgument(!hrefs.isEmpty(), "calendar-multiget requires at least one href");
        String hrefElements = hrefs.stream()
            .map(href -> "<d:href>" + XmlEscapers.xmlContentEscaper().escape(href.toASCIIString()) + "</d:href>")
            .collect(Collectors.joining("\n"));
        String requestBody = """
            <c:calendar-multiget xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav">
              <d:prop><c:calendar-data/></d:prop>
              {{hrefs}}
            </c:calendar-multiget>
            """.replace("{{hrefs}}", hrefElements);

        return httpClientPublisher.flatMap(client -> client.headers(headers -> headers.add(HttpHeaderNames.CONTENT_TYPE, CONTENT_TYPE_XML))
            .request(REPORT_METHOD)
            .uri(calendarURL.asUri().toASCIIString())
            .send(ByteBufMono.fromString(Mono.just(requestBody)))
            .responseSingle((response, body) -> {
                if (response.status().code() == HttpStatus.SC_MULTI_STATUS) {
                    return body.asByteArray()
                        .switchIfEmpty(Mono.error(() -> new DavClientException("Empty calendar-multiget response for " + calendarURL.asUri())));
                }
                return responseBodyAsString(body)
                    .flatMap(errorBody -> Mono.error(new DavResponseException(response.status().code(),
                        "executing calendar-multiget REPORT on '%s' for %d objects".formatted(calendarURL.asUri(), hrefs.size()), errorBody)));
            }))
            .flatMap(xml -> Mono.fromCallable(() -> XMLUtil.extractCalendarMultiGetEntries(xml))
                .subscribeOn(Schedulers.boundedElastic())
                .onErrorMap(e -> new DavClientException("Failed to parse calendar-multiget REPORT for " + calendarURL.asUri(), e)));
    }

    /**
     * Busy time ranges of a user, across every calendar of theirs the requester may read the free/busy of.
     * A single request covers them all: the RFC 4791 free-busy-query REPORT would need one request per
     * calendar, sabre implementing it on a calendar collection only.
     */
    public Flux<BusyInterval> findBusyIntervals(Username requester, OpenPaaSId userId, Instant from, Instant to) {
        return findBusyIntervals(requester, userId, from, to, ZoneId.of("UTC"));
    }

    /**
     * The time zone interprets floating dates and times, including all-day events. Returned intervals remain UTC.
     */
    public Flux<BusyInterval> findBusyIntervals(Username requester, OpenPaaSId userId, Instant from, Instant to, ZoneId timezone) {
        Preconditions.checkArgument(requester != null, "requester must not be null");
        Preconditions.checkArgument(userId != null, "userId must not be null");
        Preconditions.checkArgument(from != null, "from must not be null");
        Preconditions.checkArgument(to != null, "to must not be null");
        Preconditions.checkArgument(timezone != null, "timezone must not be null");
        Preconditions.checkArgument(from.isBefore(to), "from must be before to");

        return freeBusyBulkQuery(requester, userId, from, to, timezone)
            .flatMapIterable(FreeBusyBulkResponse::busyIntervals);
    }

    private Mono<FreeBusyBulkResponse> freeBusyBulkQuery(Username requester, OpenPaaSId userId, Instant from, Instant to, ZoneId timezone) {
        FreeBusyBulkRequest request = new FreeBusyBulkRequest(from, to, List.of(userId.value()), List.of(), timezone);

        return httpClientWithImpersonation(requester)
            .headers(headers -> headers.add(HttpHeaderNames.CONTENT_TYPE, CONTENT_TYPE_JSON)
                .add(HttpHeaderNames.ACCEPT, CONTENT_TYPE_JSON))
            .request(HttpMethod.POST)
            .uri(FREE_BUSY_BULK_PATH)
            .send(Mono.fromCallable(() -> Unpooled.wrappedBuffer(request.serializeAsByte())))
            .responseSingle((response, body) -> {
                int statusCode = response.status().code();

                if (statusCode == HttpStatus.SC_OK) {
                    return body.asByteArray().map(FreeBusyBulkResponse::parse);
                }

                return responseBodyAsString(body)
                    .flatMap(errorBody -> Mono.error(new DavClientException("""
                        Unexpected status code: %d when querying free/busy of user '%s'
                        %s
                        """.formatted(statusCode, userId.value(), errorBody))));
            });
    }

    private Mono<String> responseBodyAsString(ByteBufMono byteBufMono) {
        return byteBufMono.asString(StandardCharsets.UTF_8)
            .defaultIfEmpty(StringUtils.EMPTY);
    }

}
