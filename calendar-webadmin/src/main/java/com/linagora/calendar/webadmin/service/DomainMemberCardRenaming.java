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

package com.linagora.calendar.webadmin.service;

import static org.apache.james.util.ReactorUtils.DEFAULT_CONCURRENCY;

import java.util.List;
import java.util.Optional;

import jakarta.inject.Inject;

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
import com.linagora.calendar.storage.UserSearchMode;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Carries a change of the address of a user to the domain member address book: the cards of the previous address are
 * replaced by a single card of the new one, holding the names of the user and keeping the other details of the previous
 * card. A user without card keeps having none. The new card is written before the previous ones are deleted, so that a
 * failure never leaves the user without card.
 */
public class DomainMemberCardRenaming {
    private static final Logger LOGGER = LoggerFactory.getLogger(DomainMemberCardRenaming.class);

    private record LocatedCard(OpenPaaSDomain domain, DomainMemberCard card) {
    }

    private final CardDavClient cardDavClient;
    private final OpenPaaSDomainDAO domainDAO;
    private final DomainSettingsResolver domainSettingsResolver;

    @Inject
    public DomainMemberCardRenaming(CardDavClient cardDavClient, OpenPaaSDomainDAO domainDAO, DomainSettingsResolver domainSettingsResolver) {
        this.cardDavClient = cardDavClient;
        this.domainDAO = domainDAO;
        this.domainSettingsResolver = domainSettingsResolver;
    }

    public Mono<Void> rename(Username previous, OpenPaaSUser renamed) {
        return cardsOf(previous)
            .collectList()
            .filter(previousCards -> !previousCards.isEmpty())
            .flatMap(previousCards -> writeCard(renamed, previousCards.getFirst().card().contact())
                .then(delete(previousCards)));
    }

    private Mono<Void> writeCard(OpenPaaSUser renamed, AddressBookContact previousContact) {
        return domainOf(renamed.username())
            .flatMap(domain -> cardsOf(domain, renamed.username())
                .next()
                .map(Optional::of)
                .defaultIfEmpty(Optional.empty())
                .flatMap(existingCard -> upsert(domain, renamed, renamedContact(renamed, previousContact, existingCard), existingCard)));
    }

    private Mono<Void> upsert(OpenPaaSDomain domain, OpenPaaSUser renamed, AddressBookContact contact, Optional<LocatedCard> existingCard) {
        String vcardUid = existingCard.map(located -> located.card().vcardUid())
            .orElseGet(contact::vcardUid);
        return readable(domain)
            .flatMap(readable -> cardDavClient.upsertContactDomainMembers(domain.id(), vcardUid, contact.toVcardBytes(), readable))
            .doOnSuccess(ignored -> LOGGER.info("Wrote the domain member card of renamed user {} in domain {}",
                renamed.username().asString(), domain.domain().asString()));
    }

    private AddressBookContact renamedContact(OpenPaaSUser renamed, AddressBookContact previousContact, Optional<LocatedCard> existingCard) {
        return AddressBookContact.builder()
            .uid(existingCard.flatMap(located -> located.card().contact().uid()))
            .givenName(Optional.ofNullable(renamed.firstname()))
            .familyName(Optional.ofNullable(renamed.lastname()))
            .displayName(renamed.fullName())
            .mail(renamed.username().asString())
            .telephoneNumber(previousContact.telephoneNumber())
            .extraProperties(previousContact.extraProperties())
            .build();
    }

    private Mono<Boolean> readable(OpenPaaSDomain domain) {
        return domainSettingsResolver.resolveUserSearchMode(domain.domain())
            .map(UserSearchMode.ENABLED::equals);
    }

    private Mono<Void> delete(List<LocatedCard> cards) {
        return Flux.fromIterable(cards)
            .flatMap(located -> cardDavClient.deleteContactDomainMembers(located.domain().id(), located.card().vcardUid())
                .doOnSuccess(ignored -> LOGGER.info("Deleted the domain member card {} of a previous user address in domain {}",
                    located.card().vcardUid(), located.domain().domain().asString())), DEFAULT_CONCURRENCY)
            .then();
    }

    private Flux<LocatedCard> cardsOf(Username username) {
        return domainOf(username)
            .flatMapMany(domain -> cardsOf(domain, username));
    }

    private Flux<LocatedCard> cardsOf(OpenPaaSDomain domain, Username username) {
        return Mono.fromCallable(username::asMailAddress)
            .flatMapMany(mail -> cardDavClient.findContactsDomainMembersByEmail(domain.id(), mail))
            .map(card -> new LocatedCard(domain, card));
    }

    private Mono<OpenPaaSDomain> domainOf(Username username) {
        return Mono.justOrEmpty(username.getDomainPart())
            .flatMap(domainDAO::retrieve);
    }
}
