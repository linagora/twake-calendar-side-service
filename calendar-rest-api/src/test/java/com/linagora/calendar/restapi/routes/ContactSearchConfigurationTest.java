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

class ContactSearchConfigurationTest {
    @Test
    void shouldAcceptUpToTheDefaultLimit() {
        ContactSearchConfiguration configuration = ContactSearchConfiguration.parse(new PropertiesConfiguration());

        assertThat(configuration.accepts(256)).isTrue();
        assertThat(configuration.accepts(257)).isFalse();
    }

    @Test
    void shouldReadTheConfiguredLimit() {
        ContactSearchConfiguration configuration = parse("2");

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

    @Test
    void shouldAcceptAPageUpToTheDefaultBound() {
        ContactSearchConfiguration configuration = ContactSearchConfiguration.parse(new PropertiesConfiguration());

        assertThat(configuration.acceptsPage(1000)).isTrue();
        assertThat(configuration.acceptsPage(1001)).isFalse();
    }

    @Test
    void shouldReadTheConfiguredPageBound() {
        ContactSearchConfiguration configuration = parse("contact.search.max.offset.plus.limit", "30");

        assertThat(configuration.acceptsPage(30)).isTrue();
        assertThat(configuration.acceptsPage(31)).isFalse();
        assertThat(parse("contact.search.max.offset.plus.limit", "-1").acceptsPage(Integer.MAX_VALUE)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-2", "29", "many"})
    void shouldRejectAnInvalidPageBound(String bound) {
        assertThatThrownBy(() -> parse("contact.search.max.offset.plus.limit", bound))
            .isInstanceOf(RuntimeException.class);
    }

    private static ContactSearchConfiguration parse(String limit) {
        return parse("contact.search.max.address.books", limit);
    }

    private static ContactSearchConfiguration parse(String property, String value) {
        PropertiesConfiguration configuration = new PropertiesConfiguration();
        configuration.addProperty(property, value);
        return ContactSearchConfiguration.parse(configuration);
    }
}
