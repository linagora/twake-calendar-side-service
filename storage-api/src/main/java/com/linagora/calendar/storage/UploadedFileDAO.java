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

import org.apache.james.core.Username;

import com.linagora.calendar.storage.model.Upload;
import com.linagora.calendar.storage.model.UploadedFile;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public interface UploadedFileDAO {
    Mono<UploadedFile> getFile(Username username, OpenPaaSId id);

    Mono<OpenPaaSId> saveFile(Username username, Upload upload);

    /**
     * Marks the file as being imported, and returns it: of concurrent calls, on any node, a single one gets it. Empty for a
     * file that does not exist, or is already being imported.
     */
    Mono<UploadedFile> startImport(Username username, OpenPaaSId id);

    /**
     * Makes the file available again, for an import that did not run.
     */
    Mono<Void> giveUpImport(Username username, OpenPaaSId id);

    Mono<Void> deleteFile(Username username, OpenPaaSId id);

    /**
     * Deletes the file unless it is being imported.
     *
     * @return whether this call deleted the file
     */
    Mono<Boolean> deletePendingFile(Username username, OpenPaaSId id);

    Flux<UploadedFile> listFiles(Username username);

    /**
     * The uploads of a user without their content, the first created ones first.
     */
    Flux<UploadedFileSize> listFileSizes(Username username);

    record UploadedFileSize(OpenPaaSId id, long size, boolean importing) {
    }

    /**
     * Deletes every uploaded file of {@code username}. Uploads are short lived, pending an import.
     */
    Mono<Void> deleteFiles(Username username);
}
