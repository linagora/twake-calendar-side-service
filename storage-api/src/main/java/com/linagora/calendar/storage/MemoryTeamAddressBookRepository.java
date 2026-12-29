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

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.linagora.calendar.storage.model.TeamAddressBook;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public class MemoryTeamAddressBookRepository implements TeamAddressBookRepository {
    private final Map<OpenPaaSId, TeamAddressBook> teamAddressBooks = new ConcurrentHashMap<>();

    @Override
    public Mono<TeamAddressBook> create(OpenPaaSId domainId, String displayName) {
        return Mono.fromCallable(() -> {
            TeamAddressBook teamAddressBook = new TeamAddressBook(new OpenPaaSId(UUID.randomUUID().toString()), domainId, displayName);
            teamAddressBooks.put(teamAddressBook.id(), teamAddressBook);
            return teamAddressBook;
        });
    }

    @Override
    public Mono<Void> delete(OpenPaaSId id) {
        return Mono.fromRunnable(() -> teamAddressBooks.computeIfPresent(id,
            (ignored, existing) -> existing.deleted()
                ? existing
                : new TeamAddressBook(existing.id(), existing.domainId(), existing.displayName(), true, Instant.now())));
    }

    @Override
    public Mono<TeamAddressBook> retrieve(OpenPaaSId id) {
        return Mono.fromCallable(() -> teamAddressBooks.get(id));
    }

    @Override
    public Flux<TeamAddressBook> listByDomain(OpenPaaSId domainId) {
        return Flux.defer(() -> Flux.fromIterable(teamAddressBooks.values())
            .filter(teamAddressBook -> teamAddressBook.domainId().equals(domainId))
            .filter(teamAddressBook -> !teamAddressBook.deleted()));
    }

    @Override
    public Mono<TeamAddressBook> updateDisplayName(OpenPaaSId id, String displayName) {
        return Mono.fromCallable(() -> Optional.ofNullable(teamAddressBooks.computeIfPresent(id,
                (ignored, existing) -> {
                    if (existing.deleted()) {
                        throw new TeamAddressBookNotFoundException(id);
                    }
                    return new TeamAddressBook(existing.id(), existing.domainId(), displayName);
                }))
            .orElseThrow(() -> new TeamAddressBookNotFoundException(id)));
    }
}
