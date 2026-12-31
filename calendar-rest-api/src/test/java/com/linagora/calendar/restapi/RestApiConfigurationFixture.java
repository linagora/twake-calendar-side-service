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

import java.net.URI;
import java.net.URL;
import java.util.Map;
import java.util.Optional;

import org.apache.commons.configuration2.BaseConfiguration;

import com.github.fge.lambdas.Throwing;
import com.google.common.collect.ImmutableMap;

public interface RestApiConfigurationFixture {
    String CALENDAR_SPA_URL = "https://calendar.example.com";
    String CONTACTS_SPA_URL = "https://contacts.example.com";
    String SELF_URL = "https://side-service.example.com";
    String DAV_URL = "https://dav.example.com";
    String VISIO_URL = "https://visio.example.com";

    Map<String, String> REQUIRED_URLS = ImmutableMap.of(
        "spa.calendar.url", CALENDAR_SPA_URL,
        "spa.contacts.url", CONTACTS_SPA_URL,
        "self.url", SELF_URL,
        "dav.url", DAV_URL,
        "visio.url", VISIO_URL);

    static RestApiConfiguration.Builder builderWithRequiredUrls() {
        return RestApiConfiguration.builder()
            .calendarSpaUrl(Optional.of(url(CALENDAR_SPA_URL)))
            .contactSpaUrl(Optional.of(url(CONTACTS_SPA_URL)))
            .selfUrl(Optional.of(url(SELF_URL)))
            .davURL(Optional.of(url(DAV_URL)))
            .visioURL(Optional.of(url(VISIO_URL)));
    }

    static BaseConfiguration configurationWithRequiredUrls() {
        BaseConfiguration configuration = new BaseConfiguration();
        REQUIRED_URLS.forEach(configuration::addProperty);
        return configuration;
    }

    private static URL url(String value) {
        return Throwing.supplier(() -> URI.create(value).toURL()).get();
    }
}
