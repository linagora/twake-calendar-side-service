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
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.apache.james.core.Username;
import org.apache.james.task.TaskId;
import org.apache.james.webadmin.Constants;
import org.apache.james.webadmin.routes.TasksRoutes;
import org.apache.james.webadmin.utils.ErrorResponder;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.google.common.base.Preconditions;
import com.google.common.base.Strings;
import com.linagora.calendar.dav.DavClientException;
import com.linagora.calendar.dav.DavResponseException;
import com.linagora.calendar.storage.MailtoUri;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.OpenPaaSUserDAO;

import io.netty.handler.codec.http.QueryStringDecoder;
import spark.HaltException;
import spark.Request;
import spark.Response;

final class WebAdminRouteUtils {
    private static final Logger LOGGER = LoggerFactory.getLogger(WebAdminRouteUtils.class);
    private static final String DAV_SERVER_ERROR_MESSAGE = "Error while calling the DAV server";
    private static final String DAV_REFUSAL_MESSAGE = "The DAV server refused the request";
    private static final String USERNAME_PARAM = ":username";
    private static final String TASK_ID_FIELD = "taskId";
    private static final String ACTION_PARAMETER = "action";
    private static final boolean HAS_PATH = true;
    private static final int MAX_QUERY_PARAMETERS = 1024;
    private static final boolean SEMICOLON_IS_NORMAL_CHAR = true;
    static final String NOT_A_JSON_OBJECT_MESSAGE = "Request body must be a JSON object";

    /**
     * The action exactly as it was sent, in the query string alone: webadmin-proxy authorizes a request from this value, so that
     * any other reading of it - another case, a space, the parameters of a form body - would let a refused action through.
     *
     * <p>Repeated actions are joined, which makes no valid action.
     */
    static String action(Request request) {
        return String.join(", ", new QueryStringDecoder(Strings.nullToEmpty(request.queryString()), StandardCharsets.UTF_8, !HAS_PATH,
                MAX_QUERY_PARAMETERS, SEMICOLON_IS_NORMAL_CHAR)
            .parameters()
            .getOrDefault(ACTION_PARAMETER, List.of()));
    }

    static OpenPaaSUser retrieveUser(Request request, OpenPaaSUserDAO userDAO) {
        String rawUsername = request.params(USERNAME_PARAM);
        try {
            Username username = Username.of(rawUsername);
            return userDAO.retrieve(username)
                .blockOptional()
                .orElseThrow(() -> ErrorResponder.builder()
                    .statusCode(HttpStatus.NOT_FOUND_404)
                    .type(ErrorResponder.ErrorType.NOT_FOUND)
                    .message("User does not exist")
                    .haltError());
        } catch (IllegalArgumentException e) {
            throw ErrorResponder.builder()
                .statusCode(HttpStatus.BAD_REQUEST_400)
                .type(ErrorResponder.ErrorType.INVALID_ARGUMENT)
                .message("Invalid username: %s", rawUsername)
                .cause(e)
                .haltError();
        }
    }

    /**
     * Sabre silently ignores a sharee resolving to no principal. Sharees of other domains, as well as invalid addresses,
     * are left to Sabre, which rejects them with a meaningful error.
     */
    static void validateShareesExist(OpenPaaSUserDAO userDAO, OpenPaaSUser owner, Stream<String> shareeDavHrefs) {
        shareeDavHrefs
            .flatMap(davHref -> parseUsername(davHref).stream())
            .filter(sharee -> sharee.getDomainPart().equals(owner.username().getDomainPart()))
            .filter(sharee -> userDAO.retrieve(sharee).blockOptional().isEmpty())
            .findFirst()
            .ifPresent(sharee -> {
                throw ErrorResponder.builder()
                    .statusCode(HttpStatus.BAD_REQUEST_400)
                    .type(ErrorResponder.ErrorType.INVALID_ARGUMENT)
                    .message("Sharee not found: %s", sharee.asString())
                    .haltError();
            });
    }

    private static Optional<Username> parseUsername(String davHref) {
        try {
            return Optional.of(Username.of(MailtoUri.stripMailtoPrefix(davHref)));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /**
     * Control characters can not be written in the XML sent to the DAV server, which refuses them.
     */
    static void checkNoControlCharacter(String field, String value) {
        Preconditions.checkArgument(value.chars().noneMatch(Character::isISOControl), "Field '%s' must not contain control characters", field);
    }

    static <T> T wrapDavErrors(Supplier<T> supplier) {
        try {
            return supplier.get();
        } catch (DavClientException e) {
            throw davError(e);
        }
    }

    static HaltException davError(DavClientException e) {
        if (e instanceof DavResponseException davResponseException) {
            return davResponseError(davResponseException);
        }
        return ErrorResponder.builder()
            .statusCode(HttpStatus.INTERNAL_SERVER_ERROR_500)
            .type(ErrorResponder.ErrorType.SERVER_ERROR)
            .message(DAV_SERVER_ERROR_MESSAGE)
            .cause(e)
            .haltError();
    }

    private static HaltException davResponseError(DavResponseException e) {
        return davRefusalType(e.statusCode())
            .map(type -> davRefusal(e, type))
            .orElseGet(() -> unexpectedDavResponse(e));
    }

    private static Optional<ErrorResponder.ErrorType> davRefusalType(int davStatusCode) {
        return switch (davStatusCode) {
            case HttpStatus.BAD_REQUEST_400 -> Optional.of(ErrorResponder.ErrorType.INVALID_ARGUMENT);
            case HttpStatus.NOT_FOUND_404 -> Optional.of(ErrorResponder.ErrorType.NOT_FOUND);
            case HttpStatus.FORBIDDEN_403, HttpStatus.CONFLICT_409 -> Optional.of(ErrorResponder.ErrorType.WRONG_STATE);
            default -> Optional.empty();
        };
    }

    private static HaltException davRefusal(DavResponseException e, ErrorResponder.ErrorType type) {
        LOGGER.info("DAV server refused the request: {}", e.getMessage());
        return ErrorResponder.builder()
            .statusCode(e.statusCode())
            .type(type)
            .message(e.davMessage().orElse(DAV_REFUSAL_MESSAGE))
            .haltError();
    }

    private static HaltException unexpectedDavResponse(DavResponseException e) {
        LOGGER.error(DAV_SERVER_ERROR_MESSAGE, e);
        return ErrorResponder.builder()
            .statusCode(HttpStatus.INTERNAL_SERVER_ERROR_500)
            .type(ErrorResponder.ErrorType.SERVER_ERROR)
            .message(DAV_SERVER_ERROR_MESSAGE)
            .cause(new DavClientException(e.summary()))
            .haltError();
    }

    static HaltException invalidBody(Exception e) {
        String detail = Optional.ofNullable(ExceptionUtils.getRootCause(e))
            .map(Throwable::getMessage)
            .orElse(e.getMessage());
        return ErrorResponder.builder()
            .statusCode(HttpStatus.BAD_REQUEST_400)
            .type(ErrorResponder.ErrorType.INVALID_ARGUMENT)
            .message("Invalid request body: %s".formatted(detail))
            .cause(e)
            .haltError();
    }

    private static HaltException notAJsonObject() {
        return ErrorResponder.builder()
            .statusCode(HttpStatus.BAD_REQUEST_400)
            .type(ErrorResponder.ErrorType.INVALID_ARGUMENT)
            .message(NOT_A_JSON_OBJECT_MESSAGE)
            .haltError();
    }

    /**
     * Jackson reads the JSON literal {@code null} as a {@code null} DTO, without error: refuse it as a request body.
     * James' {@code JsonExtractor} already refuses it on its own.
     */
    private static <T> T requireBody(T body) {
        return Optional.ofNullable(body)
            .orElseThrow(WebAdminRouteUtils::notAJsonObject);
    }

    static <T> T parseDtoBody(Request request, Class<T> type, ObjectMapper objectMapper) {
        return requireBody(readDtoBody(request, type, objectMapper));
    }

    private static <T> T readDtoBody(Request request, Class<T> type, ObjectMapper objectMapper) {
        try {
            return objectMapper.readValue(request.bodyAsBytes(), type);
        } catch (Exception e) {
            throw invalidBody(e);
        }
    }

    static String createdTaskResponse(Response response, TaskId taskId) {
        response.status(HttpStatus.CREATED_201);
        response.header(HttpHeader.LOCATION.asString(), TasksRoutes.BASE + SEPARATOR + taskId.asString());
        response.type(Constants.JSON_CONTENT_TYPE);
        return JsonNodeFactory.instance.objectNode()
            .put(TASK_ID_FIELD, taskId.asString())
            .toString();
    }

    private WebAdminRouteUtils() {
    }
}
