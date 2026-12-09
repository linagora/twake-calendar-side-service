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

package com.linagora.calendar.amqp;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.contactsearch.ContactSearchDocument;
import com.linagora.calendar.storage.contactsearch.ContactSearchQuery;
import com.linagora.calendar.storage.contactsearch.ContactSearchService;
import com.linagora.calendar.storage.contactsearch.MemoryContactSearchService;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

class MemoryContactIndexerConsumerTest extends ContactIndexerConsumerContract {

    /**
     * Memory search service whose writes fail while {@link #failing} is set.
     */
    static class FailingContactSearchService implements ContactSearchService {
        private final MemoryContactSearchService delegate = new MemoryContactSearchService();
        private final AtomicBoolean failing = new AtomicBoolean(false);

        void fail(boolean value) {
            failing.set(value);
        }

        @Override
        public Mono<Void> index(ContactSearchDocument document) {
            return failIfRequested().then(delegate.index(document));
        }

        @Override
        public Mono<Void> delete(AddressBookURL addressBookURL, String contactId) {
            return failIfRequested().then(delegate.delete(addressBookURL, contactId));
        }

        @Override
        public Mono<Void> deleteAll(AddressBookURL addressBookURL) {
            return failIfRequested().then(delegate.deleteAll(addressBookURL));
        }

        @Override
        public Flux<ContactSearchDocument> search(ContactSearchQuery query) {
            return delegate.search(query);
        }

        private Mono<Void> failIfRequested() {
            return Mono.defer(() -> failing.get()
                ? Mono.error(new IllegalStateException("Simulated contact search failure"))
                : Mono.empty());
        }
    }

    private FailingContactSearchService contactSearchService;

    @BeforeEach
    void setUp() throws IOException {
        contactSearchService = new FailingContactSearchService();
        startConsumer(contactSearchService);
    }

    @ParameterizedTest
    @EnumSource(ContactIndexerConsumer.Queue.class)
    void searchServiceFailureShouldDeadLetterTheMessage(ContactIndexerConsumer.Queue queue) throws Exception {
        AddressBookURL contacts = addressBook("contacts");
        contactSearchService.fail(true);

        publish(queue, message(contacts, "kate.vcf", vCard("kate-uid", "Kate", "kate@domain.tld")));

        AWAIT.untilAsserted(() -> assertThat(deadLetterCount(queue)).isEqualTo(1));
    }

    @Test
    void consumerShouldKeepIndexingAfterAFailure() throws Exception {
        AddressBookURL contacts = addressBook("contacts");
        contactSearchService.fail(true);
        publish(ContactIndexerConsumer.Queue.CREATE, message(contacts, "leo.vcf", vCard("leo-uid", "Leo", "leo@domain.tld")));
        AWAIT.untilAsserted(() -> assertThat(deadLetterCount(ContactIndexerConsumer.Queue.CREATE)).isEqualTo(1));

        contactSearchService.fail(false);
        publish(ContactIndexerConsumer.Queue.CREATE, message(contacts, "mia.vcf", vCard("mia-uid", "Mia", "mia@domain.tld")));

        AWAIT.untilAsserted(() -> assertThat(contactsOf(contacts))
            .containsExactly(document(contacts, "mia.vcf", "Mia", "mia@domain.tld")));
    }

    @ParameterizedTest
    @EnumSource(ContactIndexerConsumer.Queue.class)
    void invalidJsonShouldBeDeadLettered(ContactIndexerConsumer.Queue queue) throws Exception {
        publish(queue, "not a json");

        AWAIT.untilAsserted(() -> assertThat(deadLetterCount(queue)).isEqualTo(1));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "addressbooks/base/contacts",
        "addressbooks/base/contacts/card.ics",
        "addressbooks/base/contacts/sub/card.vcf",
        "calendars/base/contacts/card.vcf"
    })
    void invalidPathShouldBeDeadLettered(String path) throws Exception {
        publish(ContactIndexerConsumer.Queue.DELETE, Map.of("path", path));

        AWAIT.untilAsserted(() -> assertThat(deadLetterCount(ContactIndexerConsumer.Queue.DELETE)).isEqualTo(1));
    }

    @ParameterizedTest
    @EnumSource(value = ContactIndexerConsumer.Queue.class, names = {"CREATE", "UPDATE"})
    void upsertWithoutCardDataShouldBeDeadLettered(ContactIndexerConsumer.Queue queue) throws Exception {
        publish(queue, pathOnlyMessage(addressBook("contacts"), "nora.vcf"));

        AWAIT.untilAsserted(() -> assertThat(deadLetterCount(queue)).isEqualTo(1));
    }

    @Test
    void upsertWithoutVCardShouldBeDeadLettered() throws Exception {
        publish(ContactIndexerConsumer.Queue.CREATE, message(addressBook("contacts"), "oscar.vcf", "not a vCard"));

        AWAIT.untilAsserted(() -> assertThat(deadLetterCount(ContactIndexerConsumer.Queue.CREATE)).isEqualTo(1));
    }
}
