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
 *                                                                  *
 *  https://www.gnu.org/licenses/agpl-3.0.en.html                   *
 ********************************************************************/

package com.linagora.calendar.dav.dto;

import java.net.URI;
import java.util.List;

import org.apache.commons.lang3.Strings;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.base.Preconditions;
import com.google.common.collect.Streams;
import com.linagora.calendar.dav.DavClientException;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSId;

/** Canonical candidates from a Sabre address book listing, not read grants. */
public record AddressBookListResponse(List<AddressBookURL> canonicalAddressBookURLs) {
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    public static AddressBookListResponse parse(byte[] payload) {
        try {
            JsonNode books = OBJECT_MAPPER.readTree(payload).path("_embedded").path("dav:addressbook");
            Preconditions.checkArgument(books.isArray(), "Address book list must be an array");
            return new AddressBookListResponse(Streams.stream(books.elements())
                .map(AddressBookListResponse::canonicalAddressBook)
                .toList());
        } catch (Exception e) {
            throw new DavClientException("Failed to parse address book list response", e);
        }
    }

    private static AddressBookURL canonicalAddressBook(JsonNode book) {
        URI uri = URI.create(canonicalHref(book));
        Preconditions.checkArgument(!uri.isAbsolute() && uri.getRawAuthority() == null && uri.getRawFragment() == null,
            "Address book source must be a local path: %s", uri);
        String path = Strings.CS.removeEnd(Strings.CS.removeEnd(uri.getRawPath(), "/"), ".json");
        path = Strings.CS.removeStart(Strings.CS.removeStart(path, "/addressbooks/"), "/");
        String[] segments = path.split("/", -1);
        Preconditions.checkArgument(segments.length == 2, "Invalid address book source: %s", uri);
        return new AddressBookURL(new OpenPaaSId(segments[0]), segments[1]);
    }

    private static String canonicalHref(JsonNode book) {
        JsonNode source = book.path("openpaas:source");
        if (source.isTextual()) {
            return source.textValue();
        }
        JsonNode metadata = source.isMissingNode() || source.isNull() ? book : source;
        JsonNode href = metadata.at("/_links/self/href");
        Preconditions.checkArgument(href.isTextual(), "Address book source must have a textual href");
        return href.textValue();
    }
}
