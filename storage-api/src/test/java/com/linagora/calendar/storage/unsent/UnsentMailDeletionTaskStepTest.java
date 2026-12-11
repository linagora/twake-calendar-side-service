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

package com.linagora.calendar.storage.unsent;

import static com.linagora.calendar.storage.unsent.UnsentMailRepositoryContract.MIME_MESSAGE;
import static com.linagora.calendar.storage.unsent.UnsentMailRepositoryContract.NOW;
import static com.linagora.calendar.storage.unsent.UnsentMailRepositoryContract.mailAddress;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;

import org.apache.james.core.MailAddress;
import org.apache.james.core.Username;
import org.apache.james.utils.UpdatableTickingClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.google.common.collect.ImmutableList;
import com.linagora.calendar.storage.unsent.UnsentMailRepository.SendingTrial;
import com.linagora.calendar.storage.unsent.UnsentMailRepository.UnsentMailId;

class UnsentMailDeletionTaskStepTest {
    private static final Username USERNAME = Username.of("user@domain.tld");
    private static final MailAddress USER = mailAddress("user@domain.tld");
    private static final MailAddress ALICE = mailAddress("alice@domain.tld");
    private static final MailAddress BOB = mailAddress("bob@domain.tld");

    private MemoryUnsentMailRepository repository;
    private UnsentMailDeletionTaskStep testee;

    @BeforeEach
    void setup() {
        repository = new MemoryUnsentMailRepository(new UpdatableTickingClock(NOW));
        testee = new UnsentMailDeletionTaskStep(repository);
    }

    private UnsentMailId store(Optional<MailAddress> sender, List<MailAddress> recipients) {
        return repository.store(sender, recipients, MIME_MESSAGE, new SendingTrial(NOW, "Connection refused")).block();
    }

    @Test
    void deleteUserDataShouldDeleteTheMailsSentByTheUser() {
        UnsentMailId id = store(Optional.of(USER), ImmutableList.of(ALICE, BOB));

        testee.deleteUserData(USERNAME).block();

        assertThat(repository.read(id).blockOptional()).isEmpty();
    }

    @Test
    void deleteUserDataShouldDeleteTheMailsWhoseOnlyRecipientIsTheUser() {
        UnsentMailId id = store(Optional.of(ALICE), ImmutableList.of(USER));

        testee.deleteUserData(USERNAME).block();

        assertThat(repository.read(id).blockOptional()).isEmpty();
    }

    @Test
    void deleteUserDataShouldDeleteTheMailsWithoutSenderWhoseOnlyRecipientIsTheUser() {
        UnsentMailId id = store(Optional.empty(), ImmutableList.of(USER));

        testee.deleteUserData(USERNAME).block();

        assertThat(repository.read(id).blockOptional()).isEmpty();
    }

    @Test
    void deleteUserDataShouldRemoveTheUserFromTheRecipientsOfTheOtherMails() {
        UnsentMailId id = store(Optional.of(ALICE), ImmutableList.of(USER, BOB));

        testee.deleteUserData(USERNAME).block();

        assertThat(repository.read(id).block().rcptTo()).containsExactly(BOB);
    }

    @Test
    void deleteUserDataShouldNotAffectTheMailsOfOtherUsers() {
        UnsentMailId id = store(Optional.of(ALICE), ImmutableList.of(BOB));

        testee.deleteUserData(USERNAME).block();

        assertThat(repository.read(id).block().rcptTo()).containsExactly(BOB);
    }
}
