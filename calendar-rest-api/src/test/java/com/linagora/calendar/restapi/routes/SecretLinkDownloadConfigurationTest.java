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

import java.time.Duration;

import org.apache.commons.configuration2.PropertiesConfiguration;
import org.junit.jupiter.api.Test;

class SecretLinkDownloadConfigurationTest {

    @Test
    void shouldDefaultToFiveMinutes() {
        // Given a configuration that does not set the maximum duration
        PropertiesConfiguration configuration = new PropertiesConfiguration();

        // When it is parsed
        // Then a download is given up after 5 minutes
        assertThat(SecretLinkDownloadConfiguration.parse(configuration))
            .isEqualTo(new SecretLinkDownloadConfiguration(Duration.ofMinutes(5)));
    }

    @Test
    void shouldReadTheConfiguredDuration() {
        // Given a configuration that sets the maximum duration to 15 minutes
        PropertiesConfiguration configuration = new PropertiesConfiguration();
        configuration.addProperty("secret.link.download.max.duration", "15m");

        // When it is parsed
        // Then a download is given up after 15 minutes
        assertThat(SecretLinkDownloadConfiguration.parse(configuration))
            .isEqualTo(new SecretLinkDownloadConfiguration(Duration.ofMinutes(15)));
    }

    @Test
    void shouldReadADurationWithoutUnitAsSeconds() {
        // Given a configuration that sets the maximum duration without unit
        PropertiesConfiguration configuration = new PropertiesConfiguration();
        configuration.addProperty("secret.link.download.max.duration", "90");

        // When it is parsed
        // Then it is read as seconds
        assertThat(SecretLinkDownloadConfiguration.parse(configuration))
            .isEqualTo(new SecretLinkDownloadConfiguration(Duration.ofSeconds(90)));
    }

    @Test
    void shouldRejectAZeroDuration() {
        // Given a configuration that sets the maximum duration to 0
        PropertiesConfiguration configuration = new PropertiesConfiguration();
        configuration.addProperty("secret.link.download.max.duration", "0s");

        // When it is parsed
        // Then it is rejected
        assertThatThrownBy(() -> SecretLinkDownloadConfiguration.parse(configuration))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRejectAnInvalidDuration() {
        // Given a configuration that sets the maximum duration to a word
        PropertiesConfiguration configuration = new PropertiesConfiguration();
        configuration.addProperty("secret.link.download.max.duration", "long");

        // When it is parsed
        // Then it is rejected
        assertThatThrownBy(() -> SecretLinkDownloadConfiguration.parse(configuration))
            .isInstanceOf(RuntimeException.class);
    }
}
