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
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.github.fge.lambdas.Throwing;
import com.google.common.collect.ImmutableSet;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection.AddressBookContactCollection;
import com.linagora.tmail.james.jmap.contact.EmailAddressContactSearchEngine;
import com.linagora.tmail.james.jmap.contact.EmailAddressContactSearchEngineContract;

/** Extends the published TMail contract with collection, vCard and native service behavior. */
public abstract class ContactAutocompleteServiceContract implements EmailAddressContactSearchEngineContract {
    protected static final OpenPaaSId DOMAIN = new OpenPaaSId("domain-one");
    protected static final AddressBookContactCollection PERSONAL = new AddressBookContactCollection(DOMAIN, new AddressBookURL(new OpenPaaSId("alice"), "contacts"));
    protected static final AddressBookContactCollection SHARED = new AddressBookContactCollection(DOMAIN, new AddressBookURL(new OpenPaaSId("bob"), "contacts"));

    protected abstract ContactAutocompleteService service();

    protected abstract TmailContactAutocompleteAdapter adapter();

    @Override
    public EmailAddressContactSearchEngine testee() {
        return adapter();
    }

    @Test
    @Override
    @Disabled("ISSUE-1719: retain independent address-book copies and deduplicate at read time")
    public void givenDomainContactXExistedThenAutoCompleteShouldNotIndexDuplicatedUserContactXAtIndexTime() {
    }

    @ParameterizedTest
    @ValueSource(strings = {"carol", "CAROL", "  carol  "})
    public void autocompleteShouldReturnAllEmailsWhenNameMatches(String text) {
        index(PERSONAL, "carol.vcf", "Carol Smith", "Home@other.test", "Work@other.test");
        ContactAutocompleteQuery query = new ContactAutocompleteQuery(text, Set.of(PERSONAL), 10);

        assertThat(service().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactlyInAnyOrder("Home@other.test", "Work@other.test");
    }

    @ParameterizedTest
    @ValueSource(strings = {"home@", "HOME@", "  HOME@  "})
    public void autocompleteShouldReturnOnlyMatchingEmails(String text) {
        index(PERSONAL, "carol.vcf", "Carol", "Home@example.com", "Work@example.com");
        ContactAutocompleteQuery query = new ContactAutocompleteQuery(text, Set.of(PERSONAL), 10);

        assertThat(service().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("Home@example.com");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 7})
    public void autocompleteShouldDeduplicateAfterApplyingDocumentLimit(int limit) {
        // Given several contacts sharing an email and display name, followed by a distinct suggestion.
        IntStream.range(0, 6)
            .forEach(i -> index(PERSONAL, "duplicate" + i + ".vcf", "Name", i % 2 == 0 ? "shared@other.test" : "SHARED@other.test"));
        index(SHARED, "last.vcf", "Zed", "last@other.test");
        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL, SHARED), limit);

        // Then duplicates consume document slots and are not replaced by additional results.
        assertThat(service().autocomplete(query).collectList().block())
            .extracting(suggestion -> ContactAutocompleteText.normalize(suggestion.email().asString()))
            .containsExactlyElementsOf(limit <= 6 ? List.of("shared@other.test") : List.of("shared@other.test", "last@other.test"));
    }

    @Test
    public void autocompleteShouldDeduplicateEmailAndDisplayNameIgnoringCase() {
        index(PERSONAL, "first.vcf", "Alice", "Same@Other.test");
        index(SHARED, "second.vcf", "ALICE", "same@other.test");
        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL, SHARED), 10);

        assertThat(service().autocomplete(query).collectList().block())
            .extracting(suggestion -> ContactAutocompleteText.normalize(suggestion.email().asString()))
            .containsExactly("same@other.test");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    public void autocompleteShouldKeepDifferentDisplayNamesWithSameStructuredNames(int limit) {
        // Given the same email and structured name, but different display names in two books.
        index(new ContactAutocompleteDocument(PERSONAL, new ContactId("john.vcf"), Optional.of("John (personal)"),
            Optional.of("John"), Optional.of("Smith"), emails("john@example.com"), Set.of(), Set.of()));
        index(new ContactAutocompleteDocument(SHARED, new ContactId("john.vcf"), Optional.of("My boss"),
            Optional.of("John"), Optional.of("Smith"), emails("john@example.com"), Set.of(), Set.of()));

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("john@", Set.of(PERSONAL, SHARED), limit);

        // Then each display name is a distinct suggestion, counted towards the limit.
        assertThat(service().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.displayName().orElseThrow())
            .containsExactlyElementsOf(List.of("John (personal)", "My boss").subList(0, limit));
    }

    @ParameterizedTest
    @ValueSource(strings = {"My boss", ""})
    public void autocompleteShouldIgnoreStructuredNamesWhenDeduplicating(String displayName) {
        // Given the same email and display name, with different structured names.
        index(new ContactAutocompleteDocument(PERSONAL, new ContactId("first.vcf"), Optional.of(displayName),
            Optional.of("John"), Optional.of("Smith"), emails("shared@example.com"), Set.of(), Set.of()));
        index(new ContactAutocompleteDocument(SHARED, new ContactId("second.vcf"), Optional.of(displayName),
            Optional.of("Jane"), Optional.of("Doe"), emails("shared@example.com"), Set.of(), Set.of()));

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("shared@", Set.of(PERSONAL, SHARED), 10);

        // Then structured names do not split the suggestion, even when displayName is absent.
        assertThat(service().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString(), suggestion -> suggestion.displayName().orElse(""))
            .containsExactly(tuple("shared@example.com", displayName));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 4})
    public void autocompleteShouldSortByNameThenEmailWithMissingNamesLast(int limit) {
        index(PERSONAL, "unnamed.vcf", null, "unnamed@other.test");
        index(PERSONAL, "zed.vcf", "Zed", "z@other.test");
        index(PERSONAL, "amy.vcf", "amy", "B@other.test", "a@other.test");
        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL), limit);

        assertThat(service().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactlyElementsOf(List.of("a@other.test", "B@other.test", "z@other.test", "unnamed@other.test").subList(0, limit));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    public void autocompleteShouldSortUnicodeNamesBeforeApplyingLimit(int limit) {
        index(PERSONAL, "emoji.vcf", "😀Alice", "emoji@other.test");
        index(PERSONAL, "fullwidth.vcf", "Ａlice", "fullwidth@other.test");
        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL), limit);

        assertThat(service().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactlyElementsOf(List.of("fullwidth@other.test", "emoji@other.test").subList(0, limit));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "carol"})
    public void autocompleteShouldExcludeContactsWithoutEmailBeforeApplyingLimit(String text) {
        index(new ContactAutocompleteDocument(PERSONAL, new ContactId("phone.vcf"), Optional.of("AAA Carol"),
            Set.of(), Set.of("+84901234567"), Set.of("@carol:example.com")));
        index(PERSONAL, "empty.vcf", "AAA Carol");
        index(PERSONAL, "visible.vcf", "Zed Carol", "visible@other.test");

        ContactAutocompleteQuery query = new ContactAutocompleteQuery(text, Set.of(PERSONAL), 1);
        assertThat(service().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("visible@other.test");
    }

    @Test
    public void autocompleteShouldApplyCollectionScopeBeforeLimit() {
        // Given an earlier-sorting suggestion outside the requested collection.
        index(SHARED, "secret.vcf", "AAA Secret", "secret@other.test");
        index(PERSONAL, "visible.vcf", "Zed", "visible@other.test");
        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL), 1);

        assertThat(service().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("visible@other.test");
    }

    @Test
    public void autocompleteShouldSelectDisplayNameFromRequestedCollections() {
        index(SHARED, "secret.vcf", "AAA Secret", "shared@example.com");
        index(PERSONAL, "visible.vcf", "Visible", "shared@example.com");
        ContactAutocompleteQuery query = new ContactAutocompleteQuery("shared@", Set.of(PERSONAL), 10);

        assertThat(service().autocomplete(query).collectList().block())
            .extracting(ContactAutocompleteSuggestion::displayName)
            .containsExactly(Optional.of("Visible"));
    }

    @Test
    public void autocompleteShouldNotReturnContactsFromAnotherDomain() {
        ContactCollection foreignCollection = new AddressBookContactCollection(new OpenPaaSId("domain-two"), PERSONAL.addressBookURL());
        index(PERSONAL, "same.vcf", "Local", "local@other.test");
        index(foreignCollection, "same.vcf", "Foreign", "foreign@other.test");
        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL), 10);

        assertThat(service().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("local@other.test");
    }

    @Test
    public void autocompleteShouldOnlyReturnContactsFromRequestedDomainAndCollectionPairs() {
        OpenPaaSId otherDomain = new OpenPaaSId("domain-two");
        ContactCollection allowed = new AddressBookContactCollection(otherDomain, SHARED.addressBookURL());
        ContactCollection wrongDomain = new AddressBookContactCollection(otherDomain, PERSONAL.addressBookURL());
        index(PERSONAL, "same.vcf", "Carol", "personal@other.test");
        index(allowed, "same.vcf", "Carol", "allowed@other.test");
        index(SHARED, "same.vcf", "Carol", "wrong-book@other.test");
        index(wrongDomain, "same.vcf", "Carol", "wrong-domain@other.test");

        assertThat(service().autocomplete(new ContactAutocompleteQuery("carol", Set.of(PERSONAL, allowed), 10)).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactlyInAnyOrder("personal@other.test", "allowed@other.test");
    }

    @Test
    public void autocompleteShouldReturnEmptyWhenNoCollectionIsProvided() {
        index(PERSONAL, "carol.vcf", "Carol", "carol@other.test");
        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(), 10);

        assertThat(service().autocomplete(query).collectList().block()).isEmpty();
    }

    @Test
    public void indexShouldReplaceExistingContact() {
        // Given an indexed contact with two emails.
        index(PERSONAL, "carol.vcf", "Before", "old@other.test", "keep@other.test");

        // When replacing its display name and emails.
        index(document(PERSONAL, "carol.vcf", "After", "keep@other.test", "new@other.test"));

        // Then the contact is fully replaced.
        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL), 10);
        assertThat(service().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString(), suggestion -> suggestion.displayName().orElse(null))
            .containsExactlyInAnyOrder(
                tuple("keep@other.test", "After"),
                tuple("new@other.test", "After"));
    }

    @Test
    public void indexShouldNotAffectOtherContactsSharingEmail() {
        // Given two vCards with the same email and display name in one collection.
        ContactAutocompleteDocument first = document(PERSONAL, "first.vcf", "Carol", "shared@other.test");
        ContactAutocompleteDocument second = document(PERSONAL, "second.vcf", "Carol", "shared@other.test");
        index(first);
        index(second);
        ContactAutocompleteDocument replacement = document(PERSONAL, "first.vcf", "Updated Carol", "new@other.test");

        // When replacing only the first vCard.
        index(replacement);

        // Then the second vCard keeps its original email and name.
        assertThat(service().list(PERSONAL).collectList().block()).containsExactlyInAnyOrder(replacement, second);
    }

    @Test
    public void indexShouldNotAffectSameContactIdInAnotherCollection() {
        index(PERSONAL, "same.vcf", "Alice", "alice@other.test");
        index(SHARED, "same.vcf", "Bob", "bob@other.test");

        index(document(PERSONAL, "same.vcf", "Updated Alice", "updated@other.test"));

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(SHARED), 10);
        assertThat(service().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("bob@other.test");
    }

    @Test
    public void deleteShouldNotAffectOtherContactsSharingEmail() {
        // Given two vCards with the same email and display name in one collection.
        ContactAutocompleteDocument first = document(PERSONAL, "first.vcf", "Carol", "shared@other.test");
        ContactAutocompleteDocument second = document(PERSONAL, "second.vcf", "Carol", "shared@other.test");
        index(first);
        index(second);

        // When deleting only the first vCard.
        service().delete(first, Optional.empty()).block();
        refresh();

        // Then only the second vCard remains, even though autocomplete would merge their suggestions.
        assertThat(service().list(PERSONAL).collectList().block()).containsExactly(second);
    }

    @Test
    public void deleteShouldNotAffectSameContactIdInAnotherCollection() {
        ContactAutocompleteDocument previous = document(PERSONAL, "same.vcf", "Alice", "alice@other.test");
        index(previous);
        index(SHARED, "same.vcf", "Bob", "bob@other.test");

        service().delete(previous, Optional.empty()).block();
        refresh();

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL, SHARED), 10);
        assertThat(service().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("bob@other.test");
    }

    @Test
    public void deleteShouldNotAffectSameContactIdInAnotherDomain() {
        ContactCollection foreignCollection = new AddressBookContactCollection(new OpenPaaSId("domain-two"), PERSONAL.addressBookURL());
        ContactAutocompleteDocument previous = document(PERSONAL, "same.vcf", "Alice", "alice@other.test");
        index(previous);
        index(foreignCollection, "same.vcf", "Foreign", "foreign@other.test");

        service().delete(previous, Optional.empty()).block();
        refresh();

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL, foreignCollection), 10);
        assertThat(service().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("foreign@other.test");
    }

    @Test
    public void deleteShouldNotAffectExistingContactsWhenContactDoesNotExist() {
        index(PERSONAL, "carol.vcf", "Carol", "carol@other.test");
        ContactAutocompleteDocument missing = document(PERSONAL, "missing.vcf", "Carol", "carol@other.test");

        service().delete(missing, Optional.empty()).block();
        refresh();

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL), 10);
        assertThat(service().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("carol@other.test");
    }

    @Test
    public void deleteShouldBeIdempotent() {
        ContactAutocompleteDocument previous = document(PERSONAL, "carol.vcf", "Carol", "carol@other.test");
        index(previous);

        service().delete(previous, Optional.empty()).block();
        service().delete(previous, Optional.empty()).block();
        refresh();

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL), 10);
        assertThat(service().autocomplete(query).collectList().block()).isEmpty();
    }

    @Test
    public void deleteAllShouldOnlyRemoveTheRequestedCollection() {
        // Given all identifier types and a contact without identifiers in the target collection.
        ContactCollection foreignCollection = new AddressBookContactCollection(new OpenPaaSId("domain-two"), PERSONAL.addressBookURL());
        index(new ContactAutocompleteDocument(PERSONAL, new ContactId("same.vcf"), Optional.of("Alice"),
            emails("alice@other.test", "alice.work@other.test"), Set.of("+84901234567"), Set.of("@alice:example.com")));
        index(new ContactAutocompleteDocument(PERSONAL, new ContactId("phone.vcf"), Optional.of("Carol"),
            Set.of(), Set.of("+33123456789"), Set.of("@carol:example.com")));
        index(PERSONAL, "empty.vcf", "No identifiers");
        ContactAutocompleteDocument shared = document(SHARED, "same.vcf", "Bob", "bob@other.test");
        ContactAutocompleteDocument foreign = document(foreignCollection, "same.vcf", "Foreign", "foreign@other.test");
        index(shared);
        index(foreign);

        // When deleting the target collection.
        service().deleteAll(PERSONAL).block();
        refresh();

        // Then all its contacts are removed and the other collection/domain remain unchanged.
        assertThat(service().list(PERSONAL).collectList().block()).isEmpty();
        assertThat(service().list(SHARED).collectList().block()).containsExactly(shared);
        assertThat(service().list(foreignCollection).collectList().block()).containsExactly(foreign);
    }

    @Test
    public void deleteAllShouldNotAffectOtherCollectionsWhenCollectionDoesNotExist() {
        index(PERSONAL, "carol.vcf", "Carol", "carol@other.test");

        service().deleteAll(SHARED).block();
        refresh();

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL), 10);
        assertThat(service().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("carol@other.test");
    }

    @Test
    public void deleteAllShouldBeIdempotent() {
        index(PERSONAL, "carol.vcf", "Carol", "carol@other.test");

        service().deleteAll(PERSONAL).block();
        refresh();
        service().deleteAll(PERSONAL).block();
        refresh();

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL), 10);
        assertThat(service().autocomplete(query).collectList().block()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"*", "?", "\\"})
    public void autocompleteShouldNotExpandWildcardCharacters(String character) {
        index(PERSONAL, "first.vcf", "Alice", "alice@other.test");
        index(PERSONAL, "second.vcf", "Bob", "bob@other.test");
        ContactAutocompleteQuery query = new ContactAutocompleteQuery(character, Set.of(PERSONAL), 10);

        assertThat(service().autocomplete(query).collectList().block()).isEmpty();
    }

    @Test
    public void autocompleteShouldMatchTurkishCaseInsensitively() {
        index(PERSONAL, "unicode.vcf", "İpek Élodie", "unicode@other.test");
        ContactAutocompleteQuery query = new ContactAutocompleteQuery("İPEK", Set.of(PERSONAL), 10);

        assertThat(service().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("unicode@other.test");
    }

    @ParameterizedTest
    @ValueSource(strings = {"helene", "he\u0301le\u0300ne"})
    public void autocompleteShouldReturnAllEmailsWhenFoldedNameMatches(String text) {
        index(PERSONAL, "helene.vcf", "Hélène Lefèvre", "home@other.test", "work@other.test");

        ContactAutocompleteQuery query = new ContactAutocompleteQuery(text, Set.of(PERSONAL), 10);
        assertThat(service().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactlyInAnyOrder("home@other.test", "work@other.test");
    }

    @Test
    public void indexShouldStoreNamesAndEmailsInComposedForm() throws Exception {
        index(new ContactAutocompleteDocument(PERSONAL, new ContactId("elodie.vcf"), Optional.of("E\u0301lodie Lefe\u0300vre"),
            Optional.of("E\u0301lodie"), Optional.of("Lefe\u0300vre"), emails("e\u0301lodie@other.test"), Set.of(), Set.of()));

        ContactAutocompleteDocument stored = service().get(PERSONAL, new ContactId("elodie.vcf")).block();
        assertThat(stored.displayName()).contains("Élodie Lefèvre");
        assertThat(stored.firstname()).contains("Élodie");
        assertThat(stored.surname()).contains("Lefèvre");
        assertThat(stored.emails()).containsExactly(new MailAddress("élodie@other.test"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"élodie", "e\u0301lodie"})
    public void autocompleteShouldMatchEquivalentEmailUnicodeForms(String text) {
        index(PERSONAL, "elodie.vcf", "Other", "e\u0301lodie@other.test");

        ContactAutocompleteQuery query = new ContactAutocompleteQuery(text, Set.of(PERSONAL), 10);
        assertThat(service().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("élodie@other.test");
    }

    @ParameterizedTest
    @ValueSource(strings = {"élodie@other.test", "e\u0301lodie@other.test"})
    public void findByEmailShouldMatchEquivalentUnicodeForms(String email) throws Exception {
        index(PERSONAL, "elodie.vcf", "Other", "e\u0301lodie@other.test");

        assertThat(service().findByEmail(PERSONAL, new MailAddress(email)).collectList().block())
            .extracting(ContactAutocompleteDocument::contactId)
            .containsExactly(new ContactId("elodie.vcf"));
    }

    @Test
    public void autocompleteShouldNotFoldEmailAccents() {
        index(PERSONAL, "elodie.vcf", "Other", "élodie@other.test");

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("elodie", Set.of(PERSONAL), 10);
        assertThat(service().autocomplete(query).collectList().block()).isEmpty();
    }

    @Test
    public void indexShouldRemoveSuggestionsWhenAllEmailsAreRemoved() {
        index(PERSONAL, "carol.vcf", "Carol", "carol@other.test");

        index(document(PERSONAL, "carol.vcf", "Carol"));

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL), 10);
        assertThat(service().autocomplete(query).collectList().block()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"8490", "matrix.test"})
    public void autocompleteShouldNotMatchPhoneOrMatrixId(String text) {
        ContactAutocompleteDocument contact = new ContactAutocompleteDocument(PERSONAL, new ContactId("carol.vcf"), Optional.of("Carol"),
            emails("carol@other.test"), Set.of("+84901234567"), Set.of("@carol:matrix.test"));
        index(contact);
        ContactAutocompleteQuery query = new ContactAutocompleteQuery(text, Set.of(PERSONAL), 10);

        assertThat(service().autocomplete(query).collectList().block()).isEmpty();
    }

    @Test
    public void listShouldReturnFullContactsWithoutDeduplicatingEmails() {
        ContactAutocompleteDocument first = new ContactAutocompleteDocument(PERSONAL, new ContactId("first.vcf"), Optional.of("C. Smith (work)"),
            Optional.of("Carol"), Optional.of("Smith"),
            emails("Shared@other.test", "work@other.test"),
            Set.of("+84901234567"), Set.of("@carol:example.com"));
        ContactAutocompleteDocument second = document(PERSONAL, "second.vcf", "Other Carol", "Shared@other.test");
        index(first);
        index(second);

        assertThat(service().list(PERSONAL).collectList().block()).containsExactlyInAnyOrder(first, second);
    }

    @Test
    public void listShouldOnlyReturnContactsOfRequestedCollectionAndDomain() {
        ContactCollection foreign = new AddressBookContactCollection(new OpenPaaSId("domain-two"), PERSONAL.addressBookURL());
        ContactAutocompleteDocument visible = document(PERSONAL, "same.vcf", "Visible", "visible@other.test");
        index(visible);
        index(SHARED, "same.vcf", "Shared", "shared@other.test");
        index(foreign, "same.vcf", "Foreign", "foreign@other.test");

        assertThat(service().list(PERSONAL).collectList().block()).containsExactly(visible);
    }

    @Test
    public void getShouldReturnFullContact() {
        ContactAutocompleteDocument expected = new ContactAutocompleteDocument(PERSONAL, new ContactId("carol.vcf"), Optional.of("C. Smith (work)"),
            Optional.of("Carol"), Optional.of("Smith"),
            emails("Home@other.test", "work@other.test"),
            Set.of("+84901234567", "+33123456789"), Set.of("@carol:example.com", "@carol:work.example"));
        index(expected);

        assertThat(service().get(PERSONAL, new ContactId("carol.vcf")).block()).isEqualTo(expected);
    }

    @Test
    public void getShouldReturnEmptyWhenContactDoesNotExist() {
        index(PERSONAL, "other.vcf", "Other", "other@other.test");

        assertThat(service().get(PERSONAL, new ContactId("missing.vcf")).blockOptional()).isEmpty();
    }

    @Test
    public void getShouldNotReadSameContactIdFromOtherCollectionsOrDomains() {
        ContactCollection foreign = new AddressBookContactCollection(new OpenPaaSId("domain-two"), PERSONAL.addressBookURL());
        index(SHARED, "same.vcf", "Shared", "shared@other.test");
        index(foreign, "same.vcf", "Foreign", "foreign@other.test");

        assertThat(service().get(PERSONAL, new ContactId("same.vcf")).blockOptional()).isEmpty();
    }

    @Test
    public void getShouldReturnContactWithoutEmails() {
        ContactAutocompleteDocument expected = new ContactAutocompleteDocument(PERSONAL, new ContactId("phone.vcf"), Optional.empty(),
            Set.of(), Set.of("+84901234567"), Set.of("@carol:example.com"));
        index(expected);

        assertThat(service().get(PERSONAL, new ContactId("phone.vcf")).block()).isEqualTo(expected);
    }

    @Test
    public void indexShouldRemoveOptionalFieldsMissingFromReplacement() {
        ContactAutocompleteDocument previous = new ContactAutocompleteDocument(PERSONAL, new ContactId("carol.vcf"), Optional.of("Before"),
            Optional.of("Old"), Optional.of("Name"), emails("carol@other.test"),
            Set.of("+84901234567"), Set.of("@carol:example.com"));
        ContactAutocompleteDocument current = document(PERSONAL, "carol.vcf", null, "carol@other.test");
        service().index(previous, Optional.empty(), Optional.of(40L)).block();

        service().index(current, Optional.of(previous), Optional.of(41L)).block();
        refresh();

        assertThat(service().get(PERSONAL, current.contactId()).block()).isEqualTo(current);
    }

    @ParameterizedTest
    @ValueSource(strings = {"carol@other.test", "CAROL@OTHER.TEST"})
    public void findByEmailShouldMatchExactAddressIgnoringCase(String address) throws Exception {
        ContactAutocompleteDocument expected = new ContactAutocompleteDocument(PERSONAL, new ContactId("carol.vcf"), Optional.of("C. Smith (work)"),
            Optional.of("Carol"), Optional.of("Smith"),
            emails("Carol@other.test", "work@other.test"),
            Set.of("+84901234567", "+33123456789"), Set.of("@carol:example.com", "@carol:work.example"));
        index(expected);

        assertThat(service().findByEmail(PERSONAL, new MailAddress(address)).collectList().block()).containsExactly(expected);
    }

    @Test
    public void findByEmailShouldExcludeOtherIdentifierTypes() throws Exception {
        index(new ContactAutocompleteDocument(PERSONAL, new ContactId("matrix.vcf"), Optional.of("Carol"),
            Set.of(), Set.of(), Set.of("carol@other.test")));

        assertThat(service().findByEmail(PERSONAL, new MailAddress("carol@other.test")).collectList().block()).isEmpty();
    }

    @Test
    public void findByEmailShouldNotMatchAddressSubstrings() throws Exception {
        index(PERSONAL, "prefix.vcf", "Carol", "xcarol@other.test");
        index(PERSONAL, "suffix.vcf", "Carol", "carol@other.test.extra");

        assertThat(service().findByEmail(PERSONAL, new MailAddress("carol@other.test")).collectList().block()).isEmpty();
    }

    @Test
    public void findByEmailShouldReturnAllContactsSharingAddress() throws Exception {
        ContactAutocompleteDocument first = document(PERSONAL, "first.vcf", "Alice", "shared@other.test");
        ContactAutocompleteDocument second = document(PERSONAL, "second.vcf", "Bob", "SHARED@other.test");
        index(first);
        index(second);

        assertThat(service().findByEmail(PERSONAL, new MailAddress("shared@other.test")).collectList().block())
            .containsExactlyInAnyOrder(first, second);
    }

    @Test
    public void findByEmailShouldOnlyReturnContactsFromRequestedCollectionAndDomain() throws Exception {
        ContactCollection foreign = new AddressBookContactCollection(new OpenPaaSId("domain-two"), PERSONAL.addressBookURL());
        ContactAutocompleteDocument visible = document(PERSONAL, "same.vcf", "Visible", "shared@other.test");
        index(visible);
        index(SHARED, "same.vcf", "Shared", "shared@other.test");
        index(foreign, "same.vcf", "Foreign", "shared@other.test");

        assertThat(service().findByEmail(PERSONAL, new MailAddress("shared@other.test")).collectList().block()).containsExactly(visible);
    }

    @Test
    public void findByEmailShouldNotReturnRemovedAddressAfterUpdate() throws Exception {
        index(PERSONAL, "carol.vcf", "Carol", "old@other.test");

        index(document(PERSONAL, "carol.vcf", "Carol", "new@other.test"));

        assertThat(service().findByEmail(PERSONAL, new MailAddress("old@other.test")).collectList().block()).isEmpty();
    }

    @Test
    public void autocompleteShouldReturnIndependentNameFields() throws Exception {
        ContactAutocompleteDocument document = new ContactAutocompleteDocument(PERSONAL, new ContactId("carol.vcf"),
            Optional.of("C. Smith (work)"), Optional.of("Carol"), Optional.of("Smith"),
            emails("carol@other.test"), Set.of(), Set.of());
        index(document);
        ContactAutocompleteQuery query = new ContactAutocompleteQuery("smith", Set.of(PERSONAL), 10);

        assertThat(service().autocomplete(query).collectList().block())
            .containsExactly(new ContactAutocompleteSuggestion(new MailAddress("carol@other.test"),
                document.displayName(), document.firstname(), document.surname()));
    }

    @Nested
    public class VersionedWrites {
        @Test
        void indexShouldReplaceIdentifiersAndRefreshRetainedNames() {
            ContactAutocompleteDocument previous = new ContactAutocompleteDocument(PERSONAL, new ContactId("carol.vcf"), Optional.of("Before"),
                emails("old@other.test", "keep@other.test"), Set.of("+84901234567"), Set.of("@old:matrix.test"));
            ContactAutocompleteDocument current = new ContactAutocompleteDocument(PERSONAL, previous.contactId(), Optional.of("After"),
                emails("keep@other.test", "new@other.test"), Set.of("+33123456789"), Set.of("@new:matrix.test"));
            applyChange(Optional.empty(), Optional.of(previous), 40);

            applyChange(Optional.of(previous), Optional.of(current), 41);

            assertStoredContact(current);
            assertThat(service().autocomplete(new ContactAutocompleteQuery("", Set.of(PERSONAL), 10)).collectList().block())
                .extracting(suggestion -> tuple(suggestion.email().asString(), suggestion.displayName().orElseThrow()))
                .containsExactlyInAnyOrder(tuple("keep@other.test", "After"), tuple("new@other.test", "After"));
        }

        @Test
        void indexShouldIgnoreOlderChangesEvenWhenDeliveredBeforeCreation() {
            ContactAutocompleteDocument first = document(PERSONAL, "carol.vcf", "First", "first@other.test");
            ContactAutocompleteDocument second = document(PERSONAL, "carol.vcf", "Second", "second@other.test");
            ContactAutocompleteDocument latest = document(PERSONAL, "carol.vcf", "Latest", "latest@other.test");

            // When changes arrive as 42, 40, 41, removed identifiers must not survive.
            applyChange(Optional.of(second), Optional.of(latest), 42);
            applyChange(Optional.empty(), Optional.of(first), 40);
            applyChange(Optional.of(first), Optional.of(second), 41);

            assertStoredContact(latest);
        }

        @Test
        void indexShouldNotOverwriteNewerNames() {
            ContactAutocompleteDocument first = document(PERSONAL, "carol.vcf", "First", "same@other.test");
            ContactAutocompleteDocument second = document(PERSONAL, "carol.vcf", "Second", "same@other.test");
            ContactAutocompleteDocument latest = document(PERSONAL, "carol.vcf", "Latest", "same@other.test");
            applyChange(Optional.of(second), Optional.of(latest), 42);

            applyChange(Optional.of(first), Optional.of(second), 41);

            assertStoredContact(latest);
        }

        @Test
        void deleteShouldNotRemoveAnIdentifierReintroducedByANewerChange() {
            ContactAutocompleteDocument before = document(PERSONAL, "carol.vcf", "Before", "same@other.test");
            ContactAutocompleteDocument recreated = document(PERSONAL, "carol.vcf", "Recreated", "same@other.test");
            applyChange(Optional.empty(), Optional.of(recreated), 43);

            // An older deletion reaches the consumer after the contact has been recreated.
            applyChange(Optional.of(before), Optional.empty(), 42);
            applyChange(Optional.empty(), Optional.of(before), 41);

            assertStoredContact(recreated);
        }

        @Test
        void deleteShouldPreventRecreationByOldChanges() throws Exception {
            ContactAutocompleteDocument contact = new ContactAutocompleteDocument(PERSONAL, new ContactId("carol.vcf"), Optional.of("Carol"),
                emails("home@other.test", "work@other.test"), Set.of("+84901234567"), Set.of("@carol:matrix.test"));
            applyChange(Optional.empty(), Optional.of(contact), 40);
            assertStoredContact(contact);

            applyChange(Optional.of(contact), Optional.empty(), 41);
            applyChange(Optional.empty(), Optional.of(contact), 40);
            applyChange(Optional.of(contact), Optional.of(contact), 40);

            refresh();
            assertThat(service().get(PERSONAL, contact.contactId()).block()).isNull();
            assertThat(service().list(PERSONAL).collectList().block()).isEmpty();
            assertThat(service().findByEmail(PERSONAL, new MailAddress("home@other.test")).collectList().block()).isEmpty();
            assertThat(service().autocomplete(new ContactAutocompleteQuery("", Set.of(PERSONAL), 10)).collectList().block()).isEmpty();
        }

        @Test
        void deleteShouldRememberDeletionReceivedBeforeCreation() {
            ContactAutocompleteDocument contact = document(PERSONAL, "carol.vcf", "Carol", "carol@other.test");

            applyChange(Optional.of(contact), Optional.empty(), 41);
            applyChange(Optional.empty(), Optional.of(contact), 40);

            refresh();
            assertThat(service().get(PERSONAL, contact.contactId()).block()).isNull();
        }

        @Test
        void indexShouldHandleContactsWithoutIdentifiers() {
            ContactAutocompleteDocument empty = document(PERSONAL, "carol.vcf", "Carol");
            ContactAutocompleteDocument withEmail = document(PERSONAL, "carol.vcf", "Carol", "carol@other.test");
            applyChange(Optional.empty(), Optional.of(empty), 40);
            applyChange(Optional.of(empty), Optional.of(withEmail), 41);
            applyChange(Optional.of(withEmail), Optional.of(empty), 42);
            applyChange(Optional.of(empty), Optional.of(withEmail), 41);

            assertStoredContact(empty);

            applyChange(Optional.of(empty), Optional.empty(), 43);
            applyChange(Optional.empty(), Optional.of(empty), 40);
            refresh();
            assertThat(service().get(PERSONAL, empty.contactId()).block()).isNull();
        }

        @Test
        void indexShouldAllowNewerRecreationAfterDeletion() {
            ContactAutocompleteDocument contact = document(PERSONAL, "carol.vcf", "Carol", "carol@other.test");
            applyChange(Optional.of(contact), Optional.empty(), 41);

            applyChange(Optional.empty(), Optional.of(contact), 42);
            applyChange(Optional.of(contact), Optional.empty(), 41);

            assertStoredContact(contact);
        }

        @Test
        void indexShouldApplyTokensIndependentlyForEachContactAndCollection() {
            ContactAutocompleteDocument first = document(PERSONAL, "first.vcf", "First", "first@other.test");
            ContactAutocompleteDocument second = document(PERSONAL, "second.vcf", "Second", "same@other.test");
            ContactAutocompleteDocument shared = document(SHARED, "first.vcf", "Shared", "first@other.test");
            ContactCollection foreign = new AddressBookContactCollection(new OpenPaaSId("domain-two"), PERSONAL.addressBookURL());
            ContactAutocompleteDocument otherDomain = document(foreign, "first.vcf", "Foreign", "first@other.test");
            applyChange(Optional.of(first), Optional.empty(), 50);

            applyChange(Optional.empty(), Optional.of(second), 41);
            applyChange(Optional.empty(), Optional.of(shared), 40);
            applyChange(Optional.empty(), Optional.of(otherDomain), 39);

            assertStoredContact(second);
            assertStoredContact(shared);
            assertStoredContact(otherDomain);
            assertThat(service().get(PERSONAL, first.contactId()).block()).isNull();
        }

        @Test
        void indexShouldAcceptTokensLargerThanAnInteger() {
            ContactAutocompleteDocument old = document(PERSONAL, "carol.vcf", "Old", "carol@other.test");
            ContactAutocompleteDocument latest = document(PERSONAL, "carol.vcf", "Latest", "carol@other.test");
            applyChange(Optional.of(old), Optional.of(latest), 3_000_000_001L);

            applyChange(Optional.empty(), Optional.of(old), 3_000_000_000L);

            assertStoredContact(latest);
        }

        @Test
        void indexShouldBeIdempotentWhenRedelivered() {
            ContactAutocompleteDocument previous = document(PERSONAL, "carol.vcf", "Before", "old@other.test", "keep@other.test");
            ContactAutocompleteDocument current = document(PERSONAL, "carol.vcf", "After", "keep@other.test", "new@other.test");
            applyChange(Optional.empty(), Optional.of(previous), 40);
            applyChange(Optional.of(previous), Optional.of(current), 41);

            applyChange(Optional.of(previous), Optional.of(current), 41);

            assertStoredContact(current);
        }

        @Test
        void indexShouldCreateContactWithoutSyncToken() {
            ContactAutocompleteDocument contact = new ContactAutocompleteDocument(PERSONAL, new ContactId("carol.vcf"), Optional.of("Carol"),
                emails("carol@other.test"), Set.of("+84901234567"), Set.of("@carol:matrix.test"));

            applyChange(Optional.empty(), Optional.of(contact), Optional.empty());

            assertStoredContact(contact);
        }

        @ParameterizedTest
        @ValueSource(booleans = {false, true})
        void indexShouldReplaceIdentifiersWithoutSyncToken(boolean hasExistingToken) {
            ContactAutocompleteDocument previous = new ContactAutocompleteDocument(PERSONAL, new ContactId("carol.vcf"), Optional.of("Before"),
                emails("old@other.test", "keep@other.test"), Set.of("+84901234567"), Set.of("@old:matrix.test"));
            ContactAutocompleteDocument current = new ContactAutocompleteDocument(PERSONAL, previous.contactId(), Optional.of("After"),
                emails("keep@other.test", "new@other.test"), Set.of("+33123456789"), Set.of("@new:matrix.test"));
            applyChange(Optional.empty(), Optional.of(previous), hasExistingToken ? Optional.of(40L) : Optional.empty());

            applyChange(Optional.of(previous), Optional.of(current), Optional.empty());

            assertStoredContact(current);
        }

        @ParameterizedTest
        @ValueSource(booleans = {false, true})
        void deleteShouldHideContactWithoutSyncToken(boolean hasExistingToken) throws Exception {
            ContactAutocompleteDocument contact = new ContactAutocompleteDocument(PERSONAL, new ContactId("carol.vcf"), Optional.of("Carol"),
                emails("carol@other.test"), Set.of("+84901234567"), Set.of("@carol:matrix.test"));
            applyChange(Optional.empty(), Optional.of(contact), hasExistingToken ? Optional.of(40L) : Optional.empty());
            assertStoredContact(contact);

            applyChange(Optional.of(contact), Optional.empty(), Optional.empty());

            refresh();
            assertThat(service().get(PERSONAL, contact.contactId()).block()).isNull();
            assertThat(service().list(PERSONAL).collectList().block()).isEmpty();
            assertThat(service().findByEmail(PERSONAL, new MailAddress("carol@other.test")).collectList().block()).isEmpty();
            assertThat(service().autocomplete(new ContactAutocompleteQuery("", Set.of(PERSONAL), 10)).collectList().block()).isEmpty();
        }

        @Test
        void indexShouldReplaceVersionedDeletionWithoutSyncToken() {
            ContactAutocompleteDocument contact = document(PERSONAL, "carol.vcf", "Carol", "carol@other.test");
            applyChange(Optional.of(contact), Optional.empty(), 42);

            applyChange(Optional.empty(), Optional.of(contact), Optional.empty());

            assertStoredContact(contact);
        }

        @ParameterizedTest
        @ValueSource(booleans = {false, true})
        void indexShouldClearStoredTokenAfterAnUnversionedChange(boolean deleted) {
            ContactAutocompleteDocument previous = document(PERSONAL, "carol.vcf", "Before", "carol@other.test");
            ContactAutocompleteDocument unversioned = document(PERSONAL, "carol.vcf", "Unversioned", "carol@other.test");
            ContactAutocompleteDocument current = document(PERSONAL, "carol.vcf", "After", "carol@other.test");
            applyChange(Optional.empty(), Optional.of(previous), 50);

            // Missing tokens bypass ordering and clear the previous version, including on a deletion.
            applyChange(Optional.of(previous), deleted ? Optional.empty() : Optional.of(unversioned), Optional.empty());
            applyChange(deleted ? Optional.empty() : Optional.of(unversioned), Optional.of(current), 40);

            assertStoredContact(current);
        }

        @Test
        void indexShouldPreservePerIdentifierTokensAcrossUnversionedChanges() {
            ContactAutocompleteDocument first = document(PERSONAL, "carol.vcf", "First", "first@other.test");
            ContactAutocompleteDocument second = document(PERSONAL, "carol.vcf", "Second", "second@other.test");
            ContactAutocompleteDocument latest = document(PERSONAL, "carol.vcf", "Latest", "latest@other.test");
            applyChange(Optional.of(first), Optional.of(second), 41);
            applyChange(Optional.of(second), Optional.of(latest), Optional.empty());

            // Clearing the token for current identifiers must not erase the older identifier's deletion token.
            applyChange(Optional.empty(), Optional.of(first), 40);

            assertStoredContact(latest);
        }

        private void applyChange(Optional<ContactAutocompleteDocument> previous, Optional<ContactAutocompleteDocument> current, long syncToken) {
            applyChange(previous, current, Optional.of(syncToken));
        }

        private void applyChange(Optional<ContactAutocompleteDocument> previous, Optional<ContactAutocompleteDocument> current, Optional<Long> syncToken) {
            if (current.isPresent()) {
                service().index(current.get(), previous, syncToken).block();
            } else {
                service().delete(previous.orElseThrow(), syncToken).block();
            }
        }

        private void assertStoredContact(ContactAutocompleteDocument expected) {
            refresh();
            assertThat(service().get(expected.collection(), expected.contactId()).block()).isEqualTo(expected);
        }
    }

    @Test
    public void reindexShouldRebuildAClearedCollectionWithoutDeletedContacts() {
        ContactAutocompleteDocument deleted = document(PERSONAL, "deleted.vcf", "Deleted", "deleted@other.test");
        ContactAutocompleteDocument phoneOnly = new ContactAutocompleteDocument(PERSONAL, new ContactId("phone.vcf"), Optional.of("Phone"),
            Set.of(), Set.of("+84901234567"), Set.of("@carol:matrix.test"));
        ContactAutocompleteDocument empty = document(PERSONAL, "empty.vcf", "Empty");
        ContactAutocompleteDocument shared = document(SHARED, "shared.vcf", "Shared", "shared@other.test");
        index(shared);
        service().delete(deleted, Optional.of(50L)).block();
        refresh();

        service().deleteAll(PERSONAL).block();
        refresh();
        service().reindex(phoneOnly).block();
        service().reindex(empty).block();
        refresh();

        assertThat(service().list(PERSONAL).collectList().block()).containsExactlyInAnyOrder(phoneOnly, empty);
        assertThat(service().list(SHARED).collectList().block()).containsExactly(shared);
    }

    @Test
    public void reindexShouldIgnoreAndClearStoredTokens() {
        ContactAutocompleteDocument before = document(PERSONAL, "carol.vcf", "Before", "carol@other.test");
        ContactAutocompleteDocument rebuilt = document(PERSONAL, "carol.vcf", "Rebuilt", "carol@other.test");
        ContactAutocompleteDocument after = document(PERSONAL, "carol.vcf", "After", "carol@other.test");
        service().index(before, Optional.empty(), Optional.of(50L)).block();

        service().reindex(rebuilt).block();
        refresh();
        assertThat(service().get(PERSONAL, rebuilt.contactId()).block()).isEqualTo(rebuilt);

        service().index(after, Optional.of(rebuilt), Optional.of(40L)).block();
        refresh();
        assertThat(service().get(PERSONAL, after.contactId()).block()).isEqualTo(after);
    }

    @Test
    public void reindexShouldWriteAllIdentifiersAndPreserveEmailCasing() {
        ContactAutocompleteDocument expected = new ContactAutocompleteDocument(PERSONAL, new ContactId("carol.vcf"), Optional.of("Carol"),
            Optional.of("Carol"), Optional.of("Smith"), emails("Home@other.test", "work@other.test"),
            Set.of("+84901234567"), Set.of("@carol:matrix.test"));

        service().reindex(expected).block();
        refresh();

        assertThat(service().get(PERSONAL, expected.contactId()).block()).isEqualTo(expected);
    }

    protected void refresh() {
    }

    protected void index(ContactAutocompleteDocument current) {
        Optional<ContactAutocompleteDocument> previous = service().get(current.collection(), current.contactId()).blockOptional();
        service().index(current, previous, Optional.empty()).block();
        refresh();
    }

    protected Set<MailAddress> emails(String... addresses) {
        return Arrays.stream(addresses)
            .map(Throwing.function(MailAddress::new))
            .collect(ImmutableSet.toImmutableSet());
    }

    protected ContactAutocompleteDocument document(ContactCollection collection, String contactId, String displayName, String... emails) {
        return new ContactAutocompleteDocument(collection, new ContactId(contactId), Optional.ofNullable(displayName),
            emails(emails), Set.of(), Set.of());
    }

    protected void index(ContactCollection collection, String contactId, String displayName, String... emails) {
        index(document(collection, contactId, displayName, emails));
    }

    @Nested
    public class AddressBookId extends EmailAddressContactSearchEngineContract.AddressBookId {
        public AddressBookId() {
            ContactAutocompleteServiceContract.this.super();
        }
    }
}
