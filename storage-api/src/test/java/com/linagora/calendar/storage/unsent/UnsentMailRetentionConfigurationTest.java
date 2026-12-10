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

package com.linagora.calendar.storage.unsent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Optional;

import org.apache.commons.configuration2.PropertiesConfiguration;
import org.junit.jupiter.api.Test;

class UnsentMailRetentionConfigurationTest {
    private static UnsentMailRetentionConfiguration parse(String value) {
        PropertiesConfiguration configuration = new PropertiesConfiguration();
        configuration.addProperty(UnsentMailRetentionConfiguration.UNSENT_MAIL_RETENTION, value);
        return UnsentMailRetentionConfiguration.parse(configuration);
    }

    @Test
    void parseShouldDefaultToThirtyDays() {
        assertThat(UnsentMailRetentionConfiguration.parse(new PropertiesConfiguration()).retention())
            .contains(Duration.ofDays(30));
    }

    @Test
    void parseShouldReadTheRetention() {
        assertThat(parse("7d").retention()).contains(Duration.ofDays(7));
    }

    @Test
    void parseShouldDisableTheRetentionWhenZero() {
        assertThat(parse("0").retention()).isEmpty();
    }

    @Test
    void parseShouldRejectNegativeRetention() {
        assertThatThrownBy(() -> parse("-1d"))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void parseShouldRejectRetentionBeyondMongoDBTtlLimit() {
        assertThatThrownBy(() -> parse("25000d"))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void constructorShouldRejectSubSecondRetention() {
        assertThatThrownBy(() -> new UnsentMailRetentionConfiguration(Optional.of(Duration.ofMillis(500))))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
