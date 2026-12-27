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

package com.linagora.calendar.restapi.routes;

import static com.linagora.calendar.storage.configuration.EntryIdentifier.TWP_SETTINGS_VERSION_IDENTIFIER;

import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.inject.Inject;

import com.google.common.collect.ImmutableSet;
import com.linagora.calendar.storage.configuration.ConfigurationEntry;
import com.linagora.calendar.storage.configuration.EntryIdentifier;
import com.linagora.calendar.storage.configuration.ReadOnlyPropertyProvider;

/**
 * The settings a user cannot write: the ones managed by Twake Workplace when it is enabled, and the version of these, whether
 * it is enabled or not.
 */
public class ReadOnlySettings {
    private final Set<EntryIdentifier> identifiers;

    @Inject
    public ReadOnlySettings(ReadOnlyPropertyProvider readOnlyPropertyProvider) {
        this.identifiers = ImmutableSet.<EntryIdentifier>builder()
            .addAll(readOnlyPropertyProvider.readOnlySettings())
            .add(TWP_SETTINGS_VERSION_IDENTIFIER)
            .build();
    }

    void checkNotWritten(Set<ConfigurationEntry> written) {
        refuse(written.stream()
            .filter(this::isReadOnly));
    }

    /**
     * For a client replacing all the settings: it may send the read-only ones back as they are, or leave them out, in which case
     * they are kept. One that is not stored is ignored, as the client then sends back the default value it was given.
     */
    Set<ConfigurationEntry> replaceAll(Set<ConfigurationEntry> written, Set<ConfigurationEntry> stored) {
        Map<EntryIdentifier, ConfigurationEntry> storedReadOnly = stored.stream()
            .filter(this::isReadOnly)
            .collect(Collectors.toMap(ConfigurationEntry::getEntryIdentifier, Function.identity(), (first, last) -> last));

        refuse(written.stream()
            .filter(this::isReadOnly)
            .filter(entry -> storedReadOnly.containsKey(entry.getEntryIdentifier()))
            .filter(entry -> !entry.equals(storedReadOnly.get(entry.getEntryIdentifier()))));

        return ImmutableSet.<ConfigurationEntry>builder()
            .addAll(written.stream()
                .filter(entry -> !isReadOnly(entry))
                .iterator())
            .addAll(storedReadOnly.values())
            .build();
    }

    private boolean isReadOnly(ConfigurationEntry entry) {
        return identifiers.contains(entry.getEntryIdentifier());
    }

    private static void refuse(Stream<ConfigurationEntry> forbidden) {
        String names = forbidden.map(entry -> entry.configurationKey().value())
            .distinct()
            .sorted()
            .collect(Collectors.joining(", "));
        if (!names.isEmpty()) {
            throw new IllegalArgumentException("Cannot modify read-only settings: " + names);
        }
    }
}
