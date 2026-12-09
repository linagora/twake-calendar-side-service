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

package com.linagora.calendar.storage.contactsearch;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import org.apache.james.core.MailAddress;

import com.google.common.base.Preconditions;
import com.google.common.collect.HashBasedTable;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.Table;
import com.google.common.collect.Tables;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public class MemoryContactSearchService implements ContactSearchService {

    private final Table<ContactCollection, String, ContactSearchDocument> store = Tables.synchronizedTable(HashBasedTable.create());

    @Override
    public Mono<Void> index(ContactSearchDocument document) {
        Preconditions.checkArgument(document != null, "document must not be null");
        return Mono.fromRunnable(() -> store.put(document.collection(), document.contactId(), document));
    }

    @Override
    public Mono<Void> delete(ContactCollection collection, String contactId) {
        return Mono.fromRunnable(() -> store.remove(collection, contactId));
    }

    @Override
    public Mono<Void> deleteAll(ContactCollection collection) {
        return Mono.fromRunnable(() -> store.row(collection).clear());
    }

    @Override
    public Flux<ContactSearchDocument> search(ContactSearchQuery query) {
        Preconditions.checkArgument(query != null, "query must not be null");
        return Flux.defer(() -> Flux.fromIterable(contactsOf(query.collections()))
            .filter(matching(query))
            .sort(ContactSearchDocument.SEARCH_ORDER)
            .take(query.limit()));
    }

    private List<ContactSearchDocument> contactsOf(Set<ContactCollection> collections) {
        synchronized (store) {
            return collections.stream()
                .map(store::row)
                .map(Map::values)
                .flatMap(Collection::stream)
                .collect(ImmutableList.toImmutableList());
        }
    }

    private Predicate<ContactSearchDocument> matching(ContactSearchQuery query) {
        if (query.matchesEverything()) {
            return document -> true;
        }
        String text = query.normalizedText();
        return document -> document.displayName().map(ContactSearchText::normalize).filter(name -> name.contains(text)).isPresent()
            || document.emails().stream()
                .map(MailAddress::asString)
                .map(ContactSearchText::normalize)
                .anyMatch(email -> email.contains(text));
    }
}
