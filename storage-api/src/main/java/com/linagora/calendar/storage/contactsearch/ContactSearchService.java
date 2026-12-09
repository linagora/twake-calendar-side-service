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

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Searches contacts within the collections (address books, ...) a caller names, each contact being identified
 * by its source collection and its resource id within that collection.
 */
public interface ContactSearchService {

    /**
     * Indexes the contact, replacing the whole representation previously indexed under the same identity.
     */
    Mono<Void> index(ContactSearchDocument document);

    Mono<Void> delete(ContactCollection collection, String contactId);

    Mono<Void> deleteAll(ContactCollection collection);

    /**
     * Contacts of the query collections whose display name or one of whose emails contains the query text,
     * case-insensitively, ordered by display name (contacts without one last), then collection type and id, then contact id.
     */
    Flux<ContactSearchDocument> search(ContactSearchQuery query);
}
