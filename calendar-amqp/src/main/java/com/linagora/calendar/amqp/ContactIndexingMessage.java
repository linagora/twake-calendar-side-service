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
import java.util.List;
import java.util.Optional;

import org.apache.commons.lang3.StringUtils;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.base.Preconditions;
import com.google.common.base.Splitter;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSId;

/**
 * A {@code sabre:contact:*} message, as read for contact search indexing.
 *
 * <p>The contact is identified by its source address book and its resource file name ({@code .vcf} included),
 * never by the vCard UID. {@code syncToken} and {@code etag} are kept as metadata only: they are not used to
 * order the messages.</p>
 */
public record ContactIndexingMessage(AddressBookURL addressBookURL,
                                     String contactId,
                                     Optional<String> cardData,
                                     Optional<String> sourcePath,
                                     Optional<String> syncToken,
                                     Optional<String> etag) {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final Splitter PATH_SPLITTER = Splitter.on('/').omitEmptyStrings();
    private static final int CONTACT_PATH_SEGMENT_COUNT = 4;
    private static final int BASE_ID_SEGMENT = 1;
    private static final int ADDRESS_BOOK_ID_SEGMENT = 2;
    private static final int CONTACT_ID_SEGMENT = 3;

    public static ContactIndexingMessage deserialize(byte[] json) throws IOException {
        JsonNode root = OBJECT_MAPPER.readTree(json);
        Preconditions.checkArgument(root != null && root.isObject(), "Contact message must be a JSON object");
        List<String> pathSegments = contactPathSegments(textField(root, "path")
            .orElseThrow(() -> new IllegalArgumentException("Missing required field 'path' in contact message")));

        return new ContactIndexingMessage(
            new AddressBookURL(new OpenPaaSId(pathSegments.get(BASE_ID_SEGMENT)), pathSegments.get(ADDRESS_BOOK_ID_SEGMENT)),
            pathSegments.get(CONTACT_ID_SEGMENT),
            textField(root, "carddata"),
            textField(root, "sourcePath"),
            textField(root, "syncToken"),
            textField(root, "etag"));
    }

    private static List<String> contactPathSegments(String path) {
        List<String> segments = PATH_SPLITTER.splitToList(path);
        Preconditions.checkArgument(segments.size() == CONTACT_PATH_SEGMENT_COUNT
                && AddressBookURL.ADDRESS_BOOKS_SEGMENT.equals(segments.getFirst())
                && segments.getLast().endsWith(AddressBookURL.VCARD_EXTENSION),
            "Invalid contact path, expected /addressbooks/{baseId}/{addressBookId}/{contactId}.vcf: %s", path);
        return segments;
    }

    private static Optional<String> textField(JsonNode root, String field) {
        return Optional.ofNullable(root.get(field))
            .filter(JsonNode::isValueNode)
            .map(JsonNode::asText)
            .filter(StringUtils::isNotBlank);
    }

    public ContactIndexingMessage {
        Preconditions.checkArgument(addressBookURL != null, "addressBookURL must not be null");
        Preconditions.checkArgument(StringUtils.isNotBlank(contactId), "contactId must not be blank");
        Preconditions.checkArgument(cardData != null, "cardData must not be null");
        Preconditions.checkArgument(sourcePath != null, "sourcePath must not be null");
        Preconditions.checkArgument(syncToken != null, "syncToken must not be null");
        Preconditions.checkArgument(etag != null, "etag must not be null");
    }

    /**
     * Sabre publishes, for each address book subscribed to the source one, a copy of the message whose
     * {@code path} is in the subscriber book and whose {@code sourcePath} is the source card path.
     */
    public boolean isMirror() {
        return sourcePath.isPresent();
    }

    public String requireCardData() {
        return cardData.orElseThrow(() -> new IllegalArgumentException(
            "Missing required field 'carddata' in contact message for " + contactPath()));
    }

    public String contactPath() {
        return addressBookURL.asUri() + "/" + contactId;
    }
}
