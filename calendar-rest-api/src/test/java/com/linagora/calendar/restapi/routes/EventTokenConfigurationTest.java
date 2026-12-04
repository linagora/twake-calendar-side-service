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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.apache.commons.configuration2.PropertiesConfiguration;
import org.junit.jupiter.api.Test;

class EventTokenConfigurationTest {

    @Test
    void shouldDefaultToSixteenAddedAttendees() {
        // Given a configuration that does not set the limit
        PropertiesConfiguration configuration = new PropertiesConfiguration();

        // When it is parsed
        // Then at most 16 attendees are added through a token
        assertThat(EventTokenConfiguration.parse(configuration)).isEqualTo(new EventTokenConfiguration(16));
    }

    @Test
    void shouldReadTheConfiguredLimit() {
        // Given a configuration that sets the limit to 30
        PropertiesConfiguration configuration = new PropertiesConfiguration();
        configuration.addProperty("event.token.max.added.attendees", "30");

        // When it is parsed
        // Then at most 30 attendees are added through a token
        assertThat(EventTokenConfiguration.parse(configuration)).isEqualTo(new EventTokenConfiguration(30));
    }

    @Test
    void shouldRejectANonPositiveLimit() {
        // Given a configuration that sets the limit to 0
        PropertiesConfiguration configuration = new PropertiesConfiguration();
        configuration.addProperty("event.token.max.added.attendees", "0");

        // When it is parsed
        // Then it is rejected
        assertThatThrownBy(() -> EventTokenConfiguration.parse(configuration))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRejectANonNumericLimit() {
        // Given a configuration that sets the limit to a word
        PropertiesConfiguration configuration = new PropertiesConfiguration();
        configuration.addProperty("event.token.max.added.attendees", "many");

        // When it is parsed
        // Then it is rejected
        assertThatThrownBy(() -> EventTokenConfiguration.parse(configuration))
            .isInstanceOf(RuntimeException.class);
    }
}
