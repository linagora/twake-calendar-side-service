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
package com.linagora.calendar.webadmin;

import java.util.Optional;

import org.apache.commons.configuration2.Configuration;
import org.apache.james.util.SizeFormat;

import com.google.common.base.Preconditions;

/**
 * Bounds of the calendar and address book imports of WebAdmin, which are held in memory until their task has run.
 *
 * @param maxSize    of the body of a request, in bytes
 * @param maxItems   events or contacts of a request
 * @param maxPending imports waiting or running at once on a node
 */
public record WebAdminImportConfiguration(int maxSize, int maxItems, int maxPending) {
    public static final String MAX_SIZE_PROPERTY = "webadmin.import.max.size";
    public static final String MAX_ITEMS_PROPERTY = "webadmin.import.max.items";
    public static final String MAX_PENDING_PROPERTY = "webadmin.import.max.pending";

    public static final WebAdminImportConfiguration DEFAULT = new WebAdminImportConfiguration(20 * 1024 * 1024, 50_000, 10);

    public WebAdminImportConfiguration {
        checkPositive(MAX_SIZE_PROPERTY, maxSize);
        checkPositive(MAX_ITEMS_PROPERTY, maxItems);
        checkPositive(MAX_PENDING_PROPERTY, maxPending);
    }

    public static WebAdminImportConfiguration parse(Configuration configuration) {
        return new WebAdminImportConfiguration(
            Optional.ofNullable(configuration.getString(MAX_SIZE_PROPERTY, null))
                .map(SizeFormat::parseAsByteCount)
                .map(WebAdminImportConfiguration::asArraySize)
                .orElse(DEFAULT.maxSize()),
            configuration.getInteger(MAX_ITEMS_PROPERTY, DEFAULT.maxItems()),
            configuration.getInteger(MAX_PENDING_PROPERTY, DEFAULT.maxPending()));
    }

    private static int asArraySize(long size) {
        Preconditions.checkArgument(size < Integer.MAX_VALUE, "'%s' must be below 2 GiB", MAX_SIZE_PROPERTY);
        return (int) size;
    }

    private static void checkPositive(String property, int value) {
        Preconditions.checkArgument(value > 0, "'%s' must be positive", property);
    }
}
