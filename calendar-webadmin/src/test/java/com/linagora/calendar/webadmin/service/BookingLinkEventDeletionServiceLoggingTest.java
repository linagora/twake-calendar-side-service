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

package com.linagora.calendar.webadmin.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.apache.james.core.Username;
import org.apache.james.task.Task;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import com.linagora.calendar.dav.CalDavClient;
import com.linagora.calendar.dav.model.CalendarQuery;
import com.linagora.calendar.storage.CalendarURL;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.booking.BookingLinkPublicId;
import com.linagora.calendar.webadmin.service.BookingLinkEventDeletionService.Context;
import com.linagora.calendar.webadmin.service.BookingLinkEventDeletionService.DeletionRequest;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import reactor.core.publisher.Mono;

class BookingLinkEventDeletionServiceLoggingTest {

    private static final Username USERNAME = Username.of("bob@linagora.com");
    private static final CalendarURL CALENDAR_URL = CalendarURL.from(new OpenPaaSId("659387b9d486dc0046aeff21"));
    private static final BookingLinkPublicId PUBLIC_ID = new BookingLinkPublicId(UUID.fromString("1b4e28ba-2fa1-11d2-883f-0016d3cca427"));

    private CalDavClient calDavClient;
    private BookingLinkEventDeletionService testee;
    private Logger logger;
    private ListAppender<ILoggingEvent> appender;
    private Level previousLevel;

    @BeforeEach
    void setUp() {
        calDavClient = mock(CalDavClient.class);
        testee = new BookingLinkEventDeletionService(calDavClient);

        logger = (Logger) LoggerFactory.getLogger(BookingLinkEventDeletionService.class);
        previousLevel = logger.getLevel();
        logger.setLevel(Level.INFO);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
        logger.setLevel(previousLevel);
        appender.stop();
    }

    @Test
    void deleteEventsShouldNotLogThePublicId() {
        when(calDavClient.calendarQueryReportXml(eq(USERNAME), eq(CALENDAR_URL), any(CalendarQuery.class)))
            .thenReturn(Mono.empty());

        Task.Result result = testee.deleteEvents(deletionRequest(), new Context()).block();

        assertThat(result).isEqualTo(Task.Result.COMPLETED);
        assertThat(loggedMessages())
            .isNotEmpty()
            .noneMatch(message -> message.contains(PUBLIC_ID.value().toString()));
    }

    @Test
    void deleteEventsShouldNotLogThePublicIdOnFailure() {
        when(calDavClient.calendarQueryReportXml(eq(USERNAME), eq(CALENDAR_URL), any(CalendarQuery.class)))
            .thenReturn(Mono.error(new RuntimeException("CalDAV is down")));

        Task.Result result = testee.deleteEvents(deletionRequest(), new Context()).block();

        assertThat(result).isEqualTo(Task.Result.PARTIAL);
        assertThat(loggedMessages())
            .anyMatch(message -> message.startsWith("Failed to delete events"))
            .noneMatch(message -> message.contains(PUBLIC_ID.value().toString()));
    }

    @Test
    void deleteEventsShouldLogTheOwnerAndTheCalendar() {
        when(calDavClient.calendarQueryReportXml(eq(USERNAME), eq(CALENDAR_URL), any(CalendarQuery.class)))
            .thenReturn(Mono.empty());

        testee.deleteEvents(deletionRequest(), new Context()).block();

        assertThat(loggedMessages())
            .anyMatch(message -> message.contains(USERNAME.asString())
                && message.contains(CALENDAR_URL.asUri().toString()));
    }

    private DeletionRequest deletionRequest() {
        return new DeletionRequest(USERNAME, CALENDAR_URL, PUBLIC_ID, Optional.of(Instant.parse("2026-01-09T00:00:00Z")));
    }

    private List<String> loggedMessages() {
        return appender.list.stream()
            .map(ILoggingEvent::getFormattedMessage)
            .toList();
    }
}
