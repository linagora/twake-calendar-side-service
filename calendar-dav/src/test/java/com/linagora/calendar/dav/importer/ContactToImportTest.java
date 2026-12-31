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

package com.linagora.calendar.dav.importer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ContactToImportTest {

    @Test
    void parseShouldSkipPropertiesWithEmptyName() {
        byte[] vcard = "BEGIN:VCARD\r\nVERSION:4.0\r\nFN:Someone\r\n:broken line\r\nEND:VCARD\r\n".getBytes(StandardCharsets.UTF_8);

        assertThat(ContactToImport.parse(vcard)).hasSize(1);
    }

    @Test
    void parseShouldKeepValidPropertiesWhenSomeCannotBeWritten() {
        byte[] vcard = "BEGIN:VCARD\r\nVERSION:4.0\r\nFN:Someone\r\n:broken line\r\nEND:VCARD\r\n".getBytes(StandardCharsets.UTF_8);

        List<ContactToImport> contacts = ContactToImport.parse(vcard);

        assertThat(new String(contacts.getFirst().payload(), StandardCharsets.UTF_8))
            .contains("FN:Someone")
            .doesNotContain("broken line");
    }

    @Test
    void parseShouldSkipPropertiesWithInvalidName() {
        byte[] vcard = "BEGIN:VCARD\r\nVERSION:4.0\r\nFN:Someone\r\n.SION:value\r\nEND:VCARD\r\n".getBytes(StandardCharsets.UTF_8);

        assertThat(ContactToImport.parse(vcard)).hasSize(1);
    }

    @Test
    void parseShouldImportOtherContactsWhenOneHasAnUnwritableProperty() {
        byte[] vcard = ("BEGIN:VCARD\r\nVERSION:4.0\r\nFN:Someone\r\n:broken line\r\nEND:VCARD\r\n"
            + "BEGIN:VCARD\r\nVERSION:4.0\r\nFN:Other\r\nEND:VCARD\r\n").getBytes(StandardCharsets.UTF_8);

        assertThat(ContactToImport.parse(vcard)).hasSize(2);
    }

    @Test
    void parseShouldPreserveValidContacts() {
        byte[] vcard = "BEGIN:VCARD\r\nVERSION:4.0\r\nUID:abc\r\nFN:Someone\r\nEMAIL:someone@example.com\r\nEND:VCARD\r\n".getBytes(StandardCharsets.UTF_8);

        List<ContactToImport> contacts = ContactToImport.parse(vcard);

        assertThat(new String(contacts.getFirst().payload(), StandardCharsets.UTF_8))
            .contains("FN:Someone")
            .contains("EMAIL:someone@example.com");
    }

    @ParameterizedTest
    @CsvSource({"3.0, 40", "2.1, 20000"})
    void parseShouldDropEmbeddedVCardsWhateverTheirDepth(String version, int depth) {
        String vcard = "BEGIN:VCARD\r\nVERSION:" + version + "\r\nFN:Someone\r\n"
            + "AGENT:\r\nBEGIN:VCARD\r\n".repeat(depth)
            + "END:VCARD\r\n".repeat(depth)
            + "EMAIL:someone@example.com\r\nEND:VCARD\r\n";

        List<ContactToImport> contacts = assertTimeoutPreemptively(Duration.ofSeconds(20),
            () -> ContactToImport.parse(vcard.getBytes(StandardCharsets.UTF_8)));

        assertThat(contacts).singleElement()
            .satisfies(contact -> assertThat(new String(contact.payload(), StandardCharsets.UTF_8))
                .contains("FN:Someone")
                .contains("EMAIL:someone@example.com")
                .doesNotContain("AGENT"));
    }

    @Test
    void parseShouldKeepAnAgentGivenByItsUri() {
        byte[] vcard = "BEGIN:VCARD\r\nVERSION:3.0\r\nFN:Someone\r\nAGENT;VALUE=uri:https://example.com/agent.vcf\r\nEND:VCARD\r\n"
            .getBytes(StandardCharsets.UTF_8);

        assertThat(new String(ContactToImport.parse(vcard).getFirst().payload(), StandardCharsets.UTF_8))
            .contains("https://example.com/agent.vcf");
    }

    @Test
    void parseShouldBoundLabelAddressMatching() {
        // The types differ, so that no LABEL ever matches an ADR: every pair is compared
        String card = "BEGIN:VCARD\r\nVERSION:3.0\r\nUID:a\r\nFN:Someone\r\n"
            + "ADR;TYPE=home:;;s\r\n".repeat(25_000)
            + "LABEL;TYPE=work:s\r\n".repeat(25_000)
            + "END:VCARD\r\n";

        assertTimeoutPreemptively(Duration.ofSeconds(5), () ->
            assertThatThrownBy(() -> ContactToImport.parse(card.getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(IllegalArgumentException.class));
    }

    @Test
    void parseShouldDropTheLabelsAndAddressesOfAnEscapedEmbeddedVCard() {
        String card = "BEGIN:VCARD\r\nVERSION:3.0\r\nUID:a\r\nFN:Someone\r\n"
            + "AGENT:BEGIN:VCARD\\nVERSION:3.0\\n"
            + "ADR;TYPE=home:;;s\\n".repeat(25_000)
            + "LABEL;TYPE=work:s\\n".repeat(25_000)
            + "END:VCARD\r\n"
            + "EMAIL:someone@example.com\r\nEND:VCARD\r\n";

        List<ContactToImport> contacts = assertTimeoutPreemptively(Duration.ofSeconds(5),
            () -> ContactToImport.parse(card.getBytes(StandardCharsets.UTF_8)));

        assertThat(contacts).singleElement()
            .satisfies(contact -> assertThat(new String(contact.payload(), StandardCharsets.UTF_8))
                .contains("EMAIL:someone@example.com")
                .doesNotContain("AGENT")
                .doesNotContain("LABEL"));
    }

    @Test
    void parseShouldAcceptManyOrdinaryContacts() {
        String card = "BEGIN:VCARD\r\nVERSION:3.0\r\nFN:Someone\r\nADR;TYPE=home:;;s\r\nLABEL;TYPE=home:s\r\nEND:VCARD\r\n";

        assertThat(ContactToImport.parse(card.repeat(500).getBytes(StandardCharsets.UTF_8))).hasSize(500);
    }
}
