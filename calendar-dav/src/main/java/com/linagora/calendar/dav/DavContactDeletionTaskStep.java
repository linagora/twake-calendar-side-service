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

import static org.apache.james.util.ReactorUtils.DEFAULT_CONCURRENCY;

import java.net.URI;
import java.util.List;

import jakarta.inject.Inject;

import org.apache.james.core.Username;
import org.apache.james.user.api.DeleteUserDataTaskStep;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSUserDAO;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteService;

import reactor.core.publisher.Mono;

public class DavContactDeletionTaskStep implements DeleteUserDataTaskStep {

    public static class ContactDeletionException extends RuntimeException {
        public ContactDeletionException(AddressBookURL addressBookURL, List<URI> remainingContacts) {
            super("Failed to delete %d contact(s) of address book %s: %s".formatted(remainingContacts.size(),
                addressBookURL.asUri().toASCIIString(),
                remainingContacts.stream().map(URI::toASCIIString).toList()));
        }
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(DavContactDeletionTaskStep.class);
    private static final int PREFETCH = 1;

    private final CardDavClient cardDavClient;
    private final OpenPaaSUserDAO openPaaSUserDAO;
    private final ContactCollectionResolver contactCollectionResolver;
    private final ContactAutocompleteService contactAutocompleteService;

    @Inject
    public DavContactDeletionTaskStep(CardDavClient cardDavClient,
                                      OpenPaaSUserDAO openPaaSUserDAO,
                                      ContactCollectionResolver contactCollectionResolver,
                                      ContactAutocompleteService contactAutocompleteService) {
        this.cardDavClient = cardDavClient;
        this.openPaaSUserDAO = openPaaSUserDAO;
        this.contactCollectionResolver = contactCollectionResolver;
        this.contactAutocompleteService = contactAutocompleteService;
    }

    @Override
    public StepName name() {
        return new StepName("DavContactDeletionTaskStep");
    }

    @Override
    public int priority() {
        return 2;
    }

    @Override
    public Mono<Void> deleteUserData(Username username) {
        return openPaaSUserDAO.retrieve(username)
            .flatMapMany(user -> cardDavClient.listUserAddressBookIds(username, user.id())
                .flatMapDelayError(addressBook -> deleteAddressBookData(username, new AddressBookURL(user.id(), addressBook.value()), addressBook.type()),
                    DEFAULT_CONCURRENCY, PREFETCH))
            .then();
    }

    private Mono<Void> deleteAddressBookData(Username username, AddressBookURL addressBookURL, CardDavClient.AddressBookType type) {
        return contactCollectionResolver.resolve(addressBookURL)
            .flatMap(contactAutocompleteService::deleteAll)
            .then(deleteDavAddressBookData(username, addressBookURL, type));
    }

    private Mono<Void> deleteDavAddressBookData(Username username, AddressBookURL addressBookURL, CardDavClient.AddressBookType type) {
        if (type == CardDavClient.AddressBookType.SYSTEM) {
            return deleteAllContactsInAddressBook(username, addressBookURL);
        }
        return cardDavClient.deleteUserAddressBook(username, addressBookURL);
    }

    /**
     * Deletes every card by the href it is stored under, which need not be its UID. A failing card does not stop the
     * deletion of the others: the step fails at the end, naming the cards left.
     */
    private Mono<Void> deleteAllContactsInAddressBook(Username username, AddressBookURL addressBookURL) {
        return cardDavClient.listUserContactHrefs(username, addressBookURL)
            .flatMap(href -> deleteContact(username, href), DEFAULT_CONCURRENCY)
            .collectList()
            .flatMap(remainingContacts -> failOnRemainingContacts(addressBookURL, remainingContacts));
    }

    private Mono<URI> deleteContact(Username username, URI href) {
        return cardDavClient.deleteUserContact(username, href)
            .then(Mono.<URI>empty())
            .onErrorResume(error -> {
                LOGGER.warn("Failed to delete contact {} of user {}", href.toASCIIString(), username.asString(), error);
                return Mono.just(href);
            });
    }

    private Mono<Void> failOnRemainingContacts(AddressBookURL addressBookURL, List<URI> remainingContacts) {
        if (remainingContacts.isEmpty()) {
            return Mono.empty();
        }
        return Mono.error(new ContactDeletionException(addressBookURL, remainingContacts));
    }
}
