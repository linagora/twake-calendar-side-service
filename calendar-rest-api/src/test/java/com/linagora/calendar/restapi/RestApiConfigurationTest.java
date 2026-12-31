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

package com.linagora.calendar.restapi;

import static com.linagora.calendar.restapi.RestApiConfigurationFixture.configurationWithRequiredUrls;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.apache.commons.configuration2.BaseConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RestApiConfigurationTest {

    @Test
    void parseConfigurationShouldReadTheRequiredUrls() {
        BaseConfiguration configuration = configurationWithRequiredUrls();
        configuration.addProperty("admin.password", "secret");

        RestApiConfiguration restApiConfiguration = RestApiConfiguration.parseConfiguration(configuration);

        assertThat(restApiConfiguration.getCalendarSpaUrl()).hasToString(RestApiConfigurationFixture.CALENDAR_SPA_URL);
        assertThat(restApiConfiguration.getContactSpaUrl()).hasToString(RestApiConfigurationFixture.CONTACTS_SPA_URL);
        assertThat(restApiConfiguration.getSelfUrl()).hasToString(RestApiConfigurationFixture.SELF_URL);
        assertThat(restApiConfiguration.getDavURL()).hasToString(RestApiConfigurationFixture.DAV_URL);
        assertThat(restApiConfiguration.getVisioURL()).hasToString(RestApiConfigurationFixture.VISIO_URL);
    }

    @ParameterizedTest
    @ValueSource(strings = {"spa.calendar.url", "spa.contacts.url", "self.url", "dav.url", "visio.url", "admin.password"})
    void parseConfigurationShouldRejectAMissingRequiredProperty(String property) {
        BaseConfiguration configuration = configurationWithRequiredUrls();
        configuration.addProperty("admin.password", "secret");
        configuration.clearProperty(property);

        assertThatThrownBy(() -> RestApiConfiguration.parseConfiguration(configuration))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Expecting '" + property + "' to be specified");
    }
}
