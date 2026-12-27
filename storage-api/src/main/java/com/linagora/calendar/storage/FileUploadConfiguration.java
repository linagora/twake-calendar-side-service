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

package com.linagora.calendar.storage;

import java.time.Duration;
import java.util.Optional;

import org.apache.commons.configuration2.Configuration;
import org.apache.james.util.DurationParser;
import org.apache.james.util.SizeFormat;

import com.google.common.base.Preconditions;

/**
 * @param userMaxFiles how many files a user can have stored at most, those being imported included, {@link #UNLIMITED} for no limit
 */
public record FileUploadConfiguration(Duration fileExpiration, Long userTotalLimit, int userMaxFiles) {
    public static final String UPLOADED_FILE_EXPIRATION = "upload.expiration";
    public static final String UPLOAD_USER_TOTAL_LIMIT = "upload.user.total.limit";
    public static final String UPLOAD_USER_MAX_FILES = "upload.user.max.files";
    public static final Duration DEFAULT_EXPIRATION = Duration.ofMinutes(60);
    public static final Long DEFAULT_USER_TOTAL_LIMIT = 50L * 1024 * 1024;   //Bytes
    public static final int DEFAULT_USER_MAX_FILES = 5;
    public static final int UNLIMITED = -1;

    public static final FileUploadConfiguration DEFAULT = new FileUploadConfiguration(DEFAULT_EXPIRATION, DEFAULT_USER_TOTAL_LIMIT);

    public FileUploadConfiguration {
        Preconditions.checkArgument(userMaxFiles > 0 || userMaxFiles == UNLIMITED,
            "'%s' must be positive, or %s for no limit", UPLOAD_USER_MAX_FILES, UNLIMITED);
    }

    public FileUploadConfiguration(Duration fileExpiration, Long userTotalLimit) {
        this(fileExpiration, userTotalLimit, DEFAULT_USER_MAX_FILES);
    }

    public static FileUploadConfiguration parse(Configuration configuration) {
        return new FileUploadConfiguration(
            Optional.ofNullable(configuration.getString(UPLOADED_FILE_EXPIRATION))
                .map(DurationParser::parse).orElse(DEFAULT_EXPIRATION),
            Optional.ofNullable(configuration.getString(UPLOAD_USER_TOTAL_LIMIT))
                .map(SizeFormat::parseAsByteCount).orElse(DEFAULT_USER_TOTAL_LIMIT),
            Optional.ofNullable(configuration.getInteger(UPLOAD_USER_MAX_FILES, null))
                .orElse(DEFAULT_USER_MAX_FILES));
    }
}