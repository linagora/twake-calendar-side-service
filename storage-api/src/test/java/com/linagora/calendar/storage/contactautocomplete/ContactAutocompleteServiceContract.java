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
import org.junit.jupiter.params.provider.CsvSource;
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
        index(PERSONAL, "carol.vcf", "Carol", "Home@other.test", "Work@other.test");
        ContactAutocompleteQuery query = new ContactAutocompleteQuery(text, Set.of(PERSONAL), 10);

        assertThat(service().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("Home@other.test");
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
            .extracting(suggestion -> suggestion.email().asString())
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
        service().index(new ContactAutocompleteDocument(PERSONAL, new ContactId("john.vcf"), Optional.of("John (personal)"),
            Optional.of("John"), Optional.of("Smith"), emails("john@other.test"), Set.of(), Set.of())).block();
        service().index(new ContactAutocompleteDocument(SHARED, new ContactId("john.vcf"), Optional.of("My boss"),
            Optional.of("John"), Optional.of("Smith"), emails("john@other.test"), Set.of(), Set.of())).block();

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
        service().index(new ContactAutocompleteDocument(PERSONAL, new ContactId("first.vcf"), Optional.of(displayName),
            Optional.of("John"), Optional.of("Smith"), emails("shared@other.test"), Set.of(), Set.of())).block();
        service().index(new ContactAutocompleteDocument(SHARED, new ContactId("second.vcf"), Optional.of(displayName),
            Optional.of("Jane"), Optional.of("Doe"), emails("shared@other.test"), Set.of(), Set.of())).block();

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("shared@", Set.of(PERSONAL, SHARED), 10);

        // Then structured names do not split the suggestion, even when displayName is absent.
        assertThat(service().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString(), suggestion -> suggestion.displayName().orElse(""))
            .containsExactly(tuple("shared@other.test", displayName));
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

    @Test
    public void autocompleteShouldSelectDisplayNameByUnicodeContactIdOrder() {
        // Equivalent suggestions: the contact ID decides which original display name is returned.
        index(PERSONAL, "😀.vcf", "ALICE", "alice@other.test");
        index(PERSONAL, "Ａ.vcf", "Alice", "alice@other.test");
        ContactAutocompleteQuery query = new ContactAutocompleteQuery("alice", Set.of(PERSONAL), 10);

        assertThat(service().autocomplete(query).collectList().block())
            .extracting(ContactAutocompleteSuggestion::displayName)
            .containsExactly(Optional.of("Alice"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "carol"})
    public void autocompleteShouldExcludeContactsWithoutEmailBeforeApplyingLimit(String text) {
        service().index(new ContactAutocompleteDocument(PERSONAL, new ContactId("phone.vcf"), Optional.of("AAA Carol"),
            Set.of(), Set.of("+84901234567"), Set.of("@carol:example.com"))).block();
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
        index(SHARED, "secret.vcf", "AAA Secret", "shared@other.test");
        index(PERSONAL, "visible.vcf", "Visible", "shared@other.test");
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
        service().index(document(PERSONAL, "carol.vcf", "After", "keep@other.test", "new@other.test")).block();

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
        service().index(first).block();
        service().index(second).block();
        ContactAutocompleteDocument replacement = document(PERSONAL, "first.vcf", "Updated Carol", "new@other.test");

        // When replacing only the first vCard.
        service().index(replacement).block();

        // Then the second vCard keeps its original email and name.
        assertThat(service().list(PERSONAL).collectList().block()).containsExactlyInAnyOrder(replacement, second);
    }

    @Test
    public void indexShouldNotAffectSameContactIdInAnotherCollection() {
        index(PERSONAL, "same.vcf", "Alice", "alice@other.test");
        index(SHARED, "same.vcf", "Bob", "bob@other.test");

        service().index(document(PERSONAL, "same.vcf", "Updated Alice", "updated@other.test")).block();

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
        service().index(first).block();
        service().index(second).block();

        // When deleting only the first vCard.
        service().delete(PERSONAL, new ContactId("first.vcf")).block();

        // Then only the second vCard remains, even though autocomplete would merge their suggestions.
        assertThat(service().list(PERSONAL).collectList().block()).containsExactly(second);
    }

    @Test
    public void deleteShouldNotAffectSameContactIdInAnotherCollection() {
        index(PERSONAL, "same.vcf", "Alice", "alice@other.test");
        index(SHARED, "same.vcf", "Bob", "bob@other.test");

        service().delete(PERSONAL, new ContactId("same.vcf")).block();

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL, SHARED), 10);
        assertThat(service().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("bob@other.test");
    }

    @Test
    public void deleteShouldNotAffectSameContactIdInAnotherDomain() {
        ContactCollection foreignCollection = new AddressBookContactCollection(new OpenPaaSId("domain-two"), PERSONAL.addressBookURL());
        index(PERSONAL, "same.vcf", "Alice", "alice@other.test");
        index(foreignCollection, "same.vcf", "Foreign", "foreign@other.test");

        service().delete(PERSONAL, new ContactId("same.vcf")).block();

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL, foreignCollection), 10);
        assertThat(service().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("foreign@other.test");
    }

    @Test
    public void deleteShouldNotAffectExistingContactsWhenContactDoesNotExist() {
        index(PERSONAL, "carol.vcf", "Carol", "carol@other.test");

        service().delete(PERSONAL, new ContactId("missing.vcf")).block();

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL), 10);
        assertThat(service().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("carol@other.test");
    }

    @Test
    public void deleteShouldBeIdempotent() {
        index(PERSONAL, "carol.vcf", "Carol", "carol@other.test");

        service().delete(PERSONAL, new ContactId("carol.vcf")).block();
        service().delete(PERSONAL, new ContactId("carol.vcf")).block();

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL), 10);
        assertThat(service().autocomplete(query).collectList().block()).isEmpty();
    }

    @Test
    public void deleteAllShouldOnlyRemoveTheRequestedCollection() {
        // Given all identifier types and a contact without identifiers in the target collection.
        ContactCollection foreignCollection = new AddressBookContactCollection(new OpenPaaSId("domain-two"), PERSONAL.addressBookURL());
        service().index(new ContactAutocompleteDocument(PERSONAL, new ContactId("same.vcf"), Optional.of("Alice"),
            emails("alice@other.test", "alice.work@other.test"), Set.of("+84901234567"), Set.of("@alice:example.com"))).block();
        service().index(new ContactAutocompleteDocument(PERSONAL, new ContactId("phone.vcf"), Optional.of("Carol"),
            Set.of(), Set.of("+33123456789"), Set.of("@carol:example.com"))).block();
        index(PERSONAL, "empty.vcf", "No identifiers");
        ContactAutocompleteDocument shared = document(SHARED, "same.vcf", "Bob", "bob@other.test");
        ContactAutocompleteDocument foreign = document(foreignCollection, "same.vcf", "Foreign", "foreign@other.test");
        service().index(shared).block();
        service().index(foreign).block();

        // When deleting the target collection.
        service().deleteAll(PERSONAL).block();

        // Then all its contacts are removed and the other collection/domain remain unchanged.
        assertThat(service().list(PERSONAL).collectList().block()).isEmpty();
        assertThat(service().list(SHARED).collectList().block()).containsExactly(shared);
        assertThat(service().list(foreignCollection).collectList().block()).containsExactly(foreign);
    }

    @Test
    public void deleteAllShouldNotAffectOtherCollectionsWhenCollectionDoesNotExist() {
        index(PERSONAL, "carol.vcf", "Carol", "carol@other.test");

        service().deleteAll(SHARED).block();

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL), 10);
        assertThat(service().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("carol@other.test");
    }

    @Test
    public void deleteAllShouldBeIdempotent() {
        index(PERSONAL, "carol.vcf", "Carol", "carol@other.test");

        service().deleteAll(PERSONAL).block();
        service().deleteAll(PERSONAL).block();

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL), 10);
        assertThat(service().autocomplete(query).collectList().block()).isEmpty();
    }

    @Test
    public void indexShouldAllowReindexingAfterDeleteAll() {
        index(PERSONAL, "carol.vcf", "Before", "old@other.test");

        service().deleteAll(PERSONAL).block();
        service().index(document(PERSONAL, "carol.vcf", "After", "new@other.test")).block();

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL), 10);
        assertThat(service().autocomplete(query).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("new@other.test");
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

    @ParameterizedTest
    @CsvSource({"Søren, soren", "Ægir, aegir", "Straße, strasse", "Œdipe, oedipe", "Łukasz, lukasz"})
    public void autocompleteShouldUseAsciiFoldingForLatinNames(String name, String text) {
        index(PERSONAL, "contact.vcf", name, "hidden@other.test");

        assertThat(service().autocomplete(new ContactAutocompleteQuery(text, Set.of(PERSONAL), 10)).collectList().block())
            .extracting(suggestion -> suggestion.email().asString())
            .containsExactly("hidden@other.test");
    }

    @ParameterizedTest
    @CsvSource({"Ελένη, ελενη", "Йорданова, иорданова"})
    public void autocompleteShouldPreserveNonLatinAccents(String name, String text) {
        index(PERSONAL, "contact.vcf", name, "hidden@other.test");

        assertThat(service().autocomplete(new ContactAutocompleteQuery(text, Set.of(PERSONAL), 10)).collectList().block())
            .isEmpty();
    }

    @Test
    public void indexShouldStoreNamesAndEmailsInComposedForm() throws Exception {
        service().index(new ContactAutocompleteDocument(PERSONAL, new ContactId("elodie.vcf"), Optional.of("E\u0301lodie Lefe\u0300vre"),
            Optional.of("E\u0301lodie"), Optional.of("Lefe\u0300vre"), emails("e\u0301lodie@other.test"), Set.of(), Set.of())).block();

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

        service().index(document(PERSONAL, "carol.vcf", "Carol")).block();

        ContactAutocompleteQuery query = new ContactAutocompleteQuery("", Set.of(PERSONAL), 10);
        assertThat(service().autocomplete(query).collectList().block()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"8490", "matrix.test"})
    public void autocompleteShouldNotMatchPhoneOrMatrixId(String text) {
        ContactAutocompleteDocument contact = new ContactAutocompleteDocument(PERSONAL, new ContactId("carol.vcf"), Optional.of("Carol"),
            emails("carol@other.test"), Set.of("+84901234567"), Set.of("@carol:matrix.test"));
        service().index(contact).block();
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
        service().index(first).block();
        service().index(second).block();

        assertThat(service().list(PERSONAL).collectList().block()).containsExactlyInAnyOrder(first, second);
    }

    @Test
    public void listShouldOnlyReturnContactsOfRequestedCollectionAndDomain() {
        ContactCollection foreign = new AddressBookContactCollection(new OpenPaaSId("domain-two"), PERSONAL.addressBookURL());
        ContactAutocompleteDocument visible = document(PERSONAL, "same.vcf", "Visible", "visible@other.test");
        service().index(visible).block();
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
        service().index(expected).block();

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
        service().index(expected).block();

        assertThat(service().get(PERSONAL, new ContactId("phone.vcf")).block()).isEqualTo(expected);
    }

    @Test
    public void indexShouldRemoveOptionalFieldsMissingFromReplacement() {
        service().index(new ContactAutocompleteDocument(PERSONAL, new ContactId("carol.vcf"), Optional.of("Before"),
            Optional.of("Old"), Optional.of("Name"),
            emails("old@other.test"),
            Set.of("+84901234567"), Set.of("@carol:example.com"))).block();
        ContactAutocompleteDocument expected = document(PERSONAL, "carol.vcf", null, "new@other.test");

        service().index(expected).block();

        assertThat(service().get(PERSONAL, new ContactId("carol.vcf")).block()).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"carol@other.test", "CAROL@OTHER.TEST"})
    public void findByEmailShouldMatchExactAddressIgnoringCase(String address) throws Exception {
        ContactAutocompleteDocument expected = new ContactAutocompleteDocument(PERSONAL, new ContactId("carol.vcf"), Optional.of("C. Smith (work)"),
            Optional.of("Carol"), Optional.of("Smith"),
            emails("Carol@other.test", "work@other.test"),
            Set.of("+84901234567", "+33123456789"), Set.of("@carol:example.com", "@carol:work.example"));
        service().index(expected).block();

        assertThat(service().findByEmail(PERSONAL, new MailAddress(address)).collectList().block()).containsExactly(expected);
    }

    @Test
    public void findByEmailShouldExcludeOtherIdentifierTypes() throws Exception {
        service().index(new ContactAutocompleteDocument(PERSONAL, new ContactId("matrix.vcf"), Optional.of("Carol"),
            Set.of(), Set.of(), Set.of("carol@other.test"))).block();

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
        service().index(first).block();
        service().index(second).block();

        assertThat(service().findByEmail(PERSONAL, new MailAddress("shared@other.test")).collectList().block())
            .containsExactlyInAnyOrder(first, second);
    }

    @Test
    public void findByEmailShouldOnlyReturnContactsFromRequestedCollectionAndDomain() throws Exception {
        ContactCollection foreign = new AddressBookContactCollection(new OpenPaaSId("domain-two"), PERSONAL.addressBookURL());
        ContactAutocompleteDocument visible = document(PERSONAL, "same.vcf", "Visible", "shared@other.test");
        service().index(visible).block();
        index(SHARED, "same.vcf", "Shared", "shared@other.test");
        index(foreign, "same.vcf", "Foreign", "shared@other.test");

        assertThat(service().findByEmail(PERSONAL, new MailAddress("shared@other.test")).collectList().block()).containsExactly(visible);
    }

    @Test
    public void findByEmailShouldNotReturnRemovedAddressAfterUpdate() throws Exception {
        index(PERSONAL, "carol.vcf", "Carol", "old@other.test");

        service().index(document(PERSONAL, "carol.vcf", "Carol", "new@other.test")).block();

        assertThat(service().findByEmail(PERSONAL, new MailAddress("old@other.test")).collectList().block()).isEmpty();
    }

    @Test
    public void autocompleteShouldReturnIndependentNameFields() throws Exception {
        ContactAutocompleteDocument document = new ContactAutocompleteDocument(PERSONAL, new ContactId("carol.vcf"),
            Optional.of("C. Smith (work)"), Optional.of("Carol"), Optional.of("Smith"),
            emails("carol@other.test"), Set.of(), Set.of());
        service().index(document).block();
        ContactAutocompleteQuery query = new ContactAutocompleteQuery("smith", Set.of(PERSONAL), 10);

        assertThat(service().autocomplete(query).collectList().block())
            .containsExactly(new ContactAutocompleteSuggestion(new MailAddress("carol@other.test"),
                document.displayName(), document.firstname(), document.surname()));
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
        service().index(document(collection, contactId, displayName, emails)).block();
    }

    @Nested
    public class AddressBookId extends EmailAddressContactSearchEngineContract.AddressBookId {
        public AddressBookId() {
            ContactAutocompleteServiceContract.this.super();
        }
    }
}
