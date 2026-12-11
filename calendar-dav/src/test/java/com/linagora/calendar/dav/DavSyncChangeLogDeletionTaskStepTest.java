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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.apache.james.core.Username;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.linagora.calendar.dav.SyncChangeLogClient.ChangeLogCleanup;
import com.linagora.calendar.storage.MemoryOpenPaaSUserDAO;
import com.linagora.calendar.storage.OpenPaaSUser;

import reactor.core.publisher.Mono;

class DavSyncChangeLogDeletionTaskStepTest {
    private static final Username BOB = Username.of("bob@linagora.com");

    private MemoryOpenPaaSUserDAO userDAO;
    private SyncChangeLogClient client;
    private DavSyncChangeLogDeletionTaskStep testee;

    @BeforeEach
    void setUp() {
        userDAO = new MemoryOpenPaaSUserDAO();
        client = mock(SyncChangeLogClient.class);
        testee = new DavSyncChangeLogDeletionTaskStep(client, userDAO);
    }

    @Test
    void shouldClearTheChangeLogsOfTheUser() {
        OpenPaaSUser bob = userDAO.add(BOB).block();
        when(client.clear(BOB, bob.id())).thenReturn(Mono.just(new ChangeLogCleanup(12, 3)));

        testee.deleteUserData(BOB).block();

        verify(client).clear(BOB, bob.id());
    }

    @Test
    void shouldDoNothingWhenNoSuchUser() {
        testee.deleteUserData(BOB).block();

        verify(client, never()).clear(any(), any());
    }

    @Test
    void shouldPropagateFailures() {
        OpenPaaSUser bob = userDAO.add(BOB).block();
        when(client.clear(BOB, bob.id())).thenReturn(Mono.error(new DavResponseException(500, "clearing", "")));

        assertThatThrownBy(() -> testee.deleteUserData(BOB).block())
            .isInstanceOf(DavResponseException.class);
    }

    @Test
    void shouldRunAfterTheOtherDavStepsAndBeforeTheUserRecordDeletion() {
        assertThat(testee.priority()).isGreaterThan(new DavDomainMemberDeletionTaskStep(null, null).priority())
            .isLessThan(1000);
    }
}
