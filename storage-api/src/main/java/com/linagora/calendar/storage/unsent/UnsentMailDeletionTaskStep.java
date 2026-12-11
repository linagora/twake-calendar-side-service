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

import jakarta.inject.Inject;

import org.apache.james.core.MailAddress;
import org.apache.james.core.Username;
import org.apache.james.user.api.DeleteUserDataTaskStep;

import com.linagora.calendar.storage.unsent.UnsentMailRepository.UnsentMailId;
import com.linagora.calendar.storage.unsent.UnsentMailRepository.UnsentMailQuery;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public class UnsentMailDeletionTaskStep implements DeleteUserDataTaskStep {

    private final UnsentMailRepository unsentMailRepository;

    @Inject
    public UnsentMailDeletionTaskStep(UnsentMailRepository unsentMailRepository) {
        this.unsentMailRepository = unsentMailRepository;
    }

    @Override
    public StepName name() {
        return new StepName("UnsentMailDeletionTaskStep");
    }

    @Override
    public int priority() {
        return 50;
    }

    @Override
    public Mono<Void> deleteUserData(Username username) {
        return Mono.fromCallable(username::asMailAddress)
            .flatMap(address -> deleteMailsSentBy(address)
                .then(removeFromRecipients(address)));
    }

    private Mono<Void> deleteMailsSentBy(MailAddress sender) {
        return listIds(UnsentMailQuery.builder().sender(sender).build())
            .concatMap(unsentMailRepository::delete)
            .then();
    }

    private Mono<Void> removeFromRecipients(MailAddress recipient) {
        return listIds(UnsentMailQuery.builder().recipient(recipient).build())
            .concatMap(id -> unsentMailRepository.removeRecipient(id, recipient))
            .then();
    }

    private Flux<UnsentMailId> listIds(UnsentMailQuery query) {
        return unsentMailRepository.list(query)
            .collectList()
            .flatMapIterable(ids -> ids);
    }
}
