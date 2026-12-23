/********************************************************************
 *  As a subpart of Twake Mail, this file is edited by Linagora.    *
 *                                                                  *
 *  https://twake-mail.com/                                        *
 *  https://linagora.com                                           *
 *                                                                  *
 *  This file is subject to The Affero Gnu Public License           *
 *  version 3.                                                     *
 *                                                                  *
 *  https://www.gnu.org/licenses/agpl-3.0.en.html                   *
 ********************************************************************/

package com.linagora.calendar.webadmin;

import static org.apache.james.webadmin.Constants.SEPARATOR;

import java.util.Map;
import java.util.Optional;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.apache.james.core.Domain;
import org.apache.james.core.Username;
import org.apache.james.task.Task;
import org.apache.james.task.TaskId;
import org.apache.james.task.TaskManager;
import org.apache.james.webadmin.Routes;
import org.apache.james.webadmin.routes.TasksRoutes;
import org.apache.james.webadmin.tasks.TaskFromRequestRegistry;
import org.apache.james.webadmin.tasks.TaskRegistrationKey;
import org.apache.james.webadmin.utils.ErrorResponder;
import org.apache.james.webadmin.utils.JsonTransformer;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpStatus;

import com.linagora.calendar.storage.OpenPaaSDomainDAO;
import com.linagora.calendar.storage.OpenPaaSUserDAO;
import com.linagora.calendar.webadmin.service.ContactAutocompleteReindexService;
import com.linagora.calendar.webadmin.task.ContactAutocompleteReindexTask;

import spark.Request;
import spark.Route;
import spark.Service;

public class ContactAutocompleteRoutes implements Routes {
    private static final String TASK_PARAMETER = "task";
    private static final String TASK_ID_FIELD = "taskId";
    private static final String USERNAME_PARAMETER = "username";
    private static final String DOMAIN_PARAMETER = "domain";

    public static class ReindexRequestToTask extends TaskFromRequestRegistry.TaskRegistration {
        public static final TaskRegistrationKey TASK_NAME = TaskRegistrationKey.of("reindex");

        @Inject
        public ReindexRequestToTask(ContactAutocompleteReindexService service,
                                    OpenPaaSUserDAO userDAO,
                                    OpenPaaSDomainDAO domainDAO) {
            super(TASK_NAME, request -> taskFromRequest(request, service, userDAO, domainDAO));
        }

        private static Task taskFromRequest(Request request,
                                            ContactAutocompleteReindexService service,
                                            OpenPaaSUserDAO userDAO,
                                            OpenPaaSDomainDAO domainDAO) {
            return new ContactAutocompleteReindexTask(service, extractScope(request, userDAO, domainDAO));
        }

        private static ContactAutocompleteReindexTask.Scope extractScope(Request request,
                                                                         OpenPaaSUserDAO userDAO,
                                                                         OpenPaaSDomainDAO domainDAO) {
            return extractPathParameter(request, USERNAME_PARAMETER)
                .map(username -> userScope(userDAO, username))
                .or(() -> extractPathParameter(request, DOMAIN_PARAMETER)
                    .map(domain -> domainScope(domainDAO, domain)))
                .orElseGet(() -> new ContactAutocompleteReindexTask.Scope.All());
        }

        private static ContactAutocompleteReindexTask.Scope userScope(OpenPaaSUserDAO userDAO, String username) {
            return userDAO.retrieve(Username.of(username))
                .blockOptional()
                .map(ContactAutocompleteReindexTask.Scope.ForUser::new)
                .orElseThrow(() -> notFound("user not found: " + username));
        }

        private static ContactAutocompleteReindexTask.Scope domainScope(OpenPaaSDomainDAO domainDAO, String domain) {
            return domainDAO.retrieve(Domain.of(domain))
                .blockOptional()
                .map(ContactAutocompleteReindexTask.Scope.ForDomain::new)
                .orElseThrow(() -> notFound("domain not found: " + domain));
        }

        private static RuntimeException notFound(String message) {
            return ErrorResponder.builder()
                .statusCode(HttpStatus.NOT_FOUND_404)
                .type(ErrorResponder.ErrorType.NOT_FOUND)
                .message(message)
                .haltError();
        }
    }

    public static final String BASE_PATH = "/contacts/autocomplete";
    public static final String USER_PATH = "/users" + SEPARATOR + ":" + USERNAME_PARAMETER + BASE_PATH;
    public static final String DOMAIN_PATH = "/domains" + SEPARATOR + ":" + DOMAIN_PARAMETER + BASE_PATH;

    private final JsonTransformer jsonTransformer;
    private final TaskManager taskManager;
    private final ReindexRequestToTask reindexRegistration;

    @Inject
    public ContactAutocompleteRoutes(JsonTransformer jsonTransformer,
                                     TaskManager taskManager,
                                     ReindexRequestToTask reindexRegistration) {
        this.jsonTransformer = jsonTransformer;
        this.taskManager = taskManager;
        this.reindexRegistration = reindexRegistration;
    }

    @Override
    public String getBasePath() {
        return BASE_PATH;
    }

    @Override
    public void define(Service service) {
        Route route = reindexRoute();
        service.post(BASE_PATH, route, jsonTransformer);
        service.post(USER_PATH, route, jsonTransformer);
        service.post(DOMAIN_PATH, route, jsonTransformer);
    }

    private Route reindexRoute() {
        TaskFromRequestRegistry registry = TaskFromRequestRegistry.builder()
            .parameterName(TASK_PARAMETER)
            .registrations(reindexRegistration)
            .build();
        return (request, response) -> {
            TaskId taskId = taskManager.submit(registry.fromRequest(request));
            response.status(HttpStatus.CREATED_201);
            response.header(HttpHeader.LOCATION.asString(), TasksRoutes.BASE + SEPARATOR + taskId.asString());
            return Map.of(TASK_ID_FIELD, taskId.asString());
        };
    }

    private static Optional<String> extractPathParameter(Request request, String parameterName) {
        return Optional.ofNullable(StringUtils.trimToNull(request.params(parameterName)));
    }
}
