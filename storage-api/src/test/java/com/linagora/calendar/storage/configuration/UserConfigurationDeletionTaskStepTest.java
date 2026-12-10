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

package com.linagora.calendar.storage.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import org.apache.james.core.Username;
import org.apache.james.mailbox.MailboxSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.node.TextNode;
import com.linagora.calendar.storage.MailboxSessionUtil;
import com.linagora.calendar.storage.MemoryOpenPaaSUserDAO;
import com.linagora.calendar.storage.MemoryUserConfigurationDAO;

class UserConfigurationDeletionTaskStepTest {
    private static final Username USERNAME = Username.of("user@domain.tld");
    private static final Username OTHER_USERNAME = Username.of("other@domain.tld");
    private static final MailboxSession SESSION = MailboxSessionUtil.create(USERNAME);
    private static final MailboxSession OTHER_SESSION = MailboxSessionUtil.create(OTHER_USERNAME);
    private static final ConfigurationEntry LANGUAGE = ConfigurationEntry.of("core", "language", new TextNode("fr"));

    private MemoryUserConfigurationDAO userConfigurationDAO;
    private UserConfigurationDeletionTaskStep testee;

    @BeforeEach
    void setup() {
        MemoryOpenPaaSUserDAO userDAO = new MemoryOpenPaaSUserDAO();
        userDAO.add(USERNAME).block();
        userDAO.add(OTHER_USERNAME).block();
        userConfigurationDAO = new MemoryUserConfigurationDAO(userDAO);
        testee = new UserConfigurationDeletionTaskStep(userConfigurationDAO);
    }

    @Test
    void deleteUserDataShouldDeleteTheConfigurationOfTheUser() {
        userConfigurationDAO.persistConfiguration(Set.of(LANGUAGE), SESSION).block();

        testee.deleteUserData(USERNAME).block();

        assertThat(userConfigurationDAO.retrieveConfiguration(SESSION).collectList().block()).isEmpty();
    }

    @Test
    void deleteUserDataShouldNotAffectOtherUsers() {
        userConfigurationDAO.persistConfiguration(Set.of(LANGUAGE), SESSION).block();
        userConfigurationDAO.persistConfiguration(Set.of(LANGUAGE), OTHER_SESSION).block();

        testee.deleteUserData(USERNAME).block();

        assertThat(userConfigurationDAO.retrieveConfiguration(OTHER_SESSION).collectList().block())
            .containsExactly(LANGUAGE);
    }
}
