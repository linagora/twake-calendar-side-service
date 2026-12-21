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


package com.linagora.calendar.amqppublish;

import static io.netty.handler.codec.http.HttpResponseStatus.ACCEPTED;
import static io.netty.handler.codec.http.HttpResponseStatus.BAD_REQUEST;
import static io.netty.handler.codec.http.HttpResponseStatus.INTERNAL_SERVER_ERROR;
import static io.netty.handler.codec.http.HttpResponseStatus.NOT_FOUND;
import static io.netty.handler.codec.http.HttpResponseStatus.REQUEST_ENTITY_TOO_LARGE;
import static io.netty.handler.codec.http.HttpResponseStatus.UNAUTHORIZED;

import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;

import org.apache.james.backends.rabbitmq.ReactorRabbitMQChannelPool;
import org.apache.james.lifecycle.api.Startable;
import org.apache.james.util.Port;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.linagora.calendar.amqppublish.NdjsonLines.LineTooLargeException;
import com.linagora.calendar.restapi.ErrorResponse;
import com.linagora.calendar.restapi.routes.ErrorResponseHandler;

import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpMethod;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.core.scheduler.Schedulers;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;
import reactor.netty.http.server.HttpServerRequest;
import reactor.netty.http.server.HttpServerResponse;
import reactor.rabbitmq.OutboundMessage;
import reactor.rabbitmq.RabbitFluxException;
import reactor.rabbitmq.SendOptions;
import reactor.rabbitmq.Sender;

/**
 * Publishes the messages of Sabre on the pooled RabbitMQ connection and channels of the side service, so that
 * Sabre no longer opens an AMQP connection per request (esn-sabre#946).
 *
 * <p>{@code POST /publish} with a body of newline delimited JSON objects, one message per line:
 * {@code {"exchange": "...", "routingKey": "...", "body": {...}}}, the routing key being optional and empty by default.
 * Only the configured exchanges are accepted, by default the ones Sabre publishes on. Each line is published as soon
 * as it is received, in the order of the body, on one channel. The answer comes once the whole body is received,
 * without waiting for the publish: {@code 202 Accepted}, or {@code 400 Bad Request} naming the lines that could not be
 * read or name another exchange, the other lines being published nevertheless. The publish is best effort, as Sabre's
 * direct AMQP publish was.
 */
public class AmqpPublishApiServer implements Startable {
    public static final String PUBLISH_PATH = "/publish";

    private static final Logger LOGGER = LoggerFactory.getLogger(AmqpPublishApiServer.class);
    private static final int MAX_LINE_BYTES = 10 * 1024 * 1024;
    // Messages read ahead of the publish: bounds the memory of a request whose lines are up to MAX_LINE_BYTES each
    private static final int PUBLISH_PREFETCH = 32;
    // A failed publish fails the request at once: the default handler retries for 10 seconds, sleeping in between
    private static final SendOptions FAIL_FAST = new SendOptions()
        .exceptionHandler((context, e) -> {
            throw new RabbitFluxException("Could not publish to '" + context.getMessage().getExchange() + "'", e);
        });

    private final AmqpPublishApiConfiguration configuration;
    private final AmqpPublishApiAuthenticator authenticator;
    private final Sender sender;
    private Optional<DisposableServer> server;

    @Inject
    public AmqpPublishApiServer(AmqpPublishApiConfiguration configuration,
                                 AmqpPublishApiAuthenticator authenticator,
                                 ReactorRabbitMQChannelPool channelPool) {
        this.configuration = configuration;
        this.authenticator = authenticator;
        this.sender = channelPool.getSender();
        this.server = Optional.empty();
    }

    public void start() {
        server = configuration.port()
            .map(port -> HttpServer.create()
                .port(port)
                .handle(this::handle)
                .bindNow());
        server.ifPresentOrElse(
            disposableServer -> LOGGER.info("AMQP publish API listening on port {} with {} configured secrets",
                disposableServer.port(), configuration.secrets().size()),
            () -> LOGGER.info("AMQP publish API is disabled as '{}' is not configured", AmqpPublishApiConfiguration.PORT_PROPERTY));
    }

    public Port getPort() {
        return server.map(DisposableServer::port)
            .map(Port::of)
            .orElseThrow(() -> new IllegalStateException("port is not available because server is not started or disabled"));
    }

    private Mono<Void> handle(HttpServerRequest request, HttpServerResponse response) {
        if (!authenticator.isAuthorized(request)) {
            return response.status(UNAUTHORIZED)
                .header(HttpHeaderNames.WWW_AUTHENTICATE, "Bearer")
                .send();
        }
        if (!request.method().equals(HttpMethod.POST) || !request.fullPath().equals(PUBLISH_PATH)) {
            return response.status(NOT_FOUND).send();
        }
        return Mono.defer(() -> publish(request, response))
            .onErrorResume(e -> handleError(request, response, e));
    }

    private Mono<Void> publish(HttpServerRequest request, HttpServerResponse response) {
        NdjsonLines lines = new NdjsonLines(MAX_LINE_BYTES);
        AtomicInteger lineCount = new AtomicInteger();
        AtomicInteger messageCount = new AtomicInteger();
        Queue<String> invalidLines = new ConcurrentLinkedQueue<>();
        AtomicBoolean bodyFailed = new AtomicBoolean();
        Sinks.Empty<Void> bodyReceived = Sinks.empty();

        Flux<OutboundMessage> messages = request.receive().asByteArray()
            .concatMapIterable(lines::feed)
            .concatWith(Mono.defer(() -> Mono.justOrEmpty(lines.finish())))
            .doOnError(e -> bodyFailed.set(true))
            .<OutboundMessage>handle((line, sink) -> {
                int lineNumber = lineCount.incrementAndGet();
                if (PublishLine.isBlank(line)) {
                    return;
                }
                try {
                    sink.next(allowedMessage(line));
                    messageCount.incrementAndGet();
                } catch (IllegalArgumentException e) {
                    invalidLines.add("line " + lineNumber + ": " + e.getMessage());
                }
            })
            .doOnComplete(bodyReceived::tryEmitEmpty)
            .doOnError(bodyReceived::tryEmitError)
            .doOnCancel(() -> bodyReceived.tryEmitError(new IllegalStateException("Publishing stopped before the end of the body")))
            // basicPublish blocks, for instance while the broker blocks publishers: keep it off the event loop
            .publishOn(Schedulers.boundedElastic(), PUBLISH_PREFETCH);

        // Each line is published as soon as it is read, on one channel; the answer does not wait for the publish
        sender.send(messages, FAIL_FAST)
            .subscribe(null, e -> {
                if (!bodyFailed.get()) {
                    LOGGER.error("Could not publish the messages of a request", e);
                }
                bodyReceived.tryEmitError(e);
            });

        return bodyReceived.asMono()
            .then(Mono.defer(() -> {
                if (!invalidLines.isEmpty()) {
                    String count = invalidLines.size() == 1 ? "1 line was" : invalidLines.size() + " lines were";
                    return Mono.error(new IllegalArgumentException(count + " not published, the others were: "
                        + String.join("; ", invalidLines)));
                }
                if (messageCount.get() == 0) {
                    return Mono.error(new IllegalArgumentException("The body must hold at least one message"));
                }
                return response.status(ACCEPTED).send();
            }));
    }

    private OutboundMessage allowedMessage(byte[] line) {
        OutboundMessage message = PublishLine.parse(line);
        if (!configuration.exchanges().contains(message.getExchange())) {
            throw new IllegalArgumentException("exchange '" + message.getExchange() + "' is not allowed");
        }
        return message;
    }

    private Mono<Void> handleError(HttpServerRequest request, HttpServerResponse response, Throwable e) {
        if (e instanceof IllegalArgumentException illegalArgumentException) {
            LOGGER.info("Invalid request {} {}", request.method(), request.uri(), e);
            return response.status(BAD_REQUEST)
                .header(HttpHeaderNames.CONTENT_TYPE, "application/json; charset=utf-8")
                .sendByteArray(Mono.fromCallable(() -> ErrorResponse.of(illegalArgumentException).serializeAsBytes()))
                .then();
        }
        if (e instanceof LineTooLargeException lineTooLargeException) {
            LOGGER.info("Line too large in {} {}", request.method(), request.uri());
            return ErrorResponseHandler.handle(response, REQUEST_ENTITY_TOO_LARGE, lineTooLargeException);
        }
        LOGGER.error("Unexpected error on {} {}", request.method(), request.uri(), e);
        return response.status(INTERNAL_SERVER_ERROR).send();
    }

    @PreDestroy
    public void stop() {
        server.ifPresent(DisposableServer::disposeNow);
    }
}
