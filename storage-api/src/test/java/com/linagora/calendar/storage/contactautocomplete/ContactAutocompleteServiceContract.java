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
import static org.assertj.core.api.Assertions.tuple;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

import org.apache.james.core.MailAddress;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.github.fge.lambdas.Throwing;
import com.google.common.collect.ImmutableSet;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection.AddressBookContactCollection;

public interface ContactAutocompleteServiceContract {
    OpenPaaSId DOMAIN = new OpenPaaSId("domain-one");
    AddressBookContactCollection PERSONAL = new AddressBookContactCollection(DOMAIN, new AddressBookURL(new OpenPaaSId("alice"), "contacts"));
    AddressBookContactCollection SHARED = new AddressBookContactCollection(DOMAIN, new AddressBookURL(new OpenPaaSId("bob"), "contacts"));

    ContactAutocompleteService testee();

    /** Makes completed writes and deletions visible to subsequent searches. */
    void awaitIndexing() throws Exception;

    @ParameterizedTest
    @ValueSource(strings = {"carol", "CAROL", "  carol  "})
    default void autocompleteShouldReturnAllEmailsWhenNameMatches(String text) throws Exception {
        index(PERSONAL, "carol.vcf", "Carol Smith", "home@other.test", "work@other.test");
        awaitIndexing();
        ContactAutocompleteQuery query = new ContactAutocompleteQuery(text, Set.of(PERSONAL), 10);

        assertThat(testee().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactlyInAnyOrder("home@other.test", "work@other.test");
    }

    @ParameterizedTest
    @ValueSource(strings = {"home@", "HOME@", "  HOME@  "})
    default void autocompleteShouldReturnOnlyMatchingEmails(String text) throws Exception {
        index(PERSONAL, "carol.vcf", "Carol", "home@other.test", "work@other.test");
        awaitIndexing();
        ContactAutocompleteQuery query = new ContactAutocompleteQuery(text, Set.of(PERSONAL), 10);

        assertThat(testee().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("home@other.test");
    }

    @Test
    default void autocompleteShouldDeduplicateEmailsBeforeApplyingLimit() throws Exception {
        // Given several contacts sharing an email, followed by a distinct suggestion.
        IntStream.range(0, 6)
            .forEach(i -> index(PERSONAL, "duplicate" + i + ".vcf", "Name " + i, "shared@other.test"));
        index(SHARED, "last.vcf", "Zed", "last@other.test");
        awaitIndexing();
        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL, SHARED), 2);

        // Then duplicates do not consume the limit.
        assertThat(testee().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactlyInAnyOrder("shared@other.test", "last@other.test");
    }

    @Test
    default void autocompleteShouldDeduplicateEmailsIgnoringCase() throws Exception {
        index(PERSONAL, "first.vcf", "Alice", "Same@Other.test");
        index(SHARED, "second.vcf", "Bob", "same@other.test");
        awaitIndexing();
        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL, SHARED), 10);

        assertThat(testee().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("same@other.test");
    }

    @Test
    default void autocompleteShouldLimitEmailSuggestions() throws Exception {
        index(PERSONAL, "carol.vcf", "Carol", "c@other.test", "a@other.test", "b@other.test");
        awaitIndexing();
        ContactAutocompleteQuery query = new ContactAutocompleteQuery("carol", Set.of(PERSONAL), 2);

        assertThat(testee().autocomplete(query).collectList().block()).hasSize(2);
    }

    @Test
    default void autocompleteShouldSortByNameThenEmailWithMissingNamesLast() throws Exception {
        index(PERSONAL, "unnamed.vcf", null, "a@other.test");
        index(PERSONAL, "zed.vcf", "Zed", "z@other.test");
        index(PERSONAL, "amy.vcf", "amy", "c@other.test", "b@other.test");
        awaitIndexing();
        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL), 10);

        assertThat(testee().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("b@other.test", "c@other.test", "z@other.test", "a@other.test");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    default void autocompleteShouldSortUnicodeNamesBeforeApplyingLimit(int limit) throws Exception {
        index(PERSONAL, "emoji.vcf", "😀Alice", "emoji@other.test");
        index(PERSONAL, "fullwidth.vcf", "Ａlice", "fullwidth@other.test");
        awaitIndexing();
        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL), limit);

        assertThat(testee().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactlyElementsOf(List.of("fullwidth@other.test", "emoji@other.test").subList(0, limit));
    }

    @Test
    default void autocompleteShouldSelectDisplayNameByUnicodeContactIdOrder() throws Exception {
        // Equivalent suggestions: the contact ID decides which original display name is returned.
        index(PERSONAL, "😀.vcf", "ALICE", "alice@other.test");
        index(PERSONAL, "Ａ.vcf", "Alice", "alice@other.test");
        awaitIndexing();
        ContactAutocompleteQuery query = new ContactAutocompleteQuery("alice", Set.of(PERSONAL), 10);

        assertThat(testee().autocomplete(query).collectList().block())
            .extracting(ContactAutocompleteSuggestion::displayName)
            .containsExactly(Optional.of("Alice"));
    }

    @Test
    default void autocompleteShouldApplyCollectionScopeBeforeLimit() throws Exception {
        // Given an earlier-sorting suggestion outside the requested collection.
        index(SHARED, "secret.vcf", "AAA Secret", "secret@other.test");
        index(PERSONAL, "visible.vcf", "Zed", "visible@other.test");
        awaitIndexing();
        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL), 1);

        assertThat(testee().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("visible@other.test");
    }

    @Test
    default void autocompleteShouldSelectDisplayNameFromRequestedCollections() throws Exception {
        index(SHARED, "secret.vcf", "AAA Secret", "shared@other.test");
        index(PERSONAL, "visible.vcf", "Visible", "shared@other.test");
        awaitIndexing();
        ContactAutocompleteQuery query = new ContactAutocompleteQuery("shared@", Set.of(PERSONAL), 10);

        assertThat(testee().autocomplete(query).collectList().block())
            .extracting(ContactAutocompleteSuggestion::displayName)
            .containsExactly(Optional.of("Visible"));
    }

    @Test
    default void autocompleteShouldNotReturnContactsFromAnotherDomain() throws Exception {
        ContactCollection foreignCollection = new AddressBookContactCollection(new OpenPaaSId("domain-two"), PERSONAL.addressBookURL());
        index(PERSONAL, "same.vcf", "Local", "local@other.test");
        index(foreignCollection, "same.vcf", "Foreign", "foreign@other.test");
        awaitIndexing();
        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL), 10);

        assertThat(testee().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("local@other.test");
    }

    @Test
    default void autocompleteShouldReturnEmptyWhenNoCollectionIsProvided() throws Exception {
        index(PERSONAL, "carol.vcf", "Carol", "carol@other.test");
        awaitIndexing();
        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(), 10);

        assertThat(testee().autocomplete(query).collectList().block()).isEmpty();
    }

    @Test
    default void indexShouldReplaceExistingContact() throws Exception {
        // Given an indexed contact with two emails.
        index(PERSONAL, "carol.vcf", "Before", "old@other.test", "keep@other.test");
        awaitIndexing();

        // When replacing its display name and emails.
        testee().index(document(PERSONAL, "carol.vcf", "After", "keep@other.test", "new@other.test")).block();
        awaitIndexing();

        // Then the contact is fully replaced.
        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL), 10);
        assertThat(testee().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString(), suggestion -> suggestion.displayName().orElse(null))
            .containsExactlyInAnyOrder(
                tuple("keep@other.test", "After"),
                tuple("new@other.test", "After"));
    }

    @Test
    default void indexShouldNotAffectSameContactIdInAnotherCollection() throws Exception {
        index(PERSONAL, "same.vcf", "Alice", "alice@other.test");
        index(SHARED, "same.vcf", "Bob", "bob@other.test");
        awaitIndexing();

        testee().index(document(PERSONAL, "same.vcf", "Updated Alice", "updated@other.test")).block();
        awaitIndexing();

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(SHARED), 10);
        assertThat(testee().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("bob@other.test");
    }

    @Test
    default void deleteShouldNotAffectSameContactIdInAnotherCollection() throws Exception {
        index(PERSONAL, "same.vcf", "Alice", "alice@other.test");
        index(SHARED, "same.vcf", "Bob", "bob@other.test");
        awaitIndexing();

        testee().delete(PERSONAL, "same.vcf").block();
        awaitIndexing();

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL, SHARED), 10);
        assertThat(testee().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("bob@other.test");
    }

    @Test
    default void deleteShouldNotAffectSameContactIdInAnotherDomain() throws Exception {
        ContactCollection foreignCollection = new AddressBookContactCollection(new OpenPaaSId("domain-two"), PERSONAL.addressBookURL());
        index(PERSONAL, "same.vcf", "Alice", "alice@other.test");
        index(foreignCollection, "same.vcf", "Foreign", "foreign@other.test");
        awaitIndexing();

        testee().delete(PERSONAL, "same.vcf").block();
        awaitIndexing();

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL, foreignCollection), 10);
        assertThat(testee().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("foreign@other.test");
    }

    @Test
    default void deleteShouldNotAffectExistingContactsWhenContactDoesNotExist() throws Exception {
        index(PERSONAL, "carol.vcf", "Carol", "carol@other.test");
        awaitIndexing();

        testee().delete(PERSONAL, "missing.vcf").block();
        awaitIndexing();

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL), 10);
        assertThat(testee().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("carol@other.test");
    }

    @Test
    default void deleteShouldSucceedWhenContactAlreadyDeleted() throws Exception {
        index(PERSONAL, "carol.vcf", "Carol", "carol@other.test");
        awaitIndexing();

        testee().delete(PERSONAL, "carol.vcf").block();
        testee().delete(PERSONAL, "carol.vcf").block();
        awaitIndexing();

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL), 10);
        assertThat(testee().autocomplete(query).collectList().block()).isEmpty();
    }

    @Test
    default void deleteAllShouldOnlyRemoveTheRequestedCollection() throws Exception {
        // Given contacts with identical IDs in different collections and domains.
        ContactCollection foreignCollection = new AddressBookContactCollection(new OpenPaaSId("domain-two"), PERSONAL.addressBookURL());
        index(PERSONAL, "same.vcf", "Alice", "alice@other.test", "alice.work@other.test");
        index(PERSONAL, "other.vcf", "Carol", "carol@other.test");
        index(SHARED, "same.vcf", "Bob", "bob@other.test");
        index(foreignCollection, "same.vcf", "Foreign", "foreign@other.test");
        awaitIndexing();

        // When deleting the requested collection.
        testee().deleteAll(PERSONAL).block();
        awaitIndexing();

        // Then only the contacts of other collections and domains remain.
        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL, SHARED, foreignCollection), 10);
        assertThat(testee().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactlyInAnyOrder("bob@other.test", "foreign@other.test");
    }

    @Test
    default void deleteAllShouldNotAffectOtherCollectionsWhenCollectionDoesNotExist() throws Exception {
        index(PERSONAL, "carol.vcf", "Carol", "carol@other.test");
        awaitIndexing();

        testee().deleteAll(SHARED).block();
        awaitIndexing();

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL), 10);
        assertThat(testee().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("carol@other.test");
    }

    @Test
    default void deleteAllShouldSucceedWhenCollectionAlreadyDeleted() throws Exception {
        index(PERSONAL, "carol.vcf", "Carol", "carol@other.test");
        awaitIndexing();

        // No refresh between calls: the second deletion must also handle a stale snapshot.
        testee().deleteAll(PERSONAL).block();
        testee().deleteAll(PERSONAL).block();
        awaitIndexing();

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL), 10);
        assertThat(testee().autocomplete(query).collectList().block()).isEmpty();
    }

    @Test
    default void indexShouldAllowReindexingAfterDeleteAll() throws Exception {
        index(PERSONAL, "carol.vcf", "Before", "old@other.test");
        awaitIndexing();

        testee().deleteAll(PERSONAL).block();
        testee().index(document(PERSONAL, "carol.vcf", "After", "new@other.test")).block();
        awaitIndexing();

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL), 10);
        assertThat(testee().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("new@other.test");
    }

    @ParameterizedTest
    @ValueSource(strings = {"*", "?", "\\"})
    default void autocompleteShouldTreatWildcardCharactersLiterally(String character) throws Exception {
        index(PERSONAL, "literal.vcf", "a" + character + "b", "literal@other.test");
        index(PERSONAL, "other.vcf", "axb", "other@other.test");
        awaitIndexing();
        ContactAutocompleteQuery query = new ContactAutocompleteQuery("a" + character + "b", Set.of(PERSONAL), 10);

        assertThat(testee().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("literal@other.test");
    }

    @Test
    default void autocompleteShouldMatchTurkishCaseInsensitively() throws Exception {
        index(PERSONAL, "unicode.vcf", "İpek Élodie", "unicode@other.test");
        awaitIndexing();
        ContactAutocompleteQuery query = new ContactAutocompleteQuery("İPEK", Set.of(PERSONAL), 10);

        assertThat(testee().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("unicode@other.test");
    }

    @Test
    default void indexShouldRemoveSuggestionsWhenAllEmailsAreRemoved() throws Exception {
        index(PERSONAL, "carol.vcf", "Carol", "carol@other.test");
        awaitIndexing();

        testee().index(document(PERSONAL, "carol.vcf", "Carol")).block();
        awaitIndexing();

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL), 10);
        assertThat(testee().autocomplete(query).collectList().block()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"8490", "matrix.test"})
    default void autocompleteShouldNotMatchPhoneOrMatrixId(String text) throws Exception {
        ContactAutocompleteDocument contact = new ContactAutocompleteDocument(PERSONAL, "carol.vcf", Optional.of("Carol"),
            Set.of(new MailAddress("carol@other.test")), Set.of("+84901234567"), Set.of("@carol:matrix.test"));
        testee().index(contact).block();
        awaitIndexing();
        ContactAutocompleteQuery query = new ContactAutocompleteQuery(text, Set.of(PERSONAL), 10);

        assertThat(testee().autocomplete(query).collectList().block()).isEmpty();
    }

    @Test
    default void autocompleteShouldReturnIndependentNameFields() throws Exception {
        ContactAutocompleteDocument document = new ContactAutocompleteDocument(PERSONAL, "carol.vcf",
            Optional.of("C. Smith (work)"), Optional.of("Carol"), Optional.of("Smith"),
            document(PERSONAL, "carol.vcf", "", "carol@other.test").emails(), Set.of(), Set.of());
        testee().index(document).block();
        awaitIndexing();
        ContactAutocompleteQuery query = new ContactAutocompleteQuery("c. smith", Set.of(PERSONAL), 10);

        assertThat(testee().autocomplete(query).collectList().block())
            .containsExactly(new ContactAutocompleteSuggestion(new MailAddress("carol@other.test"),
                document.displayName(), document.firstname(), document.surname()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"élodie", "e\u0301lodie"})
    default void autocompleteShouldMatchEquivalentEmailUnicodeForms(String text) throws Exception {
        index(PERSONAL, "elodie.vcf", "Other", "e\u0301lodie@other.test");
        awaitIndexing();

        ContactAutocompleteQuery query = new ContactAutocompleteQuery(text, Set.of(PERSONAL), 10);
        assertThat(testee().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("élodie@other.test");
    }

    default ContactAutocompleteDocument document(ContactCollection collection, String contactId, String displayName, String... emails) {
        return new ContactAutocompleteDocument(collection, contactId, Optional.ofNullable(displayName),
            Arrays.stream(emails)
                .map(Throwing.function(MailAddress::new))
                .collect(ImmutableSet.toImmutableSet()),
            null, null);
    }

    default void index(ContactCollection collection, String contactId, String displayName, String... emails) {
        testee().index(document(collection, contactId, displayName, emails)).block();
    }
}
