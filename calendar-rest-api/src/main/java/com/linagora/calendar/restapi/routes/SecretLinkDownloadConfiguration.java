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

import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import org.apache.commons.configuration2.Configuration;
import org.apache.james.util.DurationParser;

import com.google.common.base.Preconditions;

/**
 * @param maxDuration after which the download of a calendar by its secret link is given up, however steadily its client reads it
 */
public record SecretLinkDownloadConfiguration(Duration maxDuration) {
    public static final String MAX_DURATION_PROPERTY = "secret.link.download.max.duration";
    public static final Duration DEFAULT_MAX_DURATION = Duration.ofMinutes(5);

    public static final SecretLinkDownloadConfiguration DEFAULT = new SecretLinkDownloadConfiguration(DEFAULT_MAX_DURATION);

    public SecretLinkDownloadConfiguration {
        Preconditions.checkArgument(maxDuration.isPositive(), "'%s' must be positive", MAX_DURATION_PROPERTY);
    }

    public static SecretLinkDownloadConfiguration parse(Configuration configuration) {
        return new SecretLinkDownloadConfiguration(Optional.ofNullable(configuration.getString(MAX_DURATION_PROPERTY, null))
            .map(rawValue -> DurationParser.parse(rawValue, ChronoUnit.SECONDS))
            .orElse(DEFAULT_MAX_DURATION));
    }
}
