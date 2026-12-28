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
 *                                                                  *
 *  https://www.gnu.org/licenses/agpl-3.0.en.html                   *
 ********************************************************************/

package com.linagora.calendar.dav;

import java.util.Set;

import jakarta.inject.Inject;

import com.google.common.base.Preconditions;
import com.google.common.collect.ImmutableSet;
import com.linagora.calendar.storage.OpenPaaSDomain;
import com.linagora.calendar.storage.OpenPaaSDomainDAO;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Resolves canonical collections from Sabre home listings filtered by the requester's read privileges. */
public class SabreContactSearchSourceResolver implements ContactSearchSourceResolver {
    private final CardDavClient cardDavClient;
    private final OpenPaaSDomainDAO domainDAO;
    private final ContactCollectionResolver collectionResolver;

    @Inject
    public SabreContactSearchSourceResolver(CardDavClient cardDavClient,
                                            OpenPaaSDomainDAO domainDAO,
                                            ContactCollectionResolver collectionResolver) {
        this.cardDavClient = cardDavClient;
        this.domainDAO = domainDAO;
        this.collectionResolver = collectionResolver;
    }

    @Override
    public Mono<Set<ContactCollection>> resolve(OpenPaaSUser requester) {
        Preconditions.checkNotNull(requester, "requester must not be null");
        return resolveRequesterDomainId(requester)
            .flatMap(domainId -> resolveCanonicalCollections(requester, domainId));
    }

    private Mono<OpenPaaSId> resolveRequesterDomainId(OpenPaaSUser requester) {
        return Mono.justOrEmpty(requester.username().getDomainPart())
            .switchIfEmpty(Mono.error(() -> new IllegalArgumentException("Missing requester domain")))
            .flatMap(domainDAO::retrieve)
            .switchIfEmpty(Mono.error(() -> new IllegalArgumentException("Unknown requester domain")))
            .map(OpenPaaSDomain::id);
    }

    private Mono<Set<ContactCollection>> resolveCanonicalCollections(OpenPaaSUser requester, OpenPaaSId domainId) {
        return Flux.concat(
                cardDavClient.listCanonicalAddressBookCandidates(requester.username(), requester.id()),
                cardDavClient.listCanonicalAddressBookCandidates(requester.username(), domainId))
            .distinct()
            .concatMap(collectionResolver::resolve)
            .<ContactCollection>map(collection -> collection)
            .collect(ImmutableSet.toImmutableSet());
    }
}
