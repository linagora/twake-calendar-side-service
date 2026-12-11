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

import org.apache.james.task.Task;
import org.apache.james.task.TaskExecutionDetails;
import org.apache.james.task.TaskType;

import com.linagora.calendar.storage.unsent.UnsentMailRepository.UnsentMailQuery;
import com.linagora.calendar.webadmin.service.UnsentMailDeletionService;

/**
 * Deletes, without sending them, the unsent mails created before a retention threshold.
 */
public class UnsentMailPurgeTask implements Task {
    public record Details(Instant instant, Instant createdBefore,
                          long deletedCount, long failedCount) implements TaskExecutionDetails.AdditionalInformation {
        @Override
        public Instant timestamp() {
            return instant;
        }
    }

    public static final TaskType PURGE_UNSENT_MAILS = TaskType.of("purge-unsent-mails");

    private final UnsentMailDeletionService deletionService;
    private final Instant createdBefore;
    private final UnsentMailDeletionService.Context context;

    public UnsentMailPurgeTask(UnsentMailDeletionService deletionService, Instant createdBefore) {
        this.deletionService = deletionService;
        this.createdBefore = createdBefore;
        this.context = new UnsentMailDeletionService.Context();
    }

    @Override
    public Result run() {
        return deletionService.delete(UnsentMailQuery.builder()
                .createdBefore(createdBefore)
                .build(), context)
            .block();
    }

    @Override
    public TaskType type() {
        return PURGE_UNSENT_MAILS;
    }

    @Override
    public Optional<TaskExecutionDetails.AdditionalInformation> details() {
        UnsentMailDeletionService.Context.Snapshot snapshot = context.snapshot();

        return Optional.of(new Details(Clock.systemUTC().instant(),
            createdBefore,
            snapshot.deletedCount(),
            snapshot.failedCount()));
    }
}
