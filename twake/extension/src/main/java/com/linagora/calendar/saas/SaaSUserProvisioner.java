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

package com.linagora.calendar.saas;

import java.util.Objects;
import java.util.Optional;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.apache.james.core.Username;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.linagora.calendar.dav.AddressBookContact;
import com.linagora.calendar.dav.CardDavClient;
import com.linagora.calendar.dav.CardDavClient.DomainMemberCard;
import com.linagora.calendar.storage.DomainSettingsResolver;
import com.linagora.calendar.storage.OpenPaaSDomain;
import com.linagora.calendar.storage.OpenPaaSDomainDAO;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.OpenPaaSUserDAO;
import com.linagora.calendar.storage.UserContactResolver;
import com.linagora.calendar.storage.UserContactResolver.UserContact;
import com.linagora.calendar.storage.UserNameResolver.UserNames;
import com.linagora.calendar.storage.UserSearchMode;

import reactor.core.publisher.Mono;

public class SaaSUserProvisioner {
    private static final Logger LOGGER = LoggerFactory.getLogger(SaaSUserProvisioner.class);
    private static final boolean ADD_WHEN_MISSING = true;

    private final OpenPaaSUserDAO userDAO;
    private final OpenPaaSDomainDAO domainDAO;
    private final CardDavClient cardDavClient;
    private final DomainSettingsResolver domainSettingsResolver;
    private final UserContactResolver userContactResolver;

    @Inject
    public SaaSUserProvisioner(OpenPaaSUserDAO userDAO,
                               OpenPaaSDomainDAO domainDAO,
                               CardDavClient cardDavClient,
                               DomainSettingsResolver domainSettingsResolver,
                               UserContactResolver userContactResolver) {
        this.userDAO = userDAO;
        this.domainDAO = domainDAO;
        this.cardDavClient = cardDavClient;
        this.domainSettingsResolver = domainSettingsResolver;
        this.userContactResolver = userContactResolver;
    }

    // The directory is looked up once, for both the names and the domain member card.
    public Mono<OpenPaaSUser> provisionUser(Username username) {
        return lookupDirectory(username)
            .flatMap(userContact -> registerUser(username, userContact.flatMap(UserContact::names))
                .flatMap(user -> addUserToDomainAddressBook(user.username(), userContact).thenReturn(user)));
    }

    // Adds the member card without registering the user. Directory failures are propagated, so that the
    // card is never written without the directory details.
    public Mono<Void> addToDomainAddressBook(Username username) {
        return userContactResolver.resolve(username)
            .flatMap(userContact -> addUserToDomainAddressBook(username, userContact));
    }

    // Unlike an addition, an update only rewrites an existing card: a member without one may have been excluded by the
    // filter of the LDAP sync. Nor does it touch the card of a user unknown to the directory, who may have been deleted
    // since. Directory failures are propagated.
    public Mono<Void> updateInDomainAddressBook(Username username) {
        return userContactResolver.resolve(username)
            .flatMap(userContact -> {
                if (userContact.isEmpty()) {
                    LOGGER.warn("User {} is unknown to the directory, its domain member card is not updated", username.asString());
                    return Mono.empty();
                }
                return writeDomainMemberCard(username, userContact, !ADD_WHEN_MISSING);
            });
    }

    // A directory failure does not block the provisioning nor the reimport: the user is then handled as unknown to the
    // directory, the next subscription or settings message, or the LDAP sync, filling its names and card.
    private Mono<Optional<UserContact>> lookupDirectory(Username username) {
        return userContactResolver.resolve(username)
            .onErrorResume(error -> {
                LOGGER.warn("Could not resolve the directory details of user {}, handling it without them",
                    username.asString(), error);
                return Mono.just(Optional.empty());
            });
    }

    private Mono<OpenPaaSUser> registerUser(Username username, Optional<UserNames> maybeNames) {
        return userDAO.retrieve(username)
            .flatMap(user -> reimportDisplayName(user, maybeNames))
            .switchIfEmpty(Mono.defer(() -> userDAO.add(username, maybeNames)
                .doOnSuccess(created -> LOGGER.info("Registered user {} from SaaS subscription", username.asString()))));
    }

    /**
     * Reimports the names and the domain member card of an already registered user from the directory
     * (typically LDAP), so that a rename there reaches calendar, and through the card the other apps, upon
     * the next {@code settings} message. See issues #929 and #1167. The directory is looked up once. On a directory
     * failure, the user is handled as unknown to the directory: its names and existing card are left untouched.
     * CardDav failures are propagated.
     */
    public Mono<OpenPaaSUser> reimportFromDirectory(OpenPaaSUser user) {
        return lookupDirectory(user.username())
            .flatMap(userContact -> reimportDisplayName(user, userContact.flatMap(UserContact::names))
                .flatMap(reimported -> addUserToDomainAddressBook(reimported.username(), userContact).thenReturn(reimported)));
    }

    private Mono<OpenPaaSUser> reimportDisplayName(OpenPaaSUser user, Optional<UserNames> maybeNames) {
        return maybeNames
            .filter(names -> displayNameChanged(user, names))
            .map(names -> userDAO.update(user.id(), user.username(), names.firstname(), names.lastname())
                .doOnSuccess(ignored -> LOGGER.info("Updated display name of user {}", user.username().asString()))
                .thenReturn(new OpenPaaSUser(user.username(), user.id(), names.firstname(), names.lastname())))
            .orElseGet(() -> Mono.just(user));
    }

    private boolean displayNameChanged(OpenPaaSUser user, UserNames names) {
        return !Objects.equals(StringUtils.defaultString(user.firstname()), StringUtils.defaultString(names.firstname()))
            || !Objects.equals(StringUtils.defaultString(user.lastname()), StringUtils.defaultString(names.lastname()));
    }

    private Mono<Void> addUserToDomainAddressBook(Username username, Optional<UserContact> userContact) {
        return writeDomainMemberCard(username, userContact, ADD_WHEN_MISSING);
    }

    private Mono<Void> writeDomainMemberCard(Username username, Optional<UserContact> userContact, boolean addWhenMissing) {
        return Mono.justOrEmpty(username.getDomainPart())
            .flatMap(domain -> domainSettingsResolver.resolveUserSearchMode(domain)
                .flatMap(mode -> domainDAO.retrieve(domain)
                    .switchIfEmpty(Mono.fromRunnable(() -> LOGGER.warn("Domain {} is not provisioned, the member card of user {} is not written",
                        domain.asString(), username.asString())))
                    .flatMap(openPaaSDomain -> writeDomainMemberCard(openPaaSDomain, username, userContact, mode == UserSearchMode.ENABLED, addWhenMissing))));
    }

    private Mono<Void> writeDomainMemberCard(OpenPaaSDomain domain, Username username, Optional<UserContact> userContact,
                                             boolean readable, boolean addWhenMissing) {
        return Mono.fromCallable(() -> toAddressBookContact(username, userContact))
            .flatMap(addressBookContact -> findDomainMemberCard(domain, username)
                .flatMap(existing -> {
                    if (existing.isPresent()) {
                        return updateCard(domain, username, userContact, addressBookContact, existing.get(), readable);
                    }
                    if (addWhenMissing) {
                        return upsert(domain, username, addressBookContact.vcardUid(), addressBookContact, readable);
                    }
                    LOGGER.debug("User {} has no domain member card, none is added", username.asString());
                    return Mono.empty();
                }));
    }

    // The card of the member may have been written by the LDAP sync under another name: it is looked up by email so that
    // it gets updated rather than a second card added. Of several cards of the member, the first one is updated.
    private Mono<Optional<DomainMemberCard>> findDomainMemberCard(OpenPaaSDomain domain, Username username) {
        return Mono.fromCallable(username::asMailAddress)
            .flatMapMany(mail -> cardDavClient.findContactsDomainMembersByEmail(domain.id(), mail))
            .next()
            .map(Optional::of)
            .defaultIfEmpty(Optional.empty());
    }

    // The existing card is rewritten in place, keeping its name and uid, only when the directory details differ from it.
    // Without directory details, a card holding only the mail never overrides it, as it may be a fuller one.
    private Mono<Void> updateCard(OpenPaaSDomain domain, Username username, Optional<UserContact> userContact,
                                  AddressBookContact addressBookContact, DomainMemberCard card, boolean readable) {
        if (userContact.isEmpty() || addressBookContact.hasSameContentAs(card.contact())) {
            return Mono.empty();
        }
        return Mono.fromCallable(() -> toAddressBookContact(username, userContact, card.contact().uid()))
            .flatMap(updatedContact -> upsert(domain, username, card.vcardUid(), updatedContact, readable));
    }

    private AddressBookContact toAddressBookContact(Username username, Optional<UserContact> userContact) throws Exception {
        return toAddressBookContact(username, userContact, Optional.empty());
    }

    private AddressBookContact toAddressBookContact(Username username, Optional<UserContact> userContact, Optional<String> uid) throws Exception {
        AddressBookContact.Builder builder = AddressBookContact.builder()
            .uid(uid)
            .mail(username.asMailAddress());
        userContact.ifPresent(builder::userContact);
        return builder.build();
    }

    private Mono<Void> upsert(OpenPaaSDomain domain, Username username, String vcardUid, AddressBookContact contact, boolean readable) {
        return cardDavClient.upsertContactDomainMembers(domain.id(), vcardUid, contact.toVcardBytes(), readable)
            .doOnSuccess(ignored -> LOGGER.info("Upserted user {} in domain member addressbook of domain {}",
                username.asString(), domain.domain().asString()));
    }
}
