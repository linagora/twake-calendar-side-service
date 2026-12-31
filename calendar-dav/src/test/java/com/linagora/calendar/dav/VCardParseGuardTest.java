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

package com.linagora.calendar.dav;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class VCardParseGuardTest {
    private static final String TOO_COSTLY = "Contact vCard has 100 LABEL and 101 ADR properties: too costly to parse";

    private static String card(String properties) {
        return "BEGIN:VCARD\r\nVERSION:3.0\r\nUID:a\r\nFN:Someone\r\n" + properties + "END:VCARD\r\n";
    }

    @Test
    void checkCanBeParsedShouldAcceptPairsAtTheLimit() {
        assertThatCode(() -> VCardParseGuard.checkCanBeParsed(card("ADR:;;s\r\n".repeat(100) + "LABEL:s\r\n".repeat(100))))
            .doesNotThrowAnyException();
    }

    @Test
    void checkCanBeParsedShouldRejectTooManyPairs() {
        assertThatThrownBy(() -> VCardParseGuard.checkCanBeParsed(card("ADR:;;s\r\n".repeat(101) + "LABEL:s\r\n".repeat(100))))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage(TOO_COSTLY);
    }

    @Test
    void checkCanBeParsedShouldRejectTooLongCards() {
        assertThatThrownBy(() -> VCardParseGuard.checkCanBeParsed("x".repeat(VCardParseGuard.MAX_CARD_DATA_LENGTH + 1)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Contact vCard of 1048577 characters exceeds 1048576");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "AGENT:BEGIN:VCARD\\nVERSION:3.0\\nFN:Nested\\nEND:VCARD\r\n",
        "item1.AGENT;VALUE=uri:https://example.com/agent.vcf\r\n",
        "AG\r\n ENT:BEGIN:VCARD\\nEND:VCARD\r\n"
    })
    void checkCanBeParsedShouldRejectAgentProperties(String property) {
        assertThatThrownBy(() -> VCardParseGuard.checkCanBeParsed(card(property)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Contact vCard with an AGENT property: not parsed");
    }

    @Test
    void checkLabelAddressPairsPerCardShouldAcceptManyOrdinaryCards() {
        String file = card("ADR:;;s\r\nLABEL:s\r\n").repeat(20_000);

        assertThatCode(() -> VCardParseGuard.checkLabelAddressPairsPerCard(file))
            .doesNotThrowAnyException();
    }

    @Test
    void checkLabelAddressPairsPerCardShouldRejectACostlyCardAmongOthers() {
        String file = card("ADR:;;s\r\nLABEL:s\r\n") + card("ADR:;;s\r\n".repeat(101) + "LABEL:s\r\n".repeat(100)) + card("");

        assertThatThrownBy(() -> VCardParseGuard.checkLabelAddressPairsPerCard(file))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage(TOO_COSTLY);
    }

    @Test
    void checkLabelAddressPairsPerCardShouldCountGroupedProperties() {
        String file = card("item1.ADR:;;s\r\n".repeat(101) + "item2.LABEL:s\r\n".repeat(100));

        assertThatThrownBy(() -> VCardParseGuard.checkLabelAddressPairsPerCard(file))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage(TOO_COSTLY);
    }

    @Test
    void checkLabelAddressPairsPerCardShouldCountFoldedPropertyNames() {
        String file = card("AD\r\n R:;;s\r\n".repeat(101) + "LAB\r\n\tEL:s\r\n".repeat(100));

        assertThatThrownBy(() -> VCardParseGuard.checkLabelAddressPairsPerCard(file))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage(TOO_COSTLY);
    }

    @Test
    void checkLabelAddressPairsPerCardShouldCountNestedCardsWithTheirParent() {
        String file = card("ADR:;;s\r\n".repeat(101) + "BEGIN:VCARD\r\n" + "LABEL:s\r\n".repeat(100) + "END:VCARD\r\n");

        assertThatThrownBy(() -> VCardParseGuard.checkLabelAddressPairsPerCard(file))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage(TOO_COSTLY);
    }

    @Test
    void checkLabelAddressPairsPerCardShouldCheckAnUnterminatedCard() {
        String file = "BEGIN:VCARD\r\nVERSION:3.0\r\n" + "ADR:;;s\r\n".repeat(101) + "LABEL:s\r\n".repeat(100);

        assertThatThrownBy(() -> VCardParseGuard.checkLabelAddressPairsPerCard(file))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage(TOO_COSTLY);
    }

    @Test
    void withoutEmbeddedVCardsShouldDropAnEscapedEmbeddedVCard() {
        String escaped = "AGENT:BEGIN:VCARD\\nVERSION:3.0\\n" + "ADR:;;s\\n".repeat(200) + "LABEL:s\\n".repeat(200) + "END:VCARD\r\n";

        assertThat(VCardParseGuard.withoutEmbeddedVCards(card(escaped)))
            .isEqualTo(card(""));
    }

    @Test
    void withoutEmbeddedVCardsShouldDropAFoldedEscapedEmbeddedVCard() {
        assertThat(VCardParseGuard.withoutEmbeddedVCards(card("item1.AGENT:BEGIN:VCARD\\nVERSION:3.0\\n\r\n ADR:;;s\\nEND:VCARD\r\n")))
            .isEqualTo(card(""));
    }

    @Test
    void withoutEmbeddedVCardsShouldDropTheVCardFollowingAnAgent() {
        String nested = "AGENT:\r\nBEGIN:VCARD\r\nVERSION:2.1\r\nAGENT:\r\nBEGIN:VCARD\r\nFN:Deep\r\nEND:VCARD\r\nFN:Nested\r\nEND:VCARD\r\n";

        assertThat(VCardParseGuard.withoutEmbeddedVCards(card(nested) + card("EMAIL:other@example.com\r\n")))
            .isEqualTo(card("") + card("EMAIL:other@example.com\r\n"));
    }

    @Test
    void withoutEmbeddedVCardsShouldKeepAnAgentGivenByItsUri() {
        String agent = "AGENT;VALUE=uri:https://example.com/agent.vcf\r\n";

        assertThat(VCardParseGuard.withoutEmbeddedVCards(card(agent)))
            .isEqualTo(card(agent));
    }

    @Test
    void withoutEmbeddedVCardsShouldKeepOtherLinesAsWritten() {
        String properties = "NOTE:a long\r\n  folded note\r\nEMAIL;TYPE=work:someone@example.com\r\n";

        assertThat(VCardParseGuard.withoutEmbeddedVCards(card(properties)))
            .isEqualTo(card(properties));
    }

    @Test
    void boundedWithoutEmbeddedVCardsShouldBoundTheLength() {
        assertThatThrownBy(() -> VCardParseGuard.boundedWithoutEmbeddedVCards("x".repeat(VCardParseGuard.MAX_CARD_DATA_LENGTH + 1)))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void boundedWithoutEmbeddedVCardsShouldNotCountThePairsOfEmbeddedVCards() {
        String escaped = "AGENT:BEGIN:VCARD\\nVERSION:3.0\\n" + "ADR:;;s\\n".repeat(200) + "LABEL:s\\n".repeat(200) + "END:VCARD\r\n";

        assertThat(VCardParseGuard.boundedWithoutEmbeddedVCards(card(escaped)))
            .isEqualTo(card(""));
    }
}
