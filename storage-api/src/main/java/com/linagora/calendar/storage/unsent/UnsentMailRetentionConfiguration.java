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

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import org.apache.commons.configuration2.Configuration;
import org.apache.james.util.DurationParser;

import com.google.common.base.Preconditions;

/**
 * How long an unsent mail is kept before being deleted without being sent. Empty: kept until an admin resends or
 * deletes it.
 */
public record UnsentMailRetentionConfiguration(Optional<Duration> retention) {
    public static final String UNSENT_MAIL_RETENTION = "unsent.mail.retention";
    public static final Duration DEFAULT_RETENTION = Duration.ofDays(30);

    public static final UnsentMailRetentionConfiguration DEFAULT = of(DEFAULT_RETENTION);
    public static final UnsentMailRetentionConfiguration DISABLED = new UnsentMailRetentionConfiguration(Optional.empty());

    /**
     * A zero retention disables the expiry.
     */
    public static UnsentMailRetentionConfiguration of(Duration retention) {
        return new UnsentMailRetentionConfiguration(Optional.of(retention)
            .filter(duration -> !duration.isZero()));
    }

    public static UnsentMailRetentionConfiguration parse(Configuration configuration) {
        return Optional.ofNullable(configuration.getString(UNSENT_MAIL_RETENTION))
            .map(DurationParser::parse)
            .map(UnsentMailRetentionConfiguration::of)
            .orElse(DEFAULT);
    }

    public UnsentMailRetentionConfiguration {
        // MongoDB TTL indexes take a 32-bit count of seconds
        Preconditions.checkArgument(retention.stream()
                .allMatch(duration -> duration.toSeconds() > 0 && duration.toSeconds() <= Integer.MAX_VALUE),
            "'%s' must be between one second and %s seconds, or 0 to keep unsent mails until an admin handles them",
            UNSENT_MAIL_RETENTION, Integer.MAX_VALUE);
    }

    /**
     * Unsent mails created at or before this instant are expired.
     */
    public Optional<Instant> expiryThreshold(Clock clock) {
        return retention.map(duration -> clock.instant().minus(duration));
    }
}
