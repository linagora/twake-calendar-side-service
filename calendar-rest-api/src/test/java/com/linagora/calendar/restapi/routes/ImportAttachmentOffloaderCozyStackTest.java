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

package com.linagora.calendar.restapi.routes;

import static com.linagora.calendar.saas.drive.DockerCozyStackExtension.ALICE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.linagora.calendar.dav.importer.EventToImport;
import com.linagora.calendar.saas.drive.DockerCozyStackExtension;

import net.fortuna.ical4j.model.Parameter;
import net.fortuna.ical4j.model.Property;
import net.fortuna.ical4j.model.property.Attach;

class ImportAttachmentOffloaderCozyStackTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final byte[] CONTENT = new byte[] {0, 1, 2, 10, 13, 127, (byte) 128, (byte) 255};

    @RegisterExtension
    static DockerCozyStackExtension cozyStack = new DockerCozyStackExtension();

    private ImportAttachmentOffloader offloader;

    @BeforeEach
    void setUp() {
        offloader = new ImportAttachmentOffloader(cozyStack.attachmentStore());
    }

    @Test
    void shouldReplaceEmbeddedAttachmentWithAWorkingReadOnlyPublicLink() throws Exception {
        // Given an event with an embedded binary file and a Unicode filename
        EventToImport event = event(binary("résumé +%.bin", CONTENT));

        // When Calendar offloads the embedded attachments to Drive
        byte[] rewritten = offloader.rewrite(event, ALICE).block(TIMEOUT);

        // Then the serialized event contains URI attachments
        EventToImport stored = EventToImport.parse(rewritten).getFirst();
        Attach attachment = stored.vEvents().getFirst().getProperties(Property.ATTACH).stream()
            .map(Attach.class::cast).findFirst().orElseThrow();
        assertThat(attachment.getUri().toString()).startsWith("https://alice-drive.cozy.localhost/public?sharecode=");
        assertThat(attachment.getParameter(Parameter.ENCODING)).isEmpty();
        assertThat(attachment.getBinary()).isNull();
        assertThat(new String(rewritten, StandardCharsets.UTF_8)).doesNotContain("VALUE=BINARY", "ENCODING=BASE64");

        // And the public link exposes the exact file with read-only access
        var file = cozyStack.readSharedFile(attachment.getUri());
        assertThat(file.name()).isEqualTo("résumé +%.bin");
        assertThat(file.contentType()).isEqualTo("application/octet-stream");
        assertThat(file.content()).containsExactly(CONTENT);
        assertThat(file.verbs()).containsExactly("GET");
        assertThat(cozyStack.deleteSharedFile(attachment.getUri(), file.id())).isIn(401, 403);
    }

    @Test
    void shouldOffloadMultipleFilesAndKeepExistingUriAttachments() throws Exception {
        // Given two embedded files (including an empty file) and an existing URI
        String existing = "https://example.org/existing.pdf";
        EventToImport event = event(binary("first.bin", CONTENT) + binary("empty.bin", new byte[0]) + "ATTACH:" + existing + "\r\n");

        // When Calendar offloads the embedded attachments to Drive
        byte[] rewritten = offloader.rewrite(event, ALICE).block(TIMEOUT);

        // Then the serialized event contains URI attachments
        var attachments = EventToImport.parse(rewritten).getFirst().vEvents().getFirst().<Attach>getProperties(Property.ATTACH);
        assertThat(attachments).hasSize(3);
        assertThat(attachments).extracting(Attach::getUri).contains(URI.create(existing));
        var uploaded = attachments.stream().filter(attachment -> !attachment.getUri().toString().equals(existing)).toList();
        var first = cozyStack.readSharedFile(uploaded.get(0).getUri());
        var empty = cozyStack.readSharedFile(uploaded.get(1).getUri());
        assertThat(first.name()).isEqualTo("first.bin");
        assertThat(first.content()).containsExactly(CONTENT);
        assertThat(empty.name()).isEqualTo("empty.bin");
        assertThat(empty.content()).isEmpty();
    }

    @Test
    void shouldKeepBothFilesWhenTheirNamesConflict() throws Exception {
        // Given a file already uploaded under the requested name
        String name = "report.bin";
        byte[] other = "second upload".getBytes(StandardCharsets.UTF_8);
        URI first = offload(name, CONTENT);

        // When another event offloads a different file with the same name
        URI second = offload(name, other);

        // Then both public links still resolve to their respective contents
        var originalFile = cozyStack.readSharedFile(first);
        var renamedFile = cozyStack.readSharedFile(second);
        assertThat(originalFile.name()).isEqualTo(name);
        assertThat(originalFile.content()).containsExactly(CONTENT);
        assertThat(renamedFile.name()).isNotEqualTo(name).endsWith(".bin");
        assertThat(renamedFile.content()).containsExactly(other);
        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void shouldRejectInvalidMetadataBeforeChangingTheCalendar() {
        // Given an embedded attachment with an invalid filename
        EventToImport event = event(binary("../invalid.bin", CONTENT));
        byte[] original = event.ics();

        // When Calendar attempts to offload it
        Throwable error = catchThrowable(() -> offloader.rewrite(event, ALICE).block(TIMEOUT));

        // Then validation fails and the calendar remains unchanged
        assertThat(error).isInstanceOf(IllegalArgumentException.class);
        assertThat(event.ics()).isEqualTo(original);
    }

    private URI offload(String name, byte[] bytes) {
        EventToImport event = event(binary(name, bytes));
        offloader.rewrite(event, ALICE).block(TIMEOUT);
        return event.vEvents().getFirst().<Attach>getProperties(Property.ATTACH).getFirst().getUri();
    }

    private static EventToImport event(String attachments) {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//Calendar//Cozy test//EN
            BEGIN:VEVENT
            UID:%s
            DTSTAMP:20260101T000000Z
            DTSTART:20260102T090000Z
            %sEND:VEVENT
            END:VCALENDAR
            """.formatted(UUID.randomUUID(), attachments.replace("\r\n", "\n"))
            .replace("\n", "\r\n");
        return EventToImport.parse(ics.getBytes(StandardCharsets.UTF_8)).getFirst();
    }

    private static String binary(String name, byte[] content) {
        return "ATTACH;VALUE=BINARY;ENCODING=BASE64;FMTTYPE=application/octet-stream;X-FILENAME=\"" + name + "\":"
            + Base64.getEncoder().encodeToString(content) + "\r\n";
    }
}
