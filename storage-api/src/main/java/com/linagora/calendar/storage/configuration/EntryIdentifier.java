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

import java.util.Comparator;

public record EntryIdentifier(ModuleName moduleName, ConfigurationKey configurationKey) implements Comparable<EntryIdentifier> {
    private static final Comparator<EntryIdentifier> ORDER = Comparator
        .comparing((EntryIdentifier identifier) -> identifier.moduleName().name(), Comparator.nullsFirst(Comparator.naturalOrder()))
        .thenComparing(identifier -> identifier.configurationKey().value(), Comparator.nullsFirst(Comparator.naturalOrder()));

    public static final EntryIdentifier LANGUAGE_IDENTIFIER = new EntryIdentifier(new ModuleName("core"), new ConfigurationKey("language"));

    @Override
    public int compareTo(EntryIdentifier other) {
        return ORDER.compare(this, other);
    }
}
