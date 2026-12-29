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
 ********************************************************************/

package com.linagora.calendar.amqp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.util.Optional;
import java.util.Set;

import org.apache.james.core.Domain;
import org.apache.james.events.EventBus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.linagora.calendar.amqp.AddressBookListNotificationConsumer.AddressBookListChangesMessage;
import com.linagora.calendar.amqp.AddressBookListNotificationConsumer.AddressBookListExchange;
import com.linagora.calendar.dav.CardDavClient;
import com.linagora.calendar.dav.ContactCollectionResolver;
import com.linagora.calendar.storage.MemoryOpenPaaSDomainDAO;
import com.linagora.calendar.storage.MemoryOpenPaaSUserDAO;
import com.linagora.calendar.storage.MemoryTeamAddressBookRepository;
import com.linagora.calendar.storage.ResourceDAO;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteDocument;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection.AddressBookContactCollection;
import com.linagora.calendar.storage.contactautocomplete.ContactId;
import com.linagora.calendar.storage.contactautocomplete.MemoryContactAutocompleteService;
import com.linagora.calendar.storage.model.TeamAddressBook;

import reactor.core.publisher.Mono;

class AddressBookListNotificationHandlerTest {
    private MemoryOpenPaaSDomainDAO domains;
    private MemoryOpenPaaSUserDAO users;
    private MemoryTeamAddressBookRepository teams;
    private ContactCollectionResolver resolver;
    private TeamAddressBook tombstone;
    private AddressBookContactCollection collection;

    @BeforeEach
    void setUp() {
        domains = new MemoryOpenPaaSDomainDAO();
        users = new MemoryOpenPaaSUserDAO();
        teams = new MemoryTeamAddressBookRepository();
        resolver = new ContactCollectionResolver(users, domains, teams);
        var domain = domains.add(Domain.of("owner.example")).block();
        TeamAddressBook team = teams.create(domain.id(), "Project team").block();
        teams.delete(team.id()).block();
        tombstone = teams.retrieve(team.id()).block();
        collection = new AddressBookContactCollection(domain.id(), team.addressBookURL());
    }

    @Test
    void shouldPurgeTeamAutocompleteAndKeepItsTombstone() {
        MemoryContactAutocompleteService autocomplete = new MemoryContactAutocompleteService();
        autocomplete.reindex(new ContactAutocompleteDocument(collection, new ContactId("contact.vcf"),
            Optional.of("Team contact"), Set.of(), Set.of(), Set.of())).block();
        assertThat(autocomplete.list(collection).collectList().block()).hasSize(1);

        handler(autocomplete).handle(AddressBookListExchange.ADDRESS_BOOK_DELETED, deletionMessage()).block();

        assertThat(autocomplete.list(collection).collectList().block()).isEmpty();
        assertThat(teams.retrieve(tombstone.id()).block()).isEqualTo(tombstone);
    }

    @Test
    void shouldKeepTeamMetadataAndPropagateAutocompletePurgeFailure() {
        RuntimeException failure = new RuntimeException("OpenSearch unavailable");
        MemoryContactAutocompleteService autocomplete = new MemoryContactAutocompleteService() {
            @Override
            public Mono<Void> deleteAll(ContactCollection collection) {
                return Mono.error(failure);
            }
        };

        assertThatThrownBy(() -> handler(autocomplete)
            .handle(AddressBookListExchange.ADDRESS_BOOK_DELETED, deletionMessage()).block())
            .isSameAs(failure);

        assertThat(teams.retrieve(tombstone.id()).block()).isEqualTo(tombstone);
    }

    private AddressBookListNotificationHandler handler(MemoryContactAutocompleteService autocomplete) {
        return new AddressBookListNotificationHandler(mock(EventBus.class), users,
            domains, mock(ResourceDAO.class), mock(CardDavClient.class), teams, resolver, autocomplete);
    }

    private AddressBookListChangesMessage deletionMessage() {
        return new AddressBookListChangesMessage(tombstone.addressBookURL().asUri().toString());
    }
}
