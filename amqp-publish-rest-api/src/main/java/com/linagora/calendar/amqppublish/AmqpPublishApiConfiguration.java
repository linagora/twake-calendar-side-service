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

import java.util.Arrays;
import java.util.Optional;
import java.util.Set;

import org.apache.commons.configuration2.Configuration;
import org.apache.james.util.Port;

import com.google.common.base.Preconditions;
import com.google.common.base.Splitter;
import com.google.common.collect.ImmutableSet;

public record AmqpPublishApiConfiguration(Optional<Integer> port, Set<Secret> secrets, Set<String> exchanges) {
    public static final String PORT_PROPERTY = "amqp.publish.api.port";
    public static final String SECRETS_PROPERTY = "amqp.publish.api.secrets";
    public static final String EXCHANGES_PROPERTY = "amqp.publish.api.exchanges";
    public static final int RANDOM_PORT = 0;
    private static final Splitter LIST_SPLITTER = Splitter.on(',').trimResults().omitEmptyStrings();

    // The exchanges Sabre publishes on: the API publishes on these only, unless EXCHANGES_PROPERTY replaces them
    public static final Set<String> SABRE_EXCHANGES = ImmutableSet.of(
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

    public record Secret(String value) {
        public Secret {
            Preconditions.checkArgument(!value.isBlank(), "Secret must not be blank");
        }

        @Override
        public String toString() {
            return "Secret{***}";
        }
    }

    public static final AmqpPublishApiConfiguration DISABLED = new AmqpPublishApiConfiguration(Optional.empty(), ImmutableSet.of(), SABRE_EXCHANGES);

    public static AmqpPublishApiConfiguration parse(Configuration configuration) {
        return new AmqpPublishApiConfiguration(
            Optional.ofNullable(configuration.getInteger(PORT_PROPERTY, null)),
            parseList(configuration, SECRETS_PROPERTY).stream()
                .map(Secret::new)
                .collect(ImmutableSet.toImmutableSet()),
            parseExchanges(configuration));
    }

    private static Set<String> parseExchanges(Configuration configuration) {
        Set<String> exchanges = parseList(configuration, EXCHANGES_PROPERTY);
        if (exchanges.isEmpty()) {
            return SABRE_EXCHANGES;
        }
        return exchanges;
    }

    // The properties file may or may not split values on comas depending on its list delimiter handler: handle both
    private static Set<String> parseList(Configuration configuration, String property) {
        return Arrays.stream(configuration.getStringArray(property))
            .flatMap(LIST_SPLITTER::splitToStream)
            .collect(ImmutableSet.toImmutableSet());
    }

    public AmqpPublishApiConfiguration {
        port.ifPresent(value -> Preconditions.checkArgument(value == RANDOM_PORT || Port.isValid(value),
            "'%s' must be a valid port, got %s", PORT_PROPERTY, value));
        Preconditions.checkArgument(port.isEmpty() || !secrets.isEmpty(),
            "'%s' must be configured when '%s' is set", SECRETS_PROPERTY, PORT_PROPERTY);
        Preconditions.checkArgument(!exchanges.isEmpty(), "'%s' must not be empty", EXCHANGES_PROPERTY);
        secrets = ImmutableSet.copyOf(secrets);
        exchanges = ImmutableSet.copyOf(exchanges);
    }

    public boolean enabled() {
        return port.isPresent();
    }
}
