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

import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.inject.Inject;

import com.google.common.base.Preconditions;
import com.google.common.collect.ImmutableSet;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSDomain;
import com.linagora.calendar.storage.OpenPaaSDomainDAO;
import com.linagora.calendar.storage.OpenPaaSUser;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Resolves the source address books, holding the contacts, that a requester may read.
 * <p>
 * The address books listed to the requester (personal, accepted shares, subscriptions) are read as the requester,
 * a mirror being replaced by its source: esn-sabre removes the mirror of a revoked share, and drops a
 * subscription when its source is unpublished or deleted. The domain address books ({@code dab},
 * {@code domain-members}) of the requester's domain are not listed: each one is kept when it answers 200 to a
 * request made as the requester, so that esn-sabre ACLs decide. A technical token never proves the requester's
 * read access.
 */
public class AddressBookSearchSourceResolver {
    private static final List<String> DOMAIN_ADDRESS_BOOK_IDS = List.of(
        CardDavClient.DOMAIN_ADDRESS_BOOK_ID, CardDavClient.DOMAIN_MEMBERS_ADDRESS_BOOK_ID);

    private final CardDavClient cardDavClient;
    private final OpenPaaSDomainDAO domainDAO;

    @Inject
    public AddressBookSearchSourceResolver(CardDavClient cardDavClient, OpenPaaSDomainDAO domainDAO) {
        this.cardDavClient = cardDavClient;
        this.domainDAO = domainDAO;
    }

    public Mono<Set<AddressBookURL>> resolve(OpenPaaSUser requester) {
        Preconditions.checkNotNull(requester, "requester must not be null");

        return Flux.concat(listedSources(requester), readableDomainAddressBooks(requester))
            .collect(ImmutableSet.toImmutableSet());
    }

    private Flux<AddressBookURL> listedSources(OpenPaaSUser requester) {
        return cardDavClient.listUserAddressBookSources(requester.username(), requester.id())
            .flatMapIterable(Map::values);
    }

    private Flux<AddressBookURL> readableDomainAddressBooks(OpenPaaSUser requester) {
        return Mono.justOrEmpty(requester.username().getDomainPart())
            .flatMap(domainDAO::retrieve)
            .flatMapMany(domain -> Flux.fromIterable(domainAddressBooks(domain)))
            .flatMapSequential(addressBook -> cardDavClient.isAddressBookReadable(requester.username(), addressBook)
                .filter(Boolean::booleanValue)
                .map(_ -> addressBook));
    }

    private static List<AddressBookURL> domainAddressBooks(OpenPaaSDomain domain) {
        return DOMAIN_ADDRESS_BOOK_IDS.stream()
            .map(addressBookId -> new AddressBookURL(domain.id(), addressBookId))
            .toList();
    }
}
