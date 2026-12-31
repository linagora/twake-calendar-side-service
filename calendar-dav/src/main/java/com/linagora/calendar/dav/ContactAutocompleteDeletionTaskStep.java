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
import com.linagora.calendar.storage.OpenPaaSUserDAO;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteService;

import reactor.core.publisher.Mono;

public class ContactAutocompleteDeletionTaskStep implements DeleteUserDataTaskStep {
    private static final Logger LOGGER = LoggerFactory.getLogger(ContactAutocompleteDeletionTaskStep.class);

    private final CardDavClient cardDavClient;
    private final OpenPaaSUserDAO userDAO;
    private final ContactCollectionResolver collectionResolver;
    private final ContactAutocompleteService autocomplete;

    @Inject
    public ContactAutocompleteDeletionTaskStep(CardDavClient cardDavClient, OpenPaaSUserDAO userDAO,
                                                ContactCollectionResolver collectionResolver, ContactAutocompleteService autocomplete) {
        this.cardDavClient = cardDavClient;
        this.userDAO = userDAO;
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
        return userDAO.retrieve(username)
            .flatMapMany(user -> cardDavClient.listUserAddressBookIds(username, user.id())
                .flatMapDelayError(book -> purgeCollection(new AddressBookURL(user.id(), book.value())), DEFAULT_CONCURRENCY, 1))
            .then();
    }

    private Mono<Void> purgeCollection(AddressBookURL addressBookURL) {
        return collectionResolver.resolve(addressBookURL)
            .flatMap(autocomplete::deleteAll)
            .doOnError(error -> LOGGER.warn("Failed to purge contact autocomplete for address book {}",
                addressBookURL.asUri().toASCIIString(), error));
    }
}
