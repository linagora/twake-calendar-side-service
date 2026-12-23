/********************************************************************
 *  As a subpart of Twake Mail, this file is edited by Linagora.    *
 *                                                                  *
 *  https://twake-mail.com/                                        *
 *  https://linagora.com                                           *
 *                                                                  *
 *  This file is subject to The Affero Gnu Public License           *
 *  version 3.                                                     *
 *                                                                  *
 *  https://www.gnu.org/licenses/agpl-3.0.en.html                   *
 ********************************************************************/

package com.linagora.calendar.webadmin.service;

import static org.apache.james.util.ReactorUtils.LOW_CONCURRENCY;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import jakarta.inject.Inject;

import org.apache.james.core.Username;
import org.apache.james.task.Task;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.common.base.Preconditions;
import com.linagora.calendar.amqp.VCardContactAutocompleteDocumentFactory;
import com.linagora.calendar.dav.CardDavClient;
import com.linagora.calendar.dav.CardDavClient.MirrorAddressBooks;
import com.linagora.calendar.dav.dto.AddressBookReportXmlResponse;
import com.linagora.calendar.dav.dto.AddressBookReportXmlResponse.ContactObject;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSDomain;
import com.linagora.calendar.storage.OpenPaaSDomainDAO;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.OpenPaaSUserDAO;
import com.linagora.calendar.storage.TeamAddressBookRepository;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteIdentifierLimiter;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteService;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection.AddressBookContactCollection;
import com.linagora.calendar.storage.contactautocomplete.ContactId;
import com.linagora.calendar.storage.model.TeamAddressBook;
import com.linagora.calendar.webadmin.task.ContactAutocompleteReindexTask;
import com.linagora.calendar.webadmin.task.ContactAutocompleteReindexTask.Scope;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

public class ContactAutocompleteReindexService {
    private static final Logger LOGGER = LoggerFactory.getLogger(ContactAutocompleteReindexService.class);
    private static final String TASK_NAME = ContactAutocompleteReindexTask.REINDEX_CONTACT_AUTOCOMPLETE.asString();

    private sealed interface AddressBookToReindex {
        AddressBookContactCollection collection();

        default AddressBookURL url() {
            return collection().addressBookURL();
        }

        record UserBook(AddressBookContactCollection collection, Username username) implements AddressBookToReindex {
        }

        record DomainBook(AddressBookContactCollection collection) implements AddressBookToReindex {
        }
    }

    public static class Context {
        public record Snapshot(long processedContactCount, long failedContactCount,
                               long failedAddressBookCount, long failedUserCount, long failedDomainCount) {
        }

        private final AtomicLong processedContactCount = new AtomicLong();
        private final AtomicLong failedContactCount = new AtomicLong();
        private final AtomicLong failedAddressBookCount = new AtomicLong();
        private final AtomicLong failedUserCount = new AtomicLong();
        private final AtomicLong failedDomainCount = new AtomicLong();

        void incrementProcessedContact() {
            processedContactCount.incrementAndGet();
        }

        void incrementFailedContact() {
            failedContactCount.incrementAndGet();
        }

        void incrementFailedAddressBook() {
            failedAddressBookCount.incrementAndGet();
        }

        void incrementFailedUser() {
            failedUserCount.incrementAndGet();
        }

        void incrementFailedDomain() {
            failedDomainCount.incrementAndGet();
        }

        boolean hasFailures() {
            return failedContactCount.get() > 0
                || failedAddressBookCount.get() > 0
                || failedUserCount.get() > 0
                || failedDomainCount.get() > 0;
        }

        public Snapshot snapshot() {
            return new Snapshot(processedContactCount.get(), failedContactCount.get(),
                failedAddressBookCount.get(), failedUserCount.get(), failedDomainCount.get());
        }
    }

    private final OpenPaaSUserDAO userDAO;
    private final OpenPaaSDomainDAO domainDAO;
    private final CardDavClient cardDavClient;
    private final TeamAddressBookRepository teamAddressBookRepository;
    private final ContactAutocompleteService contactAutocompleteService;
    private final ContactAutocompleteIdentifierLimiter identifierLimiter;

    @Inject
    public ContactAutocompleteReindexService(OpenPaaSUserDAO userDAO,
                                             OpenPaaSDomainDAO domainDAO,
                                             CardDavClient cardDavClient,
                                             TeamAddressBookRepository teamAddressBookRepository,
                                             ContactAutocompleteService contactAutocompleteService,
                                             ContactAutocompleteIdentifierLimiter identifierLimiter) {
        this.userDAO = userDAO;
        this.domainDAO = domainDAO;
        this.cardDavClient = cardDavClient;
        this.teamAddressBookRepository = teamAddressBookRepository;
        this.contactAutocompleteService = contactAutocompleteService;
        this.identifierLimiter = identifierLimiter;
    }

    /**
     * Reindexes the address books selected by the scope: all address books, one user's address books,
     * or the address books belonging to one domain.
     */
    public Mono<Task.Result> reindex(Context context, Scope scope) {
        return addressBooks(context, scope)
            .flatMap(book -> reindexAddressBook(context, book), LOW_CONCURRENCY)
            .then(Mono.fromCallable(() -> {
                Task.Result result = context.hasFailures() ? Task.Result.PARTIAL : Task.Result.COMPLETED;
                LOGGER.info("{} task result: {}. Detail:\n{}", TASK_NAME, result, context.snapshot());
                return result;
            }))
            .onErrorResume(error -> {
                LOGGER.error("Task {} is incomplete", TASK_NAME, error);
                return Mono.just(Task.Result.PARTIAL);
            });
    }

    private Mono<Void> reindexAddressBook(Context context, AddressBookToReindex book) {
        return contactAutocompleteService.deleteAll(book.collection())
            .then(indexContacts(context, book))
            .onErrorResume(error -> {
                LOGGER.error("Error while doing task {} for address book {}", TASK_NAME, book.url().asUri(), error);
                context.incrementFailedAddressBook();
                return Mono.empty();
            });
    }

    private Mono<Void> indexContacts(Context context, AddressBookToReindex book) {
        return reportContacts(book)
            .flatMap(response -> Mono.fromCallable(() -> contacts(book.url(), response))
                .subscribeOn(Schedulers.boundedElastic()))
            .flatMapMany(Flux::fromIterable)
            .flatMap(contact -> reindexContact(context, book.collection(), contact), LOW_CONCURRENCY)
            .then();
    }

    private Mono<AddressBookReportXmlResponse> reportContacts(AddressBookToReindex book) {
        return switch (book) {
            case AddressBookToReindex.UserBook userBook ->
                cardDavClient.reportUserAddressBookContacts(userBook.username(), userBook.url());
            case AddressBookToReindex.DomainBook domainBook ->
                cardDavClient.reportDomainAddressBookContacts(domainBook.collection().domainId(), domainBook.url());
        };
    }

    private List<ContactObject> contacts(AddressBookURL url, AddressBookReportXmlResponse response) {
        List<ContactObject> contacts = response.extractContactObjects();
        Preconditions.checkState(contacts.size() == response.countContacts(),
            "Address book %s lists %s contacts but returned the data of %s",
            url.asUri(), response.countContacts(), contacts.size());
        return contacts;
    }

    private Mono<Void> reindexContact(Context context, AddressBookContactCollection collection, ContactObject contact) {
        return Mono.fromCallable(() -> VCardContactAutocompleteDocumentFactory.from(
                ContactId.fromHref(contact.href()), collection, contact.cardData()))
            .subscribeOn(Schedulers.boundedElastic())
            .flatMap(document -> contactAutocompleteService.reindex(identifierLimiter.limit(document)))
            .doOnSuccess(ignored -> context.incrementProcessedContact())
            .onErrorResume(error -> {
                LOGGER.error("Error while doing task {} for contact {}", TASK_NAME, contact.href(), error);
                context.incrementFailedContact();
                return Mono.empty();
            });
    }


    private Flux<AddressBookToReindex> addressBooks(Context context, Scope scope) {
        return switch (scope) {
            case Scope.All ignored -> Flux.concat(
                userDAO.list().flatMap(user -> userAddressBooks(context, user), LOW_CONCURRENCY),
                domainDAO.list().flatMap(domain -> domainAddressBooks(context, domain), LOW_CONCURRENCY));
            case Scope.ForUser forUser -> userAddressBooks(context, forUser.user());
            case Scope.ForDomain forDomain -> Flux.concat(
                userDAO.listByDomain(forDomain.domain().domain())
                    .flatMap(user -> userAddressBooks(context, user), LOW_CONCURRENCY),
                domainAddressBooks(context, forDomain.domain()));
        };
    }

    private Flux<AddressBookToReindex> userAddressBooks(Context context, OpenPaaSUser user) {
        return resolveDomain(user)
            .flatMapMany(domain -> cardDavClient.listUserAddressBookUrls(user.username(), user.id(), MirrorAddressBooks.EXCLUDE)
                .<AddressBookToReindex>map(url -> new AddressBookToReindex.UserBook(
                    new AddressBookContactCollection(domain.id(), url), user.username()))
                .onErrorResume(error -> {
                    LOGGER.error("Error while listing address books for user {}", user.username(), error);
                    context.incrementFailedUser();
                    return Flux.empty();
                }))
            .onErrorResume(error -> {
                LOGGER.error("Error while resolving domain for user {}", user.username(), error);
                context.incrementFailedUser();
                return Flux.empty();
            });
    }

    private Mono<OpenPaaSDomain> resolveDomain(OpenPaaSUser user) {
        return user.username().getDomainPart()
            .map(domainDAO::retrieve)
            .orElseGet(() -> Mono.error(() -> new IllegalArgumentException("User has no domain: " + user.username())));
    }

    private Flux<AddressBookToReindex> domainAddressBooks(Context context, OpenPaaSDomain domain) {
        Flux<AddressBookURL> domainAddressBookUrls = cardDavClient.listDomainAddressBookUrls(domain.id(), MirrorAddressBooks.EXCLUDE)
            .onErrorResume(error -> {
                LOGGER.error("Error while listing address books for domain {}", domain.domain(), error);
                context.incrementFailedDomain();
                return Flux.empty();
            });
        Flux<AddressBookURL> teamAddressBookUrls = teamAddressBookRepository.listByDomain(domain.id())
            .map(TeamAddressBook::addressBookURL)
            .onErrorResume(error -> {
                LOGGER.error("Error while listing team address books for domain {}", domain.domain(), error);
                context.incrementFailedDomain();
                return Flux.empty();
            });

        return Flux.concat(domainAddressBookUrls, teamAddressBookUrls)
            .distinct()
            .map(url -> new AddressBookToReindex.DomainBook(new AddressBookContactCollection(domain.id(), url)));
    }
}
