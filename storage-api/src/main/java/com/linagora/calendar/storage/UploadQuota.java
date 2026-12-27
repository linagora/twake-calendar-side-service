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

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Stores the uploads of a user within their quota, in size and in number, by deleting the first created ones. A file being
 * imported counts until its import is done, and is not deleted: this is what bounds the imports a user runs at once.
 *
 * <p>Checked once the file is stored: of concurrent uploads, on any node, the last one stored then sees all of them, where
 * a check made before storing would let all of them through. They all delete the same files, the first created ones. The id
 * is only returned after the check, hence a file over the quota cannot be imported.
 */
public class UploadQuota {
    public static class TooManyUploadsException extends RuntimeException {
        public TooManyUploadsException() {
            super("Too many files are being uploaded or imported, retry once they are done");
        }
    }

    private final UploadedFileDAO fileDAO;
    private final long maxSize;
    private final long maxFiles;

    public UploadQuota(UploadedFileDAO fileDAO, FileUploadConfiguration configuration) {
        this.fileDAO = fileDAO;
        this.maxSize = configuration.userTotalLimit();
        this.maxFiles = configuration.userMaxFiles() == FileUploadConfiguration.UNLIMITED ? Long.MAX_VALUE : configuration.userMaxFiles();
    }

    /**
     * Fails with {@link TooManyUploadsException} when the files being imported leave no room for this one, or when concurrent
     * uploads took it.
     */
    public Mono<OpenPaaSId> saveFile(Username username, Upload upload) {
        return fileDAO.saveFile(username, upload)
            .flatMap(id -> makeRoom(username, id).thenReturn(id));
    }

    private Mono<Void> makeRoom(Username username, OpenPaaSId stored) {
        return Mono.defer(() -> fileDAO.listFileSizes(username).collectList())
            .flatMap(files -> {
                List<UploadedFileSize> toDelete = filesOverLimit(files, stored);
                boolean refused = contains(toDelete, stored) || !contains(files, stored);

                return Flux.fromIterable(toDelete)
                    .concatMap(file -> fileDAO.deletePendingFile(username, file.id()))
                    .collectList()
                    .flatMap(deletions -> {
                        if (refused) {
                            return Mono.error(new TooManyUploadsException());
                        }
                        if (deletions.contains(false)) {
                            // Its import started meanwhile, or a concurrent upload deleted it: only a new list tells which
                            return makeRoom(username, stored);
                        }
                        return Mono.empty();
                    });
            });
    }

    private List<UploadedFileSize> filesOverLimit(List<UploadedFileSize> files, OpenPaaSId stored) {
        List<UploadedFileSize> kept = files.stream()
            .filter(file -> file.importing() || file.id().equals(stored))
            .toList();
        if (!fits(kept.size(), totalSize(kept))) {
            // Deleting the other files would not be enough
            return kept.stream().filter(file -> file.id().equals(stored)).toList();
        }

        long count = files.size();
        long size = totalSize(files);
        ImmutableList.Builder<UploadedFileSize> result = ImmutableList.builder();
        for (UploadedFileSize file : files) {
            if (fits(count, size)) {
                break;
            }
            if (!file.importing()) {
                result.add(file);
                count--;
                size -= file.size();
            }
        }
        return result.build();
    }

    private boolean fits(long count, long size) {
        return count <= maxFiles && size <= maxSize;
    }

    private static boolean contains(List<UploadedFileSize> files, OpenPaaSId id) {
        return files.stream().anyMatch(file -> file.id().equals(id));
    }

    private static long totalSize(List<UploadedFileSize> files) {
        return files.stream().mapToLong(UploadedFileSize::size).sum();
    }
}
