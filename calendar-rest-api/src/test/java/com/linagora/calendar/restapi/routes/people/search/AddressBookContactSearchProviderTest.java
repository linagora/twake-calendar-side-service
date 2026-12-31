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

package com.linagora.calendar.restapi.routes.people.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.apache.commons.configuration2.BaseConfiguration;
import org.apache.james.core.Domain;
import org.apache.james.core.MailAddress;
import org.apache.james.core.Username;
import org.apache.james.mailbox.MailboxSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.linagora.calendar.dav.ContactSearchSourceResolver;
import com.linagora.calendar.restapi.RestApiConfiguration;
import com.linagora.calendar.restapi.routes.CrossDomainAccessControl;
import com.linagora.calendar.restapi.routes.PeopleSearchRoute;
import com.linagora.calendar.restapi.routes.PeopleSearchRoute.ObjectType;
import com.linagora.calendar.restapi.routes.PeopleSearchRoute.ResponseDTO;
import com.linagora.calendar.restapi.routes.people.search.ContactSearchProvider.ContactResponseDTO;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.DomainSettings;
import com.linagora.calendar.storage.DomainSettingsResolver;
import com.linagora.calendar.storage.MemoryDomainSettingsDAO;
import com.linagora.calendar.storage.MemoryOpenPaaSUserDAO;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.UserSearchMode;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteDocument;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteQuery;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection.AddressBookContactCollection;
import com.linagora.calendar.storage.contactautocomplete.ContactId;
import com.linagora.calendar.storage.contactautocomplete.MemoryContactAutocompleteService;
import com.linagora.tmail.james.jmap.contact.ContactFields;
import com.linagora.tmail.james.jmap.contact.EmailAddressContact;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

class AddressBookContactSearchProviderTest {
    private static final Username REQUESTER = Username.of("alice@linagora.com");
    private static final Domain DOMAIN = Domain.of("linagora.com");
    private static final ContactCollection PERSONAL = collection("domain", "alice", "contacts");
    private static final ContactCollection SHARED = collection("other-domain", "bob", "shared");
    private static final ContactCollection DOMAIN_BOOK = collection("domain", "domain", "dab");
    private static final ContactCollection UNREADABLE = collection("domain", "carol", "private");

    private MemoryOpenPaaSUserDAO userDAO;
    private MemoryDomainSettingsDAO settingsDAO;
    private MemoryContactAutocompleteService service;
    private ContactSearchSourceResolver sourceResolver;
    private DomainSettingsResolver settingsResolver;
    private OpenPaaSUser requester;
    private AddressBookContactSearchProvider testee;

    @BeforeEach
    void setUp() throws Exception {
        userDAO = spy(new MemoryOpenPaaSUserDAO());
        settingsDAO = new MemoryDomainSettingsDAO();
        service = spy(new MemoryContactAutocompleteService());
        sourceResolver = mock(ContactSearchSourceResolver.class);
        settingsResolver = spy(new DomainSettingsResolver(settingsDAO, Set.of(), Set.of(), new BaseConfiguration()));
        requester = userDAO.add(REQUESTER).block();
        when(sourceResolver.resolve(requester)).thenReturn(Mono.just(Set.of(PERSONAL)));
        testee = new AddressBookContactSearchProvider(URI.create("https://calendar.example.com/").toURL(), service, sourceResolver, userDAO,
            settingsResolver,
            new CrossDomainAccessControl(RestApiConfiguration.builder()
                .adminUsername(Optional.of("admin@linagora.com"))
                .adminPassword(Optional.of("secret"))
                .build()));
    }

    @Test
    void shouldSupportContactSearch() {
        assertThat(testee.supportedTypes()).containsExactly(ObjectType.CONTACT);
    }

    @Test
    void shouldSearchOnlyResolvedCollectionsIncludingSharedAndDomainBooks() throws Exception {
        Set<ContactCollection> readable = Set.of(PERSONAL, SHARED, DOMAIN_BOOK);
        when(sourceResolver.resolve(requester)).thenReturn(Mono.just(readable));
        index(PERSONAL, "personal@outside.test", "Match personal");
        index(SHARED, "shared@outside.test", "Match shared");
        index(DOMAIN_BOOK, "domain@outside.test", "Match domain");
        index(UNREADABLE, "private@outside.test", "Match private");
        index(PERSONAL, "unrelated@outside.test", "Unrelated");

        assertThat(search("Match", Set.of(), 10))
            .extracting(ResponseDTO::getDisplayName)
            .containsExactlyInAnyOrder("Match personal", "Match shared", "Match domain");
        verify(userDAO).retrieve(REQUESTER);
        verify(sourceResolver).resolve(requester);
        verify(service).autocomplete(new ContactAutocompleteQuery("Match", readable, 10));
    }

    @Test
    void shouldForwardUnmodifiedQueryCollectionsAndLimit() throws Exception {
        index(PERSONAL, "one@outside.test", "Match one");
        index(PERSONAL, "two@outside.test", "Match two");

        assertThat(search("  MATCH  ", Set.of(), 1))
            .extracting(ResponseDTO::getDisplayName)
            .containsExactly("Match one");
        verify(service).autocomplete(new ContactAutocompleteQuery("  MATCH  ", Set.of(PERSONAL), 1));
    }

    @Test
    void shouldPreserveLegacyIdAvatarAndDtoFormatWithDisplayNameTakingPrecedence() throws Exception {
        String email = "Named@outside.test";
        index(PERSONAL, email, "Preferred display name", "First", "Surname");

        ResponseDTO result = search("Named@", Set.of(), 10).getFirst();

        assertThat(result).isEqualTo(new ContactResponseDTO(legacyId(email), email, "Preferred display name",
            "https://calendar.example.com/api/avatars?email=" + email, "contact"));
        JsonNode json = PeopleSearchRoute.OBJECT_MAPPER.valueToTree(result);
        assertThat(json).isEqualTo(PeopleSearchRoute.OBJECT_MAPPER.readTree("""
                {
                    "id": "%s",
                    "objectType": "contact",
                    "emailAddresses": [{"value": "%s", "type": "Work"}],
                    "names": [{"displayName": "Preferred display name", "type": "default"}],
                    "photos": [{"url": "https://calendar.example.com/api/avatars?email=%s", "type": "default"}],
                    "phoneNumbers": []
                }
                """.formatted(legacyId(email), email, email)));
    }

    @Test
    void shouldFallBackToStructuredName() throws Exception {
        index(PERSONAL, "named@outside.test", null, "First", "Surname");

        assertThat(search("named@", Set.of(), 10)).extracting(ResponseDTO::getDisplayName)
            .containsExactly("First Surname");
    }

    @Test
    void shouldFallBackToEmailWhenNoNamesArePresent() throws Exception {
        index(PERSONAL, "unnamed@outside.test", null);

        assertThat(search("unnamed@", Set.of(), 10)).extracting(ResponseDTO::getDisplayName)
            .containsExactly("unnamed@outside.test");
    }

    @Test
    void shouldFallBackWhenDisplayNameIsBlank() throws Exception {
        index(PERSONAL, "named@outside.test", "   ", "First", "Surname");

        assertThat(search("named@", Set.of(), 10)).extracting(ResponseDTO::getDisplayName)
            .containsExactly("First Surname");
    }

    @Test
    void shouldKeepEmailBasedIdAcrossCollectionsAndNames() throws Exception {
        when(sourceResolver.resolve(requester)).thenReturn(Mono.just(Set.of(PERSONAL, SHARED)));
        index(PERSONAL, "same@outside.test", "Personal name", "First", "Surname");
        index(SHARED, "same@outside.test", "Shared name", "Other", "Person");

        assertThat(search("same@", Set.of(), 10)).extracting(ResponseDTO::getId)
            .containsExactly(legacyId("same@outside.test"), legacyId("same@outside.test"));
    }

    @Test
    void shouldClassifyVisibleLocalUserWithOpenPaaSId() throws Exception {
        OpenPaaSUser user = userDAO.add(Username.of("bob@linagora.com")).block();
        index(PERSONAL, "bob@linagora.com", "Contact name");

        assertThat(search("bob@", Set.of(), 10))
            .containsExactly(new ContactResponseDTO(user.id().value(), "bob@linagora.com", "Contact name",
                "https://calendar.example.com/api/avatars?email=bob@linagora.com", "user"));
    }

    @Test
    void shouldAllowUserClassificationWhenExplicitlyRequestedAlongsideContacts() throws Exception {
        OpenPaaSUser user = userDAO.add(Username.of("bob@linagora.com")).block();
        index(PERSONAL, "bob@linagora.com", "Bob");

        assertThat(search("bob@", Set.of(ObjectType.USER, ObjectType.CONTACT), 10))
            .extracting(ResponseDTO::getId).containsExactly(user.id().value());
    }

    @Test
    void shouldKeepKnownUserAsContactForContactOnlySearch() throws Exception {
        userDAO.add(Username.of("bob@linagora.com")).block();
        index(PERSONAL, "bob@linagora.com", "Bob");

        assertThat(search("bob@", Set.of(ObjectType.CONTACT), 10))
            .containsExactly(new ContactResponseDTO(legacyId("bob@linagora.com"), "bob@linagora.com", "Bob",
                "https://calendar.example.com/api/avatars?email=bob@linagora.com", "contact"));
        verify(userDAO, never()).retrieve(Username.of("bob@linagora.com"));
        verifyNoInteractions(settingsResolver);
    }

    @Test
    void shouldKeepKnownUserAsContactWhenUserSearchDisabled() throws Exception {
        settingsDAO.save(DOMAIN, DomainSettings.builder().userSearchMode(UserSearchMode.DISABLED).build()).block();
        userDAO.add(Username.of("bob@linagora.com")).block();
        index(PERSONAL, "bob@linagora.com", "Bob");

        assertThat(search("bob@", Set.of(ObjectType.CONTACT, ObjectType.USER), 10))
            .containsExactly(new ContactResponseDTO(legacyId("bob@linagora.com"), "bob@linagora.com", "Bob",
                "https://calendar.example.com/api/avatars?email=bob@linagora.com", "contact"));
        verify(userDAO, never()).retrieve(Username.of("bob@linagora.com"));
    }

    @Test
    void shouldKeepLegacyUserClassificationInLimitedSearchMode() throws Exception {
        settingsDAO.save(DOMAIN, DomainSettings.builder().userSearchMode(UserSearchMode.LIMITED).build()).block();
        OpenPaaSUser user = userDAO.add(Username.of("bob@linagora.com")).block();
        index(PERSONAL, "bob@linagora.com", "Bob");

        assertThat(search("bob@", Set.of(), 10))
            .extracting(ResponseDTO::getId).containsExactly(user.id().value());
    }

    @Test
    void shouldNotExposeForeignUserIdEvenFromReadableBook() throws Exception {
        userDAO.add(Username.of("bob@foreign.test")).block();
        when(sourceResolver.resolve(requester)).thenReturn(Mono.just(Set.of(SHARED)));
        index(SHARED, "bob@foreign.test", "Bob");

        assertThat(search("bob@", Set.of(), 10))
            .containsExactly(new ContactResponseDTO(legacyId("bob@foreign.test"), "bob@foreign.test", "Bob",
                "https://calendar.example.com/api/avatars?email=bob@foreign.test", "contact"));
    }

    @Test
    void shouldAllowAdministratorToResolveForeignUser() throws Exception {
        OpenPaaSUser admin = userDAO.add(Username.of("admin@linagora.com")).block();
        when(sourceResolver.resolve(admin)).thenReturn(Mono.just(Set.of(PERSONAL)));
        OpenPaaSUser foreign = userDAO.add(Username.of("bob@foreign.test")).block();
        index(PERSONAL, "bob@foreign.test", "Bob");

        assertThat(testee.search(sessionOf(admin.username()), "bob@", Set.of(), 10).collectList().block())
            .extracting(ResponseDTO::getId).containsExactly(foreign.id().value());
    }

    @Test
    void shouldNotLetAdministratorBypassReadableCollectionScope() throws Exception {
        OpenPaaSUser admin = userDAO.add(Username.of("admin@linagora.com")).block();
        when(sourceResolver.resolve(admin)).thenReturn(Mono.just(Set.of(PERSONAL)));
        index(UNREADABLE, "private@outside.test", "Private");

        assertThat(testee.search(sessionOf(admin.username()), "", Set.of(), 10).collectList().block()).isEmpty();
    }

    @Test
    void shouldReturnNoContactsWhenNoBooksAreReadable() {
        when(sourceResolver.resolve(requester)).thenReturn(Mono.just(Set.of()));

        assertThat(search("", Set.of(), 10)).isEmpty();
        verify(service, never()).autocomplete(any());
    }

    @Test
    void shouldPropagateSourceResolutionFailures() {
        RuntimeException failure = new RuntimeException("DAV unavailable");
        when(sourceResolver.resolve(requester)).thenReturn(Mono.error(failure));

        assertThatThrownBy(() -> search("", Set.of(), 10)).isSameAs(failure);
        verify(service, never()).autocomplete(any());
    }

    @Test
    void shouldPropagateAutocompleteFailures() {
        RuntimeException failure = new RuntimeException("Index unavailable");
        doReturn(Flux.error(failure)).when(service).autocomplete(any());

        assertThatThrownBy(() -> search("", Set.of(), 10)).isSameAs(failure);
    }

    @Test
    void shouldPropagateRequesterLookupFailures() {
        RuntimeException failure = new RuntimeException("Users unavailable");
        doReturn(Mono.error(failure)).when(userDAO).retrieve(REQUESTER);

        assertThatThrownBy(() -> search("", Set.of(), 10)).isSameAs(failure);
        verify(sourceResolver, never()).resolve(any());
    }

    @Test
    void shouldPropagateSettingsFailures() {
        RuntimeException failure = new RuntimeException("Settings unavailable");
        doReturn(Mono.error(failure)).when(settingsResolver).resolveUserSearchMode(DOMAIN);

        assertThatThrownBy(() -> search("", Set.of(), 10)).isSameAs(failure);
        verify(sourceResolver, never()).resolve(any());
    }

    @Test
    void shouldReturnNoContactsWhenRequesterDoesNotExist() {
        userDAO.delete(REQUESTER).block();

        assertThat(search("", Set.of(), 10)).isEmpty();
        verify(sourceResolver, never()).resolve(any());
        verify(service, never()).autocomplete(any());
    }

    @Test
    void shouldWorkThroughSharedPeopleSearchServiceWithoutPromotingContactOnlyResults() throws Exception {
        userDAO.add(Username.of("bob@linagora.com")).block();
        index(PERSONAL, "bob@linagora.com", "Bob");
        PeopleSearchService peopleSearchService = new PeopleSearchService(Set.of(testee));

        assertThat(peopleSearchService.search(sessionOf(REQUESTER), "bob@", Set.of(ObjectType.CONTACT), 10).collectList().block())
            .extracting(ResponseDTO::getObjectType).containsExactly("contact");
    }

    private static ContactCollection collection(String domainId, String ownerId, String book) {
        return new AddressBookContactCollection(new OpenPaaSId(domainId), new AddressBookURL(new OpenPaaSId(ownerId), book));
    }

    private static MailboxSession sessionOf(Username username) {
        return new MailboxSession(MailboxSession.SessionId.of(1L), username, Optional.of(username),
            List.of(), '.', MailboxSession.SessionType.User);
    }

    private List<ResponseDTO> search(String query, Set<ObjectType> filter, int limit) {
        return testee.search(sessionOf(REQUESTER), query, filter, limit).collectList().block();
    }

    private void index(ContactCollection collection, String email, String displayName) throws Exception {
        index(collection, email, displayName, null, null);
    }

    private void index(ContactCollection collection, String email, String displayName, String firstname, String surname) throws Exception {
        service.reindex(new ContactAutocompleteDocument(collection, new ContactId(email + ".vcf"), Optional.ofNullable(displayName),
            Optional.ofNullable(firstname), Optional.ofNullable(surname), Set.of(new MailAddress(email)), Set.of(), Set.of())).block();
    }

    private String legacyId(String email) throws Exception {
        return EmailAddressContact.of(ContactFields.of(new MailAddress(email), "", "")).id().toString();
    }
}
