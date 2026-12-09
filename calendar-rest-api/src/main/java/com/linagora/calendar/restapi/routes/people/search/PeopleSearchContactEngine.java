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

import java.util.Arrays;
import java.util.Optional;

import org.apache.commons.configuration2.Configuration;

/**
 * The search serving the contacts of the people search, for every request.
 */
public enum PeopleSearchContactEngine {
    /**
     * The auto-complete of the emails the user exchanged with ({@code EmailAddressContactSearchEngine}).
     */
    LEGACY("legacy"),
    /**
     * The contacts of the address books the user may read ({@code ContactSearchService}).
     */
    ADDRESS_BOOK("addressbook");

    public static final String PROPERTY = "people.search.contact.engine";
    public static final PeopleSearchContactEngine DEFAULT = LEGACY;

    public static PeopleSearchContactEngine parse(Configuration configuration) {
        return Optional.ofNullable(configuration.getString(PROPERTY, null))
            .map(PeopleSearchContactEngine::fromValue)
            .orElse(DEFAULT);
    }

    private static PeopleSearchContactEngine fromValue(String value) {
        return Arrays.stream(values())
            .filter(engine -> engine.value.equalsIgnoreCase(value.trim()))
            .findFirst()
            .orElseThrow(() -> new IllegalArgumentException("Unknown '%s' value: '%s', expecting 'legacy' or 'addressbook'"
                .formatted(PROPERTY, value)));
    }

    private final String value;

    PeopleSearchContactEngine(String value) {
        this.value = value;
    }
}
