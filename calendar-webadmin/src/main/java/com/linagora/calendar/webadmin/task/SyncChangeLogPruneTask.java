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

package com.linagora.calendar.webadmin.task;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.apache.james.task.Task;
import org.apache.james.task.TaskExecutionDetails;
import org.apache.james.task.TaskType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.linagora.calendar.dav.SyncChangeLogClient;
import com.linagora.calendar.dav.SyncChangeLogClient.ChangeLogCleanup;

import reactor.core.publisher.Mono;

/**
 * Has Sabre delete the sync changes older than their retention, of every calendar and address book.
 */
public class SyncChangeLogPruneTask implements Task {
    public record Details(Instant instant, long calendarChangesDeleted,
                          long addressBookChangesDeleted) implements TaskExecutionDetails.AdditionalInformation {
        @Override
        public Instant timestamp() {
            return instant;
        }
    }

    public static final TaskType PRUNE_SYNC_CHANGES = TaskType.of("prune-sync-changes");

    private static final Logger LOGGER = LoggerFactory.getLogger(SyncChangeLogPruneTask.class);

    private final SyncChangeLogClient syncChangeLogClient;
    private final AtomicReference<ChangeLogCleanup> cleanup = new AtomicReference<>(ChangeLogCleanup.NONE);

    public SyncChangeLogPruneTask(SyncChangeLogClient syncChangeLogClient) {
        this.syncChangeLogClient = syncChangeLogClient;
    }

    @Override
    public Result run() {
        return syncChangeLogClient.prune()
            .map(result -> {
                cleanup.set(result);
                LOGGER.info("Sync change logs pruned: {} calendar changes and {} address book changes deleted",
                    result.calendarChangesDeleted(), result.addressBookChangesDeleted());
                return Result.COMPLETED;
            })
            .onErrorResume(error -> {
                LOGGER.error("Pruning the sync change logs failed", error);
                return Mono.just(Result.PARTIAL);
            })
            .block();
    }

    @Override
    public TaskType type() {
        return PRUNE_SYNC_CHANGES;
    }

    @Override
    public Optional<TaskExecutionDetails.AdditionalInformation> details() {
        ChangeLogCleanup snapshot = cleanup.get();
        return Optional.of(new Details(Clock.systemUTC().instant(),
            snapshot.calendarChangesDeleted(),
            snapshot.addressBookChangesDeleted()));
    }
}
