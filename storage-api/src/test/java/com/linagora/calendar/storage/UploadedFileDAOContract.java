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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Durations.ONE_HUNDRED_MILLISECONDS;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.apache.james.core.Username;
import org.awaitility.Awaitility;
import org.awaitility.core.ConditionFactory;
import org.junit.jupiter.api.Test;

import com.linagora.calendar.storage.UploadQuota.TooManyUploadsException;
import com.linagora.calendar.storage.UploadedFileDAO.UploadedFileSize;
import com.linagora.calendar.storage.model.Upload;
import com.linagora.calendar.storage.model.UploadedFile;
import com.linagora.calendar.storage.model.UploadedMimeType;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

public interface UploadedFileDAOContract {

    Username USER_1 = Username.of("user1");
    Username USER_2 = Username.of("user2");
    String FILE_NAME = "file";
    byte[] DATA = "data".getBytes();
    byte[] DATA_2 = "data2".getBytes();

    ConditionFactory CALMLY_AWAIT = Awaitility
        .with().pollInterval(ONE_HUNDRED_MILLISECONDS)
        .and().pollDelay(ONE_HUNDRED_MILLISECONDS)
        .await();

    UploadedFileDAO testee();

    @Test
    default void getFileShouldWork() {
        Instant created = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        Upload upload = new Upload(FILE_NAME, UploadedMimeType.TEXT_CALENDAR, created, (long) DATA.length, DATA);
        OpenPaaSId id = testee().saveFile(USER_1, upload).block();

        UploadedFile actual = testee().getFile(USER_1, id).block();
        assertThat(actual).isEqualTo(UploadedFile.fromUpload(USER_1, id, upload));
    }

    @Test
    default void getFileShouldReturnEmptyWhenFileDoesNotExist() {
        assertThat(testee().getFile(USER_1, new OpenPaaSId("659387b9d486dc0046aeff21")).blockOptional()).isEmpty();
    }

    @Test
    default void deleteFileShouldWork() {
        Instant created = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        Upload upload = new Upload(FILE_NAME, UploadedMimeType.TEXT_CALENDAR, created, (long) DATA.length, DATA);
        OpenPaaSId id = testee().saveFile(USER_1, upload).block();

        testee().deleteFile(USER_1, id).block();

        assertThat(testee().getFile(USER_1, id).blockOptional()).isEmpty();
    }

    @Test
    default void startImportShouldReturnTheFileOnce() {
        Upload upload = upload();
        OpenPaaSId id = testee().saveFile(USER_1, upload).block();

        assertThat(testee().startImport(USER_2, id).blockOptional()).isEmpty();
        assertThat(testee().startImport(USER_1, id).block()).isEqualTo(UploadedFile.fromUpload(USER_1, id, upload));
        assertThat(testee().startImport(USER_1, id).blockOptional()).isEmpty();
    }

    @Test
    default void startImportShouldReturnTheFileToOneOfConcurrentCalls() {
        OpenPaaSId id = testee().saveFile(USER_1, upload()).block();

        List<UploadedFile> started = Flux.range(0, 50)
            .flatMap(i -> testee().startImport(USER_1, id).subscribeOn(Schedulers.boundedElastic()), 50)
            .collectList().block();

        assertThat(started).hasSize(1);
    }

    @Test
    default void giveUpImportShouldMakeTheFileAvailableAgain() {
        OpenPaaSId id = testee().saveFile(USER_1, upload()).block();
        testee().startImport(USER_1, id).block();

        testee().giveUpImport(USER_2, id).block();
        assertThat(testee().startImport(USER_1, id).blockOptional()).isEmpty();

        testee().giveUpImport(USER_1, id).block();
        assertThat(testee().startImport(USER_1, id).blockOptional()).isPresent();
    }

    @Test
    default void deletePendingFileShouldKeepAFileBeingImported() {
        OpenPaaSId pending = testee().saveFile(USER_1, upload()).block();
        OpenPaaSId importing = testee().saveFile(USER_1, upload()).block();
        testee().startImport(USER_1, importing).block();

        assertThat(testee().deletePendingFile(USER_2, pending).block()).isFalse();
        assertThat(testee().deletePendingFile(USER_1, pending).block()).isTrue();
        assertThat(testee().deletePendingFile(USER_1, pending).block()).isFalse();
        assertThat(testee().deletePendingFile(USER_1, importing).block()).isFalse();
        assertThat(testee().listFileSizes(USER_1).collectList().block())
            .containsExactly(new UploadedFileSize(importing, DATA.length, true));
    }

    @Test
    default void deleteFileShouldDeleteAFileBeingImported() {
        OpenPaaSId id = testee().saveFile(USER_1, upload()).block();
        testee().startImport(USER_1, id).block();

        testee().deleteFile(USER_1, id).block();

        assertThat(testee().listFileSizes(USER_1).collectList().block()).isEmpty();
    }

    @Test
    default void uploadQuotaShouldHoldUnderConcurrentUploadsAndImports() {
        // Two quotas, as two nodes sharing the database
        List<UploadQuota> nodes = List.of(quota(5), quota(5));

        List<OpenPaaSId> started = Flux.range(0, 200)
            .flatMap(i -> nodes.get(i % 2).saveFile(USER_1, upload())
                .onErrorResume(TooManyUploadsException.class, e -> Mono.empty())
                .flatMap(id -> testee().startImport(USER_1, id))
                .map(UploadedFile::id)
                .subscribeOn(Schedulers.boundedElastic()), 50)
            .collectList().block();

        // No import ends here: more than 5 of them would mean that as many could run at once
        assertThat(started).hasSizeBetween(1, 5);
        assertThat(testee().listFileSizes(USER_1).collectList().block()).hasSizeLessThanOrEqualTo(5);
    }

    @Test
    default void uploadQuotaShouldDeleteTheOldestPendingFile() {
        UploadQuota quota = quota(3);
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        OpenPaaSId importing = quota.saveFile(USER_1, upload(now.minusSeconds(4))).block();
        testee().startImport(USER_1, importing).block();
        quota.saveFile(USER_1, upload(now.minusSeconds(3))).block();
        OpenPaaSId recent = quota.saveFile(USER_1, upload(now.minusSeconds(2))).block();

        OpenPaaSId last = quota.saveFile(USER_1, upload(now)).block();

        assertThat(testee().listFileSizes(USER_1).map(UploadedFileSize::id).collectList().block())
            .containsExactly(importing, recent, last);
    }

    @Test
    default void uploadQuotaShouldRefuseAFileWhenImportsLeaveNoRoom() {
        UploadQuota quota = quota(2);
        OpenPaaSId first = quota.saveFile(USER_1, upload()).block();
        OpenPaaSId second = quota.saveFile(USER_1, upload()).block();
        testee().startImport(USER_1, first).block();
        testee().startImport(USER_1, second).block();

        assertThatThrownBy(() -> quota.saveFile(USER_1, upload()).block()).isInstanceOf(TooManyUploadsException.class);
        assertThat(testee().listFileSizes(USER_1).collectList().block()).hasSize(2);

        testee().deleteFile(USER_1, first).block();
        assertThat(quota.saveFile(USER_1, upload()).block()).isNotNull();
    }

    @Test
    default void uploadQuotaShouldKeepTheOtherFilesWhenDeletingThemIsNotEnough() {
        UploadQuota quota = new UploadQuota(testee(), new FileUploadConfiguration(FileUploadConfiguration.DEFAULT_EXPIRATION, 10L));
        OpenPaaSId importing = quota.saveFile(USER_1, upload(8)).block();
        testee().startImport(USER_1, importing).block();
        OpenPaaSId pending = quota.saveFile(USER_1, upload(1)).block();

        assertThatThrownBy(() -> quota.saveFile(USER_1, upload(3)).block()).isInstanceOf(TooManyUploadsException.class);

        assertThat(testee().listFileSizes(USER_1).map(UploadedFileSize::id).collectList().block())
            .containsExactlyInAnyOrder(importing, pending);
    }

    private UploadQuota quota(int maxFiles) {
        return new UploadQuota(testee(), new FileUploadConfiguration(FileUploadConfiguration.DEFAULT_EXPIRATION, FileUploadConfiguration.DEFAULT_USER_TOTAL_LIMIT, maxFiles));
    }

    private static Upload upload() {
        return upload(Instant.now().truncatedTo(ChronoUnit.MILLIS));
    }

    private static Upload upload(Instant created) {
        return new Upload(FILE_NAME, UploadedMimeType.TEXT_CALENDAR, created, (long) DATA.length, DATA);
    }

    private static Upload upload(int size) {
        return new Upload(FILE_NAME, UploadedMimeType.TEXT_CALENDAR, Instant.now().truncatedTo(ChronoUnit.MILLIS), (long) size, new byte[size]);
    }

    @Test
    default void listFilesShouldReturnOnlyFilesOfGivenUser() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        Upload upload1 = new Upload("file1", UploadedMimeType.TEXT_CALENDAR, now, (long) DATA.length, DATA);
        Upload upload2 = new Upload("file2", UploadedMimeType.TEXT_CALENDAR, now, (long) DATA_2.length, DATA_2);
        Upload upload3 = new Upload("file3", UploadedMimeType.TEXT_CALENDAR, now, (long) DATA_2.length, DATA_2);

        OpenPaaSId id1 = testee().saveFile(USER_1, upload1).block();
        OpenPaaSId id2 = testee().saveFile(USER_2, upload2).block();
        OpenPaaSId id3 = testee().saveFile(USER_1, upload3).block();

        List<UploadedFile> files = testee().listFiles(USER_1).collectList().block();
        assertThat(files).containsExactlyInAnyOrder(
            UploadedFile.fromUpload(USER_1, id1, upload1),
            UploadedFile.fromUpload(USER_1, id3, upload3)
        );
    }

    @Test
    default void listFileSizesShouldReturnTheFilesOfTheUserInTheOrderTheyWereCreated() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        OpenPaaSId id1 = testee().saveFile(USER_1, new Upload("file1", UploadedMimeType.TEXT_CALENDAR, now, (long) DATA.length, DATA)).block();
        testee().saveFile(USER_2, new Upload("file2", UploadedMimeType.TEXT_CALENDAR, now, (long) DATA.length, DATA)).block();
        OpenPaaSId id3 = testee().saveFile(USER_1, new Upload("file3", UploadedMimeType.TEXT_CALENDAR, now.minusSeconds(10), (long) DATA_2.length, DATA_2)).block();

        assertThat(testee().listFileSizes(USER_1).collectList().block())
            .containsExactly(new UploadedFileSize(id3, DATA_2.length, false), new UploadedFileSize(id1, DATA.length, false));
    }

    @Test
    default void listFilesShouldReturnEmptyWhenNoFiles() {
        List<UploadedFile> files = testee().listFiles(USER_1).collectList().block();
        assertThat(files).isEmpty();
    }

    @Test
    default void user1CannotReadUploadOfUser2() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        Upload upload = new Upload(FILE_NAME, UploadedMimeType.TEXT_CALENDAR, now, (long) DATA.length, DATA);
        OpenPaaSId id = testee().saveFile(USER_2, upload).block();

        assertThat(testee().getFile(USER_1, id).blockOptional()).isEmpty();
    }

    @Test
    default void user1ICannotDeleteUploadOfUser2() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        Upload upload = new Upload(FILE_NAME, UploadedMimeType.TEXT_CALENDAR, now, (long) DATA.length, DATA);
        OpenPaaSId id = testee().saveFile(USER_2, upload).block();

        testee().deleteFile(USER_1, id).block();

        assertThat(testee().getFile(USER_2, id).blockOptional()).isPresent();
    }

    @Test
    default void deleteShouldBeIdempotent() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        Upload upload = new Upload(FILE_NAME, UploadedMimeType.TEXT_CALENDAR, now, (long) DATA.length, DATA);
        OpenPaaSId id = testee().saveFile(USER_1, upload).block();

        testee().deleteFile(USER_1, id).block();
        testee().deleteFile(USER_1, id).block(); // second delete should not throw

        assertThat(testee().getFile(USER_1, id).blockOptional()).isEmpty();
    }

    @Test
    default void deletedFilesShouldNotBeListed() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        Upload upload = new Upload("file1", UploadedMimeType.TEXT_CALENDAR, now, (long) DATA.length, DATA);
        OpenPaaSId id = testee().saveFile(USER_1, upload).block();

        testee().deleteFile(USER_1, id).block();

        List<UploadedFile> files = testee().listFiles(USER_1).collectList().block();
        assertThat(files).doesNotContain(UploadedFile.fromUpload(USER_1, id, upload));
    }

    @Test
    default void uploadSameFileTwiceShouldGenerateDifferentIds() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        Upload upload = new Upload(FILE_NAME, UploadedMimeType.TEXT_CALENDAR, now, (long) DATA.length, DATA);

        OpenPaaSId id1 = testee().saveFile(USER_1, upload).block();
        OpenPaaSId id2 = testee().saveFile(USER_1, upload).block();

        assertThat(id1).isNotEqualTo(id2);
    }

    @Test
    default void expiredFilesCannotBeGet() {
        Instant instant = Instant.now().truncatedTo(ChronoUnit.MILLIS).minus(FileUploadConfiguration.DEFAULT_EXPIRATION.plus(Duration.ofMinutes(1)));
        Upload upload = new Upload(FILE_NAME, UploadedMimeType.TEXT_CALENDAR, instant, (long) DATA.length, DATA);

        OpenPaaSId id = testee().saveFile(USER_1, upload).block();

        CALMLY_AWAIT
            .atMost(Duration.ofSeconds(10))
            .untilAsserted(() ->
                assertThat(testee().getFile(USER_1, id).blockOptional()).isEmpty());
    }

    @Test
    default void expiredFilesCannotBeListed() {
        Instant instant = Instant.now().truncatedTo(ChronoUnit.MILLIS).minus(FileUploadConfiguration.DEFAULT_EXPIRATION.plus(Duration.ofMinutes(1)));
        Upload expiredUpload = new Upload("expired", UploadedMimeType.TEXT_CALENDAR, instant, (long) DATA.length, DATA);
        Upload validUpload = new Upload("valid", UploadedMimeType.TEXT_CALENDAR, Instant.now().truncatedTo(ChronoUnit.MILLIS), (long) DATA.length, DATA);

        OpenPaaSId expiredId = testee().saveFile(USER_1, expiredUpload).block();
        OpenPaaSId validId = testee().saveFile(USER_1, validUpload).block();

        CALMLY_AWAIT
            .atMost(Duration.ofSeconds(10))
            .untilAsserted(() ->
                assertThat(testee().listFiles(USER_1).collectList().block()).containsExactly(UploadedFile.fromUpload(USER_1, validId, validUpload)));
    }

    @Test
    default void deleteFilesShouldDeleteEveryFileOfTheUser() {
        Instant created = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        Upload upload = new Upload(FILE_NAME, UploadedMimeType.TEXT_CALENDAR, created, (long) DATA.length, DATA);
        testee().saveFile(USER_1, upload).block();
        testee().saveFile(USER_1, upload).block();

        testee().deleteFiles(USER_1).block();

        assertThat(testee().listFiles(USER_1).collectList().block()).isEmpty();
    }

    @Test
    default void deleteFilesShouldNotDeleteTheFilesOfOtherUsers() {
        Instant created = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        Upload upload = new Upload(FILE_NAME, UploadedMimeType.TEXT_CALENDAR, created, (long) DATA.length, DATA);
        testee().saveFile(USER_1, upload).block();
        OpenPaaSId otherId = testee().saveFile(USER_2, upload).block();

        testee().deleteFiles(USER_1).block();

        assertThat(testee().listFiles(USER_2).collectList().block())
            .containsExactly(UploadedFile.fromUpload(USER_2, otherId, upload));
    }
}
