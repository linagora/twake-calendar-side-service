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

import java.util.List;

import org.apache.james.core.Username;

import com.google.common.collect.ImmutableList;
import com.linagora.calendar.storage.UploadedFileDAO.UploadedFileSize;
import com.linagora.calendar.storage.model.Upload;

import reactor.core.publisher.Mono;

/**
 * Stores the uploads of a user within their quota, by deleting the first created ones.
 *
 * <p>Checked once the file is stored: of concurrent uploads, on any node, the last one stored then sees all of them, where
 * a check made before storing would let all of them through. They all delete the same files, the first created ones.
 */
public class UploadQuota {
    private final UploadedFileDAO fileDAO;
    private final long userTotalLimitInBytes;

    public UploadQuota(UploadedFileDAO fileDAO, FileUploadConfiguration configuration) {
        this.fileDAO = fileDAO;
        this.userTotalLimitInBytes = configuration.userTotalLimit();
    }

    public Mono<OpenPaaSId> saveFile(Username username, Upload upload) {
        return fileDAO.saveFile(username, upload)
            .flatMap(id -> deleteOldestFilesOverLimit(username).thenReturn(id));
    }

    private Mono<Void> deleteOldestFilesOverLimit(Username username) {
        return fileDAO.listFileSizes(username)
            .collectList()
            .flatMapIterable(this::oldestFilesOverLimit)
            .concatMap(file -> fileDAO.deleteFile(username, file.id()))
            .then();
    }

    private List<UploadedFileSize> oldestFilesOverLimit(List<UploadedFileSize> files) {
        long excess = files.stream().mapToLong(UploadedFileSize::size).sum() - userTotalLimitInBytes;
        ImmutableList.Builder<UploadedFileSize> result = ImmutableList.builder();
        for (UploadedFileSize file : files) {
            if (excess <= 0) {
                break;
            }
            result.add(file);
            excess -= file.size();
        }
        return result.build();
    }
}
