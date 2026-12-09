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

import java.util.Optional;
import java.util.stream.Stream;

import jakarta.mail.internet.AddressException;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;
import org.apache.james.core.MailAddress;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.common.collect.ImmutableSet;
import com.linagora.calendar.storage.contactsearch.ContactSearchDocument;

import ezvcard.Ezvcard;
import ezvcard.VCard;
import ezvcard.property.Email;
import ezvcard.property.FormattedName;

/**
 * Builds the complete contact search representation of a {@code sabre:contact:created|updated} message:
 * display name and every valid email of its vCard. Emails that are not valid mail addresses are skipped.
 */
public final class VCardContactSearchDocumentFactory {
    private static final Logger LOGGER = LoggerFactory.getLogger(VCardContactSearchDocumentFactory.class);
    private static final String MAILTO_SCHEME = "mailto:";

    public static ContactSearchDocument fromMessage(ContactIndexingMessage message) {
        VCard vCard = parse(message);
        return new ContactSearchDocument(message.addressBookURL(), message.contactId(), displayName(vCard), emails(vCard, message));
    }

    private static VCard parse(ContactIndexingMessage message) {
        return Optional.ofNullable(Ezvcard.parse(message.requireCardData()).first())
            .orElseThrow(() -> new IllegalArgumentException("No vCard in contact message for " + message.contactPath()));
    }

    private static Optional<String> displayName(VCard vCard) {
        return Optional.ofNullable(vCard.getFormattedName())
            .map(FormattedName::getValue)
            .filter(StringUtils::isNotBlank)
            .or(() -> structuredName(vCard));
    }

    private static Optional<String> structuredName(VCard vCard) {
        return Optional.ofNullable(vCard.getStructuredName())
            .map(name -> Stream.of(name.getGiven(), name.getFamily())
                .filter(StringUtils::isNotBlank)
                .map(String::trim)
                .reduce((given, family) -> given + " " + family)
                .orElse(null));
    }

    private static ImmutableSet<MailAddress> emails(VCard vCard, ContactIndexingMessage message) {
        return vCard.getEmails().stream()
            .map(Email::getValue)
            .filter(StringUtils::isNotBlank)
            .map(value -> Strings.CI.removeStart(value.trim(), MAILTO_SCHEME))
            .flatMap(value -> asMailAddress(value, message).stream())
            .collect(ImmutableSet.toImmutableSet());
    }

    private static Optional<MailAddress> asMailAddress(String value, ContactIndexingMessage message) {
        try {
            return Optional.of(new MailAddress(value));
        } catch (AddressException e) {
            LOGGER.debug("Skipping invalid email of contact {}", message.contactPath());
            return Optional.empty();
        }
    }

    private VCardContactSearchDocumentFactory() {
    }
}
