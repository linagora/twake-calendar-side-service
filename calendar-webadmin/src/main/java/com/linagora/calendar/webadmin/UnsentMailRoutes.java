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

import static org.apache.james.webadmin.Constants.SEPARATOR;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import jakarta.inject.Inject;
import jakarta.mail.internet.AddressException;

import org.apache.james.core.MailAddress;
import org.apache.james.task.TaskManager;
import org.apache.james.util.DurationParser;
import org.apache.james.webadmin.Routes;
import org.apache.james.webadmin.tasks.TaskFromRequestRegistry;
import org.apache.james.webadmin.tasks.TaskRegistrationKey;
import org.apache.james.webadmin.utils.ErrorResponder;
import org.apache.james.webadmin.utils.JsonTransformer;
import org.apache.james.webadmin.utils.Responses;
import org.eclipse.jetty.http.HttpStatus;

import com.google.common.base.Preconditions;
import com.linagora.calendar.storage.unsent.UnsentMailRepository;
import com.linagora.calendar.storage.unsent.UnsentMailRepository.SendingTrial;
import com.linagora.calendar.storage.unsent.UnsentMailRepository.UnsentMail;
import com.linagora.calendar.storage.unsent.UnsentMailRepository.UnsentMailId;
import com.linagora.calendar.storage.unsent.UnsentMailRepository.UnsentMailQuery;
import com.linagora.calendar.webadmin.service.UnsentMailDeletionService;
import com.linagora.calendar.webadmin.service.UnsentMailResendService;
import com.linagora.calendar.webadmin.task.UnsentMailDeletionTask;
import com.linagora.calendar.webadmin.task.UnsentMailPurgeTask;
import com.linagora.calendar.webadmin.task.UnsentMailResendTask;

import spark.Request;
import spark.Response;
import spark.Route;
import spark.Service;

public class UnsentMailRoutes implements Routes {
    public static final String BASE_PATH = "/unsentMails";
    public static final TaskRegistrationKey RESEND = TaskRegistrationKey.of("resend");
    public static final TaskRegistrationKey DELETE = TaskRegistrationKey.of("delete");
    public static final TaskRegistrationKey PURGE = TaskRegistrationKey.of("purge");
    public static final Duration DEFAULT_PURGE_RETENTION = Duration.ofDays(30);

    private static final String UNSENT_MAIL_ID_PARAM = ":unsentMailId";
    private static final String UNSENT_MAIL_PATH = BASE_PATH + SEPARATOR + UNSENT_MAIL_ID_PARAM;
    private static final String ACTION_PARAMETER = "action";
    private static final String SENDER_PARAMETER = "sender";
    private static final String RECIPIENT_PARAMETER = "recipient";
    private static final String LIMIT_PARAMETER = "limit";
    private static final String OLDER_THAN_PARAMETER = "olderThan";
    private static final List<String> FILTER_PARAMETERS = List.of(SENDER_PARAMETER, RECIPIENT_PARAMETER, LIMIT_PARAMETER);
    private static final List<String> DELETE_ALL_REFUSED_PARAMETERS = List.of(SENDER_PARAMETER, RECIPIENT_PARAMETER, LIMIT_PARAMETER, OLDER_THAN_PARAMETER);
    // Keeps the cutoff far within the range of a java.util.Date
    private static final Duration MAX_PURGE_RETENTION = Duration.ofDays(36500);

    public record UnsentMailIdResponse(String id) {
        static UnsentMailIdResponse from(UnsentMailId id) {
            return new UnsentMailIdResponse(id.value());
        }
    }

    public record SendingTrialResponse(Instant date, String errorMessage) {
        static SendingTrialResponse from(SendingTrial trial) {
            return new SendingTrialResponse(trial.date(), trial.errorMessage());
        }
    }

    public record UnsentMailResponse(String id,
                                     String mailFrom,
                                     List<String> rcptTo,
                                     String body,
                                     Instant createdAt,
                                     List<SendingTrialResponse> sendingTrials) {
        static UnsentMailResponse from(UnsentMail unsentMail) {
            return new UnsentMailResponse(unsentMail.id().value(),
                unsentMail.mailFrom().map(MailAddress::asString).orElse(null),
                unsentMail.rcptTo().stream().map(MailAddress::asString).toList(),
                new String(unsentMail.mimeMessage(), StandardCharsets.UTF_8),
                unsentMail.createdAt(),
                unsentMail.sendingTrials().stream().map(SendingTrialResponse::from).toList());
        }
    }

    private final UnsentMailRepository repository;
    private final UnsentMailResendService resendService;
    private final UnsentMailDeletionService deletionService;
    private final TaskManager taskManager;
    private final JsonTransformer jsonTransformer;
    private final Clock clock;

    @Inject
    public UnsentMailRoutes(UnsentMailRepository repository,
                            UnsentMailResendService resendService,
                            UnsentMailDeletionService deletionService,
                            TaskManager taskManager,
                            JsonTransformer jsonTransformer,
                            Clock clock) {
        this.repository = repository;
        this.resendService = resendService;
        this.deletionService = deletionService;
        this.taskManager = taskManager;
        this.jsonTransformer = jsonTransformer;
        this.clock = clock;
    }

    @Override
    public String getBasePath() {
        return BASE_PATH;
    }

    @Override
    public void define(Service service) {
        service.get(BASE_PATH, this::list, jsonTransformer);
        service.get(UNSENT_MAIL_PATH, this::get, jsonTransformer);
        service.delete(UNSENT_MAIL_PATH, this::delete);
        service.delete(BASE_PATH, this::deleteAll);
        service.post(BASE_PATH, allMailsTaskRoute(), jsonTransformer);
        service.post(UNSENT_MAIL_PATH, resendOneRoute(), jsonTransformer);
    }

    private List<UnsentMailIdResponse> list(Request request, Response response) {
        List<UnsentMailIdResponse> ids = repository.list(extractQuery(request))
            .map(UnsentMailIdResponse::from)
            .collectList()
            .block();

        response.status(HttpStatus.OK_200);
        return ids;
    }

    private UnsentMailResponse get(Request request, Response response) {
        return UnsentMailResponse.from(readExisting(extractUnsentMailId(request)));
    }

    private UnsentMail readExisting(UnsentMailId id) {
        return repository.read(id)
            .blockOptional()
            .orElseThrow(() -> ErrorResponder.builder()
                .statusCode(HttpStatus.NOT_FOUND_404)
                .type(ErrorResponder.ErrorType.NOT_FOUND)
                .message("Unsent mail '%s' does not exist".formatted(id.value()))
                .haltError());
    }

    private UnsentMailId extractUnsentMailId(Request request) {
        return new UnsentMailId(request.params(UNSENT_MAIL_ID_PARAM));
    }

    private Object delete(Request request, Response response) {
        repository.delete(extractUnsentMailId(request)).block();
        return Responses.returnNoContent(response);
    }

    private Object deleteAll(Request request, Response response) {
        rejectFilterParameters(request);
        repository.deleteAll().block();
        return Responses.returnNoContent(response);
    }

    private void rejectFilterParameters(Request request) {
        rejectParameters(request, DELETE_ALL_REFUSED_PARAMETERS, parameterName -> ("'DELETE %s' deletes every unsent mail and does not support the query parameter '%s'. "
            + "Use 'POST %s?action=delete' to delete a selection of unsent mails").formatted(BASE_PATH, parameterName, BASE_PATH));
    }

    private void rejectParameters(Request request, List<String> refusedParameters, Function<String, String> message) {
        refusedParameters.stream()
            .filter(parameterName -> request.queryParams(parameterName) != null)
            .findFirst()
            .ifPresent(parameterName -> {
                throw ErrorResponder.builder()
                    .statusCode(HttpStatus.BAD_REQUEST_400)
                    .type(ErrorResponder.ErrorType.INVALID_ARGUMENT)
                    .message(message.apply(parameterName))
                    .haltError();
            });
    }

    private Route allMailsTaskRoute() {
        return TaskFromRequestRegistry.builder()
            .parameterName(ACTION_PARAMETER)
            .register(RESEND, request -> new UnsentMailResendTask(resendService, extractQuery(request)))
            .register(DELETE, request -> new UnsentMailDeletionTask(deletionService, extractQuery(request)))
            .register(PURGE, this::purgeTask)
            .buildAsRoute(taskManager);
    }

    private UnsentMailPurgeTask purgeTask(Request request) {
        rejectParameters(request, FILTER_PARAMETERS, parameterName -> ("'POST %s?action=purge' deletes the unsent mails older than '%s' "
            + "and does not support the query parameter '%s'. Use 'POST %s?action=delete' to delete a selection of unsent mails")
            .formatted(BASE_PATH, OLDER_THAN_PARAMETER, parameterName, BASE_PATH));
        // MongoDB stores dates to the millisecond: a truncated cutoff gives the same result on every backend
        return new UnsentMailPurgeTask(deletionService,
            clock.instant().minus(extractOlderThan(request)).truncatedTo(ChronoUnit.MILLIS));
    }

    private Duration extractOlderThan(Request request) {
        return Optional.ofNullable(request.queryParams(OLDER_THAN_PARAMETER))
            .map(value -> {
                try {
                    Duration olderThan = DurationParser.parse(value, ChronoUnit.DAYS);
                    Preconditions.checkArgument(olderThan.isPositive(), "Query parameter '%s' must be strictly positive", OLDER_THAN_PARAMETER);
                    Preconditions.checkArgument(olderThan.compareTo(MAX_PURGE_RETENTION) <= 0, "Query parameter '%s' must not exceed %s days",
                        OLDER_THAN_PARAMETER, MAX_PURGE_RETENTION.toDays());
                    return olderThan;
                } catch (IllegalArgumentException | ArithmeticException e) {
                    throw ErrorResponder.builder()
                        .statusCode(HttpStatus.BAD_REQUEST_400)
                        .type(ErrorResponder.ErrorType.INVALID_ARGUMENT)
                        .message("Invalid value supplied for query parameter '%s', expecting a strictly positive duration of at most %d days, e.g. '30d'"
                            .formatted(OLDER_THAN_PARAMETER, MAX_PURGE_RETENTION.toDays()))
                        .cause(e)
                        .haltError();
                }
            })
            .orElse(DEFAULT_PURGE_RETENTION);
    }

    private Route resendOneRoute() {
        return TaskFromRequestRegistry.builder()
            .parameterName(ACTION_PARAMETER)
            .register(RESEND, request -> new UnsentMailResendTask(resendService,
                readExisting(extractUnsentMailId(request)).id()))
            .buildAsRoute(taskManager);
    }

    private UnsentMailQuery extractQuery(Request request) {
        rejectParameters(request, List.of(OLDER_THAN_PARAMETER), parameterName ->
            "The query parameter '%s' is only supported by 'POST %s?action=purge'".formatted(parameterName, BASE_PATH));
        return UnsentMailQuery.builder()
            .sender(extractMailAddress(request, SENDER_PARAMETER))
            .recipient(extractMailAddress(request, RECIPIENT_PARAMETER))
            .limit(extractLimit(request))
            .build();
    }

    private Optional<MailAddress> extractMailAddress(Request request, String parameterName) {
        return Optional.ofNullable(request.queryParams(parameterName))
            .map(value -> {
                try {
                    return new MailAddress(value);
                } catch (AddressException e) {
                    throw ErrorResponder.builder()
                        .statusCode(HttpStatus.BAD_REQUEST_400)
                        .type(ErrorResponder.ErrorType.INVALID_ARGUMENT)
                        .message("Invalid mail address supplied for query parameter '%s'".formatted(parameterName))
                        .cause(e)
                        .haltError();
                }
            });
    }

    private Optional<Integer> extractLimit(Request request) {
        return Optional.ofNullable(request.queryParams(LIMIT_PARAMETER))
            .map(value -> {
                try {
                    int limit = Integer.parseInt(value);
                    Preconditions.checkArgument(limit > 0, "Query parameter '%s' must be strictly positive", LIMIT_PARAMETER);
                    return limit;
                } catch (IllegalArgumentException e) {
                    throw ErrorResponder.builder()
                        .statusCode(HttpStatus.BAD_REQUEST_400)
                        .type(ErrorResponder.ErrorType.INVALID_ARGUMENT)
                        .message("Invalid value supplied for query parameter '%s', expecting a strictly positive integer".formatted(LIMIT_PARAMETER))
                        .cause(e)
                        .haltError();
                }
            });
    }
}
