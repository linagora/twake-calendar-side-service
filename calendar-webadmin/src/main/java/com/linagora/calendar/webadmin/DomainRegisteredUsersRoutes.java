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

import java.util.Optional;
import java.util.function.Predicate;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.apache.james.core.Domain;
import org.apache.james.core.Username;
import org.apache.james.webadmin.Constants;
import org.apache.james.webadmin.Routes;
import org.apache.james.webadmin.utils.ErrorResponder;
import org.apache.james.webadmin.utils.JsonExtractException;
import org.apache.james.webadmin.utils.JsonExtractor;
import org.apache.james.webadmin.utils.JsonTransformer;
import org.eclipse.jetty.http.HttpStatus;

import com.linagora.calendar.storage.OpenPaaSDomainDAO;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.OpenPaaSUserDAO;
import com.linagora.calendar.storage.exception.DomainNotFoundException;
import com.linagora.calendar.storage.exception.UserConflictException;
import com.linagora.calendar.storage.exception.UserNotFoundException;
import com.linagora.calendar.webadmin.service.RegisteredUserDeletionService;
import com.linagora.calendar.webadmin.service.RegisteredUserUpdateService;

import reactor.core.publisher.Mono;
import spark.Request;
import spark.Response;
import spark.Service;

public class DomainRegisteredUsersRoutes implements Routes {

    public static final String DOMAINS = "domains";
    private static final String DOMAIN_PARAM = ":domain";
    public static final String USERS_PATH = DOMAINS + "/" + DOMAIN_PARAM + "/registeredUsers";

    private final OpenPaaSUserDAO userDAO;
    private final OpenPaaSDomainDAO domainDAO;
    private final RegisteredUserDeletionService userDeletionService;
    private final RegisteredUserUpdateService userUpdateService;
    private final JsonTransformer jsonTransformer;
    private final JsonExtractor<CalendarUserRoutes.CalendarUserDTO> jsonExtractor;

    @Inject
    public DomainRegisteredUsersRoutes(OpenPaaSUserDAO userDAO, OpenPaaSDomainDAO domainDAO,
                                       RegisteredUserDeletionService userDeletionService, RegisteredUserUpdateService userUpdateService,
                                       JsonTransformer jsonTransformer) {
        this.userDAO = userDAO;
        this.domainDAO = domainDAO;
        this.userDeletionService = userDeletionService;
        this.userUpdateService = userUpdateService;
        this.jsonTransformer = jsonTransformer;
        this.jsonExtractor = new JsonExtractor<>(CalendarUserRoutes.CalendarUserDTO.class);
    }

    @Override
    public String getBasePath() {
        return DOMAINS;
    }

    @Override
    public void define(Service service) {
        service.get(USERS_PATH, this::getUsers, jsonTransformer);
        service.post(USERS_PATH, this::addUser);
        service.head(USERS_PATH, this::headUser);
        service.patch(USERS_PATH, this::updateUser, jsonTransformer);
        service.delete(USERS_PATH, this::deleteUser);
    }

    private Object getUsers(Request request, Response response) {
        Domain domain = asDomain(request);

        if (request.queryParams("email") != null) {
            String email = request.queryParams("email");
            Username username = Username.of(email);

            if (!userBelongsToDomain(domain).test(username)) {
                throw userDoesNotExist();
            }

            OpenPaaSUser user = userDAO.retrieve(username).blockOptional()
                .orElseThrow(() -> ErrorResponder.builder()
                    .statusCode(HttpStatus.NOT_FOUND_404)
                    .type(ErrorResponder.ErrorType.NOT_FOUND)
                    .message("User does not exist")
                    .haltError());
            return CalendarUserRoutes.CalendarUserDTO.fromDomainObject(user);
        }

        return userDAO.listByDomain(domain)
            .map(CalendarUserRoutes.CalendarUserDTO::fromDomainObject)
            .collectList()
            .block();
    }

    private String addUser(Request request, Response response) throws JsonExtractException {
        Domain domain = asDomain(request);
        CalendarUserRoutes.CalendarUserDTO dto = jsonExtractor.parse(request.body()).validateForWrite();

        Username username = Username.of(dto.email());
        validateEmailDomain(username, domain);

        try {
            userDAO.add(username, dto.firstname(), dto.lastname()).block();
            response.status(HttpStatus.CREATED_201);
            return Constants.EMPTY_BODY;
        } catch (DomainNotFoundException e) {
            throw ErrorResponder.builder()
                .statusCode(HttpStatus.NOT_FOUND_404)
                .type(ErrorResponder.ErrorType.INVALID_ARGUMENT)
                .message(e.getMessage())
                .haltError();
        } catch (UserConflictException e) {
            throw ErrorResponder.builder()
                .statusCode(HttpStatus.CONFLICT_409)
                .type(ErrorResponder.ErrorType.INVALID_ARGUMENT)
                .message(e.getMessage())
                .haltError();
        }
    }

    private String headUser(Request request, Response response) {
        Domain domain = asDomain(request);
        CalendarUserRoutes.HeadUserRequest headUserRequest = CalendarUserRoutes.HeadUserRequest.fromRequest(request);

        boolean exists = userExistsInDomain(headUserRequest, domain);
        response.status(exists ? HttpStatus.OK_200 : HttpStatus.NOT_FOUND_404);
        return Constants.EMPTY_BODY;
    }

    private boolean userExistsInDomain(CalendarUserRoutes.HeadUserRequest headUserRequest, Domain domain) {
        if (CalendarUserRoutes.Identifier.EMAIL.equals(headUserRequest.identifier())) {
            Username username = Username.of(headUserRequest.value());
            if (!userBelongsToDomain(domain).test(username)) {
                return false;
            }
            return userDAO.retrieve(username).blockOptional().isPresent();
        } else {
            return userDAO.retrieve(new OpenPaaSId(headUserRequest.value()))
                .blockOptional()
                .filter(user -> userBelongsToDomain(domain).test(user.username()))
                .isPresent();
        }
    }

    private String deleteUser(Request request, Response response) {
        Domain domain = asDomain(request);

        Username deletedUser = Optional.ofNullable(request.queryParams("email"))
            .filter(StringUtils::isNotBlank)
            .map(Username::of)
            .orElseThrow(() -> ErrorResponder.builder()
                .statusCode(HttpStatus.BAD_REQUEST_400)
                .type(ErrorResponder.ErrorType.INVALID_ARGUMENT)
                .message("Missing 'email' query parameter")
                .haltError());

        return Mono.just(deletedUser)
            .filter(userBelongsToDomain(domain))
            .switchIfEmpty(Mono.error(this::userDoesNotExist))
            .flatMap(username -> userDAO.retrieve(username)
                .switchIfEmpty(Mono.error(this::userDoesNotExist))
                .flatMap(userDeletionService::delete))
            .doOnSuccess(any -> response.status(HttpStatus.NO_CONTENT_204))
            .thenReturn(Constants.EMPTY_BODY)
            .block();
    }

    private static Predicate<Username> userBelongsToDomain(Domain domain) {
        return username -> username.getDomainPart().map(domain::equals).orElse(false);
    }

    private RuntimeException userDoesNotExist() {
        return ErrorResponder.builder()
            .statusCode(HttpStatus.NOT_FOUND_404)
            .type(ErrorResponder.ErrorType.NOT_FOUND)
            .message("User does not exist")
            .haltError();
    }

    private String updateUser(Request request, Response response) throws JsonExtractException {
        Domain domain = asDomain(request);
        String id = Optional.ofNullable(request.queryParams("id"))
            .filter(StringUtils::isNotEmpty)
            .orElseThrow(() -> ErrorResponder.builder()
                .statusCode(HttpStatus.BAD_REQUEST_400)
                .type(ErrorResponder.ErrorType.INVALID_ARGUMENT)
                .message("Missing 'id' query parameter")
                .haltError());

        CalendarUserRoutes.CalendarUserDTO dto = jsonExtractor.parse(request.body()).validateForWrite();
        Username username = Username.of(dto.email());
        validateEmailDomain(username, domain);

        OpenPaaSId openPaaSId = new OpenPaaSId(id);
        requireUserInDomain(openPaaSId, id, domain);

        try {
            userUpdateService.update(openPaaSId, username, dto.firstname(), dto.lastname()).block();
            response.status(HttpStatus.NO_CONTENT_204);
            return Constants.EMPTY_BODY;
        } catch (DomainNotFoundException | UserNotFoundException e) {
            throw ErrorResponder.builder()
                .statusCode(HttpStatus.NOT_FOUND_404)
                .type(ErrorResponder.ErrorType.INVALID_ARGUMENT)
                .message(e.getMessage())
                .haltError();
        } catch (UserConflictException e) {
            throw ErrorResponder.builder()
                .statusCode(HttpStatus.CONFLICT_409)
                .type(ErrorResponder.ErrorType.INVALID_ARGUMENT)
                .message(e.getMessage())
                .haltError();
        }
    }

    private void validateEmailDomain(Username username, Domain domain) {
        if (!userBelongsToDomain(domain).test(username)) {
            throw ErrorResponder.builder()
                .statusCode(HttpStatus.BAD_REQUEST_400)
                .type(ErrorResponder.ErrorType.INVALID_ARGUMENT)
                .message("Email domain must match URL domain: %s".formatted(domain.asString()))
                .haltError();
        }
    }

    private void requireUserInDomain(OpenPaaSId openPaaSId, String id, Domain domain) {
        OpenPaaSUser existing = userDAO.retrieve(openPaaSId).blockOptional()
            .orElseThrow(() -> ErrorResponder.builder()
                .statusCode(HttpStatus.NOT_FOUND_404)
                .type(ErrorResponder.ErrorType.NOT_FOUND)
                .message("User with id " + id + " not found")
                .haltError());

        if (!userBelongsToDomain(domain).test(existing.username())) {
            throw ErrorResponder.builder()
                .statusCode(HttpStatus.NOT_FOUND_404)
                .type(ErrorResponder.ErrorType.NOT_FOUND)
                .message("User with id " + id + " not found")
                .haltError();
        }
    }

    private Domain asDomain(Request request) {
        String domainName = request.params("domain");
        try {
            Domain domain = Domain.of(domainName);
            domainDAO.retrieve(domain)
                .blockOptional()
                .orElseThrow(() -> ErrorResponder.builder()
                    .statusCode(HttpStatus.NOT_FOUND_404)
                    .type(ErrorResponder.ErrorType.NOT_FOUND)
                    .message("Domain not found: %s".formatted(domainName))
                    .haltError());
            return domain;
        } catch (IllegalArgumentException e) {
            throw ErrorResponder.builder()
                .statusCode(HttpStatus.BAD_REQUEST_400)
                .type(ErrorResponder.ErrorType.INVALID_ARGUMENT)
                .message("Invalid domain: %s".formatted(domainName))
                .cause(e)
                .haltError();
        }
    }

}
