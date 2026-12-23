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

package com.linagora.calendar.storage.ldap;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

import org.apache.commons.lang3.StringUtils;
import org.apache.james.core.MailAddress;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.common.base.Preconditions;
import com.google.common.collect.ImmutableMap;
import com.linagora.calendar.storage.UserNameResolver.UserNames;
import com.unboundid.ldap.sdk.SearchResultEntry;

public record LdapUser(Optional<String> uid,
                       Optional<String> cn,
                       Optional<String> sn,
                       Optional<String> givenName,
                       Optional<MailAddress> mail,
                       Optional<String> telephoneNumber,
                       Optional<String> displayName,
                       ImmutableMap<String, String> extraAttributes) {
    public static class Builder {
        private Optional<String> uid = Optional.empty();
        private Optional<String> cn = Optional.empty();
        private Optional<String> sn = Optional.empty();
        private Optional<String> givenName = Optional.empty();
        private Optional<MailAddress> mail = Optional.empty();
        private Optional<String> telephoneNumber = Optional.empty();
        private Optional<String> displayName = Optional.empty();
        private ImmutableMap<String, String> extraAttributes = ImmutableMap.of();

        public Builder uid(String uid) {
            this.uid = Optional.of(uid);
            return this;
        }

        public Builder cn(String cn) {
            this.cn = Optional.of(cn);
            return this;
        }

        public Builder sn(String sn) {
            this.sn = Optional.of(sn);
            return this;
        }

        public Builder givenName(String givenName) {
            this.givenName = Optional.ofNullable(givenName);
            return this;
        }

        public Builder mail(MailAddress mail) {
            this.mail = Optional.ofNullable(mail);
            return this;
        }

        public Builder telephoneNumber(String telephoneNumber) {
            this.telephoneNumber = Optional.ofNullable(telephoneNumber);
            return this;
        }

        public Builder displayName(String displayName) {
            this.displayName = Optional.ofNullable(displayName);
            return this;
        }

        public Builder extraAttributes(ImmutableMap<String, String> extraAttributes) {
            this.extraAttributes = extraAttributes;
            return this;
        }

        public LdapUser build() {
            return new LdapUser(uid, cn, sn, givenName, mail, telephoneNumber, displayName, extraAttributes);
        }
    }

    public static final Logger LOGGER = LoggerFactory.getLogger(LdapUser.class);

    public static Builder builder() {
        return new Builder();
    }

    public LdapUser {
        Preconditions.checkArgument(cn != null, "cn must not be null");
        Preconditions.checkArgument(sn != null, "sn must not be null");
    }

    public static LdapUser fromLdapEntry(SearchResultEntry entry, LdapVCardPropertiesConfiguration vcardPropertiesConfiguration) {
        LdapUser.Builder builder = LdapUser.builder();
        Optional.ofNullable(entry.getAttributeValue("uid")).ifPresent(builder::uid);
        Optional.ofNullable(entry.getAttributeValue("cn")).ifPresent(builder::cn);
        Optional.ofNullable(entry.getAttributeValue("sn")).ifPresent(builder::sn);
        Optional.ofNullable(entry.getAttributeValue("givenName")).ifPresent(builder::givenName);
        Optional.ofNullable(entry.getAttributeValue("mail"))
            .flatMap(mail -> {
                try {
                    return Optional.of(new MailAddress(mail));
                } catch (Exception e) {
                    LOGGER.error("Error while processing LDAP entry: {}", entry.getDN(), e);
                    return Optional.empty();
                }
            }).ifPresent(builder::mail);
        Optional.ofNullable(entry.getAttributeValue(vcardPropertiesConfiguration.telephoneAttribute())).ifPresent(builder::telephoneNumber);
        Optional.ofNullable(entry.getAttributeValue("displayName")).ifPresent(builder::displayName);
        builder.extraAttributes(readExtraAttributes(entry, vcardPropertiesConfiguration.ldapAttributes()));
        return builder.build();
    }

    // Keyed by the requested attribute names, holding the attributes present on the entry.
    private static ImmutableMap<String, String> readExtraAttributes(SearchResultEntry entry, Collection<String> extraAttributeNames) {
        return extraAttributeNames.stream()
            .distinct()
            .flatMap(name -> Optional.ofNullable(StringUtils.trimToNull(entry.getAttributeValue(name)))
                .map(value -> Map.entry(name, value))
                .stream())
            .collect(ImmutableMap.toImmutableMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    public UserNames toUserNames() {
        String lastname = sn.orElse("");
        String commonName = cn.orElse("");
        String firstname = lastname.isEmpty() ? commonName : commonName.replace(lastname, "").trim();
        return new UserNames(firstname, lastname);
    }
}
