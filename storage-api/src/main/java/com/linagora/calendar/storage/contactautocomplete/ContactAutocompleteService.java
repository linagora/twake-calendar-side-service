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

import java.util.Optional;

import org.apache.james.core.MailAddress;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public interface ContactAutocompleteService {
    /**
     * Creates or updates a contact; previous, when present, must have the same collection and contact ID as current.
     * Missing tokens bypass the version check and clear the stored token.
     */
    Mono<Void> index(ContactAutocompleteDocument current, Optional<ContactAutocompleteDocument> previous, Optional<Long> syncToken);

    /** Retains deletion markers to reject older changes. */
    Mono<Void> delete(ContactAutocompleteDocument previous, Optional<Long> syncToken);

    /** Writes without version checks; does not remove obsolete identifiers. */
    Mono<Void> reindex(ContactAutocompleteDocument document);

    /** Physically removes all documents, including deletion markers. */
    Mono<Void> deleteAll(ContactCollection collection);

    Flux<ContactAutocompleteDocument> list(ContactCollection collection);

    Mono<ContactAutocompleteDocument> get(ContactCollection collection, ContactId contactId);

    Flux<ContactAutocompleteDocument> findByEmail(ContactCollection collection, MailAddress email);

    Flux<ContactAutocompleteSuggestion> autocomplete(ContactAutocompleteQuery query);
}
