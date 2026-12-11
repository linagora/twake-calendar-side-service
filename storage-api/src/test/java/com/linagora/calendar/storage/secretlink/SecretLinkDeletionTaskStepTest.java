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

package com.linagora.calendar.storage.secretlink;

import static com.linagora.calendar.storage.secretlink.SecretLinkStoreContract.CALENDAR_URL;
import static com.linagora.calendar.storage.secretlink.SecretLinkStoreContract.SESSION;
import static com.linagora.calendar.storage.secretlink.SecretLinkStoreContract.SESSION_2;
import static com.linagora.calendar.storage.secretlink.SecretLinkStoreContract.USERNAME;
import static com.linagora.calendar.storage.secretlink.SecretLinkStoreContract.USERNAME_2;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.linagora.calendar.storage.secretlink.MemorySecretLinkStoreTest.SecretLinkPermissionCheckerHelper;

class SecretLinkDeletionTaskStepTest {
    private MemorySecretLinkStore secretLinkStore;
    private SecretLinkDeletionTaskStep testee;

    @BeforeEach
    void setup() {
        secretLinkStore = new MemorySecretLinkStore(new SecretLinkPermissionCheckerHelper());
        testee = new SecretLinkDeletionTaskStep(secretLinkStore);
    }

    @Test
    void deleteUserDataShouldDeleteTheSecretLinksOfTheUser() {
        SecretLinkToken token = secretLinkStore.generateSecretLink(CALENDAR_URL, SESSION).block();

        testee.deleteUserData(USERNAME).block();

        assertThat(secretLinkStore.checkSecretLink(CALENDAR_URL, token).blockOptional()).isEmpty();
    }

    @Test
    void deleteUserDataShouldNotAffectOtherUsers() {
        SecretLinkToken otherUserToken = secretLinkStore.generateSecretLink(CALENDAR_URL, SESSION_2).block();

        testee.deleteUserData(USERNAME).block();

        assertThat(secretLinkStore.checkSecretLink(CALENDAR_URL, otherUserToken).block()).isEqualTo(USERNAME_2);
    }
}
