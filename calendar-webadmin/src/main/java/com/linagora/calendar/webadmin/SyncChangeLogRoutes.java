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

import jakarta.inject.Inject;

import org.apache.james.task.TaskManager;
import org.apache.james.webadmin.Routes;
import org.apache.james.webadmin.tasks.TaskFromRequestRegistry;
import org.apache.james.webadmin.tasks.TaskRegistrationKey;
import org.apache.james.webadmin.utils.JsonTransformer;

import com.linagora.calendar.dav.SyncChangeLogClient;
import com.linagora.calendar.webadmin.task.SyncChangeLogPruneTask;

import spark.Service;

/**
 * Applies the retention of the sync change logs Sabre keeps for its calendars and address books.
 */
public class SyncChangeLogRoutes implements Routes {
    public static final String BASE_PATH = "/syncChanges";
    public static final TaskRegistrationKey PRUNE = TaskRegistrationKey.of("prune");

    private final SyncChangeLogClient syncChangeLogClient;
    private final TaskManager taskManager;
    private final JsonTransformer jsonTransformer;

    @Inject
    public SyncChangeLogRoutes(SyncChangeLogClient syncChangeLogClient, TaskManager taskManager, JsonTransformer jsonTransformer) {
        this.syncChangeLogClient = syncChangeLogClient;
        this.taskManager = taskManager;
        this.jsonTransformer = jsonTransformer;
    }

    @Override
    public String getBasePath() {
        return BASE_PATH;
    }

    @Override
    public void define(Service service) {
        service.post(BASE_PATH, TaskFromRequestRegistry.builder()
            .parameterName("action")
            .register(PRUNE, request -> new SyncChangeLogPruneTask(syncChangeLogClient))
            .buildAsRoute(taskManager), jsonTransformer);
    }
}
