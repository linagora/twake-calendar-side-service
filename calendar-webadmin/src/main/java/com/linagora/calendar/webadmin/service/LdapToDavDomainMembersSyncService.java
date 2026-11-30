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

import java.util.List;
import java.util.Optional;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.linagora.calendar.dav.AddressBookContact;
import com.linagora.calendar.dav.CardDavClient;
import com.linagora.calendar.storage.DomainSettingsResolver;
import com.linagora.calendar.storage.OpenPaaSDomain;
import com.linagora.calendar.storage.UserSearchMode;
import com.linagora.calendar.storage.ldap.LdapDomainMemberProvider;
import com.linagora.calendar.storage.ldap.LdapFilter;
import com.linagora.calendar.storage.ldap.LdapUser;
import com.linagora.calendar.storage.ldap.LdapUserContactMapper;
import com.linagora.calendar.webadmin.service.DavDomainMemberUpdateApplier.ContactUpdateContext;
import com.linagora.calendar.webadmin.service.DavDomainMemberUpdateApplier.UpdateResult;

import reactor.core.publisher.Mono;

public class LdapToDavDomainMembersSyncService {

    private static final Logger LOGGER = LoggerFactory.getLogger(LdapToDavDomainMembersSyncService.class);

    private final LdapDomainMemberProvider ldapDomainMemberProvider;
    private final CardDavClient davClient;
    private final DomainSettingsResolver domainSettingsResolver;
    private final LdapUserContactMapper ldapUserContactMapper;

    @Inject
    public LdapToDavDomainMembersSyncService(LdapDomainMemberProvider ldapDomainMemberProvider,
                                             CardDavClient davClient,
                                             LdapUserContactMapper ldapUserContactMapper,
                                             DomainSettingsResolver domainSettingsResolver) {
        this.ldapDomainMemberProvider = ldapDomainMemberProvider;
        this.davClient = davClient;
        this.domainSettingsResolver = domainSettingsResolver;
        this.ldapUserContactMapper = ldapUserContactMapper;
    }

    public Mono<UpdateResult> syncDomainMembers(OpenPaaSDomain openPaaSDomain, ContactUpdateContext contexts) {
        return syncDomainMembers(openPaaSDomain, contexts, Optional.empty());
    }

    public Mono<UpdateResult> syncDomainMembers(OpenPaaSDomain openPaaSDomain, ContactUpdateContext contexts, Optional<LdapFilter> ldapFilter) {
        return domainSettingsResolver.resolveUserSearchMode(openPaaSDomain.domain())
            .flatMap(mode -> {
                if (mode == UserSearchMode.DISABLED) {
                    // Preserve existing cards and avoid creating a book while user search is disabled.
                    LOGGER.info("Skipping LDAP sync for domain {} because user search is disabled", openPaaSDomain.domain());
                    return Mono.just(contexts.toUpdateResult());
                }
                boolean readable = mode == UserSearchMode.ENABLED;
                return Mono.zip(fetchLdapDomainMembers(openPaaSDomain, ldapFilter), fetchDavDomainMembers(openPaaSDomain, readable))
                    .flatMap(tuple -> {
                        List<LdapUser> ldapMembers = tuple.getT1();
                        List<AddressBookContact> davContacts = tuple.getT2();
                        DomainMemberUpdate domainMemberUpdate = DomainMemberUpdate.compute(ldapMembers, davContacts, ldapUserContactMapper);
                        return new DavDomainMemberUpdateApplier.Default(davClient, openPaaSDomain.id(), readable)
                            .apply(domainMemberUpdate, contexts);
                    })
                    .doOnSubscribe(sub -> LOGGER.info("Syncing domain: {}{}", openPaaSDomain.domain(),
                        ldapFilter.map(filter -> " with LDAP filter " + filter.asString()).orElse("")));
            });
    }

    private Mono<List<AddressBookContact>> fetchDavDomainMembers(OpenPaaSDomain openPaaSDomain, boolean readable) {
        return davClient.listContactDomainMembers(openPaaSDomain.id(), readable)
            .map(AddressBookContact::parse)
            .defaultIfEmpty(List.of())
            .doOnError(throwable -> LOGGER.error("Error fetching DAV domain members for domain: {}", openPaaSDomain.domain(), throwable));
    }

    private Mono<List<LdapUser>> fetchLdapDomainMembers(OpenPaaSDomain openPaaSDomain, Optional<LdapFilter> ldapFilter) {
        return ldapFilter
            .map(filter -> ldapDomainMemberProvider.domainMembers(openPaaSDomain.domain(), Optional.of(filter)))
            .orElseGet(() -> ldapDomainMemberProvider.domainMembers(openPaaSDomain.domain()))
            .collectList()
            .defaultIfEmpty(List.of())
            .doOnError(throwable -> LOGGER.error("Error fetching LDAP domain members for domain: {}", openPaaSDomain.domain(), throwable));
    }
}
