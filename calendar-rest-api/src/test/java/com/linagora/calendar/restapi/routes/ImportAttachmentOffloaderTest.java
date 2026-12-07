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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.apache.james.core.Username;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.linagora.calendar.api.CalendarUtil;
import com.linagora.calendar.dav.importer.EventToImport;
import com.linagora.calendar.saas.drive.api.Attachment;
import com.linagora.calendar.saas.drive.api.AttachmentUri;

import net.fortuna.ical4j.model.Component;
import net.fortuna.ical4j.model.Property;
import net.fortuna.ical4j.model.component.VEvent;
import reactor.core.publisher.Mono;

class ImportAttachmentOffloaderTest {
    private static final Username ALICE = Username.of("alice@example.org");

    private final List<Attachment> uploads = new CopyOnWriteArrayList<>();
    private final ImportAttachmentOffloader offloader = new ImportAttachmentOffloader((attachment, username) -> Mono.fromCallable(() -> {
        uploads.add(attachment);
        return new AttachmentUri(URI.create("https://drive.example.org/public?sharecode=" + uploads.size()));
    }));

    private static EventToImport eventWithAttachment(String filenameParameter) {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//test//EN
            BEGIN:VEVENT
            UID:quoted-name
            DTSTAMP:20260101T000000Z
            DTSTART:20260102T090000Z
            ATTACH;ENCODING=BASE64;VALUE=BINARY;X-FILENAME=%s:aGVsbG8=
            END:VEVENT
            END:VCALENDAR
            """.formatted(filenameParameter).replace("\n", "\r\n");
        return EventToImport.parse(ics.getBytes(StandardCharsets.UTF_8)).getFirst();
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"^'\"", "\"^'^'\"", "\"^'report.pdf^'\"", "^'report.pdf^'", "\"a^'b;c.pdf\"", "\"^^report.pdf\"", "report.pdf", "\"=\"", "\"=report.pdf\""})
    void writtenBackFilenameShouldBeTheNameOfTheUploadedFile(String filenameParameter) {
        byte[] rewritten = offloader.rewrite(eventWithAttachment(filenameParameter), ALICE).block();

        Property attach = CalendarUtil.parseIcs(rewritten).<VEvent>getComponent(Component.VEVENT).orElseThrow()
            .<Property>getProperty(Property.ATTACH).orElseThrow();
        assertSoftly(softly -> {
            softly.assertThat(uploads).hasSize(1);
            softly.assertThat(attach.getValue()).isEqualTo("https://drive.example.org/public?sharecode=1");
            softly.assertThat(attach.getParameter("X-FILENAME").orElseThrow().getValue()).isEqualTo(uploads.getFirst().fileName());
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"a^'b", "a^nb", "^'", "x^n"})
    void filenameIcal4jCannotWriteBackShouldBeRefused(String filename) {
        assertThat(ImportAttachmentOffloader.isValidFilename(filename)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"", "\"\"", "\"report.pdf\"", "a^Nb", "a^b", "^^"})
    void filenameIcal4jWritesBackShouldBeAccepted(String filename) {
        assertThat(ImportAttachmentOffloader.isValidFilename(filename)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"../x", "\"\\u0001\""})
    void invalidFilenameShouldBeRefusedBeforeAnyUpload(String filename) {
        EventToImport event = eventWithAttachment("\"" + filename + "\"");

        assertThatThrownBy(() -> offloader.rewrite(event, ALICE).block())
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(uploads).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"a/b/c", "//x", "/", "E/"})
    void fmtTypeOtherThanAMediaTypeShouldBeRefusedBeforeAnyUpload(String fmtType) {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//test//EN
            BEGIN:VEVENT
            UID:fmttype
            DTSTAMP:20260101T000000Z
            DTSTART:20260102T090000Z
            ATTACH;ENCODING=BASE64;VALUE=BINARY;FMTTYPE=%s;X-FILENAME=report.pdf:aGVsbG8=
            END:VEVENT
            END:VCALENDAR
            """.formatted(fmtType).replace("\n", "\r\n");
        EventToImport event = EventToImport.parse(ics.getBytes(StandardCharsets.UTF_8)).getFirst();

        assertThatThrownBy(() -> offloader.rewrite(event, ALICE).block())
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(uploads).isEmpty();
    }
}
