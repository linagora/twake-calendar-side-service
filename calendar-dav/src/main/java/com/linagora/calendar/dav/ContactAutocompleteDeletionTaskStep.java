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

import static org.apache.james.util.ReactorUtils.DEFAULT_CONCURRENCY;

import jakarta.inject.Inject;

import org.apache.james.core.Username;
import org.apache.james.user.api.DeleteUserDataTaskStep;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSDomain;
import com.linagora.calendar.storage.OpenPaaSDomainDAO;
import com.linagora.calendar.storage.OpenPaaSUserDAO;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteService;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection.AddressBookContactCollection;

import reactor.core.publisher.Mono;

public class ContactAutocompleteDeletionTaskStep implements DeleteUserDataTaskStep {
    private static final Logger LOGGER = LoggerFactory.getLogger(ContactAutocompleteDeletionTaskStep.class);

    private final CardDavClient cardDavClient;
    private final OpenPaaSUserDAO userDAO;
    private final ContactCollectionResolver collectionResolver;
    private final ContactAutocompleteService autocomplete;
    private final OpenPaaSDomainDAO domainDAO;

    @Inject
    public ContactAutocompleteDeletionTaskStep(CardDavClient cardDavClient, OpenPaaSUserDAO userDAO, OpenPaaSDomainDAO domainDAO,
                                                ContactCollectionResolver collectionResolver, ContactAutocompleteService autocomplete) {
        this.cardDavClient = cardDavClient;
        this.userDAO = userDAO;
        this.domainDAO = domainDAO;
        this.collectionResolver = collectionResolver;
        this.autocomplete = autocomplete;
    }

    @Override
    public StepName name() {
        return new StepName("ContactAutocompleteDeletionTaskStep");
    }

    @Override
    public int priority() {
        return DavContactDeletionTaskStep.PRIORITY - 1;
    }

    @Override
    public Mono<Void> deleteUserData(Username username) {
        return Mono.whenDelayError(purgeUserAddressBooks(username), purgeDomainMemberCards(username));
    }

    private Mono<Void> purgeUserAddressBooks(Username username) {
        return userDAO.retrieve(username)
            .flatMapMany(user -> cardDavClient.listUserAddressBookIds(username, user.id())
                .flatMapDelayError(book -> purgeCollection(new AddressBookURL(user.id(), book.value())), DEFAULT_CONCURRENCY, 1))
            .then();
    }

    // DavDomainMemberDeletionTaskStep removes the member cards through DAV only: their indexed copy is removed here.
    private Mono<Void> purgeDomainMemberCards(Username username) {
        return Mono.justOrEmpty(username.getDomainPart())
            .flatMap(domainDAO::retrieve)
            .map(this::domainMembers)
            .flatMapMany(domainMembers -> Mono.fromCallable(username::asMailAddress)
                .flatMapMany(mail -> autocomplete.findByEmail(domainMembers, mail))
                .flatMap(autocomplete::delete, DEFAULT_CONCURRENCY))
            .doOnError(error -> LOGGER.warn("Failed to purge the domain member contacts of {} from contact autocomplete",
                username.asString(), error))
            .then();
    }

    private AddressBookContactCollection domainMembers(OpenPaaSDomain domain) {
        return new AddressBookContactCollection(domain.id(),
            new AddressBookURL(domain.id(), CardDavClient.DOMAIN_MEMBERS_ADDRESS_BOOK_ID));
    }

    private Mono<Void> purgeCollection(AddressBookURL addressBookURL) {
        return collectionResolver.resolve(addressBookURL)
            .flatMap(autocomplete::deleteAll)
            .doOnError(error -> LOGGER.warn("Failed to purge contact autocomplete for address book {}",
                addressBookURL.asUri().toASCIIString(), error));
    }
}
