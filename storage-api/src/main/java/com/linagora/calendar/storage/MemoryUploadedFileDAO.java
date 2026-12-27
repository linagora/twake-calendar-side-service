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

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.inject.Inject;

import org.apache.james.core.Username;

import com.google.common.collect.Table;
import com.google.common.collect.Tables;
import com.linagora.calendar.storage.model.Upload;
import com.linagora.calendar.storage.model.UploadedFile;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public class MemoryUploadedFileDAO implements UploadedFileDAO {
    private final Table<Username, OpenPaaSId, UploadedFile> table = Tables.synchronizedTable(Tables.newCustomTable(new HashMap<>(), LinkedHashMap::new));
    private final Set<OpenPaaSId> importing = ConcurrentHashMap.newKeySet();
    private final Clock clock;
    private final Duration fileExpiration;

    @Inject
    public MemoryUploadedFileDAO(Clock clock, FileUploadConfiguration configuration) {
        this.clock = clock;
        this.fileExpiration = configuration.fileExpiration();
    }

    @Override
    public Mono<UploadedFile> getFile(Username username, OpenPaaSId id) {
        return Mono.fromCallable(() -> table.get(username, id))
            .filter(uploadedFile -> notExpired(uploadedFile, clock.instant()));
    }

    @Override
    public Mono<OpenPaaSId> saveFile(Username username, Upload upload) {
        return Mono.fromCallable(() -> {
            OpenPaaSId id = new OpenPaaSId(UUID.randomUUID().toString());
            table.put(username, id, UploadedFile.fromUpload(username, id, upload));
            return id;
        });
    }

    @Override
    public Mono<UploadedFile> startImport(Username username, OpenPaaSId id) {
        return Mono.fromCallable(() -> {
            synchronized (table) {
                UploadedFile file = table.get(username, id);
                if (file == null || !notExpired(file, clock.instant()) || !importing.add(id)) {
                    return null;
                }
                return file;
            }
        });
    }

    @Override
    public Mono<Void> giveUpImport(Username username, OpenPaaSId id) {
        return Mono.fromRunnable(() -> {
            synchronized (table) {
                if (table.contains(username, id)) {
                    importing.remove(id);
                }
            }
        });
    }

    @Override
    public Mono<Void> deleteFile(Username username, OpenPaaSId id) {
        return Mono.fromRunnable(() -> {
            synchronized (table) {
                if (table.remove(username, id) != null) {
                    importing.remove(id);
                }
            }
        });
    }

    @Override
    public Mono<Boolean> deletePendingFile(Username username, OpenPaaSId id) {
        return Mono.fromCallable(() -> {
            synchronized (table) {
                return !importing.contains(id) && table.remove(username, id) != null;
            }
        });
    }

    @Override
    public Flux<UploadedFile> listFiles(Username username) {
        return Flux.defer(() -> {
            Instant now = clock.instant();
            return Flux.fromIterable(snapshot(username))
                .filter(uploadedFile -> notExpired(uploadedFile, now));
        });
    }

    @Override
    public Flux<UploadedFileSize> listFileSizes(Username username) {
        return listFiles(username)
            .sort(Comparator.comparing(UploadedFile::created))
            .map(uploadedFile -> new UploadedFileSize(uploadedFile.id(), uploadedFile.size(), importing.contains(uploadedFile.id())));
    }

    private List<UploadedFile> snapshot(Username username) {
        // Synchronized tables have to be locked while iterated over
        synchronized (table) {
            return List.copyOf(table.row(username).values());
        }
    }

    @Override
    public Mono<Void> deleteFiles(Username username) {
        return Mono.fromRunnable(() -> {
            synchronized (table) {
                importing.removeAll(table.row(username).keySet());
                table.row(username).clear();
            }
        });
    }

    private boolean notExpired(UploadedFile file, Instant now) {
        return file.created().plus(fileExpiration).isAfter(now);
    }
}

