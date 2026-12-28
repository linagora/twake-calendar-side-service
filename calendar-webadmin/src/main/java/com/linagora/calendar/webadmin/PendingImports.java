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
package com.linagora.calendar.webadmin;

import static com.linagora.calendar.webadmin.WebAdminRouteUtils.invalidBody;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.ToIntFunction;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import org.apache.james.task.Task;
import org.apache.james.task.TaskId;
import org.apache.james.task.TaskManager;
import org.apache.james.task.TaskNotFoundException;
import org.apache.james.webadmin.utils.ErrorResponder;
import org.eclipse.jetty.http.HttpStatus;

import com.google.common.base.Stopwatch;
import com.linagora.calendar.dav.importer.ContactToImport;
import com.linagora.calendar.dav.importer.EventToImport;
import com.linagora.calendar.webadmin.task.ImportPayload;

import spark.HaltException;
import spark.Request;

/**
 * Bounds the memory the imports of WebAdmin take: tasks run one at a time, from a queue that has no bound of its own.
 */
@Singleton
public class PendingImports {

    /**
     * The place of an import, taken before its body is read. Closing it gives the place back unless a task was submitted, which
     * keeps it until it leaves the task manager.
     */
    public class Place implements AutoCloseable {
        private boolean released = false;

        public ImportPayload<EventToImport> readEvents(Request request) {
            // The occurrences of a series share a single calendar object
            return read(request, EventToImport::parse, event -> event.vEvents().size(), "event");
        }

        public ImportPayload<ContactToImport> readContacts(Request request) {
            return read(request, ContactToImport::parse, contact -> 1, "contact");
        }

        public TaskId submit(Task task) {
            synchronized (PendingImports.this) {
                TaskId taskId = taskManager.submit(task);
                submitted.add(taskId);
                close();
                return taskId;
            }
        }

        @Override
        public void close() {
            synchronized (PendingImports.this) {
                if (!released) {
                    released = true;
                    reading--;
                }
            }
        }
    }

    private record ParsedSize(int objects, int items) {
    }

    private static final Duration READ_TIMEOUT = Duration.ofMinutes(2);
    private static final int BUFFER_SIZE = 64 * 1024;

    private final TaskManager taskManager;
    private final WebAdminImportConfiguration configuration;
    private final Duration readTimeout;
    private final Object parsing = new Object();
    private final Set<TaskId> submitted = new HashSet<>();
    private int reading = 0;

    @Inject
    public PendingImports(TaskManager taskManager, WebAdminImportConfiguration configuration) {
        this(taskManager, configuration, READ_TIMEOUT);
    }

    PendingImports(TaskManager taskManager, WebAdminImportConfiguration configuration, Duration readTimeout) {
        this.taskManager = taskManager;
        this.configuration = configuration;
        this.readTimeout = readTimeout;
    }

    public synchronized Place take() {
        // A task cancelled while it waits never runs, so that only the task manager knows when it is over
        submitted.removeIf(this::isOver);
        if (submitted.size() + reading >= configuration.maxPending()) {
            throw refusal(HttpStatus.TOO_MANY_REQUESTS_429, ErrorResponder.ErrorType.WRONG_STATE,
                "Too many imports are waiting or running, retry once some are over");
        }
        reading++;
        return new Place();
    }

    private boolean isOver(TaskId taskId) {
        try {
            return taskManager.getExecutionDetails(taskId).getStatus().isFinished();
        } catch (TaskNotFoundException e) {
            return true;
        }
    }

    private <T> ImportPayload<T> read(Request request, Function<byte[], List<T>> parser, ToIntFunction<T> itemCount, String itemName) {
        byte[] body = readBody(request);
        ParsedSize size = parsedSize(body, parser, itemCount);
        if (size.objects() == 0) {
            throw refusal(HttpStatus.BAD_REQUEST_400, ErrorResponder.ErrorType.INVALID_ARGUMENT,
                "Invalid request body: no %s to import".formatted(itemName));
        }
        if (size.items() > configuration.maxItems()) {
            throw refusal(HttpStatus.BAD_REQUEST_400, ErrorResponder.ErrorType.INVALID_ARGUMENT,
                "Invalid request body: %d %ss to import, beyond the maximum of %d".formatted(size.items(), itemName, configuration.maxItems()));
        }
        return new ImportPayload<>(body, parser, size.objects());
    }

    private byte[] readBody(Request request) {
        if (request.raw().getContentLengthLong() > configuration.maxSize()) {
            throw tooLarge();
        }
        byte[] body;
        try {
            body = readAtMostMaxSize(request.raw().getInputStream());
        } catch (IOException e) {
            throw invalidBody(e);
        }
        if (body.length > 0) {
            return body;
        }
        // A request logger read it already, unlike SensitiveRequestLogger, and Spark kept it
        byte[] alreadyRead = request.bodyAsBytes();
        if (alreadyRead.length > configuration.maxSize()) {
            throw tooLarge();
        }
        return alreadyRead;
    }

    /**
     * A chunked body has no declared length. As it holds a place, a body sent too slowly is given up.
     */
    private byte[] readAtMostMaxSize(InputStream stream) throws IOException {
        Stopwatch stopwatch = Stopwatch.createStarted();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        byte[] buffer = new byte[BUFFER_SIZE];
        for (int read = stream.read(buffer); read >= 0; read = stream.read(buffer)) {
            body.write(buffer, 0, read);
            if (body.size() > configuration.maxSize()) {
                discardTheRest(stream, buffer, stopwatch);
                throw tooLarge();
            }
            if (!withinReadTimeout(stopwatch)) {
                throw refusal(HttpStatus.REQUEST_TIMEOUT_408, ErrorResponder.ErrorType.INVALID_ARGUMENT,
                    "Request body not received within %d seconds".formatted(readTimeout.toSeconds()));
            }
        }
        return body.toByteArray();
    }

    /**
     * Jetty resets a connection whose body is left unread, which can drop the answer before the client reads it. The place bounds
     * the requests doing so, and the read timeout their duration.
     */
    private void discardTheRest(InputStream stream, byte[] buffer, Stopwatch stopwatch) {
        try {
            boolean more = true;
            while (more && withinReadTimeout(stopwatch)) {
                more = stream.read(buffer) >= 0;
            }
        } catch (IOException e) {
            // The client is gone: there is no one left to answer
        }
    }

    private boolean withinReadTimeout(Stopwatch stopwatch) {
        return stopwatch.elapsed().compareTo(readTimeout) <= 0;
    }

    /**
     * Refuses an invalid document right away. One at a time, as what is parsed takes many times the size of the document.
     */
    private <T> ParsedSize parsedSize(byte[] body, Function<byte[], List<T>> parser, ToIntFunction<T> itemCount) {
        synchronized (parsing) {
            try {
                List<T> objects = parser.apply(body);
                return new ParsedSize(objects.size(), objects.stream().mapToInt(itemCount).sum());
            } catch (Exception e) {
                throw invalidBody(e);
            }
        }
    }

    private HaltException tooLarge() {
        return refusal(HttpStatus.PAYLOAD_TOO_LARGE_413, ErrorResponder.ErrorType.INVALID_ARGUMENT,
            "Request body must not exceed %d bytes".formatted(configuration.maxSize()));
    }

    private static HaltException refusal(int statusCode, ErrorResponder.ErrorType type, String message) {
        return ErrorResponder.builder()
            .statusCode(statusCode)
            .type(type)
            .message(message)
            .haltError();
    }
}
