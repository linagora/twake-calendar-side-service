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

package com.linagora.calendar.dav;

import jakarta.inject.Inject;

import org.apache.james.core.Username;
import org.apache.james.user.api.DeleteUserDataTaskStep;

import com.linagora.calendar.storage.OpenPaaSUserDAO;

import reactor.core.publisher.Mono;

/**
 * Drops the sync change logs Sabre keeps for the collections the user owns. Runs after the other DAV steps: deleting
 * the events and contacts of the collections that are kept (primary calendar, system address books) logs changes.
 */
public class DavSyncChangeLogDeletionTaskStep implements DeleteUserDataTaskStep {
    private final SyncChangeLogClient syncChangeLogClient;
    private final OpenPaaSUserDAO openPaaSUserDAO;

    @Inject
    public DavSyncChangeLogDeletionTaskStep(SyncChangeLogClient syncChangeLogClient, OpenPaaSUserDAO openPaaSUserDAO) {
        this.syncChangeLogClient = syncChangeLogClient;
        this.openPaaSUserDAO = openPaaSUserDAO;
    }

    @Override
    public StepName name() {
        return new StepName("DavSyncChangeLogDeletionTaskStep");
    }

    @Override
    public int priority() {
        return 4;
    }

    @Override
    public Mono<Void> deleteUserData(Username username) {
        return openPaaSUserDAO.retrieve(username)
            .flatMap(user -> syncChangeLogClient.clear(username, user.id()))
            .then();
    }
}
