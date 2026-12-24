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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.linagora.calendar.dav.DavClientException;
import com.linagora.calendar.storage.AddressBookURL;

class AddressBookListResponseTest {
    @Test
    void shouldExtractCanonicalSourcesRatherThanMirrors() {
        AddressBookListResponse response = parse("""
            {"_embedded":{"dav:addressbook":[
              {"_links":{"self":{"href":"/addressbooks/home/contacts.json"}}},
              {"_links":{"self":{"href":"/addressbooks/home/shared.json"}},
               "openpaas:source":"/addressbooks/owner/shared.json"},
              {"_links":{"self":{"href":"/addressbooks/home/subscribed.json"}},
               "openpaas:source":{"_links":{"self":{"href":"/addressbooks/domain/dab.json"}}}},
              {"_links":{"self":{"href":"/addressbooks/home/collected.json"}}, "openpaas:source":null}
            ]}}
            """);

        assertThat(response.canonicalAddressBookURLs()).containsExactly(
            AddressBookURL.parse("home/contacts"), AddressBookURL.parse("owner/shared"),
            AddressBookURL.parse("domain/dab"), AddressBookURL.parse("home/collected"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/addressbooks/owner/book", "/addressbooks/owner/book/", "/addressbooks/owner/book.json",
        "/addressbooks/owner/book.json/?limit=0", "/addressbooks/owner/book/?limit=0", "/owner/book", "owner/book"})
    void shouldNormalizeSupportedSourcePaths(String source) {
        AddressBookListResponse response = parse("""
            {"_embedded":{"dav:addressbook":[{"openpaas:source":"%s"}]}}
            """.formatted(source));

        assertThat(response.canonicalAddressBookURLs()).containsExactly(AddressBookURL.parse("owner/book"));
    }

    @Test
    void shouldPreserveDuplicateCandidatesForResolverToDeduplicate() {
        AddressBookListResponse response = parse("""
            {"_embedded":{"dav:addressbook":[
              {"openpaas:source":"/addressbooks/owner/book.json"},
              {"_links":{"self":{"href":"/addressbooks/owner/book.json"}}}
            ]}}
            """);

        assertThat(response.canonicalAddressBookURLs()).containsExactly(
            AddressBookURL.parse("owner/book"), AddressBookURL.parse("owner/book"));
    }

    @Test
    void shouldAcceptEmptyListing() {
        assertThat(parse("{\"_embedded\":{\"dav:addressbook\":[]}}").canonicalAddressBookURLs()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null", "not json", "{}", "{\"_embedded\":{\"dav:addressbook\":{}}}",
        "{\"_embedded\":{\"dav:addressbook\":[null]}}"})
    void shouldRejectInvalidListing(String payload) {
        assertThatThrownBy(() -> parse(payload)).isInstanceOf(DavClientException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "[]", "true", "5", "{\"href\":\"/addressbooks/owner/book\"}",
        "\"https://evil.example/addressbooks/owner/book\"", "\"//evil.example/addressbooks/owner/book\"",
        "\"/addressbooks/owner/book/card.vcf\"", "\"/calendars/owner/book\"", "\"\"", "\"/addressbooks/owner/..\"",
        "\"/addressbooks/owner/%2e%2e\"", "\"/addressbooks/owner/book%2fother\"", "\"/addressbooks/owner/book#fragment\"",
        "\"/addressbooks/owner//book\"", "\"/addressbooks/owner/book//\""})
    void shouldRejectEntireListingWhenOneSourceIsInvalid(String source) {
        String payload = """
            {"_embedded":{"dav:addressbook":[
              {"_links":{"self":{"href":"/addressbooks/home/contacts.json"}}},
              {"_links":{"self":{"href":"/addressbooks/home/mirror.json"}}, "openpaas:source":%s}
            ]}}
            """.formatted(source);

        assertThatThrownBy(() -> parse(payload)).isInstanceOf(DavClientException.class);
    }

    private AddressBookListResponse parse(String payload) {
        return AddressBookListResponse.parse(payload.getBytes(StandardCharsets.UTF_8));
    }
}
