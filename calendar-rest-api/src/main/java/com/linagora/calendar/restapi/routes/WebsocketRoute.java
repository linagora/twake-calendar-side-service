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

import static com.linagora.calendar.dav.CardDavClient.LIMIT_PARAM;
import static com.linagora.calendar.storage.AddressBookURL.ADDRESS_BOOK_URL_PATH_PREFIX;
import static com.linagora.calendar.storage.CalendarURL.CALENDAR_URL_PATH_PREFIX;
import static org.apache.james.util.ReactorUtils.DEFAULT_CONCURRENCY;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.apache.commons.configuration2.Configuration;
import org.apache.commons.configuration2.ex.ConfigurationException;
import org.apache.commons.lang3.Strings;
import org.apache.james.core.Username;
import org.apache.james.events.EventBus;
import org.apache.james.events.EventListener.ReactiveEventListener;
import org.apache.james.events.Registration;
import org.apache.james.events.RegistrationKey;
import org.apache.james.jmap.Endpoint;
import org.apache.james.jmap.http.Authenticator;
import org.apache.james.mailbox.MailboxSession;
import org.apache.james.metrics.api.MetricFactory;
import org.apache.james.util.DurationParser;
import org.apache.james.utils.PropertiesProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.github.fge.lambdas.Throwing;
import com.google.common.base.Preconditions;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.Streams;
import com.linagora.calendar.dav.AddressBookNotFoundException;
import com.linagora.calendar.dav.CalDavClient;
import com.linagora.calendar.dav.CalendarNotFoundException;
import com.linagora.calendar.dav.CardDavClient;
import com.linagora.calendar.restapi.LoggableError;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.AddressBookURLRegistrationKey;
import com.linagora.calendar.storage.CalendarURL;
import com.linagora.calendar.storage.CalendarURLRegistrationKey;
import com.linagora.calendar.storage.UsernameRegistrationKey;
import com.linagora.tmail.james.jmap.ticket.TicketAuthenticationStrategy;

import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.websocketx.PingWebSocketFrame;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketCloseStatus;
import io.netty.handler.codec.http.websocketx.WebSocketFrame;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.core.publisher.Sinks.EmitFailureHandler;
import reactor.core.scheduler.Schedulers;
import reactor.netty.http.server.HttpServerRequest;
import reactor.netty.http.server.HttpServerResponse;
import reactor.netty.http.websocket.WebsocketInbound;
import reactor.netty.http.websocket.WebsocketOutbound;

public class WebsocketRoute extends CalendarRoute {
    public static final ObjectMapper MAPPER = new ObjectMapper();

    private static final Logger LOGGER = LoggerFactory.getLogger(WebsocketRoute.class);
    private static final String WEBSOCKET_PING_INTERVAL_PROPERTY = "websocket.ping.interval";
    private static final Duration WEBSOCKET_PING_INTERVAL_DEFAULT = Duration.ofSeconds(5);
    // Messages waiting for a client that does not read them fast enough, beyond which its connection is closed
    static final int MAX_PENDING_MESSAGES = 1024;

    private interface ResponseMessage {
        String MESSAGE_CALENDAR_LIST_REGISTERED = "{\"calendarListRegistered\":true}";
        String MESSAGE_DEFAULT_SUBSCRIPTIONS_FAILED = "{\"error\":\"default-subscriptions-failed\"}";

        String ERROR_INTERNAL = "Internal Error";
        String ERROR_NOT_FOUND = "NotFound";
        String ERROR_FORBIDDEN = "Forbidden";
        String ERROR_INVALID_REQUEST = "Invalid Request";
        String ERROR_UNSUPPORTED_SUBSCRIPTION_RESOURCE_PREFIX = "Unsupported subscription resource: ";
        String ERROR_DUPLICATED_ENTRIES = "register and unregister cannot contain duplicated entries";
        String ERROR_TOO_MANY_ENTRIES = "register and unregister cannot contain more than %d entries";
        String ERROR_TOO_MANY_SUBSCRIPTIONS = "A connection cannot be registered to more than %d calendars and address books";
        String ERROR_UNSUPPORTED_SUBSCRIPTION_KEY_TYPE = "Unsupported subscription key type";
        String ERROR_TOO_MANY_CONNECTIONS = "Too many connections";
        String ERROR_SERIALIZE_RESPONSE = "Failed to serialize response";
    }

    private final Duration websocketPingInterval;
    private final WebsocketSubscriptionConfiguration subscriptionConfiguration;
    private final EventBus eventBus;
    private final CalDavClient calDavClient;
    private final CardDavClient cardDavClient;
    private final UserConcurrencyLimit connections;
    private final Set<ClientContext> connectedClients = ConcurrentHashMap.newKeySet();

    @Inject
    protected WebsocketRoute(TicketAuthenticationStrategy ticketAuthenticationStrategy,
                             MetricFactory metricFactory,
                             EventBus eventBus,
                             CalDavClient calDavClient,
                             CardDavClient cardDavClient,
                             PropertiesProvider propertiesProvider) throws ConfigurationException, FileNotFoundException {
        super(Authenticator.of(metricFactory, ticketAuthenticationStrategy), metricFactory);
        this.eventBus = eventBus;
        this.calDavClient = calDavClient;
        this.cardDavClient = cardDavClient;

        Configuration configuration = propertiesProvider.getConfiguration("configuration");
        this.websocketPingInterval = Optional.ofNullable(configuration.getString(WEBSOCKET_PING_INTERVAL_PROPERTY))
            .map(rawValue -> DurationParser.parse(rawValue, ChronoUnit.SECONDS))
            .map(duration -> {
                Preconditions.checkArgument(!duration.isZero() && !duration.isNegative(), "`" + WEBSOCKET_PING_INTERVAL_PROPERTY + "` must be positive");
                return duration;
            })
            .orElse(WEBSOCKET_PING_INTERVAL_DEFAULT);
        this.subscriptionConfiguration = WebsocketSubscriptionConfiguration.parse(configuration);
        this.connections = new UserConcurrencyLimit(WebsocketConnectionConfiguration.parse(configuration)::accepts);
    }

    @Override
    Endpoint endpoint() {
        return new Endpoint(HttpMethod.GET, "/ws");
    }

    @Override
    Mono<Void> handleRequest(HttpServerRequest request, HttpServerResponse response, MailboxSession session) {
        return response.sendWebsocket((in, out) -> connections.tryAcquire(session.getUser())
            .map(permit -> handleConnection(in, out, session)
                .doFinally(signal -> permit.release()))
            .orElseGet(() -> {
                LOGGER.warn("{} has too many websocket connections", session.getUser());
                return out.sendClose(WebSocketCloseStatus.POLICY_VIOLATION.code(), ResponseMessage.ERROR_TOO_MANY_CONNECTIONS);
            }));
    }

    private Mono<Void> handleConnection(WebsocketInbound in, WebsocketOutbound out, MailboxSession session) {
        Sinks.Many<WebsocketMessage> outboundSink = boundedSink();
        ClientContext context = ClientContext.create(outboundSink, session);
        connectedClients.add(context);

        Flux<WebSocketFrame> inboundFlux = in.aggregateFrames()
            .receiveFrames()
            .filter(frame -> frame instanceof TextWebSocketFrame)
            // Read here, as a frame is released once emitted
            .map(frame -> ((TextWebSocketFrame) frame).text())
            // One message at a time, so that a message sees the subscriptions of the previous ones
            .concatMap(message -> handleClientMessage(message, context)
                .map(TextWebSocketFrame::new));

        Flux<WebSocketFrame> outboundFlux = outboundSink.asFlux().map(Throwing.function(WebsocketMessage::asWebSocketFrame));

        return registerDefaultSubscriptions(context)
            .then(out.sendObject(Flux.merge(outboundFlux, inboundFlux, pingInterval())).then())
            .doFinally(signal -> cleanupWebsocketSession(context));
    }

    /**
     * Emitting a message beyond the bound fails the sink, which ends the connection once the waiting messages are sent. For a
     * client that does not read them at all, the pings do, as they cannot be sent either.
     */
    static Sinks.Many<WebsocketMessage> boundedSink() {
        return Sinks.many().unicast().onBackpressureBuffer(new ArrayBlockingQueue<>(MAX_PENDING_MESSAGES));
    }

    private Mono<String> handleClientMessage(String message,
                                             ClientContext context) {
        return Mono.fromCallable(() -> deserializeClientRequest(message))
            .flatMap(request -> handleClientRequest(context, request))
            .onErrorResume(error -> {
                logMessageError(message, error);
                String errorMessage = switch (error) {
                    case CalendarSubscribeException calendarSubscribeException -> calendarSubscribeException.getMessage();
                    default -> ResponseMessage.ERROR_INTERNAL;
                };
                return Mono.fromCallable(() -> MAPPER.writeValueAsString(Map.of("error", errorMessage)));
            });
    }

    private static void logMessageError(String message, Throwable error) {
        if (error instanceof CalendarSubscribeException || error instanceof JsonProcessingException || error instanceof IllegalArgumentException) {
            LOGGER.warn("Invalid client message of {} characters: {}", message.length(), LoggableError.of(error));
        } else {
            LOGGER.warn("Error when handling a client message of {} characters", message.length(), error);
        }
    }

    private Mono<String> handleClientRequest(ClientContext context, ClientRequest request) {
        return switch (request) {
            case EnableAlarmDisplayNotificationRequest enableRequest ->
                handleAlarmDisplayNotificationRequest(enableRequest, context);
            case ClientSubscribeRequest subscribeRequest -> {
                subscribeRequest.validate();
                checkSubscriptionCount(subscribeRequest, context);
                yield handleSubscribeRequest(subscribeRequest, context)
                    .map(ClientSubscribeResult::serialize);
            }
        };
    }

    private void checkSubscriptionCount(ClientSubscribeRequest subscribeRequest, ClientContext context) {
        if (!subscriptionConfiguration.accepts(subscribeRequest.register().size() + subscribeRequest.unregister().size())) {
            throw new CalendarSubscribeException(ResponseMessage.ERROR_TOO_MANY_ENTRIES.formatted(subscriptionConfiguration.maxSubscriptions()));
        }
        if (!subscribeRequest.register().isEmpty()
            && !subscriptionConfiguration.accepts(context.subscriptionCountAfter(subscribeRequest))) {
            throw new CalendarSubscribeException(ResponseMessage.ERROR_TOO_MANY_SUBSCRIPTIONS.formatted(subscriptionConfiguration.maxSubscriptions()));
        }
    }

    private ClientRequest deserializeClientRequest(String message) throws JsonProcessingException {
        JsonNode jsonNode = MAPPER.readTree(message);
        if (jsonNode.has(EnableAlarmDisplayNotificationRequest.ENABLE_DISPLAY_NOTIFICATION_PROPERTY)) {
            return MAPPER.treeToValue(jsonNode, EnableAlarmDisplayNotificationRequest.class);
        }
        return ClientSubscribeRequest.deserialize(jsonNode);
    }

    private Mono<String> handleAlarmDisplayNotificationRequest(EnableAlarmDisplayNotificationRequest request,
                                                               ClientContext context) {
        Username username = context.session().getUser();
        AlarmSubscriptionKey alarmSubscriptionKey = new AlarmSubscriptionKey(username);

        if (request.enableDisplayNotification()) {
            return Mono.justOrEmpty(context.subscriptionMap().get(alarmSubscriptionKey))
                .map(existing -> EnableAlarmDisplayNotificationResponse.ENABLED_RESPONSE)
                .switchIfEmpty(Mono.defer(() -> {
                    WebSocketNotificationListener listener = new WebSocketNotificationListener(context.outbound(), calDavClient, cardDavClient, username);
                    UsernameRegistrationKey registrationKey = new UsernameRegistrationKey(username);
                    return Mono.from(eventBus.register(listener, registrationKey))
                        .doOnNext(registration -> context.subscriptionMap().put(alarmSubscriptionKey, registration))
                        .thenReturn(EnableAlarmDisplayNotificationResponse.ENABLED_RESPONSE);
                }));
        } else {
            return context.unregister(alarmSubscriptionKey)
                .thenReturn(EnableAlarmDisplayNotificationResponse.DISABLED_RESPONSE);
        }
    }

    private Mono<ClientSubscribeResult> handleSubscribeRequest(ClientSubscribeRequest subscribeRequest,
                                                               ClientContext context) {
        Mono<List<ClientSubscribeResult>> registrationResults = Flux.fromIterable(subscribeRequest.register())
            .flatMap(subscriptionKey -> registerSubscription(subscriptionKey, context)
                .thenReturn(ClientSubscribeResult.registered(subscriptionKey))
                .onErrorResume(error -> {
                    LOGGER.error("Error registering {}", subscriptionKey.asString(), error);
                    return Mono.just(ClientSubscribeResult.notRegistered(subscriptionKey, error));
                }), DEFAULT_CONCURRENCY)
            .collectList();

        Mono<List<ClientSubscribeResult>> unregistrationResults = Flux.fromIterable(subscribeRequest.unregister())
            .flatMap(subscriptionKey -> context.unregister(subscriptionKey)
                .thenReturn(ClientSubscribeResult.unregistered(subscriptionKey))
                .onErrorResume(error -> {
                    LOGGER.error("Error unRegistering {}", subscriptionKey.asString(), error);
                    return Mono.just(ClientSubscribeResult.notUnregistered(subscriptionKey, error));
                }), DEFAULT_CONCURRENCY)
            .collectList();

        return Mono.zip(registrationResults, unregistrationResults,
            (registrations, unregistrations) -> ClientSubscribeResult.merge(ImmutableList.<ClientSubscribeResult>builder()
                .addAll(registrations)
                .addAll(unregistrations)
                .build()));
    }

    private Mono<Registration> registerSubscription(SubscriptionKey subscriptionKey,
                                                    ClientContext context) {
        return switch (subscriptionKey) {
            case CalendarSubscriptionKey calendarKey -> registerCalendar(calendarKey, context);
            case AddressBookSubscriptionKey addressBookKey -> registerAddressBook(addressBookKey, context);
            default -> Mono.error(new CalendarSubscribeException(ResponseMessage.ERROR_UNSUPPORTED_SUBSCRIPTION_KEY_TYPE));
        };
    }

    private Mono<Registration> registerAddressBook(AddressBookSubscriptionKey subscriptionKey,
                                                   ClientContext context) {
        Username username = context.session().getUser();
        WebSocketNotificationListener listener = new WebSocketNotificationListener(context.outbound(), calDavClient, cardDavClient, username);
        AddressBookURL addressBookURL = subscriptionKey.addressBookURL();
        RegistrationKey registrationKey = new AddressBookURLRegistrationKey(addressBookURL);
        Mono<Void> accessValidation = validateAccessRights(username, addressBookURL);

        return doRegisterSubscription(subscriptionKey, registrationKey, listener, accessValidation, context);
    }

    private Mono<Registration> registerCalendar(CalendarSubscriptionKey subscriptionKey,
                                                ClientContext context) {
        Username username = context.session().getUser();
        WebSocketNotificationListener listener = new WebSocketNotificationListener(context.outbound(), calDavClient, cardDavClient, username);
        CalendarURL calendarURL = subscriptionKey.calendarURL();
        RegistrationKey registrationKey = new CalendarURLRegistrationKey(calendarURL);
        Mono<Void> accessValidation = validateAccessRights(username, calendarURL);

        return doRegisterSubscription(subscriptionKey, registrationKey, listener, accessValidation, context);
    }

    private Mono<Void> registerDefaultSubscriptions(ClientContext context) {
        return registerCalendarListSubscription(context)
            .doOnError(error -> LOGGER.warn("Failed to register default subscriptions for {}", context.session().getUser(), error))
            .onErrorResume(error -> pushMessageToClient(context, new TextMessage(ResponseMessage.MESSAGE_DEFAULT_SUBSCRIPTIONS_FAILED)));
    }

    private Mono<Void> registerCalendarListSubscription(ClientContext context) {
        Username username = context.session().getUser();
        CalendarListSubscriptionKey subscriptionKey = new CalendarListSubscriptionKey(username);
        RegistrationKey registrationKey = new UsernameRegistrationKey(username);
        DefaultWebSocketNotificationListener listener = new DefaultWebSocketNotificationListener(context.outbound());
        return doRegisterSubscription(subscriptionKey, registrationKey, listener, Mono.empty(), context)
            .then(pushMessageToClient(context, new TextMessage(ResponseMessage.MESSAGE_CALENDAR_LIST_REGISTERED)));
    }

    private Mono<Void> pushMessageToClient(ClientContext context, WebsocketMessage message) {
        return Mono.fromRunnable(() -> {
            synchronized (context.outbound()) {
                context.outbound().emitNext(message, EmitFailureHandler.FAIL_FAST);
            }
        }).then();
    }

    private Mono<Registration> doRegisterSubscription(SubscriptionKey subscriptionKey,
                                                      RegistrationKey registrationKey,
                                                      ReactiveEventListener listener,
                                                      Mono<Void> accessValidation,
                                                      ClientContext context) {

        return Mono.justOrEmpty(context.subscriptionMap().get(subscriptionKey))
            .switchIfEmpty(Mono.defer(() ->
                accessValidation
                    .then(Mono.from(eventBus.register(listener, registrationKey)))
                    .flatMap(registration -> {
                        Registration old = context.subscriptionMap().putIfAbsent(subscriptionKey, registration);
                        if (old != null) {
                            return Mono.from(registration.unregister())
                                .thenReturn(old);
                        }
                        return Mono.just(registration);
                    })
            ));
    }

    private Mono<Void> validateAccessRights(Username user, CalendarURL url) {
        return calDavClient.retrieveSyncToken(user, url)
            .switchIfEmpty(Mono.error(ForbiddenSubscribeException::new))
            .then();
    }

    private Mono<Void> validateAccessRights(Username user, AddressBookURL addressBookURL) {
        return cardDavClient
            .exportAddressBook(user, addressBookURL, Map.of(LIMIT_PARAM, "1"))
            .then()
            .onErrorMap(CardDavClient.CardDavExportException.class, exportException ->
                switch (exportException.statusCode()) {
                    case 403 -> new ForbiddenSubscribeException();
                    case 404 -> new AddressBookNotFoundException(addressBookURL);
                    default -> exportException;
                });
    }

    private Flux<WebSocketFrame> pingInterval() {
        return Flux.interval(websocketPingInterval)
            .map(any -> new PingWebSocketFrame());
    }

    private void cleanupWebsocketSession(ClientContext context) {
        context.clean();
        connectedClients.remove(context);
    }

    sealed interface SubscriptionKey permits CalendarSubscriptionKey, AddressBookSubscriptionKey,
        AlarmSubscriptionKey, CalendarListSubscriptionKey {

        String asString();
    }

    record CalendarSubscriptionKey(CalendarURL calendarURL) implements SubscriptionKey {
        @Override
        public String asString() {
            return calendarURL().asUri().toASCIIString();
        }
    }

    record AddressBookSubscriptionKey(AddressBookURL addressBookURL) implements SubscriptionKey {
        @Override
        public String asString() {
            return addressBookURL.asUri().toASCIIString();
        }
    }

    record AlarmSubscriptionKey(Username username) implements SubscriptionKey {
        private static final String ALARM_PREFIX = "alarm:";

        @Override
        public String asString() {
            return ALARM_PREFIX + username.asString();
        }
    }

    record CalendarListSubscriptionKey(Username username) implements SubscriptionKey {
        private static final String CALENDAR_LIST_PREFIX = "calendarList:";

        @Override
        public String asString() {
            return CALENDAR_LIST_PREFIX + username.asString();
        }
    }

    private record ClientContext(Sinks.Many<WebsocketMessage> outbound,
                                 Map<SubscriptionKey, Registration> subscriptionMap,
                                 MailboxSession session) {

        static ClientContext create(Sinks.Many<WebsocketMessage> outbound,
                                   MailboxSession session) {
            return new ClientContext(outbound, new ConcurrentHashMap<>(), session);
        }

        /**
         * Count of calendars and address books the client is registered to once the request is handled, the subscriptions
         * made by the server and the alarms left aside.
         */
        int subscriptionCountAfter(ClientSubscribeRequest request) {
            long kept = subscriptionMap.keySet().stream()
                .filter(key -> key instanceof CalendarSubscriptionKey || key instanceof AddressBookSubscriptionKey)
                .filter(key -> !request.register().contains(key) && !request.unregister().contains(key))
                .count();
            return Math.toIntExact(kept + request.register().size());
        }

        Mono<Void> unregister(SubscriptionKey subscriptionKey) {
            Registration registration = subscriptionMap.remove(subscriptionKey);
            if (registration != null) {
                return Mono.from(registration.unregister());
            }
            return Mono.empty();
        }

        void clean() {
            Flux.fromIterable(subscriptionMap.values())
                .flatMap(Registration::unregister)
                .doFinally(signal -> {
                    subscriptionMap.clear();
                    // As the listeners do: a notification may still be emitted
                    synchronized (outbound) {
                        outbound.emitComplete(EmitFailureHandler.FAIL_FAST);
                    }
                })
                .onErrorResume(error -> {
                    LOGGER.warn("Error during WebSocket cleanup", error);
                    return Mono.empty();
                })
                .subscribeOn(Schedulers.boundedElastic())
                .subscribe();
        }
    }

    public static class CalendarSubscribeException extends RuntimeException {

        public CalendarSubscribeException(String message) {
            super(message);
        }

        public CalendarSubscribeException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public static class ForbiddenSubscribeException extends RuntimeException {
    }

    sealed interface ClientRequest permits EnableAlarmDisplayNotificationRequest, ClientSubscribeRequest {
    }

    record EnableAlarmDisplayNotificationRequest(boolean enableDisplayNotification) implements ClientRequest {
        static final String ENABLE_DISPLAY_NOTIFICATION_PROPERTY = "enableDisplayNotification";
    }

    record EnableAlarmDisplayNotificationResponse(boolean displayNotificationEnabled) {
        static final String ENABLED_RESPONSE = new EnableAlarmDisplayNotificationResponse(true).serialize();
        static final String DISABLED_RESPONSE = new EnableAlarmDisplayNotificationResponse(false).serialize();

        String serialize() {
            try {
                return MAPPER.writeValueAsString(this);
            } catch (JsonProcessingException e) {
                throw new RuntimeException(e);
            }
        }
    }

    record ClientSubscribeRequest(Set<SubscriptionKey> register,
                                  Set<SubscriptionKey> unregister) implements ClientRequest {

        static final String REGISTER_PROPERTY = "register";
        static final String UNREGISTER_PROPERTY = "unregister";

        static ClientSubscribeRequest deserialize(JsonNode root) {
            try {
                Set<SubscriptionKey> register = parseSubscriptionKeyArray(root.get(REGISTER_PROPERTY));
                Set<SubscriptionKey> unregister = parseSubscriptionKeyArray(root.get(UNREGISTER_PROPERTY));
                return new ClientSubscribeRequest(register, unregister);
            } catch (Exception exception) {
                throw new CalendarSubscribeException(ResponseMessage.ERROR_INVALID_REQUEST, exception);
            }
        }

        static Set<SubscriptionKey> parseSubscriptionKeyArray(JsonNode node) {
            if (node == null || !node.isArray()) {
                return Set.of();
            }

            return Streams.stream(node)
                .filter(JsonNode::isTextual)
                .map(JsonNode::asText)
                .map(ClientSubscribeRequest::toSubscriptionKey)
                .collect(Collectors.toSet());
        }

        static SubscriptionKey toSubscriptionKey(String raw) {
            if (Strings.CS.startsWith(raw, CALENDAR_URL_PATH_PREFIX)) {
                CalendarURL calendarURL = CalendarURL.parse(raw);
                return new CalendarSubscriptionKey(calendarURL);
            }

            if (Strings.CS.startsWith(raw, ADDRESS_BOOK_URL_PATH_PREFIX)) {
                AddressBookURL addressBookURL = AddressBookURL.parse(raw);
                return new AddressBookSubscriptionKey(addressBookURL);
            }

            throw new CalendarSubscribeException(ResponseMessage.ERROR_UNSUPPORTED_SUBSCRIPTION_RESOURCE_PREFIX + raw);
        }

        void validate() {
            if (!Collections.disjoint(register, unregister)) {
                throw new CalendarSubscribeException(ResponseMessage.ERROR_DUPLICATED_ENTRIES);
            }
        }
    }

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    record ClientSubscribeResult(@JsonProperty("registered")
                                 @JsonSerialize(contentUsing = SubscriptionKeySerializer.class)
                                 List<SubscriptionKey> registered,
                                 @JsonProperty("unregistered")
                                 @JsonSerialize(contentUsing = SubscriptionKeySerializer.class)
                                 List<SubscriptionKey> unregistered,
                                 @JsonProperty("notRegistered")
                                 @JsonSerialize(keyUsing = SubscriptionKeyMapSerializer.class)
                                 Map<SubscriptionKey, String> notRegistered,
                                 @JsonProperty("notUnregistered")
                                 @JsonSerialize(keyUsing = SubscriptionKeyMapSerializer.class)
                                 Map<SubscriptionKey, String> notUnregistered) {

        static class SubscriptionKeySerializer extends JsonSerializer<SubscriptionKey> {
            @Override
            public void serialize(SubscriptionKey value, JsonGenerator gen, SerializerProvider serializers) throws IOException {
                gen.writeString(value.asString());
            }
        }

        static class SubscriptionKeyMapSerializer extends JsonSerializer<SubscriptionKey> {
            @Override
            public void serialize(SubscriptionKey value, JsonGenerator gen, SerializerProvider serializers) throws IOException {
                gen.writeFieldName(value.asString());
            }
        }

        static ClientSubscribeResult registered(SubscriptionKey subscriptionKey) {
            return new ClientSubscribeResult(List.of(subscriptionKey), List.of(), Map.of(), Map.of());
        }

        static ClientSubscribeResult unregistered(SubscriptionKey subscriptionKey) {
            return new ClientSubscribeResult(List.of(), List.of(subscriptionKey), Map.of(), Map.of());
        }

        static ClientSubscribeResult notRegistered(SubscriptionKey subscriptionKey, Throwable reason) {
            String messageReason = switch (reason) {
                case CalendarNotFoundException ignore -> ResponseMessage.ERROR_NOT_FOUND;
                case AddressBookNotFoundException ignore -> ResponseMessage.ERROR_NOT_FOUND;
                case ForbiddenSubscribeException ignore -> ResponseMessage.ERROR_FORBIDDEN;
                default -> ResponseMessage.ERROR_INTERNAL;
            };
            return new ClientSubscribeResult(List.of(), List.of(), Map.of(subscriptionKey, messageReason), Map.of());
        }

        static ClientSubscribeResult notUnregistered(SubscriptionKey subscriptionKey, Throwable reason) {
            String message = Optional.ofNullable(reason.getMessage())
                .orElse(reason.getClass().getSimpleName());
            return new ClientSubscribeResult(List.of(), List.of(), Map.of(), Map.of(subscriptionKey, message));
        }

        static ClientSubscribeResult merge(List<ClientSubscribeResult> results) {
            return new ClientSubscribeResult(
                results.stream().flatMap(result -> result.registered.stream()).toList(),
                results.stream().flatMap(result -> result.unregistered.stream()).toList(),
                results.stream().flatMap(result -> result.notRegistered.entrySet().stream())
                    .collect(ImmutableMap.toImmutableMap(Map.Entry::getKey, Map.Entry::getValue)),
                results.stream().flatMap(result -> result.notUnregistered.entrySet().stream())
                    .collect(ImmutableMap.toImmutableMap(Map.Entry::getKey, Map.Entry::getValue)));
        }

        public String serialize() {
            try {
                return MAPPER.writeValueAsString(this);
            } catch (Exception e) {
                throw new CalendarSubscribeException(ResponseMessage.ERROR_SERIALIZE_RESPONSE, e);
            }
        }
    }

    public interface WebsocketMessage {
        WebSocketFrame asWebSocketFrame() throws Exception;
    }

    private record TextMessage(String payload) implements WebsocketMessage {
        @Override
        public WebSocketFrame asWebSocketFrame() {
            return new TextWebSocketFrame(payload);
        }
    }

}
