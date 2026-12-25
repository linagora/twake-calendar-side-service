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

package com.linagora.calendar.saas;

import java.io.IOException;
import java.util.Optional;

import jakarta.inject.Inject;

import org.apache.james.core.Username;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.linagora.tmail.saas.rabbitmq.subscription.SaaSMessageHandler;

import reactor.core.publisher.Mono;

// Handles the Twake Workplace b2b.member.updated events: the domain member card is rebuilt from the directory.
// Only email is read, so that an event delivered late never brings old values back. An LDAP sync under way may still
// write the values it read before the update: the next sync or event corrects the card.
public class TWPMemberUpdateHandler implements SaaSMessageHandler {
    private static final Logger LOGGER = LoggerFactory.getLogger(TWPMemberUpdateHandler.class);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final SaaSUserProvisioner userProvisioner;

    @Inject
    public TWPMemberUpdateHandler(SaaSUserProvisioner userProvisioner) {
        this.userProvisioner = userProvisioner;
    }

    @Override
    public Mono<Void> handleMessage(byte[] message) {
        return Mono.fromCallable(() -> parseUsername(message))
            .flatMap(maybeUsername -> maybeUsername
                .map(this::updateCard)
                .orElseGet(() -> Mono.fromRunnable(() -> LOGGER.info("Ignoring a TWP member update event without email: this member has no card"))));
    }

    private Mono<Void> updateCard(Username username) {
        LOGGER.info("Updating the domain member card of {} following a TWP member update event", username.asString());
        return userProvisioner.updateInDomainAddressBook(username);
    }

    // A member without a mail address is published without email.
    private static Optional<Username> parseUsername(byte[] message) throws IOException {
        JsonNode event = OBJECT_MAPPER.readTree(message);
        if (!event.isObject()) {
            throw new IllegalArgumentException("A member update event must be a JSON object");
        }
        if (!event.hasNonNull("email")) {
            return Optional.empty();
        }
        JsonNode email = event.get("email");
        if (!email.isTextual() || email.asText().isBlank()) {
            throw new IllegalArgumentException("'email' must be a non-blank string");
        }
        return Optional.of(Username.of(email.asText()));
    }
}
