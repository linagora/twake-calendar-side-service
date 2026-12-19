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

package com.linagora.calendar.storage.configuration;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Ordered by identifier, the value being ignored: a configuration holds a single entry per identifier. This order is not
 * consistent with equals: do not use it in a sorted set.
 */
public record ConfigurationEntry(ModuleName moduleName, ConfigurationKey configurationKey, JsonNode node) implements Comparable<ConfigurationEntry> {

    public static ConfigurationEntry of(String moduleName, String configurationKey, JsonNode node) {
        return new ConfigurationEntry(new ModuleName(moduleName), new ConfigurationKey(configurationKey), node);
    }

    public static ConfigurationEntry of(EntryIdentifier entryIdentifier, JsonNode node) {
        return new ConfigurationEntry(entryIdentifier.moduleName(), entryIdentifier.configurationKey(), node);
    }

    public EntryIdentifier getEntryIdentifier() {
        return new EntryIdentifier(moduleName, configurationKey);
    }

    @Override
    public int compareTo(ConfigurationEntry other) {
        return getEntryIdentifier().compareTo(other.getEntryIdentifier());
    }
}
