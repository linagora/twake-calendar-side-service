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

package com.linagora.calendar.storage.contactautocomplete;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.apache.james.core.Domain;
import org.apache.james.core.MailAddress;
import org.apache.james.core.Username;
import org.apache.james.jmap.api.model.AccountId;
import org.reactivestreams.Publisher;

import com.google.common.collect.ImmutableSet;
import com.google.common.hash.Hashing;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection.AddressBookContactCollection;
import com.linagora.tmail.james.jmap.contact.ContactFields;
import com.linagora.tmail.james.jmap.contact.ContactNotFoundException;
import com.linagora.tmail.james.jmap.contact.EmailAddressContact;
import com.linagora.tmail.james.jmap.contact.EmailAddressContactSearchEngine;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Test-only bridge. It keeps collection identities, never a second copy of indexed contacts. */
public class TmailContactAutocompleteAdapter implements EmailAddressContactSearchEngine {
    private record PersonalBook(AccountId accountId, Optional<String> addressBookId) {
        ContactCollection collection() {
            return new AddressBookContactCollection(new OpenPaaSId(domain(accountId).asString()),
                new AddressBookURL(new OpenPaaSId(accountId.getIdentifier()), addressBookId.map(id -> "book-" + id).orElse("contacts")));
        }
    }

    private final ContactAutocompleteService service;
    private final Runnable refresh;
    private final Map<PersonalBook, ContactCollection> personalBooks = new ConcurrentHashMap<>();
    private final Set<ContactCollection> domainBooks = ConcurrentHashMap.newKeySet();

    public TmailContactAutocompleteAdapter(ContactAutocompleteService service) {
        this(service, () -> { });
    }

    public TmailContactAutocompleteAdapter(ContactAutocompleteService service, Runnable refresh) {
        this.service = service;
        this.refresh = refresh;
    }

    public Set<ContactCollection> indexedCollections() {
        return ImmutableSet.<ContactCollection>builder().addAll(personalBooks.values()).addAll(domainBooks).build();
    }

    @Override
    public Publisher<EmailAddressContact> index(AccountId accountId, ContactFields fields) {
        return index(new PersonalBook(accountId, Optional.empty()), fields);
    }

    @Override
    public Publisher<EmailAddressContact> index(AccountId accountId, ContactFields fields, String addressBookId) {
        return index(new PersonalBook(accountId, Optional.of(addressBookId)), fields);
    }

    private Mono<EmailAddressContact> index(PersonalBook book, ContactFields fields) {
        return index(book.collection(), fields)
            .doOnSuccess(any -> personalBooks.put(book, book.collection()))
            .map(any -> book.addressBookId().map(id -> EmailAddressContact.of(fields, id)).orElseGet(() -> EmailAddressContact.of(fields)));
    }

    @Override
    public Publisher<EmailAddressContact> index(Domain domain, ContactFields fields) {
        ContactCollection collection = domainCollection(domain);
        return index(collection, fields)
            .doOnSuccess(any -> domainBooks.add(collection));
    }

    private Mono<EmailAddressContact> index(ContactCollection collection, ContactFields fields) {
        ContactAutocompleteDocument document = new ContactAutocompleteDocument(collection, contactId(fields.address()),
            Optional.of(fields.fullName()).filter(name -> !name.isEmpty()),
            Optional.of(fields.firstname()), Optional.of(fields.surname()),
            Set.of(fields.address()), Set.of(), Set.of());
        return service.get(collection, document.contactId())
            .map(Optional::of)
            .defaultIfEmpty(Optional.empty())
            .flatMap(previous -> service.index(document, previous, Optional.empty()))
            .then(Mono.fromRunnable(refresh))
            .thenReturn(EmailAddressContact.of(fields));
    }

    @Override
    public Publisher<EmailAddressContact> update(AccountId accountId, ContactFields fields) {
        return index(accountId, fields);
    }

    @Override
    public Publisher<EmailAddressContact> update(AccountId accountId, ContactFields fields, String addressBookId) {
        return index(accountId, fields, addressBookId);
    }

    @Override
    public Publisher<EmailAddressContact> update(Domain domain, ContactFields fields) {
        return index(domain, fields);
    }

    @Override
    public Publisher<Void> delete(AccountId accountId, MailAddress address) {
        return Flux.defer(() -> Flux.fromIterable(personalCollections(accountId)))
            .concatMap(collection -> delete(collection, address))
            .then();
    }

    @Override
    public Publisher<Void> delete(AccountId accountId, MailAddress address, String addressBookId) {
        return delete(new PersonalBook(accountId, Optional.of(addressBookId)).collection(), address);
    }

    @Override
    public Publisher<Void> delete(Domain domain, MailAddress address) {
        return delete(domainCollection(domain), address);
    }

    private Mono<Void> delete(ContactCollection collection, MailAddress address) {
        return service.findByEmail(collection, address)
            .concatMap(document -> service.delete(document, Optional.empty()))
            .then(Mono.fromRunnable(refresh));
    }

    @Override
    public Publisher<EmailAddressContact> autoComplete(AccountId accountId, String part, int limit) {
        return Flux.defer(() -> {
            Set<ContactCollection> collections = ImmutableSet.<ContactCollection>builder()
                .addAll(personalCollections(accountId)).add(domainCollection(domain(accountId))).build();
            return service.autocomplete(new ContactAutocompleteQuery(part, collections, limit))
                .map(suggestion -> EmailAddressContact.of(ContactFields.of(suggestion.email(),
                    suggestion.firstname().orElse(""), suggestion.surname().orElse(""))));
        });
    }

    @Override
    public Publisher<EmailAddressContact> list(AccountId accountId) {
        return Flux.defer(() -> Flux.fromIterable(personalCollections(accountId)))
            .concatMap(service::list)
            .concatMap(this::contacts);
    }

    @Override
    public Publisher<EmailAddressContact> list(AccountId accountId, String addressBookId) {
        return service.list(new PersonalBook(accountId, Optional.of(addressBookId)).collection())
            .concatMap(this::contacts);
    }

    @Override
    public Publisher<EmailAddressContact> list(Domain domain) {
        return service.list(domainCollection(domain)).concatMap(this::contacts);
    }

    @Override
    public Publisher<EmailAddressContact> listDomainsContacts() {
        return Flux.defer(() -> Flux.fromIterable(ImmutableSet.copyOf(domainBooks)))
            .concatMap(service::list)
            .concatMap(this::contacts);
    }

    @Override
    public Publisher<EmailAddressContact> get(AccountId accountId, MailAddress address) {
        return get(new PersonalBook(accountId, Optional.empty()).collection(), address);
    }

    @Override
    public Publisher<EmailAddressContact> get(Domain domain, MailAddress address) {
        return get(domainCollection(domain), address);
    }

    private Mono<EmailAddressContact> get(ContactCollection collection, MailAddress address) {
        return service.findByEmail(collection, address)
            .concatMap(this::contacts)
            .filter(contact -> ContactAutocompleteText.normalize(contact.fields().address().asString())
                .equals(ContactAutocompleteText.normalize(address.asString())))
            .next()
            .switchIfEmpty(Mono.error(() -> new ContactNotFoundException(address)));
    }

    private Flux<EmailAddressContact> contacts(ContactAutocompleteDocument document) {
        return Flux.fromIterable(document.emails())
            .map(email -> EmailAddressContact.of(ContactFields.of(email, document.firstname().orElse(""), document.surname().orElse(""))));
    }

    private Set<ContactCollection> personalCollections(AccountId accountId) {
        return personalBooks.entrySet().stream()
            .filter(entry -> entry.getKey().accountId().equals(accountId))
            .map(Map.Entry::getValue)
            .collect(ImmutableSet.toImmutableSet());
    }

    private static Domain domain(AccountId accountId) {
        return Username.of(accountId.getIdentifier()).getDomainPart().orElseThrow();
    }

    private static ContactCollection domainCollection(Domain domain) {
        OpenPaaSId domainId = new OpenPaaSId(domain.asString());
        return new AddressBookContactCollection(domainId, new AddressBookURL(domainId, "dab"));
    }

    private static ContactId contactId(MailAddress address) {
        return new ContactId(Hashing.sha256().hashString(ContactAutocompleteText.normalize(address.asString()), StandardCharsets.UTF_8) + ".vcf");
    }
}
