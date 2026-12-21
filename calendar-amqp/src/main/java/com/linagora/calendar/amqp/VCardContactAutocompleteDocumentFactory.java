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

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import jakarta.mail.internet.AddressException;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;
import org.apache.james.core.MailAddress;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.github.mangstadt.vinnie.io.VObjectPropertyValues;
import com.google.common.base.Preconditions;
import com.google.common.collect.ImmutableSet;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteDocument;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection;

import ezvcard.Ezvcard;
import ezvcard.VCard;
import ezvcard.VCardDataType;
import ezvcard.io.ParseContext;
import ezvcard.io.ParseWarning;
import ezvcard.io.scribe.TelephoneScribe;
import ezvcard.parameter.VCardParameters;
import ezvcard.property.Email;
import ezvcard.property.FormattedName;
import ezvcard.property.Impp;
import ezvcard.property.RawProperty;
import ezvcard.property.StructuredName;
import ezvcard.property.Telephone;
import ezvcard.property.VCardProperty;

/**
 * Builds an autocomplete document from a contact event's current or previous vCard.
 * Projects names, valid emails, phone numbers and Matrix user identifiers; ignores other properties.
 * The event supplies the resource filename as the contact ID (not the vCard UID),
 * while the resolved collection supplies address-book ownership.
 */
public final class VCardContactAutocompleteDocumentFactory {
    private static final Logger LOGGER = LoggerFactory.getLogger(VCardContactAutocompleteDocumentFactory.class);
    // Match tmail's card-length guard: UTF-16 code units (String.length()), not UTF-8 bytes.
    private static final int MAX_CARD_DATA_LENGTH = 1024 * 1024;
    private static final long MAX_LABEL_ADDRESS_PAIRS = 10_000;
    private static final Pattern NEWLINE = Pattern.compile("\\r\\n|\\r|\\n");
    private static final Pattern FOLDING = Pattern.compile("(\\r\\n|\\r|\\n)[ \\t]");
    private static final String VCARD_BEGIN = "BEGIN:VCARD";
    private static final String VCARD_END = "END:VCARD";
    private static final String COMPONENT_BEGIN_PREFIX = "BEGIN:";
    private static final String COMPONENT_END_PREFIX = "END:";
    private static final String LABEL_PROPERTY = "LABEL";
    private static final String ADDRESS_PROPERTY = "ADR";
    private static final String MAILTO_PREFIX = "mailto:";
    private static final String TEL_PREFIX = "tel:";
    private static final String MATRIX_SERVICE = "matrix";
    private static final String MATRIX_URI_PREFIX = "matrix:";
    private static final String MATRIX_USER_PATH_PREFIX = "u/";
    private static final String SOCIAL_PROFILE_PROPERTY = "SOCIALPROFILE";
    private static final String SERVICE_TYPE_PARAMETER = "SERVICE-TYPE";
    private static final String LEGACY_SERVICE_TYPE_PARAMETER = "X-SERVICE-TYPE";
    private static final Set<String> PROJECTED_PROPERTIES = Set.of("FN", "N", "EMAIL", "TEL", "IMPP", SOCIAL_PROFILE_PROPERTY);

    public static ContactAutocompleteDocument from(ContactIndexingMessage message, ContactCollection collection, String cardData) {
        VCard card = parse(cardData);
        Optional<String> firstname = Optional.ofNullable(card.getStructuredName())
            .map(StructuredName::getGiven)
            .flatMap(VCardContactAutocompleteDocumentFactory::nonBlank);
        Optional<String> surname = Optional.ofNullable(card.getStructuredName())
            .map(StructuredName::getFamily)
            .flatMap(VCardContactAutocompleteDocumentFactory::nonBlank);
        return new ContactAutocompleteDocument(
            collection,
            message.contactId(),
            displayName(card, firstname, surname),
            firstname,
            surname,
            emails(card, message),
            phones(card),
            matrixIds(card));
    }

    private static Optional<String> displayName(VCard card, Optional<String> firstname, Optional<String> surname) {
        return Optional.ofNullable(card.getFormattedName())
            .map(FormattedName::getValue)
            .flatMap(VCardContactAutocompleteDocumentFactory::nonBlank)
            .or(() -> fullName(firstname, surname));
    }

    private static Optional<String> fullName(Optional<String> firstname, Optional<String> surname) {
        return Stream.concat(firstname.stream(), surname.stream())
            .reduce((given, family) -> given + " " + family);
    }

    private static VCard parse(String cardData) {
        Preconditions.checkArgument(StringUtils.isNotBlank(cardData), "Contact vCard must not be blank");
        Preconditions.checkArgument(cardData.length() <= MAX_CARD_DATA_LENGTH,
            "Contact vCard of %s characters exceeds %s", cardData.length(), MAX_CARD_DATA_LENGTH);
        checkLabelAddressPairs(cardData);
        Preconditions.checkArgument(hasSingleCardEnvelope(cardData), "Expected exactly one complete vCard");
        List<List<ParseWarning>> warnings = new ArrayList<>();
        List<VCard> cards = Ezvcard.parse(cardData)
            .register(new TelephoneUriScribe())
            .warnings(warnings)
            .all();
        Preconditions.checkArgument(cards.size() == 1 && warnings.stream().flatMap(List::stream)
                .noneMatch(VCardContactAutocompleteDocumentFactory::affectsProjection),
            "Malformed contact vCard");
        VCard card = cards.getFirst();
        Preconditions.checkArgument(!card.getProperties().isEmpty(), "Contact vCard must not be empty");
        return card;
    }

    private static void checkLabelAddressPairs(String cardData) {
        long labels = 0;
        long addresses = 0;
        String unfolded = FOLDING.matcher(cardData).replaceAll("");
        for (String line : NEWLINE.split(unfolded)) {
            switch (propertyName(line)) {
                case LABEL_PROPERTY -> labels++;
                case ADDRESS_PROPERTY -> addresses++;
                default -> { }
            }
        }
        Preconditions.checkArgument(labels * addresses <= MAX_LABEL_ADDRESS_PAIRS,
            "Contact vCard has %s LABEL and %s ADR properties: too costly to parse", labels, addresses);
    }

    private static String propertyName(String line) {
        if (line.isEmpty() || line.charAt(0) == ' ' || line.charAt(0) == '\t') {
            return "";
        }
        int end = StringUtils.indexOfAny(line, ';', ':');
        String name = end < 0 ? line : line.substring(0, end);
        return StringUtils.substringAfterLast("." + name, ".").toUpperCase(Locale.ROOT);
    }

    private static boolean hasSingleCardEnvelope(String cardData) {
        // Reject partial or nested cards: missing identifiers would leave stale index entries.
        List<String> lines = cardData.strip().lines().toList();
        long boundaryCount = lines.stream()
            .filter(VCardContactAutocompleteDocumentFactory::isComponentBoundary)
            .count();
        return !lines.isEmpty()
            && lines.getFirst().equalsIgnoreCase(VCARD_BEGIN)
            && lines.getLast().equalsIgnoreCase(VCARD_END)
            && boundaryCount == 2;
    }

    private static boolean isComponentBoundary(String line) {
        return Strings.CI.startsWith(line, COMPONENT_BEGIN_PREFIX)
            || Strings.CI.startsWith(line, COMPONENT_END_PREFIX);
    }

    private static boolean affectsProjection(ParseWarning warning) {
        // ez-vcard attributes property parsing/decoding warnings to the property. Unattributed
        // warnings include skipped malformed lines (code 27), which could hide an identifier.
        return warning.getPropertyName() == null
            || PROJECTED_PROPERTIES.stream().anyMatch(name -> name.equalsIgnoreCase(warning.getPropertyName()));
    }

    private static Set<MailAddress> emails(VCard card, ContactIndexingMessage message) {
        return card.getEmails().stream()
            .map(Email::getValue)
            .flatMap(value -> nonBlank(value).stream())
            .map(value -> Strings.CI.removeStart(value, MAILTO_PREFIX))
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

    private static Set<String> phones(VCard card) {
        return card.getTelephoneNumbers().stream()
            .flatMap(telephone -> phoneNumber(telephone).stream())
            .collect(ImmutableSet.toImmutableSet());
    }

    private static Optional<String> phoneNumber(Telephone telephone) {
        if (telephone.getText() != null) {
            return nonBlank(telephone.getText());
        }
        return Optional.ofNullable(telephone.getUri())
            .map(uri -> Strings.CI.removeStart(uri.toString(), TEL_PREFIX))
            .flatMap(VCardContactAutocompleteDocumentFactory::nonBlank);
    }

    private static Set<String> matrixIds(VCard card) {
        Stream<String> socialProfiles = card.getExtendedProperties().stream()
            .filter(property -> SOCIAL_PROFILE_PROPERTY.equalsIgnoreCase(property.getPropertyName()))
            .filter(VCardContactAutocompleteDocumentFactory::hasMatrixService)
            .map(VCardContactAutocompleteDocumentFactory::socialProfileValue);
        Stream<String> impps = card.getImpps().stream()
            .filter(property -> MATRIX_SERVICE.equalsIgnoreCase(property.getProtocol()) || hasMatrixService(property))
            .map(Impp::getUri)
            .filter(Objects::nonNull)
            .map(URI::toString);
        return Stream.concat(socialProfiles, impps)
            .flatMap(value -> nonBlank(value).stream())
            .flatMap(value -> asMatrixId(value).stream())
            .collect(ImmutableSet.toImmutableSet());
    }

    private static String socialProfileValue(RawProperty property) {
        String value = property.getValue();
        if (value != null && VCardDataType.TEXT.equals(property.getDataType())) {
            return VObjectPropertyValues.unescape(value);
        }
        return value;
    }

    private static Optional<String> asMatrixId(String value) {
        if (value.startsWith("@")) {
            return Optional.of(value);
        }
        String withoutScheme = Strings.CI.removeStart(value, MATRIX_URI_PREFIX);
        String withoutQuery = StringUtils.substringBefore(withoutScheme, "?");
        String identifier = StringUtils.substringBefore(withoutQuery, "#");
        if (identifier.startsWith("@")) {
            return Optional.of(identifier);
        }
        // Only the user form of a Matrix URI represents an MXID, not room/event links.
        if (!Strings.CI.startsWith(value, MATRIX_URI_PREFIX)
            || !identifier.startsWith(MATRIX_USER_PATH_PREFIX)
            || identifier.substring(MATRIX_USER_PATH_PREFIX.length()).contains("/")) {
            return Optional.empty();
        }
        try {
            // URI percent-decoding happens exactly once and leaves literal '+' untouched.
            String user = URI.create(MATRIX_URI_PREFIX + identifier)
                .getSchemeSpecificPart()
                .substring(MATRIX_USER_PATH_PREFIX.length());
            int separator = user.indexOf(':');
            if (separator <= 0 || separator == user.length() - 1 || user.startsWith("@")) {
                return Optional.empty();
            }
            return Optional.of("@" + user);
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static boolean hasMatrixService(VCardProperty property) {
        return Stream.concat(
                property.getParameters(SERVICE_TYPE_PARAMETER).stream(),
                property.getParameters(LEGACY_SERVICE_TYPE_PARAMETER).stream())
            .anyMatch(MATRIX_SERVICE::equalsIgnoreCase);
    }

    private static Optional<String> nonBlank(String value) {
        return Optional.ofNullable(value).map(String::trim).filter(StringUtils::isNotBlank);
    }

    private static final class TelephoneUriScribe extends TelephoneScribe {
        @Override
        protected Telephone _parseText(String value, VCardDataType dataType, VCardParameters parameters, ParseContext context) {
            if (VCardDataType.URI.equals(dataType)) {
                Preconditions.checkArgument(isAbsoluteUri(value), "Malformed contact vCard");
                if (!Strings.CI.startsWith(value, TEL_PREFIX)) {
                    return new Telephone(value);
                }
            }
            return super._parseText(value, dataType, parameters, context);
        }

        private boolean isAbsoluteUri(String value) {
            try {
                return URI.create(value).isAbsolute();
            } catch (IllegalArgumentException e) {
                return false;
            }
        }
    }

    private VCardContactAutocompleteDocumentFactory() {
    }
}
