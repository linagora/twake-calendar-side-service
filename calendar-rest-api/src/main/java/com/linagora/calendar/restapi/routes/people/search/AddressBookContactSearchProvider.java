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

import static com.linagora.calendar.restapi.routes.people.search.ContactSearchProvider.buildAvatarUrl;

import java.net.URL;
import java.util.Set;

import jakarta.inject.Inject;
import jakarta.inject.Named;

import org.apache.commons.lang3.StringUtils;
import org.apache.james.core.Username;
import org.apache.james.mailbox.MailboxSession;

import com.linagora.calendar.dav.ContactSearchSourceResolver;
import com.linagora.calendar.restapi.routes.CrossDomainAccessControl;
import com.linagora.calendar.restapi.routes.PeopleSearchRoute.ObjectType;
import com.linagora.calendar.restapi.routes.PeopleSearchRoute.ResponseDTO;
import com.linagora.calendar.restapi.routes.people.search.ContactSearchProvider.ContactResponseDTO;
import com.linagora.calendar.storage.DomainSettingsResolver;
import com.linagora.calendar.storage.OpenPaaSUserDAO;
import com.linagora.calendar.storage.UserSearchMode;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteQuery;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteService;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteSuggestion;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection;
import com.linagora.tmail.james.jmap.contact.ContactFields;
import com.linagora.tmail.james.jmap.contact.EmailAddressContact;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public class AddressBookContactSearchProvider implements PeopleSearchProvider {
    private static final Set<ObjectType> OBJECT_TYPES = Set.of(ObjectType.CONTACT);

    private final URL baseAvatarUrl;
    private final ContactAutocompleteService contactAutocompleteService;
    private final ContactSearchSourceResolver sourceResolver;
    private final OpenPaaSUserDAO userDAO;
    private final DomainSettingsResolver domainSettingsResolver;
    private final CrossDomainAccessControl crossDomainAccessControl;

    @Inject
    public AddressBookContactSearchProvider(@Named("selfUrl") URL baseAvatarUrl,
                                            ContactAutocompleteService contactAutocompleteService,
                                            ContactSearchSourceResolver sourceResolver,
                                            OpenPaaSUserDAO userDAO,
                                            DomainSettingsResolver domainSettingsResolver,
                                            CrossDomainAccessControl crossDomainAccessControl) {
        this.baseAvatarUrl = baseAvatarUrl;
        this.contactAutocompleteService = contactAutocompleteService;
        this.sourceResolver = sourceResolver;
        this.userDAO = userDAO;
        this.domainSettingsResolver = domainSettingsResolver;
        this.crossDomainAccessControl = crossDomainAccessControl;
    }

    @Override
    public Set<ObjectType> supportedTypes() {
        return OBJECT_TYPES;
    }

    @Override
    public Flux<ResponseDTO> search(MailboxSession session, String query, Set<ObjectType> objectTypesFilter, int limit) {
        return userResolutionAllowed(session, objectTypesFilter)
            .flatMapMany(allowUser -> userDAO.retrieve(session.getUser())
                .flatMap(sourceResolver::resolve)
                .flatMapMany(collections -> autocomplete(query, collections, limit))
                .transform(suggestions -> mapSuggestions(suggestions, session, allowUser)));
    }

    private Flux<ResponseDTO> mapSuggestions(Flux<ContactAutocompleteSuggestion> suggestions,
                                              MailboxSession session,
                                              boolean allowUser) {
        if (!allowUser) {
            return suggestions.map(this::toContactResponse);
        }
        return suggestions.flatMap(suggestion -> toResponseDTO(suggestion, session));
    }

    private Flux<ContactAutocompleteSuggestion> autocomplete(String query, Set<ContactCollection> collections, int limit) {
        if (collections.isEmpty()) {
            return Flux.empty();
        }
        return contactAutocompleteService.autocomplete(new ContactAutocompleteQuery(query, collections, limit));
    }

    private Mono<Boolean> userResolutionAllowed(MailboxSession session, Set<ObjectType> objectTypesFilter) {
        boolean userTypeAllowedByClient = objectTypesFilter.isEmpty() || objectTypesFilter.contains(ObjectType.USER);
        if (!userTypeAllowedByClient) {
            return Mono.just(false);
        }

        return session.getUser().getDomainPart()
            .map(domain -> domainSettingsResolver.resolveUserSearchMode(domain)
                .map(mode -> mode != UserSearchMode.DISABLED))
            .orElse(Mono.just(true));
    }

    private Mono<ResponseDTO> toResponseDTO(ContactAutocompleteSuggestion suggestion, MailboxSession session) {
        ContactResponseDTO contact = toContactResponse(suggestion);
        return userDAO.retrieve(Username.fromMailAddress(suggestion.email()))
            .filter(user -> user.username().getDomainPart()
                .map(domain -> !crossDomainAccessControl.denies(session, domain))
                .orElse(false))
            .<ResponseDTO>map(user -> responseDTO(user.id().value(), ObjectType.USER, suggestion, contact.displayName()))
            .defaultIfEmpty(contact);
    }

    private ContactResponseDTO toContactResponse(ContactAutocompleteSuggestion suggestion) {
        ContactFields fields = ContactFields.of(suggestion.email(), suggestion.firstname().orElse(""), suggestion.surname().orElse(""));
        String displayName = suggestion.displayName()
            .filter(StringUtils::isNotBlank)
            .orElseGet(() -> StringUtils.defaultIfBlank(fields.fullName(), suggestion.email().asString()));
        return responseDTO(EmailAddressContact.of(fields).id().toString(), ObjectType.CONTACT, suggestion, displayName);
    }

    private ContactResponseDTO responseDTO(String id, ObjectType objectType, ContactAutocompleteSuggestion suggestion, String displayName) {
        String email = suggestion.email().asString();
        return new ContactResponseDTO(id, email, displayName, buildAvatarUrl(baseAvatarUrl, email).toString(), objectType.serialize());
    }
}
