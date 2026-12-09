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
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;

import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;
import jakarta.inject.Named;

import org.apache.james.backends.rabbitmq.QueueArguments;
import org.apache.james.backends.rabbitmq.ReactorRabbitMQChannelPool;
import org.apache.james.lifecycle.api.Startable;
import org.apache.james.metrics.api.MetricFactory;
import org.apache.james.util.ReactorUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.linagora.calendar.storage.contactsearch.ContactSearchService;
import com.linagora.tmail.rabbitmq.ManagedRabbitMQConsumer;
import com.linagora.tmail.rabbitmq.QueueDeclaration;
import com.rabbitmq.client.BuiltinExchangeType;

import reactor.core.publisher.Mono;
import reactor.rabbitmq.AcknowledgableDelivery;

/**
 * Experimental: keeps {@link ContactSearchService} in sync with the {@code sabre:contact:*} messages.
 *
 * <p>Not bound in production: it is started explicitly by its tests. Messages are applied in delivery order,
 * without revision check: out-of-order messages may leave a stale contact in the index.</p>
 */
public class ContactIndexerConsumer implements Closeable, Startable {
    private static final Logger LOGGER = LoggerFactory.getLogger(ContactIndexerConsumer.class);
    private static final String METRIC_NAME = "contact.search.indexing";

    public enum Queue {
        CREATE("sabre:contact:created", Action.UPSERT,
            "tcalendar:contact:created:contact-search", "tcalendar:contact:created:contact-search-dead-letter"),
        UPDATE("sabre:contact:updated", Action.UPSERT,
            "tcalendar:contact:updated:contact-search", "tcalendar:contact:updated:contact-search-dead-letter"),
        DELETE("sabre:contact:deleted", Action.DELETE,
            "tcalendar:contact:deleted:contact-search", "tcalendar:contact:deleted:contact-search-dead-letter");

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
        UPSERT,
        DELETE
    }

    private final ContactSearchService contactSearchService;
    private final MetricFactory metricFactory;
    private final List<ManagedRabbitMQConsumer> consumers;

    @Inject
    public ContactIndexerConsumer(ReactorRabbitMQChannelPool channelPool,
                                  ContactSearchService contactSearchService,
                                  @Named(INJECT_KEY_DAV) Supplier<QueueArguments.Builder> queueArgumentSupplier,
                                  MetricFactory metricFactory) {
        this.contactSearchService = contactSearchService;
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
                .handleDelivery(delivery -> consume(delivery, queue.action))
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
    }

    private Mono<Void> consume(AcknowledgableDelivery delivery, Action action) {
        return Mono.fromCallable(() -> ContactIndexingMessage.deserialize(delivery.getBody()))
            .flatMap(message -> handle(message, action));
    }

    private Mono<Void> handle(ContactIndexingMessage message, Action action) {
        if (message.isMirror()) {
            LOGGER.debug("Skipping contact search indexing of mirror message for {}", message.contactPath());
            return Mono.empty();
        }
        return Mono.from(metricFactory.decoratePublisherWithTimerMetric(METRIC_NAME, apply(message, action)))
            .then(ReactorUtils.logAsMono(() -> LOGGER.debug("Applied {} of contact {} to contact search (syncToken: {}, etag: {})",
                action, message.contactPath(), message.syncToken().orElse(null), message.etag().orElse(null))));
    }

    private Mono<Void> apply(ContactIndexingMessage message, Action action) {
        return switch (action) {
            case UPSERT -> Mono.fromCallable(() -> VCardContactSearchDocumentFactory.fromMessage(message))
                .flatMap(contactSearchService::index);
            case DELETE -> contactSearchService.delete(message.addressBookURL(), message.contactId());
        };
    }
}
