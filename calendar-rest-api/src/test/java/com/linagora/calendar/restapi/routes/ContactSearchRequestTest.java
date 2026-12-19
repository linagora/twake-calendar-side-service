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

package com.linagora.calendar.restapi.routes;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import com.linagora.calendar.restapi.routes.ContactSearchRoute.SearchRequest;
import com.linagora.calendar.restapi.routes.ContactSearchRoute.SearchRequest.AddressBookRef;

class ContactSearchRequestTest {
    @Test
    void addressBooksShouldKeepTheFirstOfEachRequestedBookInOrder() {
        AddressBookRef collected = new AddressBookRef("user-2", "collected");
        AddressBookRef contacts = new AddressBookRef("user-1", "contacts");
        AddressBookRef otherContacts = new AddressBookRef("user-2", "contacts");

        assertThat(new SearchRequest("query", List.of(collected, contacts, collected, otherContacts, contacts), 30, 0).addressBooks())
            .containsExactly(collected, contacts, otherContacts);
    }

    @Test
    void addressBooksShouldKeepEachDistinctBook() {
        List<AddressBookRef> books = Stream.of("Aa", "BB")
            .flatMap(first -> Stream.of("Aa", "BB").map(second -> first + second))
            .flatMap(prefix -> Stream.of("Aa", "BB").flatMap(first -> Stream.of("Aa", "BB").map(second -> prefix + first + second)))
            .map(id -> new AddressBookRef("user", id))
            .toList();

        assertThat(new SearchRequest("query", Stream.concat(books.stream(), books.stream()).toList(), 30, 0).addressBooks())
            .containsExactlyElementsOf(books);
    }

    @Test
    void addressBookOrderShouldSupportMissingIds() {
        AddressBookRef missing = new AddressBookRef(null, null);
        AddressBookRef withoutUser = new AddressBookRef(null, "contacts");
        AddressBookRef withoutBook = new AddressBookRef("user", null);
        AddressBookRef complete = new AddressBookRef("user", "contacts");

        assertThat(Stream.of(complete, withoutBook, withoutUser, missing).sorted())
            .containsExactly(missing, withoutUser, withoutBook, complete);
    }
}
