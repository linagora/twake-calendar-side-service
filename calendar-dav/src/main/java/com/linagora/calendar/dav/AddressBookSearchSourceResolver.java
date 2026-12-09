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

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.inject.Inject;

import com.google.common.base.Preconditions;
import com.google.common.collect.ImmutableSet;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSUser;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Resolves the address books a requester names into the source address books, holding the contacts, that the
 * requester may read.
 * <p>
 * A mirror listed under the requester (accepted share, subscription) is translated to its source. Every source
 * not owned by the requester (shared, subscribed, domain address book) is then checked by a request made as the
 * requester, so that esn-sabre ACLs decide: a technical token never proves the requester's read access.
 */
public class AddressBookSearchSourceResolver {
    private static final int READ_CHECK_CONCURRENCY = 8;

    private final CardDavClient cardDavClient;

    @Inject
    public AddressBookSearchSourceResolver(CardDavClient cardDavClient) {
        this.cardDavClient = cardDavClient;
    }

    public Mono<Set<AddressBookURL>> resolve(OpenPaaSUser requester, Collection<AddressBookURL> requestedAddressBooks) {
        Preconditions.checkNotNull(requester, "requester must not be null");
        Preconditions.checkNotNull(requestedAddressBooks, "requestedAddressBooks must not be null");

        if (requestedAddressBooks.isEmpty()) {
            return Mono.just(ImmutableSet.of());
        }
        return sourceByListedAddressBook(requester, requestedAddressBooks)
            .map(sources -> candidateSources(requester, requestedAddressBooks, sources))
            .flatMap(candidates -> keepReadable(requester, candidates));
    }

    private Mono<Map<AddressBookURL, AddressBookURL>> sourceByListedAddressBook(OpenPaaSUser requester,
                                                                                 Collection<AddressBookURL> requestedAddressBooks) {
        if (requestedAddressBooks.stream().noneMatch(addressBook -> isOwnedBy(requester, addressBook))) {
            return Mono.just(Map.of());
        }
        return cardDavClient.listUserAddressBookSources(requester.username(), requester.id());
    }

    /**
     * An address book under the requester's own base counts only when esn-sabre lists it to the requester: a
     * personal address book, or a mirror then replaced by its source.
     */
    private Set<AddressBookURL> candidateSources(OpenPaaSUser requester, Collection<AddressBookURL> requestedAddressBooks,
                                                 Map<AddressBookURL, AddressBookURL> sourceByListedAddressBook) {
        return requestedAddressBooks.stream()
            .flatMap(requested -> isOwnedBy(requester, requested)
                ? Stream.ofNullable(sourceByListedAddressBook.get(requested))
                : Stream.of(requested))
            .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private Mono<Set<AddressBookURL>> keepReadable(OpenPaaSUser requester, Set<AddressBookURL> candidates) {
        return Flux.fromIterable(candidates)
            .flatMapSequential(candidate -> isReadable(requester, candidate)
                .filter(Boolean::booleanValue)
                .map(_ -> candidate), READ_CHECK_CONCURRENCY)
            .collect(ImmutableSet.toImmutableSet());
    }

    private Mono<Boolean> isReadable(OpenPaaSUser requester, AddressBookURL candidate) {
        if (isOwnedBy(requester, candidate)) {
            return Mono.just(true);
        }
        return cardDavClient.isAddressBookReadable(requester.username(), candidate);
    }

    private static boolean isOwnedBy(OpenPaaSUser requester, AddressBookURL addressBook) {
        return addressBook.baseId().equals(requester.id());
    }
}
