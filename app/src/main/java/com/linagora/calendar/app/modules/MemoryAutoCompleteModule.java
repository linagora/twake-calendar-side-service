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

package com.linagora.calendar.app.modules;

import java.util.Optional;
import java.util.Set;

import org.apache.james.core.MailAddress;
import org.apache.james.core.Username;
import org.apache.james.jmap.api.model.AccountId;
import org.apache.james.utils.GuiceProbe;

import com.google.inject.AbstractModule;
import com.google.inject.Inject;
import com.google.inject.Scopes;
import com.google.inject.multibindings.Multibinder;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSDomainDAO;
import com.linagora.calendar.storage.OpenPaaSUserDAO;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteDocument;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteService;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection.AddressBookContactCollection;
import com.linagora.calendar.storage.contactautocomplete.ContactId;
import com.linagora.calendar.storage.contactautocomplete.MemoryContactAutocompleteService;
import com.linagora.tmail.james.jmap.contact.ContactFields;
import com.linagora.tmail.james.jmap.contact.EmailAddressContact;
import com.linagora.tmail.james.jmap.contact.EmailAddressContactSearchEngine;
import com.linagora.tmail.james.jmap.contact.InMemoryEmailAddressContactSearchEngine;

import reactor.core.publisher.Mono;

public class MemoryAutoCompleteModule extends AbstractModule {
    public static class Probe implements GuiceProbe {
        private final EmailAddressContactSearchEngine legacyEngine;
        private final ContactAutocompleteService service;
        private final OpenPaaSUserDAO users;
        private final OpenPaaSDomainDAO domains;

        @Inject
        public Probe(EmailAddressContactSearchEngine legacyEngine, ContactAutocompleteService service,
                     OpenPaaSUserDAO users, OpenPaaSDomainDAO domains) {
            this.legacyEngine = legacyEngine;
            this.service = service;
            this.users = users;
            this.domains = domains;
        }

        public void add(String user, String email, String firstName, String lastName) {
            try {
                Mono.from(legacyEngine.index(AccountId.fromString(user), new ContactFields(new MailAddress(email), firstName, lastName)))
                    .block();
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }

        public void addAddressBookContact(String user, String email, String firstName, String lastName) {
            try {
                ContactFields fields = new ContactFields(new MailAddress(email), firstName, lastName);
                users.retrieve(Username.of(user))
                    .switchIfEmpty(Mono.error(() -> new IllegalArgumentException("Unknown contact owner: " + user)))
                    .flatMap(owner -> domains.retrieve(owner.username().getDomainPart().orElseThrow())
                        .switchIfEmpty(Mono.error(() -> new IllegalArgumentException("Unknown contact owner domain: " + user)))
                        .flatMap(domain -> service.reindex(new ContactAutocompleteDocument(
                            new AddressBookContactCollection(domain.id(), new AddressBookURL(owner.id(), "contacts")),
                            new ContactId(EmailAddressContact.of(fields).id() + ".vcf"), Optional.of(fields.fullName()),
                            Optional.of(firstName), Optional.of(lastName), Set.of(fields.address()), Set.of(), Set.of()))))
                    .block();
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }
    }

    @Override
    protected void configure() {
        bind(InMemoryEmailAddressContactSearchEngine.class).in(Scopes.SINGLETON);
        bind(EmailAddressContactSearchEngine.class).to(InMemoryEmailAddressContactSearchEngine.class);

        bind(MemoryContactAutocompleteService.class).in(Scopes.SINGLETON);
        bind(ContactAutocompleteService.class).to(MemoryContactAutocompleteService.class);

        Multibinder.newSetBinder(binder(), GuiceProbe.class).addBinding().to(Probe.class);
    }
}
