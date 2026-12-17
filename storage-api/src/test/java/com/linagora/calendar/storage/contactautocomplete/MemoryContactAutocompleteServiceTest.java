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

package com.linagora.calendar.storage.contactautocomplete;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;

import com.linagora.tmail.james.jmap.contact.MatchAllQuery;
import com.linagora.tmail.james.jmap.contact.MatchQuery;
import com.linagora.tmail.james.jmap.contact.QueryType;

import reactor.core.publisher.Flux;

class MemoryContactAutocompleteServiceTest extends ContactAutocompleteServiceContract {
    private final ContactAutocompleteService service = new MemoryContactAutocompleteService();
    private final TmailContactAutocompleteAdapter adapter = new TmailContactAutocompleteAdapter(service);

    @Override
    protected ContactAutocompleteService service() {
        return service;
    }

    @Override
    protected TmailContactAutocompleteAdapter adapter() {
        return adapter;
    }

    @Override
    public void awaitDocumentsIndexed(QueryType query, long documentCount) {
        assertThat(query).isInstanceOfAny(MatchAllQuery.class, MatchQuery.class);
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(Flux.fromIterable(adapter.indexedCollections())
            .concatMap(service::list)
            .filter(document -> matches(query, document))
            .count().block()).isEqualTo(documentCount));
    }

    private boolean matches(QueryType query, ContactAutocompleteDocument document) {
        if (query instanceof MatchQuery match) {
            String value = switch (match.field()) {
                case "firstname" -> document.firstname().orElse("");
                case "surname" -> document.surname().orElse("");
                default -> throw new IllegalArgumentException("Unsupported TMail fixture query: " + match.field());
            };
            return ContactAutocompleteText.normalize(value).equals(ContactAutocompleteText.normalize(match.value()));
        }
        return true;
    }
}
