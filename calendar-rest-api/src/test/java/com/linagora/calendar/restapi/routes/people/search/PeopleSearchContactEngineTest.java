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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.apache.commons.configuration2.PropertiesConfiguration;
import org.junit.jupiter.api.Test;

class PeopleSearchContactEngineTest {

    @Test
    void shouldDefaultToTheLegacyEngine() {
        assertThat(PeopleSearchContactEngine.parse(new PropertiesConfiguration()))
            .isEqualTo(PeopleSearchContactEngine.LEGACY);
    }

    @Test
    void shouldReadTheLegacyEngine() {
        assertThat(PeopleSearchContactEngine.parse(configuration("legacy")))
            .isEqualTo(PeopleSearchContactEngine.LEGACY);
    }

    @Test
    void shouldReadTheAddressBookEngine() {
        assertThat(PeopleSearchContactEngine.parse(configuration("addressbook")))
            .isEqualTo(PeopleSearchContactEngine.ADDRESS_BOOK);
    }

    @Test
    void shouldIgnoreCaseAndSurroundingSpaces() {
        assertThat(PeopleSearchContactEngine.parse(configuration(" AddressBook ")))
            .isEqualTo(PeopleSearchContactEngine.ADDRESS_BOOK);
    }

    @Test
    void shouldRejectAnUnknownEngine() {
        assertThatThrownBy(() -> PeopleSearchContactEngine.parse(configuration("opensearch")))
            .isInstanceOf(IllegalArgumentException.class);
    }

    private static PropertiesConfiguration configuration(String engine) {
        PropertiesConfiguration configuration = new PropertiesConfiguration();
        configuration.addProperty(PeopleSearchContactEngine.PROPERTY, engine);
        return configuration;
    }
}
