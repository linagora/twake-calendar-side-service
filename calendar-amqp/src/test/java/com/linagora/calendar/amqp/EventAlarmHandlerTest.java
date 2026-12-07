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

package com.linagora.calendar.amqp;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.linagora.calendar.dav.CalDavClient;
import com.linagora.calendar.smtp.EventEmailFilter;
import com.linagora.calendar.storage.AlarmEventDAO;
import com.linagora.calendar.storage.AlarmEventFactory;
import com.linagora.calendar.storage.OpenPaaSUserDAO;
import com.linagora.calendar.storage.configuration.resolver.SettingsBasedResolver;
import com.linagora.calendar.storage.event.AlarmInstantFactory;

class EventAlarmHandlerTest {
    private static final String VTODO_WITH_UID = """
        ["vcalendar", [["version", {}, "text", "2.0"]],
          [["vtodo",
            [["last-modified", {}, "date-time", "2026-12-04T08:57:16Z"],
             ["dtstamp", {}, "date-time", "2026-12-04T08:57:16Z"],
             ["uid", {}, "text", "9b20b7cb-0549-49c7-9ea9-24abf6f39f96"],
             ["status", {}, "text", "COMPLETED"],
             ["percent-complete", {}, "integer", 100]],
            []]]]
        """;
    private static final String EVENT_PATH = "/calendars/6853a4ad8b9a1f0062e1c5a4/6853a4ad8b9a1f0062e1c5a4/9b20b7cb.ics";

    private OpenPaaSUserDAO openPaaSUserDAO;
    private AlarmEventDAO alarmEventDAO;
    private CalDavClient calDavClient;
    private EventAlarmHandler testee;

    @BeforeEach
    void setUp() {
        openPaaSUserDAO = mock(OpenPaaSUserDAO.class);
        alarmEventDAO = mock(AlarmEventDAO.class);
        calDavClient = mock(CalDavClient.class);
        testee = new EventAlarmHandler(mock(AlarmInstantFactory.class), alarmEventDAO, calDavClient, openPaaSUserDAO,
            mock(SettingsBasedResolver.class), mock(AlarmEventFactory.class), mock(EventEmailFilter.class));
    }

    @Test
    void handleCreateOrUpdateShouldIgnoreAVTodo() throws Exception {
        CalendarAlarmMessageDTO vtodoMessage = vtodoMessage();

        assertThatCode(() -> testee.handleCreateOrUpdate(vtodoMessage).block())
            .doesNotThrowAnyException();

        verifyNoInteractions(openPaaSUserDAO, alarmEventDAO, calDavClient);
    }

    @Test
    void handleDeleteShouldIgnoreAVTodo() throws Exception {
        CalendarAlarmMessageDTO vtodoMessage = vtodoMessage();

        assertThatCode(() -> testee.handleDelete(vtodoMessage).block())
            .doesNotThrowAnyException();

        verifyNoInteractions(openPaaSUserDAO, alarmEventDAO, calDavClient);
    }

    private static CalendarAlarmMessageDTO vtodoMessage() throws Exception {
        JsonNode vtodo = new ObjectMapper().readTree(VTODO_WITH_UID);
        return new CalendarAlarmMessageDTO(EVENT_PATH, vtodo, Optional.empty(), false);
    }
}
