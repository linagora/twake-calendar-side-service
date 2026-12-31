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

package com.linagora.calendar.storage.contactautocomplete;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class ContactIdTest {
    @ParameterizedTest
    @CsvSource({
        "/addressbooks/user/contacts/alice.vcf, alice.vcf",
        "https://dav.example.com/addressbooks/user/contacts/alice.vcf?version=1#contact, alice.vcf",
        "/addressbooks/user/contacts/Alice%20Example.vcf, Alice Example.vcf",
        "/addressbooks/user/contacts/%C3%A9lodie.vcf, élodie.vcf",
        "/addressbooks/user/contacts/alice+tag.vcf, alice+tag.vcf",
        "/addressbooks/user/contacts/alice%2Btag.vcf, alice+tag.vcf",
        "/addressbooks/user/contacts/alice%2520.vcf, alice%20.vcf"
    })
    void fromHrefShouldUseDecodedResourceFilename(String href, String filename) {
        assertThat(ContactId.fromHref(URI.create(href))).isEqualTo(new ContactId(filename));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/", "/addressbooks/user/contacts/", "/addressbooks/user/contacts/%20", "alice.vcf", "mailto:alice@example.com"})
    void fromHrefShouldRejectHrefWithoutResourceFilename(String href) {
        assertThatThrownBy(() -> ContactId.fromHref(URI.create(href)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Invalid contact href: %s", href);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/addressbooks/a/contacts/x%0Ay.vcf", "/addressbooks/a/contacts/x%0D%0Ay.vcf",
        "/addressbooks/a/contacts/x%1B%5B31my.vcf", "/addressbooks/a/contacts/x%00y.vcf", "/addressbooks/a/contacts/x%C2%85y.vcf"})
    void fromHrefShouldRejectFilenameWithControlCharacterWithoutQuotingIt(String href) {
        assertThatThrownBy(() -> ContactId.fromHref(URI.create(href)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Invalid contact href: %s", href)
            .message().doesNotContainPattern("\\p{Cntrl}");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    void shouldRejectBlankIdentifier(String value) {
        assertThatThrownBy(() -> new ContactId(value))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("contactId must not be blank");
    }
}
