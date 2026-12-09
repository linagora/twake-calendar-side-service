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

import com.linagora.calendar.storage.AddressBookURL;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Searches contacts within the address books a caller names, each contact being identified by its source
 * address book and its resource id within that book.
 */
public interface ContactSearchService {

    /**
     * Indexes the contact, replacing the whole representation previously indexed under the same identity.
     */
    Mono<Void> index(ContactSearchDocument document);

    Mono<Void> delete(AddressBookURL addressBookURL, String contactId);

    Mono<Void> deleteAll(AddressBookURL addressBookURL);

    /**
     * Contacts of the query address books whose display name or one of whose emails contains the query text,
     * case-insensitively, ordered by display name (contacts without one last), then address book, then contact id.
     */
    Flux<ContactSearchDocument> search(ContactSearchQuery query);
}
