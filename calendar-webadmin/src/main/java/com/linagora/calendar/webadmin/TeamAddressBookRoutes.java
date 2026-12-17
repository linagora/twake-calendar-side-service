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

import static com.linagora.calendar.webadmin.WebAdminRouteUtils.createdTaskResponse;
import static com.linagora.calendar.webadmin.WebAdminRouteUtils.davError;
import static com.linagora.calendar.webadmin.WebAdminRouteUtils.invalidBody;
import static com.linagora.calendar.webadmin.WebAdminRouteUtils.parseDtoBody;
import static org.apache.james.webadmin.Constants.SEPARATOR;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.apache.james.core.Domain;
import org.apache.james.core.Username;
import org.apache.james.task.TaskId;
import org.apache.james.task.TaskManager;
import org.apache.james.webadmin.Constants;
import org.apache.james.webadmin.Routes;
import org.apache.james.webadmin.utils.ErrorResponder;
import org.eclipse.jetty.http.HttpStatus;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.type.LogicalType;
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
import com.google.common.base.Preconditions;
import com.linagora.calendar.dav.CalDavClient.PublicRight;
import com.linagora.calendar.dav.CardDavClient;
import com.linagora.calendar.dav.CardDavClient.AddressBookPropertiesUpdate;
import com.linagora.calendar.dav.CardDavClient.AddressBookSharee;
import com.linagora.calendar.dav.CardDavClient.AddressBookSharingUpdate;
import com.linagora.calendar.dav.DavClientException;
import com.linagora.calendar.dav.TeamAddressBookService;
import com.linagora.calendar.dav.importer.ContactToImport;
import com.linagora.calendar.storage.MailtoUri;
import com.linagora.calendar.storage.OpenPaaSDomain;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.OpenPaaSUserDAO;
import com.linagora.calendar.storage.TeamAddressBookNotFoundException;
import com.linagora.calendar.storage.exception.DomainNotFoundException;
import com.linagora.calendar.storage.model.TeamAddressBook;
import com.linagora.calendar.webadmin.service.AddressBookImportService;
import com.linagora.calendar.webadmin.task.DomainAddressBookImportTask;

import spark.Request;
import spark.Response;
import spark.Route;
import spark.Service;

public class TeamAddressBookRoutes implements Routes {
    public static final String BASE_PATH = "/domains";

    private static final String DOMAIN_PARAM = ":domain";
    private static final String ADDRESSBOOK_ID_PARAM = ":addressBookId";
    private static final String ADDRESSBOOKS_PATH = BASE_PATH + SEPARATOR + DOMAIN_PARAM + SEPARATOR + "team-addressbooks";
    private static final String ADDRESSBOOK_PATH = ADDRESSBOOKS_PATH + SEPARATOR + ADDRESSBOOK_ID_PARAM;
    private static final String VCARD_CONTENT_TYPE = "text/vcard; charset=utf-8";
    private static final int NO_ACCESS = 4;
    private static final ObjectMapper OBJECT_MAPPER = JsonMapper.builder()
        .addModule(new Jdk8Module())
        .withCoercionConfig(LogicalType.Textual, config -> config
            .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
            .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
            .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
        .build();

    public record TeamAddressBookCreationRequest(@JsonProperty(value = "dav:name", required = true) String name,
                                                 @JsonProperty("carddav:description") Optional<String> description) {
        public TeamAddressBookCreationRequest {
            Preconditions.checkArgument(StringUtils.isNotBlank(name), "Field 'dav:name' is required");
        }
    }

    private final TeamAddressBookService teamAddressBookService;
    private final CardDavClient cardDavClient;
    private final OpenPaaSUserDAO userDAO;
    private final AddressBookImportService importService;
    private final TaskManager taskManager;

    @Inject
    public TeamAddressBookRoutes(TeamAddressBookService teamAddressBookService, CardDavClient cardDavClient,
                                 OpenPaaSUserDAO userDAO, AddressBookImportService importService, TaskManager taskManager) {
        this.teamAddressBookService = teamAddressBookService;
        this.cardDavClient = cardDavClient;
        this.userDAO = userDAO;
        this.importService = importService;
        this.taskManager = taskManager;
    }

    @Override
    public String getBasePath() {
        return BASE_PATH;
    }

    @Override
    public void define(Service service) {
        service.post(ADDRESSBOOKS_PATH, withErrors(this::create));
        service.get(ADDRESSBOOKS_PATH, withErrors(this::list));
        service.get(ADDRESSBOOK_PATH, withErrors(this::get));
        service.patch(ADDRESSBOOK_PATH, withErrors(this::update));
        service.delete(ADDRESSBOOK_PATH, withErrors(this::delete));
        service.get(ADDRESSBOOK_PATH + SEPARATOR + "contactCount", withErrors(this::countContacts));
        service.post(ADDRESSBOOK_PATH, withErrors(this::exportOrImport));
        service.post(ADDRESSBOOK_PATH + SEPARATOR + "publicRight", withErrors(this::updatePublicRight));
        service.post(ADDRESSBOOK_PATH + SEPARATOR + "invitee", withErrors(this::updateInvitees));
    }

    private String create(Request request, Response response) {
        Domain domain = parseDomain(request);
        TeamAddressBookCreationRequest creation = parseDtoBody(request, TeamAddressBookCreationRequest.class, OBJECT_MAPPER);
        TeamAddressBook book = teamAddressBookService.create(domain, creation.name(), creation.description()).block();

        response.status(HttpStatus.CREATED_201);
        response.type(Constants.JSON_CONTENT_TYPE);
        return OBJECT_MAPPER.createObjectNode().put("id", book.id().value()).toString();
    }

    private String list(Request request, Response response) {
        Domain domain = parseDomain(request);
        List<JsonNode> books = teamAddressBookService.list(domain).collectList().block();
        ObjectNode body = OBJECT_MAPPER.createObjectNode();
        body.putObject("_links").putObject("self").put("href", ADDRESSBOOKS_PATH.replace(DOMAIN_PARAM, domain.asString()));
        body.putObject("_embedded").set("dav:addressbook", OBJECT_MAPPER.valueToTree(books));

        response.status(HttpStatus.OK_200);
        response.type(Constants.JSON_CONTENT_TYPE);
        return body.toString();
    }

    private String get(Request request, Response response) {
        JsonNode book = teamAddressBookService.details(parseDomain(request), parseId(request)).block();
        response.status(HttpStatus.OK_200);
        response.type(Constants.JSON_CONTENT_TYPE);
        return book.toString();
    }

    private String update(Request request, Response response) {
        AddressBookPropertiesUpdate update = parseDtoBody(request, AddressBookPropertiesUpdate.class, OBJECT_MAPPER);
        teamAddressBookService.update(parseDomain(request), parseId(request), update).block();
        response.status(HttpStatus.NO_CONTENT_204);
        return Constants.EMPTY_BODY;
    }

    private String delete(Request request, Response response) {
        teamAddressBookService.delete(parseDomain(request), parseId(request)).block();
        response.status(HttpStatus.NO_CONTENT_204);
        return Constants.EMPTY_BODY;
    }

    private String countContacts(Request request, Response response) {
        TeamAddressBook book = retrieve(request);
        long count = cardDavClient.countContacts(book.domainId(), book.addressBookURL())
            .blockOptional().orElseThrow(() -> new TeamAddressBookNotFoundException(book.id()));
        response.status(HttpStatus.OK_200);
        response.type(Constants.JSON_CONTENT_TYPE);
        return OBJECT_MAPPER.createObjectNode().put("count", count).toString();
    }

    private String exportOrImport(Request request, Response response) {
        String action = StringUtils.trimToEmpty(request.queryParams("action")).toLowerCase(Locale.US);
        return switch (action) {
            case "export" -> export(response, retrieve(request));
            case "import" -> importContacts(request, response);
            default -> throw ErrorResponder.builder()
                .statusCode(HttpStatus.BAD_REQUEST_400)
                .type(ErrorResponder.ErrorType.INVALID_ARGUMENT)
                .message("Invalid 'action' query parameter: '%s'. Supported values are: 'export', 'import'", action)
                .haltError();
        };
    }

    private String export(Response response, TeamAddressBook book) {
        byte[] contacts = cardDavClient.exportDomainAddressBook(book.domainId(), book.addressBookURL())
            .blockOptional().orElseGet(() -> new byte[0]);
        response.status(HttpStatus.OK_200);
        response.type(VCARD_CONTENT_TYPE);
        return new String(contacts, StandardCharsets.UTF_8);
    }

    private String importContacts(Request request, Response response) {
        Domain domain = parseDomain(request);
        TeamAddressBook book = teamAddressBookService.retrieve(domain, parseId(request)).block();
        List<ContactToImport> contacts = parseContacts(request);
        TaskId taskId = taskManager.submit(new DomainAddressBookImportTask(importService,
            new OpenPaaSDomain(domain, book.domainId()), book.addressBookURL(), contacts));
        return createdTaskResponse(response, taskId);
    }

    private List<ContactToImport> parseContacts(Request request) {
        try {
            List<ContactToImport> contacts = ContactToImport.parse(request.bodyAsBytes());
            Preconditions.checkArgument(!contacts.isEmpty(), "no contact to import");
            return contacts;
        } catch (Exception e) {
            throw invalidBody(e);
        }
    }

    private String updatePublicRight(Request request, Response response) {
        boolean publish = PublicRightParser.parse(request) == PublicRight.READ;
        TeamAddressBook book = retrieve(request);
        cardDavClient.updateAddressBookPublicRight(book.domainId(), book.addressBookURL(), publish).block();
        response.status(HttpStatus.NO_CONTENT_204);
        return Constants.EMPTY_BODY;
    }

    private String updateInvitees(Request request, Response response) {
        Domain domain = parseDomain(request);
        TeamAddressBook book = teamAddressBookService.retrieve(domain, parseId(request)).block();
        AddressBookSharingUpdate sharing = parseDtoBody(request, AddressBookSharingUpdate.class, OBJECT_MAPPER);
        sharing.resource().sharees().stream()
            .filter(sharee -> sharee.shareAccess() != NO_ACCESS)
            .forEach(sharee -> validateMember(domain, sharee));
        cardDavClient.updateAddressBookShares(book.domainId(), book.addressBookURL(), sharing).block();
        response.status(HttpStatus.NO_CONTENT_204);
        return Constants.EMPTY_BODY;
    }

    private void validateMember(Domain domain, AddressBookSharee sharee) {
        Username username = Username.of(MailtoUri.stripMailtoPrefix(sharee.davHref()));
        Preconditions.checkArgument(username.getDomainPart().filter(domain::equals).isPresent(),
            "Member must belong to domain: %s", domain.asString());
        Preconditions.checkArgument(userDAO.retrieve(username).blockOptional().isPresent(),
            "Candidate member not found: %s", username.asString());
    }

    private TeamAddressBook retrieve(Request request) {
        return teamAddressBookService.retrieve(parseDomain(request), parseId(request)).block();
    }

    private Domain parseDomain(Request request) {
        return Domain.of(request.params(DOMAIN_PARAM));
    }

    private OpenPaaSId parseId(Request request) {
        return new OpenPaaSId(request.params(ADDRESSBOOK_ID_PARAM));
    }

    private Route withErrors(Route route) {
        return (request, response) -> {
            try {
                return route.handle(request, response);
            } catch (DomainNotFoundException | TeamAddressBookNotFoundException e) {
                throw ErrorResponder.builder()
                    .statusCode(HttpStatus.NOT_FOUND_404)
                    .type(ErrorResponder.ErrorType.NOT_FOUND)
                    .message(e.getMessage())
                    .haltError();
            } catch (IllegalArgumentException e) {
                throw ErrorResponder.builder()
                    .statusCode(HttpStatus.BAD_REQUEST_400)
                    .type(ErrorResponder.ErrorType.INVALID_ARGUMENT)
                    .message(e.getMessage())
                    .haltError();
            } catch (DavClientException e) {
                throw davError(e);
            }
        };
    }
}
