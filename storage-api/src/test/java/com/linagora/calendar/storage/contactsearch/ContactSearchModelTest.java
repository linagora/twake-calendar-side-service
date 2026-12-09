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

package com.linagora.calendar.storage.contactsearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.linagora.calendar.storage.AddressBookURL;

class ContactSearchModelTest {
    private static final ContactCollection BOOK = ContactCollection.addressBook(AddressBookURL.parse("/addressbooks/base/contacts"));

    @ParameterizedTest
    @ValueSource(ints = {0, -1, ContactSearchQuery.MAX_LIMIT + 1})
    void queryShouldRejectALimitOutOfBounds(int limit) {
        assertThatThrownBy(() -> new ContactSearchQuery("text", Set.of(BOOK), limit))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void queryShouldRejectNullText() {
        assertThatThrownBy(() -> new ContactSearchQuery(null, Set.of(BOOK), 10))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void queryShouldNormalizeItsText() {
        assertThat(new ContactSearchQuery("  Alice MARTIN ", Set.of(BOOK), 10).normalizedText())
            .isEqualTo("alice martin");
    }

    @Test
    void blankQueryShouldMatchEverything() {
        assertThat(new ContactSearchQuery("  ", Set.of(BOOK), 10).matchesEverything()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " "})
    void documentShouldRejectABlankContactId(String contactId) {
        assertThatThrownBy(() -> new ContactSearchDocument(BOOK, contactId, "Alice", Set.of()))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void documentShouldTreatABlankDisplayNameAsAbsent() {
        assertThat(new ContactSearchDocument(BOOK, "alice", " ", Set.of()).displayName()).isEmpty();
    }

    @Test
    void addressBookCollectionShouldBeIdentifiedByTheAddressBookUri() {
        assertThat(BOOK).isEqualTo(new ContactCollection(ContactCollection.Type.ADDRESS_BOOK, "/addressbooks/base/contacts"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " "})
    void collectionShouldRejectABlankId(String id) {
        assertThatThrownBy(() -> new ContactCollection(ContactCollection.Type.ADDRESS_BOOK, id))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void collectionShouldRejectAMissingType() {
        assertThatThrownBy(() -> new ContactCollection(null, "/addressbooks/base/contacts"))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void documentShouldAcceptAMissingDisplayName() {
        assertThat(new ContactSearchDocument(BOOK, "alice", Optional.empty(), Set.of()).displayName()).isEmpty();
    }
}
