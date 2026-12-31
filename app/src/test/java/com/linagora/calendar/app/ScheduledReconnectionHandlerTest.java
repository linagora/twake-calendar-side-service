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

package com.linagora.calendar.app;

import static com.linagora.calendar.dav.DavModuleTestHelper.FROM_SABRE_EXTENSION;
import static org.assertj.core.api.AssertionsForInterfaceTypes.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

import jakarta.inject.Inject;

import org.apache.james.backends.rabbitmq.SimpleConnectionPool;
import org.apache.james.utils.GuiceProbe;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.awaitility.Awaitility;
import org.awaitility.core.ConditionFactory;

import com.google.common.collect.ImmutableList;
import com.google.inject.multibindings.Multibinder;
import com.linagora.calendar.app.modules.ScheduledReconnectionHandler;
import com.linagora.calendar.app.modules.ScheduledReconnectionHandler.RabbitMQManagementAPI;
import com.linagora.calendar.app.modules.ScheduledReconnectionHandler.ScheduledReconnectionHandlerConfiguration;
import com.linagora.calendar.dav.SabreDavExtension;
import com.linagora.calendar.amqp.ContactIndexerConsumer;
import com.linagora.calendar.amqp.EventIndexerConsumer;


public class ScheduledReconnectionHandlerTest {
    private final ConditionFactory calmlyAwait = Awaitility.with()
        .pollInterval(Duration.ofMillis(500))
        .and()
        .with()
        .pollDelay(Duration.ofMillis(500))
        .await();
    private final ConditionFactory awaitAtMost = calmlyAwait.atMost(60, TimeUnit.SECONDS);

    static class ScheduledReconnectionHandlerProbe implements GuiceProbe {
        private final ScheduledReconnectionHandler scheduledReconnectionHandler;
        private final EventIndexerConsumer davCalendarEventConsumer;
        private final SimpleConnectionPool connectionPool;

        @Inject
        public ScheduledReconnectionHandlerProbe(ScheduledReconnectionHandler scheduledReconnectionHandler, EventIndexerConsumer davCalendarEventConsumer,
                                                 SimpleConnectionPool connectionPool) {
            this.scheduledReconnectionHandler = scheduledReconnectionHandler;
            this.davCalendarEventConsumer = davCalendarEventConsumer;
            this.connectionPool = connectionPool;
        }

        public ImmutableList<String> getQueuesToMonitor() {
            return scheduledReconnectionHandler.getQueuesToMonitor();
        }
    }

    @RegisterExtension
    @Order(1)
    static SabreDavExtension sabreDavExtension = SabreDavExtension.perClass();

    @RegisterExtension
    @Order(2)
    static TwakeCalendarExtension twakeCalendarExtension = new TwakeCalendarExtension(
        TwakeCalendarConfiguration.builder()
            .configurationFromClasspath()
            .userChoice(TwakeCalendarConfiguration.UserChoice.MEMORY)
            .dbChoice(TwakeCalendarConfiguration.DbChoice.MONGODB),
        AppTestHelper.OIDC_BY_PASS_MODULE,
        FROM_SABRE_EXTENSION.apply(sabreDavExtension),
        binder -> {
            Multibinder.newSetBinder(binder, GuiceProbe.class).addBinding().to(ScheduledReconnectionHandlerProbe.class);
            binder.bind(ScheduledReconnectionHandlerConfiguration.class)
                .toInstance(new ScheduledReconnectionHandlerConfiguration(true, Duration.ofSeconds(2)));
        });


    @Test
    void shouldRestartDavCalendarEventConsumerWhenConsumerDisconnected(TwakeCalendarGuiceServer server) {
        RabbitMQManagementAPI rabbitMQManagementAPI = RabbitMQManagementAPI.from(sabreDavExtension.dockerSabreDavSetup().rabbitMQConfiguration());

        String queueName = EventIndexerConsumer.Queue.ADD.queueName();

        awaitAtMost
            .untilAsserted(() -> assertThat(rabbitMQManagementAPI.queueDetails("/", queueName)
                .consumerDetails()).hasSize(1));

        String consumerNameTag = rabbitMQManagementAPI.queueDetails("/", queueName).consumerDetails().getFirst().tag();

        // try to close the consumer
        server.getProbe(ScheduledReconnectionHandlerProbe.class).davCalendarEventConsumer.close();

        // then ReconnectionHandler will restart the consumer
        awaitAtMost
            .untilAsserted(() -> {
                List<RabbitMQManagementAPI.ConsumerDetails> consumerDetails = rabbitMQManagementAPI.queueDetails("/", queueName)
                    .consumerDetails();
                assertThat(consumerDetails).hasSize(1);
                assertThat(consumerDetails.getFirst().tag()).isNotEqualTo(consumerNameTag);
            });
    }

    @Test
    void shouldRestartContactIndexerWhenConnectionIsClosed(TwakeCalendarGuiceServer server) throws Exception {
        var setup = sabreDavExtension.dockerSabreDavSetup();
        var managementAPI = RabbitMQManagementAPI.from(setup.rabbitMQConfiguration());
        String queueName = ContactIndexerConsumer.Queue.CREATE.queueName();
        awaitAtMost.untilAsserted(() -> assertThat(managementAPI.queueDetails("/", queueName)
            .consumerDetails()).hasSize(1));
        String previousTag = managementAPI.queueDetails("/", queueName).consumerDetails().getFirst().tag();

        server.getProbe(ScheduledReconnectionHandlerProbe.class).connectionPool.getResilientConnection().block().close();

        awaitAtMost.untilAsserted(() -> {
            List<RabbitMQManagementAPI.ConsumerDetails> consumers = managementAPI.queueDetails("/", queueName).consumerDetails();
            assertThat(consumers).hasSize(1);
            assertThat(consumers.getFirst().tag()).isNotEqualTo(previousTag);
        });
    }

    @Test
    void shouldMonitorDavCalendarEventQueues(TwakeCalendarGuiceServer server) {
        assertThat(server.getProbe(ScheduledReconnectionHandlerProbe.class).getQueuesToMonitor())
            .containsExactlyInAnyOrder("tcalendar:event:created:search",
                "tcalendar:event:updated:search",
                "tcalendar:event:deleted:search",
                "tcalendar:contact:created:autocomplete",
                "tcalendar:contact:updated:autocomplete",
                "tcalendar:contact:deleted:autocomplete",
                "tcalendar:event:alarm:created",
                "tcalendar:event:alarm:updated",
                "tcalendar:event:alarm:deleted",
                "tcalendar:event:alarm:cancel",
                "tcalendar:event:alarm:request",
                "resource:tcalendar:event:created",
                "resource:tcalendar:event:accepted",
                "resource:tcalendar:event:declined",
                "tcalendar:calendar:created",
                "tcalendar:event:notificationEmail:send",
                "tcalendar:event:created:notification",
                "tcalendar:event:updated:notification",
                "tcalendar:event:deleted:notification",
                "tcalendar:event:cancel:notification",
                "tcalendar:event:request:notification",
                "tcalendar:event:reply:notification",
                "tcalendar:contact:created:notification",
                "tcalendar:contact:updated:notification",
                "tcalendar:contact:deleted:notification",
                "tcalendar:calendar:delegated:created",
                "tcalendar:addressbook:delegated:created",
                "tcalendar:calendar:list:notification",
                "tcalendar:addressbook:list:notification",
                "tcalendar:itip:localDelivery",
                "tcalendar:audit");
    }
}