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

package com.linagora.calendar.restapi.routes.people.search;

import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import jakarta.inject.Inject;
import jakarta.inject.Named;

import org.apache.commons.lang3.Strings;
import org.apache.james.core.MailAddress;
import org.apache.james.core.Username;
import org.apache.james.jmap.api.model.AccountId;
import org.apache.james.mailbox.MailboxSession;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.google.common.collect.ImmutableSet;
import com.linagora.calendar.dav.AddressBookSearchSourceResolver;
import com.linagora.calendar.restapi.routes.CrossDomainAccessControl;
import com.linagora.calendar.restapi.routes.PeopleSearchRoute;
import com.linagora.calendar.restapi.routes.PeopleSearchRoute.ObjectType;
import com.linagora.calendar.storage.DomainSettingsResolver;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.OpenPaaSUserDAO;
import com.linagora.calendar.storage.UserSearchMode;
import com.linagora.calendar.storage.contactsearch.ContactSearchDocument;
import com.linagora.calendar.storage.contactsearch.ContactSearchQuery;
import com.linagora.calendar.storage.contactsearch.ContactSearchService;
import com.linagora.tmail.james.jmap.contact.EmailAddressContact;
import com.linagora.tmail.james.jmap.contact.EmailAddressContactSearchEngine;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public class ContactSearchProvider implements PeopleSearchProvider {

    public static final ImmutableSet<ObjectType> OBJECT_TYPES = ImmutableSet.of(ObjectType.CONTACT);

    /**
     * One email of a contact, as the search exposes it. Its id is derived from the email like the legacy
     * auto-complete one, so that a client sees the same id for the same email whichever search served it.
     */
    record MatchedContact(UUID id, MailAddress emailAddress, String displayName) {
        static MatchedContact of(EmailAddressContact contact) {
            return new MatchedContact(contact.id(), contact.fields().address(), contact.fields().fullName());
        }

        static MatchedContact of(MailAddress emailAddress, Optional<String> displayName) {
            UUID id = UUID.nameUUIDFromBytes(emailAddress.asString().getBytes(StandardCharsets.UTF_8));
            return new MatchedContact(id, emailAddress, displayName.orElse(""));
        }
    }

    record UserLookupResult(ObjectType objectType, String id) {

        public static UserLookupResult contact(String id) {
            return new UserLookupResult(ObjectType.CONTACT, id);
        }

        public static UserLookupResult user(String id) {
            return new UserLookupResult(ObjectType.USER, id);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ContactResponseDTO(@JsonIgnore String id,
                                     @JsonIgnore String emailAddress,
                                     @JsonIgnore String displayName,
                                     @JsonIgnore String photoUrl,
                                     String objectType) implements PeopleSearchRoute.ResponseDTO {

        @Override
        public String getId() {
            return id;
        }

        @Override
        public String getObjectType() {
            return objectType;
        }

        @Override
        public List<JsonNode> getEmailAddresses() {
            return buildEmailAddresses(emailAddress, "Work");
        }

        @Override
        public List<JsonNode> getNames() {
            return buildNames(displayName);
        }

        @Override
        public List<JsonNode> getPhotos() {
            return buildPhotos(photoUrl);
        }
    }

    public static URI buildAvatarUrl(URL selfUrl, String email) {
        String base = Strings.CI.removeEnd(selfUrl.toString(), "/");
        return URI.create(base + "/api/avatars?email=" + email);
    }

    private final EmailAddressContactSearchEngine contactSearchEngine;
    private final ContactSearchService scopedContactSearchService;
    private final AddressBookSearchSourceResolver addressBookSearchSourceResolver;
    private final OpenPaaSUserDAO userDAO;
    private final URL baseAvatarUrl;
    private final DomainSettingsResolver domainSettingsResolver;
    private final CrossDomainAccessControl crossDomainAccessControl;

    @Inject
    public ContactSearchProvider(@Named("selfUrl") URL baseAvatarUrl,
                                 EmailAddressContactSearchEngine contactSearchEngine,
                                 ContactSearchService scopedContactSearchService,
                                 AddressBookSearchSourceResolver addressBookSearchSourceResolver,
                                 OpenPaaSUserDAO userDAO,
                                 DomainSettingsResolver domainSettingsResolver,
                                 CrossDomainAccessControl crossDomainAccessControl) {
        this.contactSearchEngine = contactSearchEngine;
        this.scopedContactSearchService = scopedContactSearchService;
        this.addressBookSearchSourceResolver = addressBookSearchSourceResolver;
        this.userDAO = userDAO;
        this.baseAvatarUrl = baseAvatarUrl;
        this.domainSettingsResolver = domainSettingsResolver;
        this.crossDomainAccessControl = crossDomainAccessControl;
    }

    @Override
    public Set<ObjectType> supportedTypes() {
        return OBJECT_TYPES;
    }

    @Override
    public Flux<PeopleSearchRoute.ResponseDTO> search(MailboxSession session, String query, Set<ObjectType> objectTypesFilter, int limit) {
        return classify(session, objectTypesFilter,
            Flux.from(contactSearchEngine.autoComplete(AccountId.fromString(session.getUser().asString()), query, limit))
                .map(MatchedContact::of));
    }

    @Override
    public Flux<PeopleSearchRoute.ResponseDTO> search(MailboxSession session, String query, Set<ObjectType> objectTypesFilter,
                                                      int limit, Optional<AddressBookScope> addressBookScope) {
        return addressBookScope
            .map(scope -> classify(session, objectTypesFilter, searchWithin(session, scope, query, limit)))
            .orElseGet(() -> search(session, query, objectTypesFilter, limit));
    }

    /**
     * Never falls back to the legacy search: when none of the requested address books is readable by the
     * requester, no contact is returned.
     */
    private Flux<MatchedContact> searchWithin(MailboxSession session, AddressBookScope scope, String query, int limit) {
        if (scope.addressBooks().isEmpty()) {
            return Flux.empty();
        }
        return userDAO.retrieve(session.getUser())
            .flatMap(requester -> addressBookSearchSourceResolver.resolve(requester, scope.addressBooks()))
            .filter(readableAddressBooks -> !readableAddressBooks.isEmpty())
            .flatMapMany(readableAddressBooks -> scopedContactSearchService.search(new ContactSearchQuery(query, readableAddressBooks, limit)))
            .concatMapIterable(ContactSearchProvider::matchedContacts)
            .distinct(MatchedContact::emailAddress);
    }

    private static List<MatchedContact> matchedContacts(ContactSearchDocument document) {
        return document.emails().stream()
            .sorted(Comparator.comparing(MailAddress::asString))
            .map(emailAddress -> MatchedContact.of(emailAddress, document.displayName()))
            .toList();
    }

    private Flux<PeopleSearchRoute.ResponseDTO> classify(MailboxSession session, Set<ObjectType> objectTypesFilter, Flux<MatchedContact> contacts) {
        return userResolutionAllowed(session, objectTypesFilter)
            .flatMapMany(allowed -> contacts
                .flatMap(contact -> resolveUserOrContactType(contact, session, allowed)
                    .map(lookupResult -> toResponseDTO(lookupResult, contact))));
    }

    private Mono<Boolean> userResolutionAllowed(MailboxSession session,
                                                Set<ObjectType> objectTypesFilter) {
        boolean userTypeAllowedByClient = objectTypesFilter.isEmpty() || objectTypesFilter.contains(ObjectType.USER);

        return session.getUser().getDomainPart()
            .map(domain -> domainSettingsResolver.resolveUserSearchMode(domain)
                .map(mode -> userTypeAllowedByClient && mode != UserSearchMode.DISABLED))
            .orElse(Mono.just(userTypeAllowedByClient));
    }

    private Mono<UserLookupResult> resolveUserOrContactType(MatchedContact contact, MailboxSession session, boolean allowUser) {
        if (allowUser) {
            return tryResolveUser(contact, session)
                .defaultIfEmpty(UserLookupResult.contact(contact.id().toString()));
        }

        return Mono.just(UserLookupResult.contact(contact.id().toString()));
    }

    /**
     * A contact is exposed as a user only when the searcher may see that user's domain: otherwise the OpenPaaS id
     * of a user of another tenant would leak, and the search would tell whether that account exists.
     */
    private Mono<UserLookupResult> tryResolveUser(MatchedContact contact, MailboxSession session) {
        return userDAO.retrieve(Username.fromMailAddress(contact.emailAddress()))
            .filter(user -> isVisibleTo(user, session))
            .map(user -> UserLookupResult.user(user.id().value()));
    }

    private boolean isVisibleTo(OpenPaaSUser user, MailboxSession session) {
        return user.username().getDomainPart()
            .map(domain -> !crossDomainAccessControl.denies(session, domain))
            .orElse(false);
    }

    private PeopleSearchRoute.ResponseDTO toResponseDTO(UserLookupResult lookupResult, MatchedContact contact) {
        return new ContactResponseDTO(lookupResult.id(),
            contact.emailAddress().asString(),
            contact.displayName(),
            buildAvatarUrl(baseAvatarUrl, contact.emailAddress().asString()).toString(),
            lookupResult.objectType().name().toLowerCase());
    }
}
