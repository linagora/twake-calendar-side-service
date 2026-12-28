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

import jakarta.inject.Inject;

import com.google.common.base.Preconditions;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSDomain;
import com.linagora.calendar.storage.OpenPaaSDomainDAO;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.OpenPaaSUserDAO;
import com.linagora.calendar.storage.TeamAddressBookRepository;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection.AddressBookContactCollection;

import reactor.core.publisher.Mono;

/** Resolves the owning domain from canonical collection metadata, never from a contact's emails. */
public class ContactCollectionResolver {
    private final OpenPaaSUserDAO userDAO;
    private final OpenPaaSDomainDAO domainDAO;
    private final TeamAddressBookRepository teamAddressBookRepository;

    @Inject
    public ContactCollectionResolver(OpenPaaSUserDAO userDAO, OpenPaaSDomainDAO domainDAO,
                                     TeamAddressBookRepository teamAddressBookRepository) {
        this.userDAO = userDAO;
        this.domainDAO = domainDAO;
        this.teamAddressBookRepository = teamAddressBookRepository;
    }

    public Mono<AddressBookContactCollection> resolve(AddressBookURL addressBookURL) {
        return userDAO.retrieve(addressBookURL.baseId())
            .flatMap(this::userDomainId)
            .switchIfEmpty(domainDAO.retrieve(addressBookURL.baseId()).map(OpenPaaSDomain::id))
            .switchIfEmpty(teamAddressBookRepository.retrieve(addressBookURL.baseId())
                .map(team -> {
                    Preconditions.checkArgument(addressBookURL.equals(team.addressBookURL()),
                        "Team address book URL does not match metadata: %s", addressBookURL);
                    return team.domainId();
                }))
            .switchIfEmpty(Mono.error(() -> new IllegalArgumentException("Unknown address book owner: " + addressBookURL)))
            .map(domainId -> new AddressBookContactCollection(domainId, addressBookURL));
    }

    private Mono<OpenPaaSId> userDomainId(OpenPaaSUser user) {
        return Mono.justOrEmpty(user.username().getDomainPart())
            .switchIfEmpty(Mono.error(() -> new IllegalArgumentException("Missing domain for address book owner: " + user.id())))
            .flatMap(domainDAO::retrieve)
            .map(OpenPaaSDomain::id)
            .switchIfEmpty(Mono.error(() -> new IllegalArgumentException("Unknown domain for address book owner: " + user.id())));
    }
}
