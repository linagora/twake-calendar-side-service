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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.StringReader;
import java.util.Optional;
import java.util.Set;

import org.apache.commons.configuration2.PropertiesConfiguration;
import org.apache.commons.configuration2.convert.DefaultListDelimiterHandler;
import org.junit.jupiter.api.Test;

import com.linagora.calendar.amqppublish.AmqpPublishApiConfiguration.Secret;

class AmqpPublishApiConfigurationTest {

    private static PropertiesConfiguration configuration(String content, boolean splitOnComa) throws Exception {
        PropertiesConfiguration configuration = new PropertiesConfiguration();
        if (splitOnComa) {
            configuration.setListDelimiterHandler(new DefaultListDelimiterHandler(','));
        }
        configuration.read(new StringReader(content));
        return configuration;
    }

    @Test
    void shouldBeDisabledWhenPortIsNotConfigured() throws Exception {
        AmqpPublishApiConfiguration configuration = AmqpPublishApiConfiguration.parse(configuration("", true));

        assertThat(configuration).isEqualTo(AmqpPublishApiConfiguration.DISABLED);
        assertThat(configuration.enabled()).isFalse();
    }

    @Test
    void shouldParsePortAndSecrets() throws Exception {
        AmqpPublishApiConfiguration configuration = AmqpPublishApiConfiguration.parse(configuration("""
            amqp.publish.api.port=8082
            amqp.publish.api.secrets=abcdef,ghijz
            """, true));

        assertThat(configuration.port()).contains(8082);
        assertThat(configuration.secrets()).containsExactlyInAnyOrder(new Secret("abcdef"), new Secret("ghijz"));
    }

    @Test
    void shouldSplitSecretsWhenListDelimiterIsDisabled() throws Exception {
        AmqpPublishApiConfiguration configuration = AmqpPublishApiConfiguration.parse(configuration("""
            amqp.publish.api.port=8082
            amqp.publish.api.secrets=abcdef,ghijz
            """, false));

        assertThat(configuration.secrets()).containsExactlyInAnyOrder(new Secret("abcdef"), new Secret("ghijz"));
    }

    @Test
    void shouldTrimSecretsAndIgnoreEmptyOnes() throws Exception {
        AmqpPublishApiConfiguration configuration = AmqpPublishApiConfiguration.parse(configuration("""
            amqp.publish.api.port=8082
            amqp.publish.api.secrets= abcdef , ,ghijz,
            """, true));

        assertThat(configuration.secrets()).containsExactlyInAnyOrder(new Secret("abcdef"), new Secret("ghijz"));
    }

    @Test
    void shouldAllowTheExchangesOfSabreByDefault() throws Exception {
        AmqpPublishApiConfiguration configuration = AmqpPublishApiConfiguration.parse(configuration("""
            amqp.publish.api.port=8082
            amqp.publish.api.secrets=abcdef
            """, true));

        assertThat(configuration.exchanges()).containsExactlyInAnyOrder(
            "calendar:calendar:created",
            "calendar:calendar:updated",
            "calendar:calendar:deleted",
            "calendar:event:created",
            "calendar:event:updated",
            "calendar:event:deleted",
            "calendar:event:request",
            "calendar:event:reply",
            "calendar:event:cancel",
            "calendar:event:alarm:created",
            "calendar:event:alarm:updated",
            "calendar:event:alarm:deleted",
            "calendar:event:alarm:request",
            "calendar:event:alarm:cancel",
            "calendar:itip:localDelivery",
            "calendar:subscription:created",
            "calendar:subscription:updated",
            "calendar:subscription:deleted",
            "resource:calendar:event:created",
            "resource:calendar:event:accepted",
            "resource:calendar:event:declined",
            "sabre:addressbook:created",
            "sabre:addressbook:updated",
            "sabre:addressbook:deleted",
            "sabre:addressbook:subscription:created",
            "sabre:addressbook:subscription:updated",
            "sabre:addressbook:subscription:deleted",
            "sabre:contact:created",
            "sabre:contact:updated",
            "sabre:contact:deleted");
    }

    @Test
    void shouldReplaceTheAllowedExchangesWhenConfigured() throws Exception {
        AmqpPublishApiConfiguration configuration = AmqpPublishApiConfiguration.parse(configuration("""
            amqp.publish.api.port=8082
            amqp.publish.api.secrets=abcdef
            amqp.publish.api.exchanges= calendar:event:created , ,calendar:event:new,
            """, false));

        assertThat(configuration.exchanges()).containsExactlyInAnyOrder("calendar:event:created", "calendar:event:new");
    }

    @Test
    void shouldAllowTheExchangesOfSabreWhenTheConfiguredListIsEmpty() throws Exception {
        AmqpPublishApiConfiguration configuration = AmqpPublishApiConfiguration.parse(configuration("""
            amqp.publish.api.port=8082
            amqp.publish.api.secrets=abcdef
            amqp.publish.api.exchanges=
            """, true));

        assertThat(configuration.exchanges()).isEqualTo(AmqpPublishApiConfiguration.SABRE_EXCHANGES);
    }

    @Test
    void shouldRejectNoAllowedExchange() {
        assertThatThrownBy(() -> new AmqpPublishApiConfiguration(Optional.of(0), Set.of(new Secret("abcdef")), Set.of()))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRejectPortWithoutSecrets() {
        assertThatThrownBy(() -> AmqpPublishApiConfiguration.parse(configuration("""
            amqp.publish.api.port=8082
            """, true)))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRejectInvalidPort() {
        assertThatThrownBy(() -> AmqpPublishApiConfiguration.parse(configuration("""
            amqp.publish.api.port=70000
            amqp.publish.api.secrets=abcdef
            """, true)))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldAcceptRandomPort() {
        assertThat(new AmqpPublishApiConfiguration(Optional.of(0), Set.of(new Secret("abcdef")), Set.of("calendar:event:created")).enabled())
            .isTrue();
    }

    @Test
    void secretsShouldNotBeExposedByToString() throws Exception {
        AmqpPublishApiConfiguration configuration = AmqpPublishApiConfiguration.parse(configuration("""
            amqp.publish.api.port=8082
            amqp.publish.api.secrets=abcdef
            """, true));

        assertThat(configuration.toString()).doesNotContain("abcdef");
    }
}
