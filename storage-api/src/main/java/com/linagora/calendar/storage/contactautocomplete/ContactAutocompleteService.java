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

import org.apache.james.core.MailAddress;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public interface ContactAutocompleteService {
    Mono<Void> index(ContactAutocompleteDocument document);

    Mono<Void> delete(ContactCollection collection, ContactId contactId);

    Mono<Void> deleteAll(ContactCollection collection);

    Flux<ContactAutocompleteDocument> list(ContactCollection collection);

    Mono<ContactAutocompleteDocument> get(ContactCollection collection, ContactId contactId);

    Flux<ContactAutocompleteDocument> findByEmail(ContactCollection collection, MailAddress email);

    Flux<ContactAutocompleteSuggestion> autocomplete(ContactAutocompleteQuery query);
}
