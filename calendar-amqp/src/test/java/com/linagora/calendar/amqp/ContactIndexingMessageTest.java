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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.contactautocomplete.ContactId;

class ContactIndexingMessageTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final String PATH = "/addressbooks/owner/book/contact-file.vcf";

    @ParameterizedTest
    @ValueSource(strings = {
        "/addressbooks/owner/book/contact-file.vcf",
        "addressbooks/owner/book/contact-file.vcf"
    })
    void shouldParseCanonicalPathAndPreserveFilename(String path) throws Exception {
        ContactIndexingMessage message = ContactIndexingMessage.deserialize(OBJECT_MAPPER.writeValueAsBytes(Map.of(
            "path", path)));

        assertThat(message.addressBookURL()).isEqualTo(new AddressBookURL(new OpenPaaSId("owner"), "book"));
        assertThat(message.contactId()).isEqualTo(new ContactId("contact-file.vcf"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "Jane Doe.vcf",
        "Nguyễn.vcf",
        "100%.vcf",
        "literal%2f.vcf",
        "bad%00.vcf",
        "name?#.vcf",
        "😀.vcf",
        "contact",
        "contact.ics",
        "contact.VCF",
        "contact.vcf?query=1",
        "contact.vcf#fragment",
        "Nguyễn 100%",
        "resource.with.other.extension"
    })
    void shouldPreserveDecodedSabreResourceFilename(String filename) throws Exception {
        ContactIndexingMessage message = ContactIndexingMessage.deserialize(OBJECT_MAPPER.writeValueAsBytes(Map.of(
            "path", "/addressbooks/owner/book/" + filename)));

        assertThat(message.contactId()).isEqualTo(new ContactId(filename));
        assertThat(java.net.URI.create(message.contactPath()).getPath()).isEqualTo("/addressbooks/owner/book/" + filename);
    }

    @ParameterizedTest
    @ValueSource(strings = {"contact", "contact.ics", "contact.VCF", "Nguyễn 100%", "contact.vcf"})
    void constructorShouldPreserveResourceNameWithoutRequiringASuffix(String filename) {
        ContactIndexingMessage message = new ContactIndexingMessage(
            new AddressBookURL(new OpenPaaSId("owner"), "book"), new ContactId(filename),
            Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());

        assertThat(message.contactId().value()).isEqualTo(filename);
        assertThat(java.net.URI.create(message.contactPath()).getPath()).isEqualTo("/addressbooks/owner/book/" + filename);
    }

    @ParameterizedTest
    @ValueSource(strings = {".", "..", "a/b", "a\\b", "bad\n", "bad\0"})
    void constructorShouldStillRejectUnsafeResourceNames(String filename) {
        assertThatThrownBy(() -> new ContactIndexingMessage(
            new AddressBookURL(new OpenPaaSId("owner"), "book"), new ContactId(filename),
            Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldEncodeDecodedCustomBookIdExactlyOnce() throws Exception {
        ContactIndexingMessage message = ContactIndexingMessage.deserialize(OBJECT_MAPPER.writeValueAsBytes(Map.of(
            "path", "/addressbooks/owner/Đồng nghiệp 100%/Jane Doe.vcf")));

        assertThat(message.addressBookURL().asUri().getPath()).isEqualTo("/addressbooks/owner/Đồng nghiệp 100%");
        assertThat(message.contactId().value()).isEqualTo("Jane Doe.vcf");
        assertThat(message.addressBookURL().asUri().toASCIIString())
            .contains("%25")
            .doesNotContain(" ");
    }

    @Test
    void shouldNotNormalizeUnicodeInCollectionIdentity() throws Exception {
        String bookName = "Cafe\u0301";
        ContactIndexingMessage message = ContactIndexingMessage.deserialize(OBJECT_MAPPER.writeValueAsBytes(Map.of(
            "path", "/addressbooks/owner/" + bookName + "/contact.vcf")));

        assertThat(message.addressBookURL().asUri().getPath()).isEqualTo("/addressbooks/owner/" + bookName);
        assertThat(message.addressBookURL().addressBookId()).isEqualTo("Cafe%CC%81");
    }

    @Test
    void shouldPreserveCurrentAndPreviousCards() throws Exception {
        ContactIndexingMessage message = ContactIndexingMessage.deserialize(OBJECT_MAPPER.writeValueAsBytes(Map.of(
            "path", PATH,
            "carddata", "BEGIN:VCARD\r\nFN:New name\r\nEND:VCARD",
            "oldcarddata", "BEGIN:VCARD\r\nFN:Old name\r\nEND:VCARD")));

        assertThat(message.cardData()).contains("BEGIN:VCARD\r\nFN:New name\r\nEND:VCARD");
        assertThat(message.oldCardData()).contains("BEGIN:VCARD\r\nFN:Old name\r\nEND:VCARD");
        assertThat(message.requireCardData()).isEqualTo(message.cardData().orElseThrow());
        assertThat(message.requireOldCardData()).isEqualTo(message.oldCardData().orElseThrow());
    }

    @Test
    void shouldRecognizeMirrorWithoutReplacingItsPath() throws Exception {
        ContactIndexingMessage message = ContactIndexingMessage.deserialize(OBJECT_MAPPER.writeValueAsBytes(Map.of(
            "path", PATH,
            "sourcePath", "/addressbooks/source/original/source-file.vcf")));

        assertThat(message.isMirror()).isTrue();
        assertThat(message.sourcePath()).contains("/addressbooks/source/original/source-file.vcf");
        assertThat(message.contactId()).isEqualTo(new ContactId("contact-file.vcf"));
        assertThat(message.addressBookURL()).isEqualTo(new AddressBookURL(new OpenPaaSId("owner"), "book"));
    }

    @Test
    void shouldAllowMissingOptionalFieldsButRequireCardsForIndexing() throws Exception {
        ContactIndexingMessage message = deserialize("{\"path\":\"" + PATH + "\"}");

        assertThat(message.cardData()).isEmpty();
        assertThat(message.oldCardData()).isEmpty();
        assertThat(message.sourcePath()).isEmpty();
        assertThat(message.syncToken()).isEmpty();
        assertThat(message.isMirror()).isFalse();
        assertThatThrownBy(message::requireCardData).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(message::requireOldCardData).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldAllowNullOptionalFields() throws Exception {
        ContactIndexingMessage message = deserialize("""
            {
                "path": "/addressbooks/owner/book/contact-file.vcf",
                "carddata": null,
                "oldcarddata": null,
                "sourcePath": null,
                "syncToken": null
            }
            """);

        assertThat(message.cardData()).isEmpty();
        assertThat(message.oldCardData()).isEmpty();
        assertThat(message.sourcePath()).isEmpty();
        assertThat(message.syncToken()).isEmpty();
        assertThat(message.isMirror()).isFalse();
    }

    @Test
    void shouldTreatBlankOptionalTextAsAbsent() throws Exception {
        ContactIndexingMessage message = deserialize("""
            {
                "path": "/addressbooks/owner/book/contact-file.vcf",
                "carddata": " ",
                "oldcarddata": " ",
                "sourcePath": " "
            }
            """);

        assertThat(message.cardData()).isEmpty();
        assertThat(message.oldCardData()).isEmpty();
        assertThat(message.isMirror()).isFalse();
        assertThatThrownBy(message::requireCardData).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(message::requireOldCardData).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "0",
        "42",
        "9223372036854775807",
        "\"0\"",
        "\"42\"",
        "\"9223372036854775807\""
    })
    void shouldParseNonNegativeIntegralSyncToken(String token) throws Exception {
        ContactIndexingMessage message = deserialize("{\"path\":\"" + PATH + "\",\"syncToken\":" + token + "}");

        assertThat(message.syncToken()).contains(Long.parseLong(token.replace("\"", "")));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "-1",
        "\"-1\"",
        "1.5",
        "1.0",
        "1e2",
        "true",
        "false",
        "{}",
        "[]",
        "\"not-a-token\"",
        "\"1.5\"",
        "\"+1\"",
        "\"1e2\"",
        "\" 42 \"",
        "\"\"",
        "\" \"",
        "9223372036854775808",
        "\"9223372036854775808\""
    })
    void shouldRejectInvalidSyncToken(String token) {
        assertThatThrownBy(() -> deserialize("{\"path\":\"" + PATH + "\",\"syncToken\":" + token + "}"))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldNotIncludeCardDataInJsonParseErrors() {
        String secret = "secret@example.com";
        String malformed = "{\"path\":\"" + PATH + "\",\"carddata\":\"" + secret + "\" \"broken";

        assertThatThrownBy(() -> deserialize(malformed))
            .isInstanceOfSatisfying(IllegalArgumentException.class, error -> {
                for (Throwable current = error; current != null; current = current.getCause()) {
                    assertThat(current).hasMessageNotContaining(secret);
                }
            });
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "",
        "not-json",
        "{",
        "[]",
        "null",
        "42",
        "true",
        "\"text\"",
        "{}",
        "{\"path\":null}",
        "{\"path\":42}",
        "{\"path\":true}",
        "{\"path\":{}}",
        "{\"path\":[]}"
    })
    void shouldRejectInvalidJsonOrMissingTextPath(String json) {
        assertThatThrownBy(() -> deserialize(json)).isInstanceOf(Exception.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "",
        "/calendars/owner/book/contact.vcf",
        "/addressbooks/owner/book",
        "/addressbooks/owner/book/",
        "/addressbooks/owner/book/.",
        "/addressbooks/owner/book/..",
        "/addressbooks/owner/book/contact/extra",
        "/addressbooks/owner/book/contact.vcf/extra",
        "/addressbooks/owner/book/contact.vcf/",
        "//addressbooks/owner/book/contact.vcf",
        "/addressbooks//owner/book/contact.vcf",
        "/addressbooks/owner//book/contact.vcf",
        "/addressbooks/owner/book//contact.vcf",
        "/addressbooks/owner/book/../contact.vcf",
        "/addressbooks/../book/contact.vcf",
        "/addressbooks/owner/../contact.vcf",
        "/addressbooks/owner/book/a\\b.vcf",
        "/addressbooks/owner/book/bad\n.vcf",
        "/addressbooks/owner/book/bad\0.vcf",
        "/addressbooks/owner%2Fother/book/contact.vcf",
        "/addressbooks/owner/book/bad\n",
        "/addressbooks/owner/book/bad\0"
    })
    void shouldRejectInvalidContactPath(String path) {
        assertThatThrownBy(() -> ContactIndexingMessage.deserialize(OBJECT_MAPPER.writeValueAsBytes(Map.of("path", path))))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "/addressbooks/owner/book/bad\n.vcf",
        "/addressbooks/owner/book/bad\r\nforged.vcf",
        "/addressbooks/owner/book/bad\u001B[31m.vcf",
        "/addressbooks/owner/book/bad\0.vcf",
        "/addressbooks/owner/book/bad\n.vcf/extra"
    })
    void shouldNotQuoteControlCharactersWhenRejectingContactPath(String path) {
        assertThatThrownBy(() -> ContactIndexingMessage.deserialize(OBJECT_MAPPER.writeValueAsBytes(Map.of("path", path))))
            .isInstanceOf(IllegalArgumentException.class)
            .message().doesNotContainPattern("\\p{Cntrl}");
    }

    @ParameterizedTest
    @ValueSource(strings = {"carddata", "oldcarddata", "sourcePath", "etag"})
    void shouldRejectNonStringTextFields(String field) {
        for (String value : new String[] {"42", "true", "{}", "[]"}) {
            assertThatThrownBy(() -> deserialize("{\"path\":\"" + PATH + "\",\"" + field + "\":" + value + "}"))
                .as("%s must not accept %s", field, value)
                .isInstanceOf(IllegalArgumentException.class);
        }
    }

    private ContactIndexingMessage deserialize(String json) throws Exception {
        return ContactIndexingMessage.deserialize(json.getBytes(StandardCharsets.UTF_8));
    }
}
