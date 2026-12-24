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

package com.linagora.calendar.amqp;

import static com.linagora.calendar.amqp.CalendarAmqpModule.INJECT_KEY_DAV;
import static org.apache.james.backends.rabbitmq.Constants.EMPTY_ROUTING_KEY;
import static org.apache.james.util.ReactorUtils.DEFAULT_CONCURRENCY;

import java.io.Closeable;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;
import jakarta.inject.Named;

import org.apache.james.backends.rabbitmq.QueueArguments;
import org.apache.james.backends.rabbitmq.ReactorRabbitMQChannelPool;
import org.apache.james.core.MailAddress;
import org.apache.james.lifecycle.api.Startable;
import org.apache.james.metrics.api.MetricFactory;
import org.apache.james.util.ReactorUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.common.base.Preconditions;
import com.google.common.collect.ImmutableSet;
import com.linagora.calendar.dav.ContactCollectionResolver;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteDocument;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteService;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection;
import com.linagora.tmail.rabbitmq.ManagedRabbitMQConsumer;
import com.linagora.tmail.rabbitmq.QueueDeclaration;
import com.rabbitmq.client.BuiltinExchangeType;

import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;
import reactor.rabbitmq.AcknowledgableDelivery;

/**
 * Indexes canonical contact changes for collection-aware autocomplete.
 *
 * <p>Indexing tokens are forwarded to storage's per-identifier version protection. This does not provide
 * collection-wide ordering: reordered changes introducing different identifiers can still leave stale rows.</p>
 */
public class ContactIndexerConsumer implements Closeable, Startable {
    private static final Logger LOGGER = LoggerFactory.getLogger(ContactIndexerConsumer.class);
    private static final String METRIC_NAME = "contact.autocomplete.indexing";
    private static final Duration PARSE_TIMEOUT = Duration.ofSeconds(5);
    private static final int PARSE_THREADS = 4;
    private static final int PARSE_QUEUED_TASKS = 10_000;

    public enum Queue {
        CREATE("sabre:contact:created", Action.CREATE,
            "tcalendar:contact:created:autocomplete", "tcalendar:contact:created:autocomplete-dead-letter"),
        UPDATE("sabre:contact:updated", Action.UPDATE,
            "tcalendar:contact:updated:autocomplete", "tcalendar:contact:updated:autocomplete-dead-letter"),
        DELETE("sabre:contact:deleted", Action.DELETE,
            "tcalendar:contact:deleted:autocomplete", "tcalendar:contact:deleted:autocomplete-dead-letter");

        private final String exchangeName;
        private final Action action;
        private final String queueName;
        private final String deadLetter;

        Queue(String exchangeName, Action action, String queueName, String deadLetter) {
            this.exchangeName = exchangeName;
            this.action = action;
            this.queueName = queueName;
            this.deadLetter = deadLetter;
        }

        public String exchangeName() {
            return exchangeName;
        }

        public String queueName() {
            return queueName;
        }

        public String deadLetter() {
            return deadLetter;
        }
    }

    private enum Action {
        CREATE,
        UPDATE,
        DELETE
    }

    private final ContactAutocompleteService contactAutocompleteService;
    private final ContactCollectionResolver collectionResolver;
    private final MetricFactory metricFactory;
    private final int maxIndexedIdentifiers;
    private final Scheduler parseScheduler = Schedulers.newBoundedElastic(PARSE_THREADS, PARSE_QUEUED_TASKS,
        "tcalendar-contact-parse");
    private final List<ManagedRabbitMQConsumer> consumers;

    @Inject
    public ContactIndexerConsumer(ReactorRabbitMQChannelPool channelPool,
                                  ContactAutocompleteService contactAutocompleteService,
                                  ContactCollectionResolver collectionResolver,
                                  @Named(INJECT_KEY_DAV) Supplier<QueueArguments.Builder> queueArgumentSupplier,
                                  MetricFactory metricFactory) {
        this.maxIndexedIdentifiers = Integer.parseInt(System.getProperty("tcalendar.contact.autocomplete.max.indexed.identifiers", "50"));
        Preconditions.checkArgument(maxIndexedIdentifiers > 0, "Contact autocomplete identifier limit must be positive");
        this.contactAutocompleteService = contactAutocompleteService;
        this.collectionResolver = collectionResolver;
        this.metricFactory = metricFactory;
        ManagedRabbitMQConsumer.Factory factory = new ManagedRabbitMQConsumer.Factory(channelPool);
        this.consumers = Arrays.stream(Queue.values())
            .map(queue -> factory.create(ManagedRabbitMQConsumer.Parameters.builder()
                .queueDeclaration(QueueDeclaration.builder()
                    .binding(queue.exchangeName, BuiltinExchangeType.FANOUT, EMPTY_ROUTING_KEY)
                    .queue(queue.queueName)
                    .deadLetterQueue(queue.deadLetter)
                    .build())
                .queueArguments(queueArgumentSupplier)
                .qos(DEFAULT_CONCURRENCY)
                .concurrency(DEFAULT_CONCURRENCY)
                .handleDelivery(delivery -> consume(delivery, queue))
                .build()))
            .toList();
    }

    public void init() {
        consumers.forEach(ManagedRabbitMQConsumer::init);
    }

    public void restart() {
        consumers.forEach(ManagedRabbitMQConsumer::restart);
    }

    @Override
    @PreDestroy
    public void close() {
        consumers.forEach(ManagedRabbitMQConsumer::close);
        parseScheduler.dispose();
    }

    private Mono<Void> consume(AcknowledgableDelivery delivery, Queue queue) {
        return Mono.fromCallable(() -> ContactIndexingMessage.deserialize(delivery.getBody()))
            .flatMap(message -> handle(message, queue));
    }

    Mono<Void> handle(ContactIndexingMessage message, Queue queue) {
        if (message.isMirror()) {
            LOGGER.debug("Skipping contact autocomplete indexing of mirror message for {}", message.contactPath());
            return Mono.empty();
        }
        return Mono.from(metricFactory.decoratePublisherWithTimerMetric(METRIC_NAME,
            collectionResolver.resolve(message.addressBookURL())
                .flatMap(collection -> apply(message, collection, queue.action))))
            .then(ReactorUtils.logAsMono(() -> LOGGER.debug("Applied {} of contact {} to autocomplete (syncToken: {}, etag: {})",
                queue.action, message.contactPath(), message.syncToken().orElse(null), message.etag().orElse(null))));
    }

    private Mono<Void> apply(ContactIndexingMessage message, ContactCollection collection, Action action) {
        if (action == Action.DELETE) {
            return applyDelete(message, collection);
        }
        return Mono.fromCallable(() -> parseDocuments(message, collection, action))
            .timeout(PARSE_TIMEOUT)
            .subscribeOn(parseScheduler)
            .publishOn(Schedulers.parallel())
            .flatMap(parsed -> applyParsed(message, parsed, action));
    }

    private ParsedDocuments parseDocuments(ContactIndexingMessage message, ContactCollection collection, Action action) {
        ContactAutocompleteDocument current = VCardContactAutocompleteDocumentFactory.from(message, collection, message.requireCardData());
        Optional<ContactAutocompleteDocument> previous = action == Action.UPDATE
            ? parsePrevious(message, collection)
            : Optional.empty();
        return new ParsedDocuments(current, previous);
    }

    private Optional<ContactAutocompleteDocument> parsePrevious(ContactIndexingMessage message, ContactCollection collection) {
        return message.oldCardData().flatMap(cardData -> {
            try {
                return Optional.of(VCardContactAutocompleteDocumentFactory.from(message, collection, cardData));
            } catch (RuntimeException e) {
                LOGGER.warn("Ignoring unreadable previous card data for contact {}", message.contactPath());
                return Optional.empty();
            }
        });
    }

    private Mono<Void> applyParsed(ContactIndexingMessage message, ParsedDocuments parsed, Action action) {
        return switch (action) {
            case CREATE -> contactAutocompleteService.index(limitIdentifiers(parsed.current()), Optional.empty(), message.syncToken());
            case UPDATE -> contactAutocompleteService.index(limitIdentifiers(parsed.current()), parsed.previous(), message.syncToken());
            case DELETE -> throw new IllegalStateException("DELETE must use applyDelete");
        };
    }

    private Mono<Void> applyDelete(ContactIndexingMessage message, ContactCollection collection) {
        return Mono.fromCallable(() -> VCardContactAutocompleteDocumentFactory.from(message, collection, message.requireCardData()))
            .timeout(PARSE_TIMEOUT)
            .subscribeOn(parseScheduler)
            .publishOn(Schedulers.parallel())
            .onErrorResume(error -> {
                LOGGER.warn("Could not parse deleted contact {}; using the indexed snapshot", message.contactPath());
                return contactAutocompleteService.get(collection, message.contactId());
            })
            .flatMap(contactAutocompleteService::delete);
    }

    private record ParsedDocuments(ContactAutocompleteDocument current,
                                   Optional<ContactAutocompleteDocument> previous) {
    }

    private ContactAutocompleteDocument limitIdentifiers(ContactAutocompleteDocument current) {
        int count = current.emails().size() + current.phones().size() + current.matrixIds().size();
        if (count <= maxIndexedIdentifiers) {
            return current;
        }
        LOGGER.warn("Contact {} in collection {} has {} identifiers; indexing only the first {}",
            current.contactId().value(), current.collection().collectionId(), count, maxIndexedIdentifiers);
        // Preserve the existing identifier order: emails, phones, then Matrix IDs.
        Set<MailAddress> emails = current.emails().stream().limit(maxIndexedIdentifiers).collect(ImmutableSet.toImmutableSet());
        Set<String> phones = current.phones().stream().limit(maxIndexedIdentifiers - emails.size()).collect(ImmutableSet.toImmutableSet());
        Set<String> matrixIds = current.matrixIds().stream().limit(maxIndexedIdentifiers - emails.size() - phones.size())
            .collect(ImmutableSet.toImmutableSet());
        return new ContactAutocompleteDocument(current.collection(), current.contactId(), current.displayName(),
            current.firstname(), current.surname(), emails, phones, matrixIds);
    }
}
