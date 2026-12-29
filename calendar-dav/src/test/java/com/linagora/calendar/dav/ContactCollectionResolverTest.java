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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;

import java.util.concurrent.atomic.AtomicInteger;

import org.apache.james.core.Domain;
import org.apache.james.core.Username;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.MemoryOpenPaaSDomainDAO;
import com.linagora.calendar.storage.MemoryOpenPaaSUserDAO;
import com.linagora.calendar.storage.MemoryTeamAddressBookRepository;
import com.linagora.calendar.storage.OpenPaaSDomain;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection.AddressBookContactCollection;
import com.linagora.calendar.storage.model.TeamAddressBook;

import reactor.core.publisher.Mono;

class ContactCollectionResolverTest {
    private static final Domain OWNER_DOMAIN = Domain.of("owner.example");
    private static final Username OWNER = Username.fromLocalPartWithDomain("owner", OWNER_DOMAIN);
    private static final OpenPaaSId UNKNOWN_ID = new OpenPaaSId("unknown");

    private MemoryOpenPaaSUserDAO userDAO;
    private MemoryOpenPaaSDomainDAO domainDAO;
    private MemoryTeamAddressBookRepository teamRepository;
    private OpenPaaSDomain domain;
    private ContactCollectionResolver testee;

    @BeforeEach
    void setUp() {
        userDAO = spy(new MemoryOpenPaaSUserDAO());
        domainDAO = spy(new MemoryOpenPaaSDomainDAO());
        teamRepository = spy(new MemoryTeamAddressBookRepository());
        domain = domainDAO.add(OWNER_DOMAIN).block();
        testee = new ContactCollectionResolver(userDAO, domainDAO, teamRepository);
    }

    @ParameterizedTest
    @ValueSource(strings = {"contacts", "collected", "custom-book"})
    void shouldResolveUserBookFromOwnersUsernameDomain(String bookId) {
        OpenPaaSUser user = userDAO.add(OWNER).block();
        AddressBookURL url = new AddressBookURL(user.id(), bookId);

        assertThat(testee.resolve(url).block())
            .isEqualTo(new AddressBookContactCollection(domain.id(), url));
    }

    @Test
    void shouldResolveDefaultPersonalBook() {
        OpenPaaSUser user = userDAO.add(OWNER).block();
        AddressBookURL url = new AddressBookURL(user.id(), user.id().value());

        assertThat(testee.resolve(url).block())
            .isEqualTo(new AddressBookContactCollection(domain.id(), url));
    }

    @Test
    void shouldKeepUserLookupColdAndNotSubscribeToFallbacks() {
        OpenPaaSUser user = userDAO.add(OWNER).block();
        AddressBookURL url = new AddressBookURL(user.id(), "contacts");
        AtomicInteger subscriptions = new AtomicInteger();
        doReturn(Mono.fromSupplier(() -> {
            subscriptions.incrementAndGet();
            return user;
        })).when(userDAO).retrieve(user.id());
        doReturn(Mono.error(new AssertionError("Domain fallback must not be subscribed"))).when(domainDAO).retrieve(user.id());
        doReturn(Mono.error(new AssertionError("Team fallback must not be subscribed"))).when(teamRepository).retrieve(user.id());

        Mono<AddressBookContactCollection> result = testee.resolve(url);

        assertThat(subscriptions.get()).isZero();
        assertThat(result.block()).isEqualTo(new AddressBookContactCollection(domain.id(), url));
        assertThat(subscriptions.get()).isEqualTo(1);
        assertThat(result.block()).isEqualTo(new AddressBookContactCollection(domain.id(), url));
        assertThat(subscriptions.get()).isEqualTo(2);
    }

    @Test
    void shouldNotSubscribeToTeamFallbackWhenDomainMatches() {
        AddressBookURL url = new AddressBookURL(domain.id(), "dab");
        doReturn(Mono.error(new AssertionError("Team fallback must not be subscribed"))).when(teamRepository).retrieve(domain.id());

        assertThat(testee.resolve(url).block()).isEqualTo(new AddressBookContactCollection(domain.id(), url));
    }

    @ParameterizedTest
    @ValueSource(strings = {"dab", "domain-members"})
    void shouldResolveDomainBookFromDomainBaseId(String bookId) {
        AddressBookURL url = new AddressBookURL(domain.id(), bookId);

        assertThat(testee.resolve(url).block())
            .isEqualTo(new AddressBookContactCollection(domain.id(), url));
    }

    @Test
    void shouldResolveTeamFromTeamMetadata() {
        TeamAddressBook team = teamRepository.create(domain.id(), "Project team").block();

        assertThat(testee.resolve(team.addressBookURL()).block())
            .isEqualTo(new AddressBookContactCollection(domain.id(), team.addressBookURL()));
        assertThat(testee.resolveActive(team.addressBookURL()).block())
            .isEqualTo(new AddressBookContactCollection(domain.id(), team.addressBookURL()));
    }

    @Test
    void shouldKeepDeletedTeamResolvableOnlyForCleanup() {
        TeamAddressBook team = teamRepository.create(domain.id(), "Project team").block();

        teamRepository.delete(team.id()).block();

        assertThat(testee.resolve(team.addressBookURL()).block())
            .isEqualTo(new AddressBookContactCollection(domain.id(), team.addressBookURL()));
        assertThat(testee.resolveActive(team.addressBookURL()).blockOptional()).isEmpty();
    }

    @Test
    void activeResolutionShouldFailWhenOwnerIsUnknown() {
        AddressBookURL url = new AddressBookURL(UNKNOWN_ID, "contacts");

        assertThatThrownBy(() -> testee.resolveActive(url).block())
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Unknown address book owner: " + url);
    }

    @Test
    void activeResolutionShouldPropagateRepositoryFailure() {
        TeamAddressBook team = teamRepository.create(domain.id(), "Project team").block();
        IllegalStateException failure = new IllegalStateException("team lookup unavailable");
        doReturn(Mono.error(failure)).when(teamRepository).retrieve(team.id());

        assertThatThrownBy(() -> testee.resolveActive(team.addressBookURL()).block())
            .isSameAs(failure);
    }

    @Test
    void shouldRejectNonCanonicalTeamBookUrl() {
        TeamAddressBook team = teamRepository.create(domain.id(), "Project team").block();
        AddressBookURL wrongBook = new AddressBookURL(team.id(), "different-book");

        assertThatThrownBy(() -> testee.resolve(wrongBook).block())
            .isInstanceOf(RuntimeException.class);
    }

    @Test
    void shouldFailRatherThanReturnEmptyWhenOwnerIsUnknown() {
        AddressBookURL url = new AddressBookURL(UNKNOWN_ID, "contacts");

        assertThatThrownBy(() -> testee.resolve(url).block())
            .isInstanceOf(RuntimeException.class);
    }

    @Test
    void shouldFailWhenUserDomainMetadataIsMissing() {
        OpenPaaSUser user = userDAO.add(Username.of("owner@missing.example")).block();
        AddressBookURL url = new AddressBookURL(user.id(), "contacts");

        assertThatThrownBy(() -> testee.resolve(url).block())
            .isInstanceOf(RuntimeException.class);
    }

    @Test
    void shouldPropagateUserLookupFailure() {
        IllegalStateException failure = new IllegalStateException("user lookup unavailable");
        doReturn(Mono.error(failure)).when(userDAO).retrieve(UNKNOWN_ID);

        assertThatThrownBy(() -> testee.resolve(new AddressBookURL(UNKNOWN_ID, "contacts")).block())
            .isSameAs(failure);
    }

    @Test
    void shouldPropagateDomainIdLookupFailure() {
        IllegalStateException failure = new IllegalStateException("domain lookup unavailable");
        doReturn(Mono.error(failure)).when(domainDAO).retrieve(UNKNOWN_ID);

        assertThatThrownBy(() -> testee.resolve(new AddressBookURL(UNKNOWN_ID, "dab")).block())
            .isSameAs(failure);
    }

    @Test
    void shouldPropagateUserDomainLookupFailure() {
        OpenPaaSUser user = userDAO.add(OWNER).block();
        IllegalStateException failure = new IllegalStateException("user domain lookup unavailable");
        doReturn(Mono.error(failure)).when(domainDAO).retrieve(OWNER_DOMAIN);

        assertThatThrownBy(() -> testee.resolve(new AddressBookURL(user.id(), "contacts")).block())
            .isSameAs(failure);
    }

    @Test
    void shouldPropagateTeamLookupFailure() {
        IllegalStateException failure = new IllegalStateException("team lookup unavailable");
        doReturn(Mono.error(failure)).when(teamRepository).retrieve(UNKNOWN_ID);

        assertThatThrownBy(() -> testee.resolve(new AddressBookURL(UNKNOWN_ID, UNKNOWN_ID.value())).block())
            .isSameAs(failure);
    }
}
