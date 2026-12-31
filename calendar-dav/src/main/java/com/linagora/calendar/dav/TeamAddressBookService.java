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

import java.util.Optional;

import jakarta.inject.Inject;

import org.apache.james.core.Domain;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.linagora.calendar.dav.CardDavClient.AddressBookPropertiesUpdate;
import com.linagora.calendar.storage.MemoryTombstoneRepository;
import com.linagora.calendar.storage.OpenPaaSDomain;
import com.linagora.calendar.storage.OpenPaaSDomainDAO;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.TeamAddressBookNotFoundException;
import com.linagora.calendar.storage.TeamAddressBookRepository;
import com.linagora.calendar.storage.TombstoneRepository;
import com.linagora.calendar.storage.TombstoneRepository.Tombstone;
import com.linagora.calendar.storage.exception.DomainNotFoundException;
import com.linagora.calendar.storage.model.TeamAddressBook;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public class TeamAddressBookService {
    private static final Logger LOGGER = LoggerFactory.getLogger(TeamAddressBookService.class);

    private final OpenPaaSDomainDAO domainDAO;
    private final TeamAddressBookRepository repository;
    private final CardDavClient cardDavClient;
    private final TombstoneRepository tombstones;

    public TeamAddressBookService(OpenPaaSDomainDAO domainDAO, TeamAddressBookRepository repository,
                                  CardDavClient cardDavClient) {
        this(domainDAO, repository, cardDavClient, new MemoryTombstoneRepository());
    }

    @Inject
    public TeamAddressBookService(OpenPaaSDomainDAO domainDAO, TeamAddressBookRepository repository,
                                  CardDavClient cardDavClient, TombstoneRepository tombstones) {
        this.domainDAO = domainDAO;
        this.repository = repository;
        this.cardDavClient = cardDavClient;
        this.tombstones = tombstones;
    }

    public Mono<TeamAddressBook> create(Domain domainName, String displayName, Optional<String> description) {
        return resolveDomain(domainName)
            .flatMap(domain -> repository.create(domain.id(), displayName))
            .flatMap(book -> cardDavClient.listDomainAddressBooksAsBytes(book.domainId(), book.id())
                .then(Mono.defer(() -> cardDavClient.updateAddressBookProperties(book.domainId(), book.addressBookURL(),
                    new AddressBookPropertiesUpdate(Optional.of(displayName), description))))
                .onErrorResume(error -> rollbackCreation(book, error))
                .thenReturn(book));
    }

    private Mono<Void> rollbackCreation(TeamAddressBook book, Throwable originalError) {
        return cardDavClient.deleteDomainAddressBook(book.domainId(), book.addressBookURL())
            .onErrorResume(error -> {
                LOGGER.error("Failed to roll back DAV book '{}' in domain '{}'", book.id(), book.domainId(), error);
                return Mono.empty();
            })
            .then(Mono.defer(() -> deleteMetadata(book)))
            .onErrorResume(error -> {
                LOGGER.error("Failed to roll back metadata of team address book '{}'", book.id(), error);
                return Mono.empty();
            })
            .then(Mono.error(originalError));
    }

    public Flux<JsonNode> list(Domain domainName) {
        return resolveDomain(domainName)
            .flatMapMany(domain -> repository.listByDomain(domain.id()))
            .concatMap(this::fetchMetadata);
    }

    public Mono<TeamAddressBook> retrieve(Domain domainName, OpenPaaSId id) {
        return resolveDomain(domainName)
            .flatMap(domain -> repository.retrieve(id)
                .filter(book -> book.domainId().equals(domain.id()))
                .switchIfEmpty(Mono.error(() -> new TeamAddressBookNotFoundException(id))));
    }

    public Mono<JsonNode> details(Domain domainName, OpenPaaSId id) {
        return retrieve(domainName, id).flatMap(this::fetchMetadata);
    }

    private Mono<JsonNode> fetchMetadata(TeamAddressBook book) {
        return cardDavClient.fetchAddressBookMetadata(book.domainId(), book.addressBookURL())
            .switchIfEmpty(Mono.error(() -> new TeamAddressBookNotFoundException(book.id())));
    }

    public Mono<Void> update(Domain domainName, OpenPaaSId id, AddressBookPropertiesUpdate update) {
        return retrieve(domainName, id)
            .flatMap(book -> cardDavClient.updateAddressBookProperties(book.domainId(), book.addressBookURL(), update)
                .then(Mono.defer(() -> update.name()
                    .map(name -> repository.updateDisplayName(book.id(), name).then())
                    .orElseGet(Mono::empty)))
                .doOnError(error -> LOGGER.error("Failed to update team address book '{}' in domain '{}'", book.id(), book.domainId(), error)));
    }

    public Mono<Void> delete(Domain domainName, OpenPaaSId id) {
        return resolveDomain(domainName)
            .flatMap(domain -> repository.retrieve(id)
                .filter(book -> book.domainId().equals(domain.id()))
                .flatMap(book -> cardDavClient.deleteDomainAddressBook(book.domainId(), book.addressBookURL())
                    .then(Mono.defer(() -> deleteMetadata(book)))
                    .doOnError(error -> LOGGER.error("Failed to delete team address book '{}' in domain '{}'", book.id(), book.domainId(), error))))
            .then();
    }

    private Mono<Void> deleteMetadata(TeamAddressBook book) {
        // A delayed Sabre deletion only carries the path. Keep its routing key before removing the book.
        return tombstones.save(Tombstone.addressBook(book.addressBookURL(), book.domainId()))
            .then(Mono.defer(() -> repository.delete(book.id())));
    }

    private Mono<OpenPaaSDomain> resolveDomain(Domain domainName) {
        return domainDAO.retrieve(domainName)
            .switchIfEmpty(Mono.error(() -> new DomainNotFoundException(domainName)));
    }
}
