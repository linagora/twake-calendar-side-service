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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class UserSettingsConfigurationTest {
    @Test
    void shouldAcceptUpToTheDefaultLimit() {
        UserSettingsConfiguration configuration = UserSettingsConfiguration.parse(new PropertiesConfiguration());

        assertThat(configuration.accepts(500)).isTrue();
        assertThat(configuration.accepts(501)).isFalse();
    }

    @Test
    void shouldReadTheConfiguredLimit() {
        UserSettingsConfiguration configuration = parse("2");

        assertThat(configuration.accepts(2)).isTrue();
        assertThat(configuration.accepts(3)).isFalse();
    }

    @Test
    void shouldAcceptAnyCountWhenDisabled() {
        assertThat(parse("-1").accepts(Integer.MAX_VALUE)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-2", "many"})
    void shouldRejectAnInvalidLimit(String limit) {
        assertThatThrownBy(() -> parse(limit))
            .isInstanceOf(RuntimeException.class);
    }

    private static UserSettingsConfiguration parse(String limit) {
        PropertiesConfiguration configuration = new PropertiesConfiguration();
        configuration.addProperty("user.settings.max.count", limit);
        return UserSettingsConfiguration.parse(configuration);
    }
}
