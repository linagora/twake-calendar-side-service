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
import java.util.Optional;
import java.util.Set;

import org.apache.james.core.MailAddress;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.contactsearch.ContactSearchDocument;

class ContactIndexingMessageTest {
    private static final AddressBookURL CONTACTS = new AddressBookURL(new OpenPaaSId("base"), "contacts");

    private static ContactIndexingMessage parse(String json) throws Exception {
        return ContactIndexingMessage.deserialize(json.getBytes(StandardCharsets.UTF_8));
    }

    @ParameterizedTest
    @ValueSource(strings = {"addressbooks/base/contacts/card.vcf", "/addressbooks/base/contacts/card.vcf"})
    void shouldIdentifyTheContactByAddressBookAndFileName(String path) throws Exception {
        ContactIndexingMessage message = parse("{\"path\": \"" + path + "\"}");

        assertThat(message.addressBookURL()).isEqualTo(CONTACTS);
        assertThat(message.contactId()).isEqualTo("card.vcf");
        assertThat(message.cardData()).isEmpty();
        assertThat(message.isMirror()).isFalse();
    }

    @Test
    void shouldPreserveSyncTokenAndEtag() throws Exception {
        ContactIndexingMessage message = parse("""
            {"path": "addressbooks/base/contacts/card.vcf", "syncToken": 12, "etag": "\\"abc\\""}
            """);

        assertThat(message.syncToken()).contains("12");
        assertThat(message.etag()).contains("\"abc\"");
    }

    @Test
    void shouldDetectMirrorMessages() throws Exception {
        ContactIndexingMessage message = parse("""
            {"path": "addressbooks/subscriber/subscription/card.vcf", "sourcePath": "addressbooks/base/contacts/card.vcf"}
            """);

        assertThat(message.isMirror()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{}",
        "[]",
        "{\"path\": \"\"}",
        "{\"path\": \"addressbooks/base/contacts\"}",
        "{\"path\": \"addressbooks/base/contacts/card.ics\"}",
        "{\"path\": \"addressbooks/base/contacts/sub/card.vcf\"}",
        "{\"path\": \"calendars/base/contacts/card.vcf\"}"
    })
    void shouldRejectMessagesWithoutAValidContactPath(String json) {
        assertThatThrownBy(() -> parse(json)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void documentShouldHoldTheDisplayNameAndEveryValidEmail() throws Exception {
        ContactIndexingMessage message = parse("""
            {"path": "addressbooks/base/contacts/file.vcf",
             "carddata": "BEGIN:VCARD\\r\\nVERSION:3.0\\r\\nUID:other-uid\\r\\nFN:Alice Cooper\\r\\nEMAIL:alice@domain.tld\\r\\nEMAIL:mailto:alice@other.tld\\r\\nEMAIL:not an email\\r\\nEND:VCARD\\r\\n"}
            """);

        assertThat(VCardContactSearchDocumentFactory.fromMessage(message))
            .isEqualTo(new ContactSearchDocument(CONTACTS, "file.vcf", Optional.of("Alice Cooper"),
                Set.of(new MailAddress("alice@domain.tld"), new MailAddress("alice@other.tld"))));
    }

    @Test
    void documentShouldFallBackToTheStructuredName() throws Exception {
        ContactIndexingMessage message = parse("""
            {"path": "addressbooks/base/contacts/file.vcf",
             "carddata": "BEGIN:VCARD\\r\\nVERSION:3.0\\r\\nN:Cooper;Alice;;;\\r\\nEND:VCARD\\r\\n"}
            """);

        assertThat(VCardContactSearchDocumentFactory.fromMessage(message))
            .isEqualTo(new ContactSearchDocument(CONTACTS, "file.vcf", Optional.of("Alice Cooper"), Set.of()));
    }

    @Test
    void documentShouldHaveNoDisplayNameWhenTheCardHasNone() throws Exception {
        ContactIndexingMessage message = parse("""
            {"path": "addressbooks/base/contacts/file.vcf",
             "carddata": "BEGIN:VCARD\\r\\nVERSION:3.0\\r\\nEMAIL:bob@domain.tld\\r\\nEND:VCARD\\r\\n"}
            """);

        assertThat(VCardContactSearchDocumentFactory.fromMessage(message))
            .isEqualTo(new ContactSearchDocument(CONTACTS, "file.vcf", Optional.empty(), Set.of(new MailAddress("bob@domain.tld"))));
    }

    @Test
    void documentShouldRequireCardData() throws Exception {
        ContactIndexingMessage message = parse("{\"path\": \"addressbooks/base/contacts/file.vcf\"}");

        assertThatThrownBy(() -> VCardContactSearchDocumentFactory.fromMessage(message))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
