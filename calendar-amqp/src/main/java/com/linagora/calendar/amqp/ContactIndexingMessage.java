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

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.apache.commons.lang3.StringUtils;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.base.Preconditions;
import com.google.common.net.UrlEscapers;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.DavPathSegment;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.contactautocomplete.ContactId;

/** A Sabre contact event, identified by its resource filename unchanged, never its UID. */
public record ContactIndexingMessage(AddressBookURL addressBookURL,
                                     ContactId contactId,
                                     Optional<String> cardData,
                                     Optional<String> oldCardData,
                                     Optional<String> sourcePath,
                                     Optional<Long> syncToken,
                                     Optional<String> etag) {
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper()
        .configure(JsonParser.Feature.INCLUDE_SOURCE_IN_LOCATION, false);

    public static ContactIndexingMessage deserialize(byte[] json) {
        try {
            return deserializeJson(json);
        } catch (IOException e) {
            throw new IllegalArgumentException("Invalid contact indexing message");
        }
    }

    private static ContactIndexingMessage deserializeJson(byte[] json) throws IOException {
        JsonNode root = OBJECT_MAPPER.readTree(json);
        Preconditions.checkArgument(root != null && root.isObject(), "Contact message must be a JSON object");
        List<String> segments = contactPathSegments(textField(root, "path")
            .orElseThrow(() -> new IllegalArgumentException("Missing required field 'path' in contact message")));
        return new ContactIndexingMessage(
            new AddressBookURL(new OpenPaaSId(segments.get(1)), uriSegment(segments.get(2))),
            new ContactId(segments.get(3)),
            textField(root, "carddata"),
            textField(root, "oldcarddata"),
            textField(root, "sourcePath"),
            syncToken(root),
            textField(root, "etag"));
    }

    private static List<String> contactPathSegments(String path) {
        String relativePath = path.startsWith("/") ? path.substring(1) : path;
        List<String> segments = Arrays.asList(relativePath.split("/", -1));
        Preconditions.checkArgument(segments.size() == 4
                && AddressBookURL.ADDRESS_BOOKS_SEGMENT.equals(segments.getFirst()),
            "Invalid contact path, expected /addressbooks/{baseId}/{addressBookId}/{filename}: %s", loggable(path));
        segments.forEach(ContactIndexingMessage::validateDecodedSegment);
        return segments;
    }

    private static void validateDecodedSegment(String segment) {
        Preconditions.checkArgument(!segment.isEmpty() && !DavPathSegment.isDotSegment(segment)
                && segment.codePoints().noneMatch(value -> Character.isISOControl(value) || value == '/' || value == '\\'
                    || value >= Character.MIN_SURROGATE && value <= Character.MAX_SURROGATE),
            "Invalid decoded Sabre path segment: %s", loggable(segment));
    }

    /** Percent-encodes a decoded path, so that its control characters cannot forge log lines. */
    private static String loggable(String decodedPath) {
        return UrlEscapers.urlFragmentEscaper().escape(decodedPath);
    }

    private static String uriSegment(String decoded) {
        validateDecodedSegment(decoded);
        return UrlEscapers.urlPathSegmentEscaper().escape(decoded);
    }

    private static Optional<String> textField(JsonNode root, String field) {
        JsonNode value = root.get(field);
        if (value == null || value.isNull()) {
            return Optional.empty();
        }
        Preconditions.checkArgument(value.isTextual(), "Contact message field '%s' must be a string", field);
        return Optional.of(value.textValue()).filter(StringUtils::isNotBlank);
    }

    private static Optional<Long> syncToken(JsonNode root) {
        JsonNode value = root.get("syncToken");
        if (value == null || value.isNull()) {
            return Optional.empty();
        }
        long token;
        if (value.isIntegralNumber() && value.canConvertToLong()) {
            token = value.longValue();
        } else {
            Preconditions.checkArgument(value.isTextual() && value.textValue().matches("[0-9]+"),
                "Contact syncToken must be a nonnegative integral long");
            token = Long.parseLong(value.textValue());
        }
        Preconditions.checkArgument(token >= 0, "Contact syncToken must be nonnegative");
        return Optional.of(token);
    }

    public ContactIndexingMessage {
        Preconditions.checkNotNull(addressBookURL, "addressBookURL must not be null");
        Preconditions.checkNotNull(contactId, "contactId must not be null");
        validateDecodedSegment(contactId.value());
        Preconditions.checkNotNull(cardData, "cardData must not be null");
        Preconditions.checkNotNull(oldCardData, "oldCardData must not be null");
        Preconditions.checkNotNull(sourcePath, "sourcePath must not be null");
        Preconditions.checkNotNull(syncToken, "syncToken must not be null");
        Preconditions.checkNotNull(etag, "etag must not be null");
        cardData = cardData.filter(StringUtils::isNotBlank);
        oldCardData = oldCardData.filter(StringUtils::isNotBlank);
        sourcePath = sourcePath.filter(StringUtils::isNotBlank);
        etag = etag.filter(StringUtils::isNotBlank);
        syncToken.ifPresent(token -> Preconditions.checkArgument(token >= 0, "Contact syncToken must be nonnegative"));
    }

    /** Copies in subscribed/delegated books are not canonical contact changes. */
    public boolean isMirror() {
        return sourcePath.isPresent();
    }

    public String requireCardData() {
        return cardData.orElseThrow(() -> new IllegalArgumentException("Missing 'carddata' for " + contactPath()));
    }

    public String requireOldCardData() {
        return oldCardData.orElseThrow(() -> new IllegalArgumentException("Missing 'oldcarddata' for " + contactPath()));
    }

    public String contactPath() {
        return addressBookURL.asUri() + "/" + uriSegment(contactId.value());
    }
}
