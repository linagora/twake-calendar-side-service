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

package com.linagora.calendar.storage;

import com.linagora.calendar.storage.model.TeamAddressBook;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public interface TeamAddressBookRepository {
    Mono<TeamAddressBook> create(OpenPaaSId domainId, String displayName);

    Mono<TeamAddressBook> retrieve(OpenPaaSId id);

    Flux<TeamAddressBook> listByDomain(OpenPaaSId domainId);

    Mono<TeamAddressBook> updateDisplayName(OpenPaaSId id, String displayName);

    /**
     * Soft-deletes the address book. The tombstone is retained temporarily for asynchronous cleanup.
     */
    Mono<Void> delete(OpenPaaSId id);
}
