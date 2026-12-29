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

package com.linagora.calendar.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;

import org.apache.james.util.concurrency.ConcurrentTestRunner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import com.linagora.calendar.storage.model.TeamAddressBook;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public interface TeamAddressBookRepositoryContract {
    OpenPaaSId DOMAIN_ID = new OpenPaaSId("659387b9d486dc0046aeff96");
    OpenPaaSId OTHER_DOMAIN_ID = new OpenPaaSId("659387b9d486dc0046aeff97");
    OpenPaaSId MISSING_ID = new OpenPaaSId("659387b9d486dc0046aeff98");
    String DISPLAY_NAME = "Sales Team";

    TeamAddressBookRepository testee();

    @Test
    default void addressBookURLShouldUseTheIdForHomeAndBook() {
        TeamAddressBook book = new TeamAddressBook(MISSING_ID, DOMAIN_ID, DISPLAY_NAME);

        assertThat(book.addressBookURL())
            .isEqualTo(new AddressBookURL(book.id(), book.id().value()));
    }

    @Test
    default void modelShouldRejectNullIds() {
        assertThatThrownBy(() -> new TeamAddressBook(null, DOMAIN_ID, DISPLAY_NAME))
            .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new TeamAddressBook(MISSING_ID, null, DISPLAY_NAME))
            .isInstanceOf(NullPointerException.class);
    }

    @Test
    default void modelShouldRejectBlankIds() {
        assertThatThrownBy(() -> new TeamAddressBook(new OpenPaaSId(" "), DOMAIN_ID, DISPLAY_NAME))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TeamAddressBook(MISSING_ID, new OpenPaaSId(" "), DISPLAY_NAME))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t", " \t"})
    default void modelShouldRejectBlankDisplayNames(String displayName) {
        assertThatThrownBy(() -> new TeamAddressBook(MISSING_ID, DOMAIN_ID, displayName))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    default void createShouldGenerateAnIdAndStoreTheTeamAddressBook() {
        TeamAddressBook book = testee().create(DOMAIN_ID, DISPLAY_NAME).block();

        assertThat(book.id().value())
            .isNotBlank();
        assertThat(book.domainId())
            .isEqualTo(DOMAIN_ID);
        assertThat(book.displayName())
            .isEqualTo(DISPLAY_NAME);
        assertThat(testee().retrieve(book.id()).block())
            .isEqualTo(book);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t", " \t"})
    default void createShouldRejectBlankDisplayNamesWithoutStoringABook(String displayName) {
        TeamAddressBook existingBook = testee().create(DOMAIN_ID, DISPLAY_NAME).block();

        assertThatThrownBy(() -> testee().create(DOMAIN_ID, displayName).block())
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(testee().listByDomain(DOMAIN_ID).collectList().block())
            .containsExactly(existingBook);
    }

    @Test
    default void concurrentCreationsWithTheSameNameShouldGenerateDistinctIds() throws Exception {
        ConcurrentTestRunner.builder()
            .reactorOperation((threadNumber, step) -> testee().create(DOMAIN_ID, DISPLAY_NAME).then())
            .threadCount(10)
            .operationCount(1)
            .runSuccessfullyWithin(Duration.ofMinutes(1));

        assertThat(testee().listByDomain(DOMAIN_ID).collectList().block())
            .extracting(TeamAddressBook::id)
            .hasSize(10)
            .doesNotHaveDuplicates();
    }

    @Test
    default void retrieveShouldReturnEmptyWhenMissing() {
        assertThat(testee().retrieve(MISSING_ID).blockOptional())
            .isEmpty();
    }

    @Test
    default void listByDomainShouldIsolateDomains() {
        TeamAddressBook book = testee().create(DOMAIN_ID, DISPLAY_NAME).block();
        TeamAddressBook otherBook = testee().create(DOMAIN_ID, DISPLAY_NAME).block();
        TeamAddressBook externalBook = testee().create(OTHER_DOMAIN_ID, DISPLAY_NAME).block();

        assertThat(testee().listByDomain(DOMAIN_ID).collectList().block())
            .containsExactlyInAnyOrder(book, otherBook);
        assertThat(testee().listByDomain(OTHER_DOMAIN_ID).collectList().block())
            .containsExactly(externalBook);
    }

    @Test
    default void listByDomainShouldReturnEmptyWhenNoBookMatches() {
        testee().create(OTHER_DOMAIN_ID, DISPLAY_NAME).block();

        assertThat(testee().listByDomain(DOMAIN_ID).collectList().block())
            .isEmpty();
    }

    @Test
    default void updateDisplayNameShouldChangeOnlyTheNameAndStoreIt() {
        TeamAddressBook book = testee().create(DOMAIN_ID, DISPLAY_NAME).block();
        TeamAddressBook otherBook = testee().create(DOMAIN_ID, DISPLAY_NAME).block();
        TeamAddressBook externalBook = testee().create(OTHER_DOMAIN_ID, DISPLAY_NAME).block();
        TeamAddressBook expected = new TeamAddressBook(book.id(), DOMAIN_ID, "Global Sales");

        assertThat(testee().updateDisplayName(book.id(), expected.displayName()).block())
            .isEqualTo(expected);
        assertThat(testee().retrieve(book.id()).block())
            .isEqualTo(expected);
        assertThat(testee().retrieve(otherBook.id()).block())
            .isEqualTo(otherBook);
        assertThat(testee().retrieve(externalBook.id()).block())
            .isEqualTo(externalBook);
    }

    @Test
    default void updateDisplayNameShouldFailWhenMissing() {
        assertThatThrownBy(() -> testee().updateDisplayName(MISSING_ID, "Global Sales").block())
            .isInstanceOfSatisfying(TeamAddressBookNotFoundException.class,
                exception -> assertThat(exception.id()).isEqualTo(MISSING_ID));
        assertThat(testee().retrieve(MISSING_ID).blockOptional())
            .isEmpty();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t", " \t"})
    default void updateDisplayNameShouldRejectBlankWithoutChangingStoredBook(String displayName) {
        TeamAddressBook book = testee().create(DOMAIN_ID, DISPLAY_NAME).block();

        assertThatThrownBy(() -> testee().updateDisplayName(book.id(), displayName).block())
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(testee().retrieve(book.id()).block())
            .isEqualTo(book);
    }

    @Test
    default void updateDisplayNameShouldAllowAnUnchangedName() {
        TeamAddressBook book = testee().create(DOMAIN_ID, DISPLAY_NAME).block();

        assertThat(testee().updateDisplayName(book.id(), DISPLAY_NAME).block())
            .isEqualTo(book);
        assertThat(testee().retrieve(book.id()).block())
            .isEqualTo(book);
    }

    @Test
    default void updateDisplayNameShouldAllowAnotherBookWithTheSameName() {
        TeamAddressBook book = testee().create(DOMAIN_ID, DISPLAY_NAME).block();
        TeamAddressBook otherBook = testee().create(DOMAIN_ID, "Support Team").block();
        TeamAddressBook expected = new TeamAddressBook(otherBook.id(), DOMAIN_ID, DISPLAY_NAME);

        assertThat(testee().updateDisplayName(otherBook.id(), DISPLAY_NAME).block())
            .isEqualTo(expected);
        assertThat(testee().listByDomain(DOMAIN_ID).collectList().block())
            .containsExactlyInAnyOrder(book, expected);
    }

    @Test
    default void deleteShouldKeepMetadataForCleanupButHideTheBookFromDomainLists() {
        TeamAddressBook book = testee().create(DOMAIN_ID, DISPLAY_NAME).block();
        TeamAddressBook otherBook = testee().create(DOMAIN_ID, DISPLAY_NAME).block();
        TeamAddressBook externalBook = testee().create(OTHER_DOMAIN_ID, DISPLAY_NAME).block();

        testee().delete(book.id()).block();

        TeamAddressBook deleted = testee().retrieve(book.id()).block();
        assertThat(deleted.deleted()).isTrue();
        assertThat(deleted.deletedAt()).isNotNull();
        assertThat(deleted.id()).isEqualTo(book.id());
        assertThat(deleted.domainId()).isEqualTo(book.domainId());
        assertThat(deleted.displayName()).isEqualTo(book.displayName());
        assertThat(testee().listByDomain(DOMAIN_ID).collectList().block())
            .containsExactly(otherBook);
        assertThat(testee().listByDomain(OTHER_DOMAIN_ID).collectList().block())
            .containsExactly(externalBook);
    }

    @Test
    default void deleteShouldBeIdempotentAndIgnoreMissingIds() {
        TeamAddressBook book = testee().create(DOMAIN_ID, DISPLAY_NAME).block();

        testee().delete(book.id()).block();
        Instant deletedAt = testee().retrieve(book.id()).block().deletedAt();
        assertThatCode(() -> testee().delete(book.id()).block())
            .doesNotThrowAnyException();
        assertThatCode(() -> testee().delete(MISSING_ID).block())
            .doesNotThrowAnyException();
        assertThat(testee().retrieve(book.id()).block().deletedAt()).isEqualTo(deletedAt);
    }

    @Test
    default void deleteShouldKeepOnlyTheSpecifiedTombstone() {
        TeamAddressBook book = testee().create(DOMAIN_ID, DISPLAY_NAME).block();
        TeamAddressBook otherBook = testee().create(DOMAIN_ID, DISPLAY_NAME).block();
        TeamAddressBook externalBook = testee().create(OTHER_DOMAIN_ID, DISPLAY_NAME).block();

        testee().delete(book.id()).block();

        assertThat(testee().retrieve(book.id()).block().deleted()).isTrue();
        assertThat(testee().listByDomain(DOMAIN_ID).collectList().block())
            .containsExactly(otherBook);
        assertThat(testee().listByDomain(OTHER_DOMAIN_ID).collectList().block())
            .containsExactly(externalBook);
    }

    @Test
    default void deleteShouldIgnoreMissingIdsWithoutRemovingOtherBooks() {
        TeamAddressBook book = testee().create(DOMAIN_ID, DISPLAY_NAME).block();
        TeamAddressBook externalBook = testee().create(OTHER_DOMAIN_ID, DISPLAY_NAME).block();

        assertThatCode(() -> testee().delete(MISSING_ID).block())
            .doesNotThrowAnyException();
        assertThat(testee().listByDomain(DOMAIN_ID).collectList().block())
            .containsExactly(book);
        assertThat(testee().listByDomain(OTHER_DOMAIN_ID).collectList().block())
            .containsExactly(externalBook);
    }

    @Test
    default void deleteShouldBeIdempotentAndKeepTheTombstone() {
        TeamAddressBook book = testee().create(DOMAIN_ID, DISPLAY_NAME).block();
        testee().delete(book.id()).block();

        assertThatCode(() -> testee().delete(book.id()).block())
            .doesNotThrowAnyException();
        assertThat(testee().retrieve(book.id()).block().deleted()).isTrue();
    }

    @Test
    default void createShouldBeLazy() {
        Mono<TeamAddressBook> create = testee().create(DOMAIN_ID, DISPLAY_NAME);

        assertThat(testee().listByDomain(DOMAIN_ID).collectList().block())
            .isEmpty();

        TeamAddressBook book = create.block();

        assertThat(testee().listByDomain(DOMAIN_ID).collectList().block())
            .containsExactly(book);
    }

    @Test
    default void createShouldRepeatTheInsertOnEachSubscription() {
        Mono<TeamAddressBook> create = testee().create(DOMAIN_ID, DISPLAY_NAME);

        TeamAddressBook first = create.block();
        TeamAddressBook second = create.block();

        assertThat(first.id())
            .isNotEqualTo(second.id());
        assertThat(testee().listByDomain(DOMAIN_ID).collectList().block())
            .containsExactlyInAnyOrder(first, second);
    }

    @Test
    default void retrieveShouldReadAtEachSubscription() {
        TeamAddressBook book = testee().create(DOMAIN_ID, DISPLAY_NAME).block();
        Mono<TeamAddressBook> retrieve = testee().retrieve(book.id());

        assertThat(retrieve.block())
            .isEqualTo(book);

        testee().updateDisplayName(book.id(), "Updated").block();

        assertThat(retrieve.block())
            .isEqualTo(new TeamAddressBook(book.id(), DOMAIN_ID, "Updated"));

        testee().delete(book.id()).block();

        assertThat(retrieve.block().deleted()).isTrue();
    }

    @Test
    default void listByDomainShouldReadAtEachSubscription() {
        Flux<TeamAddressBook> list = testee().listByDomain(DOMAIN_ID);

        assertThat(list.collectList().block())
            .isEmpty();

        TeamAddressBook book = testee().create(DOMAIN_ID, DISPLAY_NAME).block();

        assertThat(list.collectList().block())
            .containsExactly(book);

        testee().updateDisplayName(book.id(), "Updated").block();

        assertThat(list.collectList().block())
            .containsExactly(new TeamAddressBook(book.id(), DOMAIN_ID, "Updated"));

        testee().delete(book.id()).block();

        assertThat(list.collectList().block())
            .isEmpty();
    }

    @Test
    default void updateDisplayNameShouldBeLazy() {
        TeamAddressBook book = testee().create(DOMAIN_ID, DISPLAY_NAME).block();
        Mono<TeamAddressBook> update = testee().updateDisplayName(book.id(), "Updated");
        TeamAddressBook expected = new TeamAddressBook(book.id(), DOMAIN_ID, "Updated");

        assertThat(testee().retrieve(book.id()).block())
            .isEqualTo(book);

        assertThat(update.block())
            .isEqualTo(expected);
        assertThat(testee().retrieve(book.id()).block())
            .isEqualTo(expected);
    }

    @Test
    default void updateDisplayNameShouldRunAtEachSubscription() {
        TeamAddressBook book = testee().create(DOMAIN_ID, DISPLAY_NAME).block();
        Mono<TeamAddressBook> update = testee().updateDisplayName(book.id(), "Updated");
        TeamAddressBook expected = new TeamAddressBook(book.id(), DOMAIN_ID, "Updated");
        update.block();
        testee().updateDisplayName(book.id(), "Another name").block();

        assertThat(update.block())
            .isEqualTo(expected);
        assertThat(testee().retrieve(book.id()).block())
            .isEqualTo(expected);
    }

    @Test
    default void updateDisplayNameShouldFailWhenBookWasDeletedBetweenSubscriptions() {
        TeamAddressBook book = testee().create(DOMAIN_ID, DISPLAY_NAME).block();
        Mono<TeamAddressBook> update = testee().updateDisplayName(book.id(), "Updated");
        update.block();
        testee().delete(book.id()).block();

        assertThatThrownBy(update::block)
            .isInstanceOfSatisfying(TeamAddressBookNotFoundException.class,
                exception -> assertThat(exception.id()).isEqualTo(book.id()));
    }

    @Test
    default void deleteShouldBeLazy() {
        TeamAddressBook book = testee().create(DOMAIN_ID, DISPLAY_NAME).block();
        Mono<Void> delete = testee().delete(book.id());

        assertThat(testee().retrieve(book.id()).block())
            .isEqualTo(book);

        delete.block();

        assertThat(testee().retrieve(book.id()).block().deleted()).isTrue();
    }
}
