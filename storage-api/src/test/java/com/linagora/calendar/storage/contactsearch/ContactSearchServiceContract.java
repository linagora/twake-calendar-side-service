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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.awaitility.Durations.ONE_HUNDRED_MILLISECONDS;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.apache.james.core.MailAddress;
import org.awaitility.Awaitility;
import org.awaitility.Durations;
import org.awaitility.core.ConditionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.github.fge.lambdas.Throwing;
import com.google.common.collect.ImmutableSet;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSId;

import reactor.core.publisher.Flux;

public interface ContactSearchServiceContract {
    ConditionFactory CALMLY_AWAIT = Awaitility
        .with().pollInterval(ONE_HUNDRED_MILLISECONDS)
        .and().pollDelay(ONE_HUNDRED_MILLISECONDS)
        .await()
        .atMost(Durations.TEN_SECONDS);

    ContactSearchService testee();

    static AddressBookURL newAddressBook() {
        return new AddressBookURL(new OpenPaaSId(UUID.randomUUID().toString()), "contacts");
    }

    static ContactSearchDocument contact(AddressBookURL addressBook, String contactId, String displayName, String... emails) {
        return new ContactSearchDocument(addressBook, contactId, displayName, Stream.of(emails)
            .map(Throwing.<String, MailAddress>function(MailAddress::new).sneakyThrow())
            .collect(ImmutableSet.toImmutableSet()));
    }

    private List<ContactSearchDocument> search(String text, Set<AddressBookURL> addressBooks, int limit) {
        return testee().search(new ContactSearchQuery(text, addressBooks, limit)).collectList().block();
    }

    private List<ContactSearchDocument> search(String text, AddressBookURL... addressBooks) {
        return search(text, Set.of(addressBooks), ContactSearchQuery.MAX_LIMIT);
    }

    private void indexAll(ContactSearchDocument... documents) {
        Flux.fromArray(documents)
            .concatMap(testee()::index)
            .then()
            .block();
    }

    @Test
    default void searchShouldReturnIndexedContact() {
        AddressBookURL book = newAddressBook();
        ContactSearchDocument alice = contact(book, "alice", "Alice Martin", "alice@domain.tld");

        indexAll(alice);

        CALMLY_AWAIT.untilAsserted(() -> assertThat(search("alice", book)).containsExactly(alice));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Martin", "martin", "MARTIN", "ice mar", "  Alice  "})
    default void searchShouldMatchDisplayNameCaseInsensitively(String text) {
        AddressBookURL book = newAddressBook();
        ContactSearchDocument alice = contact(book, "alice", "Alice Martin", "a1@domain.tld");

        indexAll(alice);

        CALMLY_AWAIT.untilAsserted(() -> assertThat(search(text, book)).containsExactly(alice));
    }

    @ParameterizedTest
    @ValueSource(strings = {"second@other.tld", "SECOND@OTHER.TLD", "second", "other.tld", "nd@oth"})
    default void searchShouldMatchAnyEmailCaseInsensitively(String text) {
        AddressBookURL book = newAddressBook();
        ContactSearchDocument alice = contact(book, "alice", "Alice", "first@domain.tld", "second@other.tld");

        indexAll(alice);

        CALMLY_AWAIT.untilAsserted(() -> assertThat(search(text, book)).containsExactly(alice));
    }

    @Test
    default void searchShouldMatchContactWithoutDisplayNameByEmail() {
        AddressBookURL book = newAddressBook();
        ContactSearchDocument anonymous = new ContactSearchDocument(book, "anonymous", Optional.empty(),
            Set.of(Throwing.supplier(() -> new MailAddress("anonymous@domain.tld")).get()));

        indexAll(anonymous);

        CALMLY_AWAIT.untilAsserted(() -> assertThat(search("anonymous", book)).containsExactly(anonymous));
    }

    @Test
    default void searchShouldNotReturnContactsNotMatching() {
        AddressBookURL book = newAddressBook();
        ContactSearchDocument alice = contact(book, "alice", "Alice", "alice@domain.tld");
        ContactSearchDocument bob = contact(book, "bob", "Bob", "bob@domain.tld");

        indexAll(alice, bob);

        CALMLY_AWAIT.untilAsserted(() -> assertThat(search("bob", book)).containsExactly(bob));
    }

    @ParameterizedTest
    @ValueSource(strings = {"a*e", "a?ice", "al\\ice", "*", "?"})
    default void searchShouldTakeWildcardCharactersLiterally(String text) {
        AddressBookURL book = newAddressBook();
        ContactSearchDocument alice = contact(book, "alice", "Alice", "alice@domain.tld");

        indexAll(alice);

        CALMLY_AWAIT.untilAsserted(() -> assertThat(search("alice", book)).containsExactly(alice));
        assertThat(search(text, book)).isEmpty();
    }

    @Test
    default void searchShouldMatchWildcardCharactersOfTheContact() {
        AddressBookURL book = newAddressBook();
        ContactSearchDocument starred = contact(book, "starred", "Star * Name");

        indexAll(starred);

        CALMLY_AWAIT.untilAsserted(() -> assertThat(search("r * n", book)).containsExactly(starred));
    }

    @Test
    default void indexShouldReplaceTheWholeContact() {
        AddressBookURL book = newAddressBook();
        indexAll(contact(book, "contact", "Old Name", "old@domain.tld", "kept@domain.tld"));
        CALMLY_AWAIT.untilAsserted(() -> assertThat(search("old", book)).hasSize(1));

        ContactSearchDocument updated = contact(book, "contact", "New Name", "kept@domain.tld");
        indexAll(updated);

        CALMLY_AWAIT.untilAsserted(() -> {
            assertThat(search("new", book)).containsExactly(updated);
            assertThat(search("old", book)).isEmpty();
            assertThat(search("", book)).containsExactly(updated);
        });
    }

    @Test
    default void indexShouldDropRemovedEmails() {
        AddressBookURL book = newAddressBook();
        indexAll(contact(book, "contact", "Name", "removed@domain.tld", "kept@domain.tld"));
        CALMLY_AWAIT.untilAsserted(() -> assertThat(search("removed", book)).hasSize(1));

        ContactSearchDocument updated = contact(book, "contact", "Name", "kept@domain.tld");
        indexAll(updated);

        CALMLY_AWAIT.untilAsserted(() -> {
            assertThat(search("removed", book)).isEmpty();
            assertThat(search("kept", book)).containsExactly(updated);
        });
    }

    @Test
    default void emptyTextShouldReturnEveryContactOfTheAddressBooks() {
        AddressBookURL book = newAddressBook();
        AddressBookURL otherBook = newAddressBook();
        ContactSearchDocument alice = contact(book, "alice", "Alice", "alice@domain.tld");
        ContactSearchDocument bob = contact(book, "bob", "Bob", "bob@domain.tld");

        indexAll(alice, bob, contact(otherBook, "carol", "Carol", "carol@domain.tld"));

        CALMLY_AWAIT.untilAsserted(() -> assertThat(search("", book)).containsExactly(alice, bob));
        assertThat(search("   ", book)).containsExactly(alice, bob);
    }

    @Test
    default void searchShouldOrderByDisplayNameThenAddressBookThenContactId() {
        AddressBookURL book = new AddressBookURL(new OpenPaaSId(UUID.randomUUID().toString()), "a-book");
        AddressBookURL otherBook = new AddressBookURL(book.baseId(), "b-book");
        ContactSearchDocument noName = new ContactSearchDocument(book, "0", Optional.empty(),
            Set.of(Throwing.supplier(() -> new MailAddress("noname@domain.tld")).get()));
        ContactSearchDocument zoe = contact(book, "1", "zoe");
        ContactSearchDocument bob2 = contact(otherBook, "2", "Bob");
        ContactSearchDocument bob3 = contact(book, "3", "bob");
        ContactSearchDocument bob4 = contact(book, "4", "Bob");
        ContactSearchDocument alice = contact(otherBook, "5", "Alice");

        indexAll(noName, zoe, bob2, bob3, bob4, alice);

        CALMLY_AWAIT.untilAsserted(() -> assertThat(search("", book, otherBook))
            .containsExactly(alice, bob3, bob4, bob2, zoe, noName));
    }

    @Test
    default void searchShouldBeRestrictedToTheSuppliedAddressBooks() {
        AddressBookURL book = newAddressBook();
        AddressBookURL sameOwnerBook = new AddressBookURL(book.baseId(), "collected");
        AddressBookURL otherBook = newAddressBook();
        ContactSearchDocument alice = contact(book, "alice", "Alice", "alice@domain.tld");
        ContactSearchDocument collectedAlice = contact(sameOwnerBook, "alice", "Alice", "alice@domain.tld");

        indexAll(alice, collectedAlice, contact(otherBook, "alice", "Alice", "alice@domain.tld"));

        CALMLY_AWAIT.untilAsserted(() -> {
            assertThat(search("alice", book)).containsExactly(alice);
            assertThat(search("alice", book, sameOwnerBook)).containsExactlyInAnyOrder(alice, collectedAlice);
        });
    }

    @Test
    default void searchShouldKeepContactsOfDifferentAddressBooksDistinct() {
        AddressBookURL book = newAddressBook();
        AddressBookURL otherBook = newAddressBook();
        ContactSearchDocument alice = contact(book, "same-id", "Alice", "alice@domain.tld");
        ContactSearchDocument otherAlice = contact(otherBook, "same-id", "Alice", "alice@other.tld");

        indexAll(alice, otherAlice);

        CALMLY_AWAIT.untilAsserted(() -> assertThat(search("alice", book, otherBook))
            .containsExactlyInAnyOrder(alice, otherAlice));
    }

    @Test
    default void searchShouldReturnNothingWhenNoAddressBookIsSupplied() {
        AddressBookURL book = newAddressBook();
        ContactSearchDocument alice = contact(book, "alice", "Alice", "alice@domain.tld");

        indexAll(alice);

        CALMLY_AWAIT.untilAsserted(() -> assertThat(search("alice", book)).containsExactly(alice));
        assertThat(search("alice", Set.of(), ContactSearchQuery.MAX_LIMIT)).isEmpty();
        assertThat(search("", Set.of(), ContactSearchQuery.MAX_LIMIT)).isEmpty();
    }

    @Test
    default void searchShouldReturnNothingForAnUnknownAddressBook() {
        assertThat(search("", newAddressBook())).isEmpty();
    }

    @Test
    default void searchShouldApplyTheLimit() {
        AddressBookURL book = newAddressBook();
        indexAll(IntStream.range(0, 5)
            .mapToObj(i -> contact(book, "contact" + i, "Contact " + i))
            .toArray(ContactSearchDocument[]::new));

        CALMLY_AWAIT.untilAsserted(() -> assertThat(search("contact", book)).hasSize(5));
        assertThat(search("contact", Set.of(book), 3))
            .extracting(ContactSearchDocument::contactId)
            .containsExactly("contact0", "contact1", "contact2");
    }

    @Test
    default void searchShouldRestrictToAddressBooksBeforeApplyingTheLimit() {
        AddressBookURL book = newAddressBook();
        AddressBookURL otherBook = newAddressBook();
        // Contacts of the other book sort first: a limit applied before the scope would only keep them.
        indexAll(IntStream.range(0, 5)
            .mapToObj(i -> contact(otherBook, "other" + i, "A contact " + i))
            .toArray(ContactSearchDocument[]::new));
        ContactSearchDocument first = contact(book, "first", "B contact 1");
        ContactSearchDocument second = contact(book, "second", "B contact 2");
        indexAll(first, second, contact(book, "third", "B contact 3"));

        CALMLY_AWAIT.untilAsserted(() -> assertThat(search("contact", book, otherBook)).hasSize(8));
        assertThat(search("contact", Set.of(book), 2)).containsExactly(first, second);
    }

    @Test
    default void deleteShouldRemoveTheContact() {
        AddressBookURL book = newAddressBook();
        ContactSearchDocument alice = contact(book, "alice", "Alice", "alice@domain.tld");
        ContactSearchDocument bob = contact(book, "bob", "Bob", "bob@domain.tld");
        indexAll(alice, bob);
        CALMLY_AWAIT.untilAsserted(() -> assertThat(search("", book)).hasSize(2));

        testee().delete(book, "alice").block();

        CALMLY_AWAIT.untilAsserted(() -> assertThat(search("", book)).containsExactly(bob));
    }

    @Test
    default void deleteShouldNotAffectTheSameContactIdOfAnotherAddressBook() {
        AddressBookURL book = newAddressBook();
        AddressBookURL sameOwnerBook = new AddressBookURL(book.baseId(), "collected");
        ContactSearchDocument alice = contact(book, "alice", "Alice", "alice@domain.tld");
        ContactSearchDocument collectedAlice = contact(sameOwnerBook, "alice", "Alice", "alice@domain.tld");
        indexAll(alice, collectedAlice);
        CALMLY_AWAIT.untilAsserted(() -> assertThat(search("", book, sameOwnerBook)).hasSize(2));

        testee().delete(book, "alice").block();

        CALMLY_AWAIT.untilAsserted(() -> assertThat(search("", book, sameOwnerBook)).containsExactly(collectedAlice));
    }

    @Test
    default void deleteShouldBeIdempotent() {
        AddressBookURL book = newAddressBook();

        assertThatCode(() -> testee().delete(book, "unknown").block()).doesNotThrowAnyException();
    }

    @Test
    default void deleteAllShouldRemoveEveryContactOfTheAddressBook() {
        AddressBookURL book = newAddressBook();
        indexAll(contact(book, "alice", "Alice"), contact(book, "bob", "Bob"));
        CALMLY_AWAIT.untilAsserted(() -> assertThat(search("", book)).hasSize(2));

        testee().deleteAll(book).block();

        CALMLY_AWAIT.untilAsserted(() -> assertThat(search("", book)).isEmpty());
    }

    @Test
    default void deleteAllShouldNotAffectOtherAddressBooks() {
        AddressBookURL book = newAddressBook();
        AddressBookURL sameOwnerBook = new AddressBookURL(book.baseId(), "collected");
        AddressBookURL otherBook = newAddressBook();
        ContactSearchDocument collected = contact(sameOwnerBook, "alice", "Alice");
        ContactSearchDocument other = contact(otherBook, "alice", "Alice");
        indexAll(contact(book, "alice", "Alice"), collected, other);
        CALMLY_AWAIT.untilAsserted(() -> assertThat(search("", book, sameOwnerBook, otherBook)).hasSize(3));

        testee().deleteAll(book).block();

        CALMLY_AWAIT.untilAsserted(() -> assertThat(search("", book, sameOwnerBook, otherBook))
            .containsExactlyInAnyOrder(collected, other));
    }

    @Test
    default void deleteAllShouldBeIdempotent() {
        assertThatCode(() -> testee().deleteAll(newAddressBook()).block()).doesNotThrowAnyException();
    }

    @Test
    default void indexingAfterDeleteAllShouldWork() {
        AddressBookURL book = newAddressBook();
        indexAll(contact(book, "alice", "Alice"));
        CALMLY_AWAIT.untilAsserted(() -> assertThat(search("", book)).hasSize(1));
        testee().deleteAll(book).block();
        CALMLY_AWAIT.untilAsserted(() -> assertThat(search("", book)).isEmpty());

        ContactSearchDocument bob = contact(book, "bob", "Bob");
        indexAll(bob);

        CALMLY_AWAIT.untilAsserted(() -> assertThat(search("", book)).containsExactly(bob));
    }
}
