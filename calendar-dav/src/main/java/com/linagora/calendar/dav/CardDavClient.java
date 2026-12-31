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

package com.linagora.calendar.dav;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import javax.net.ssl.SSLException;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;
import org.apache.http.HttpStatus;
import org.apache.http.client.utils.URIBuilder;
import org.apache.james.core.MailAddress;
import org.apache.james.core.Username;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Preconditions;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.Streams;
import com.linagora.calendar.dav.dto.AddressBookListResponse;
import com.linagora.calendar.dav.dto.AddressBookReportXmlResponse;
import com.linagora.calendar.dav.dto.ContactSearchResponse;
import com.linagora.calendar.dav.dto.ContactSearchResponse.InvalidContactSearchResponseException;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.TechnicalTokenService;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpHeaderValues;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.util.AsciiString;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.netty.ByteBufMono;
import reactor.netty.http.client.HttpClient;
import reactor.netty.http.client.HttpClientResponse;

public class CardDavClient extends DavClient {

    public static class CardDavExportException extends DavClientException {
        private final int statusCode;

        public CardDavExportException(String message, int statusCode) {
            super(message);
            this.statusCode = statusCode;
        }

        public int statusCode() {
            return statusCode;
        }
    }

    public static class CardDavSearchException extends DavClientException {
        private final int statusCode;

        public CardDavSearchException(String message, int statusCode, Throwable cause) {
            super(message, cause);
            this.statusCode = statusCode;
        }

        public int statusCode() {
            return statusCode;
        }
    }

    public enum AddressBookType {
        SYSTEM, USER;

        public static AddressBookType from(String type) {
            if (type.isEmpty()) {
                return SYSTEM;
            } else {
                return USER;
            }
        }
    }

    public record AddressBook(String value, AddressBookType type) {
    }

    /**
     * An address book shared with, or delegated to, a user is listed under that user as a mirror of the
     * address book of its owner: the mirror carries an `openpaas:source` pointing to the owner's address book,
     * which holds the contacts.
     */
    public enum MirrorAddressBooks {
        INCLUDE, EXCLUDE
    }

    public record NewAddressBook(String id, String name, String description) {
    }

    /**
     * A card of the domain members address book: {@code vcardUid} names its resource, {@code <vcardUid>.vcf}.
     */
    public record DomainMemberCard(String vcardUid, AddressBookContact contact) {
    }

    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    public record AddressBookPropertiesUpdate(@JsonProperty("dav:name") Optional<String> name,
                                              @JsonProperty("carddav:description") Optional<String> description) {
        public AddressBookPropertiesUpdate {
            Preconditions.checkArgument(name.isPresent() || description.isPresent(),
                "At least one of 'dav:name', 'carddav:description' must be provided");
            Preconditions.checkArgument(name.map(StringUtils::isNotBlank).orElse(true), "'dav:name' must not be blank");
        }
    }

    public record AddressBookSharingUpdate(@JsonProperty("dav:share-resource") ShareResource resource) {
        public AddressBookSharingUpdate {
            Preconditions.checkArgument(resource != null, "Field 'dav:share-resource' is required");
        }

        public record ShareResource(@JsonProperty("dav:sharee") List<AddressBookSharee> sharees) {
            public ShareResource {
                Preconditions.checkArgument(sharees != null, "Field 'dav:sharee' must be a JSON array");
                Preconditions.checkArgument(sharees.stream().noneMatch(sharee -> sharee == null), "Sharees must not be null");
                sharees = List.copyOf(sharees);
            }
        }
    }

    public record AddressBookSharee(@JsonProperty("dav:href") String davHref,
                                    @JsonProperty("dav:share-access") int shareAccess) {
        public AddressBookSharee {
            Preconditions.checkArgument(StringUtils.isNotBlank(davHref), "'dav:href' must not be blank");
            Preconditions.checkArgument(shareAccess >= 2 && shareAccess <= 5, "'dav:share-access' must be between 2 and 5");
        }
    }

    public static final String LIMIT_PARAM = "limit";
    public static final String DOMAIN_MEMBERS_ADDRESS_BOOK_ID = "domain-members";
    public static final String DOMAIN_ADDRESS_BOOK_ID = "dab";

    private static final String ADDRESS_BOOK_LIST_URI_TEMPLATE = "/addressbooks/%s?contactsCount=true&inviteStatus=2&personal=true&shared=true&subscribed=true";
    private static final String NUMBER_OF_CONTACTS_PROPERTY = "numberOfContacts";
    private static final String SYNC_TOKEN_PROPERTY = "dav:syncToken";
    private static final String ADDRESS_BOOK_SOURCE_PROPERTY = "openpaas:source";
    private static final String ADDRESS_BOOK_TYPE_PROPERTY = "{http://open-paas.org/contacts}type";
    private static final String ADDRESS_BOOK_SUBSCRIPTION_TYPE_PROPERTY = "{http://open-paas.org/contacts}subscription-type";
    private static final String CONTENT_TYPE_XML = "application/xml";
    private static final HttpMethod REPORT_METHOD = HttpMethod.valueOf("REPORT");
    private static final HttpMethod PROPFIND_METHOD = HttpMethod.valueOf("PROPFIND");
    private static final HttpMethod PROPPATCH_METHOD = HttpMethod.valueOf("PROPPATCH");
    private static final AsciiString HEADER_DEPTH = AsciiString.cached("Depth");
    private static final byte[] ADDRESS_BOOK_QUERY_REPORT = """
        <?xml version="1.0" encoding="utf-8" ?>
        <card:addressbook-query xmlns:d="DAV:" xmlns:card="urn:ietf:params:xml:ns:carddav">
          <d:prop>
            <d:getetag/>
            <card:address-data/>
          </d:prop>
        </card:addressbook-query>
        """.getBytes(StandardCharsets.UTF_8);
    private static final byte[] ADDRESS_BOOK_ETAG_REPORT = """
        <?xml version="1.0" encoding="utf-8" ?>
        <card:addressbook-query xmlns:d="DAV:" xmlns:card="urn:ietf:params:xml:ns:carddav">
          <d:prop>
            <d:getetag/>
          </d:prop>
        </card:addressbook-query>
        """.getBytes(StandardCharsets.UTF_8);
    private static final Logger LOGGER = LoggerFactory.getLogger(CardDavClient.class);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper().registerModule(new Jdk8Module());

    private static final String CONTENT_TYPE_VCARD = "application/vcard";
    private static final String CONTENT_TYPE_VCARD_JSON = "application/vcard+json";
    private static final byte[] CREATE_DOMAIN_ADDRESS_BOOK_PAYLOAD = """
        {
            "id": "%s",
            "dav:name": "Domain address book",
            "carddav:description": "Domain address book",
            "dav:acl": [ "{DAV:}read" ],
            "type": "group",
            "state": "enabled"
        }
        """.formatted(DOMAIN_ADDRESS_BOOK_ID).getBytes(StandardCharsets.UTF_8);
    private static final String ADDRESS_BOOK_ALREADY_EXISTS = "The resource you tried to create already exists";
    private static final String CREATE_DOMAIN_MEMBERS_ADDRESS_BOOK_PAYLOAD = """
        {
            "id": "%s",
            "dav:name": "Domain Members",
            "carddav:description": "Address book contains all domain members",
            "dav:acl": %s,
            "type": "group"
        }
        """;
    private static final String DOMAIN_MEMBERS_READ_ACL = """
        <d:acl xmlns:d="DAV:">
          <d:ace>
            <d:principal>
              <d:href>/principals/domains/%s</d:href>
            </d:principal>
            <d:grant>
              <d:privilege>
                <d:read/>
              </d:privilege>
            </d:grant>
          </d:ace>
        </d:acl>
        """;
    private static final String DOMAIN_MEMBERS_RESTRICTED_ACL = """
        <d:acl xmlns:d="DAV:"/>
        """;

    public CardDavClient(DavConfiguration config,
                         TechnicalTokenService technicalTokenService) throws SSLException {
        super(config, technicalTokenService);
    }

    public Mono<Void> upsertContact(Username username, AddressBookURL addressBookURL, String vcardUid, byte[] vcardPayload) {
        HttpClient authenticatedClient = httpClientWithImpersonation(username);
        return upsertContact(authenticatedClient, addressBookURL, vcardUid, vcardPayload);
    }

    public Mono<Void> upsertContact(HttpClient authenticatedClient, AddressBookURL addressBookURL, String vcardUid, byte[] vcardPayload) {
        return authenticatedClient.headers(headers -> headers
                .add(HttpHeaderNames.CONTENT_TYPE, CONTENT_TYPE_VCARD)
                .add(HttpHeaderNames.ACCEPT, HttpHeaderValues.TEXT_PLAIN))
            .put()
            .uri(addressBookURL.vcardUri(vcardUid).toASCIIString())
            .send(Mono.just(Unpooled.wrappedBuffer(vcardPayload)))
            .responseSingle((response, byteBufMono) -> handleContactUpsertResponse(response, byteBufMono, addressBookURL, vcardUid));
    }

    public Mono<Void> upsertDomainContact(OpenPaaSId domainId, AddressBookURL addressBookURL, String vcardUid, byte[] vcardPayload) {
        return httpClientWithTechnicalToken(domainId)
            .flatMap(authenticatedClient -> upsertContact(authenticatedClient, addressBookURL, vcardUid, vcardPayload));
    }

    public Mono<byte[]> retrieveContact(Username username, AddressBookURL addressBookURL, ContactUid contactUid) {
        return retrieveContact(httpClientWithImpersonation(username), addressBookURL, contactUid);
    }

    private Mono<byte[]> retrieveContact(HttpClient client, AddressBookURL addressBookURL, ContactUid contactUid) {
        return client
            .get()
            .uri(addressBookURL.vcardUri(contactUid.value()).toASCIIString())
            .responseSingle((response, byteBufMono) -> {
                if (response.status().code() == HttpStatus.SC_OK) {
                    return byteBufMono.asByteArray();
                }
                if (response.status().code() == HttpStatus.SC_NOT_FOUND) {
                    return Mono.empty();
                }
                return responseBodyAsString(byteBufMono)
                    .flatMap(responseBody ->
                        Mono.error(new DavClientException("""
                                Unexpected status code: %d when retrieving contact %s
                                %s
                                """.formatted(response.status().code(), addressBookURL.vcardUri(contactUid.value()).toASCIIString(), responseBody))));
            });
    }

    public Mono<AddressBookReportXmlResponse> reportUserAddressBookContacts(Username username, AddressBookURL addressBookURL) {
        return reportAddressBookContacts(Mono.just(httpClientWithImpersonation(username)), addressBookURL);
    }

    public Mono<AddressBookReportXmlResponse> reportDomainAddressBookContacts(OpenPaaSId domainId, AddressBookURL addressBookURL) {
        return reportAddressBookContacts(httpClientWithTechnicalToken(domainId), addressBookURL);
    }

    private Mono<AddressBookReportXmlResponse> reportAddressBookContacts(Mono<HttpClient> authenticatedClient, AddressBookURL addressBookURL) {
        return reportAddressBookContacts(authenticatedClient, addressBookURL, ADDRESS_BOOK_QUERY_REPORT);
    }

    private Mono<AddressBookReportXmlResponse> reportAddressBookContacts(Mono<HttpClient> authenticatedClient, AddressBookURL addressBookURL, byte[] reportPayload) {
        String uri = addressBookURL.asUri().toASCIIString();
        return authenticatedClient.flatMap(client -> client.headers(headers -> headers
                .add(HttpHeaderNames.CONTENT_TYPE, CONTENT_TYPE_XML)
                .add(HEADER_DEPTH, "1"))
            .request(REPORT_METHOD)
            .uri(uri)
            .send(Mono.just(Unpooled.wrappedBuffer(reportPayload)))
            .responseSingle((response, byteBufMono) -> {
                if (response.status().code() == HttpStatus.SC_MULTI_STATUS) {
                    return byteBufMono.asByteArray().map(AddressBookReportXmlResponse::new);
                }
                return responseBodyAsString(byteBufMono)
                    .flatMap(responseBody -> Mono.error(new DavClientException("""
                        Unexpected status code: %d when executing RFC 6352 addressbook-query REPORT on '%s'
                        %s
                        """.formatted(response.status().code(), uri, responseBody))));
            }));
    }

    public Mono<byte[]> exportDomainAddressBook(OpenPaaSId domainId, AddressBookURL addressBookURL) {
        return httpClientWithTechnicalToken(domainId)
            .flatMap(authenticatedClient -> exportContactAsVcard(authenticatedClient, addressBookURL));
    }

    public Mono<byte[]> exportContact(Username username, AddressBookURL addressBookURL) {
        HttpClient authenticatedClient = httpClientWithImpersonation(username);
        return exportContactAsVcard(authenticatedClient, addressBookURL);
    }

    private Mono<byte[]> exportContactAsVcard(HttpClient authenticatedClient, AddressBookURL addressBookURL) {
        return authenticatedClient
            .get()
            .uri(addressBookURL.asUri().toASCIIString() + "?export")
            .responseSingle((response, byteBufMono) -> {
                if (response.status().code() == HttpStatus.SC_OK) {
                    return byteBufMono.asByteArray();
                }
                return responseBodyAsString(byteBufMono)
                    .flatMap(responseBody ->
                        Mono.error(new DavResponseException(response.status().code(),
                            "exporting contact for addressBookURL %s".formatted(addressBookURL), responseBody)));
            });
    }

    private Mono<Void> handleContactUpsertResponse(HttpClientResponse response, ByteBufMono responseContent, AddressBookURL addressBookURL, String vcardUid) {
        return switch (response.status().code()) {
            case HttpStatus.SC_CREATED -> {
                LOGGER.debug("Create successful for contact {}", addressBookURL.vcardUri(vcardUid).toASCIIString());
                yield Mono.empty();
            }
            case HttpStatus.SC_NO_CONTENT -> {
                LOGGER.debug("Update successful for contact {}", addressBookURL.vcardUri(vcardUid).toASCIIString());
                yield Mono.empty();
            }
            default -> responseBodyAsString(responseContent)
                .flatMap(responseBody ->
                    Mono.error(new DavResponseException(response.status().code(),
                        "creating contact %s".formatted(addressBookURL.vcardUri(vcardUid).toASCIIString()), responseBody)));
        };
    }

    /** Replaces member grants only: Sabre preserves its implicit administrator and technical-token access. */
    public Mono<Void> updateDomainMembersAcl(OpenPaaSId domainId, boolean readable) {
        return httpClientWithTechnicalToken(domainId)
            .flatMap(client -> updateDomainMembersAcl(client, domainId, readable));
    }

    private Mono<Void> updateDomainMembersAcl(HttpClient client, OpenPaaSId domainId, boolean readable) {
        String payload = readable ? DOMAIN_MEMBERS_READ_ACL.formatted(domainId.value()) : DOMAIN_MEMBERS_RESTRICTED_ACL;
        String uri = "/addressbooks/%s/domain-members".formatted(domainId.value());
        return client.headers(headers -> headers.set(HttpHeaderNames.CONTENT_TYPE, CONTENT_TYPE_XML)
                .set(HttpHeaderNames.ACCEPT, CONTENT_TYPE_XML))
            .request(HttpMethod.valueOf("ACL"))
            .uri(uri)
            .send(Mono.fromSupplier(() -> Unpooled.wrappedBuffer(payload.getBytes(StandardCharsets.UTF_8))))
            .responseSingle((response, content) -> {
                if (response.status().code() == 200) {
                    return content.then();
                }
                return responseBodyAsString(content)
                    .flatMap(body -> Mono.error(new DavResponseException(response.status().code(),
                        "updating domain-members ACL for domain " + domainId.value(), body)));
            });
    }

    public Mono<Void> createDomainMembersAddressBook(OpenPaaSId domainId) {
        return createDomainMembersAddressBook(domainId, true);
    }

    public Mono<Void> createDomainMembersAddressBook(OpenPaaSId domainId, boolean readable) {
        return httpClientWithTechnicalToken(domainId)
            .flatMap(httpClient -> createDomainMembersAddressBook(httpClient, domainId, readable));
    }

    private Mono<Void> createDomainMembersAddressBook(HttpClient authenticatedClient, OpenPaaSId domainId, boolean readable) {
        // Set member privileges in the creation request so a restricted book is never readable by default.
        byte[] payload = CREATE_DOMAIN_MEMBERS_ADDRESS_BOOK_PAYLOAD
            .formatted(DOMAIN_MEMBERS_ADDRESS_BOOK_ID, readable ? "[\"{DAV:}read\"]" : "[]")
            .getBytes(StandardCharsets.UTF_8);
        return authenticatedClient.headers(headers ->
                headers.add(HttpHeaderNames.CONTENT_TYPE, HttpHeaderValues.APPLICATION_JSON)
                    .add(HttpHeaderNames.ACCEPT, HttpHeaderValues.APPLICATION_JSON))
            .post()
            .uri("/addressbooks/%s".formatted(domainId.value()))
            .send(Mono.fromCallable(() -> Unpooled.wrappedBuffer(payload)))
            .responseSingle((response, byteBufMono) -> {
                if (response.status().code() == 201) {
                    return Mono.empty();
                }
                return responseBodyAsString(byteBufMono)
                    .filter(serverResponse -> !Strings.CS.contains(serverResponse, "The resource you tried to create already exists"))
                    .switchIfEmpty(Mono.empty())
                    .flatMap(errorBody -> Mono.error(new DavClientException("Failed to create `domain-members` address book for domain %s: %s".formatted(domainId.value(), errorBody))));
            })
            .then();
    }

    /**
     * Creates the {@code dab} domain address book, readable by the members of the domain.
     * Succeeds when it already exists, so concurrent creations do not fail.
     */
    public Mono<Void> createDomainAddressBook(OpenPaaSId domainId) {
        return httpClientWithTechnicalToken(domainId)
            .flatMap(httpClient -> httpClient.headers(headers ->
                    headers.add(HttpHeaderNames.CONTENT_TYPE, HttpHeaderValues.APPLICATION_JSON)
                        .add(HttpHeaderNames.ACCEPT, HttpHeaderValues.APPLICATION_JSON))
                .post()
                .uri("/addressbooks/%s".formatted(domainId.value()))
                .send(Mono.fromCallable(() -> Unpooled.wrappedBuffer(CREATE_DOMAIN_ADDRESS_BOOK_PAYLOAD)))
                .responseSingle((response, byteBufMono) -> {
                    if (response.status().code() == HttpStatus.SC_CREATED) {
                        return Mono.empty();
                    }
                    return responseBodyAsString(byteBufMono)
                        .filter(errorBody -> !Strings.CS.contains(errorBody, ADDRESS_BOOK_ALREADY_EXISTS))
                        .flatMap(errorBody -> Mono.error(new DavResponseException(response.status().code(),
                            "creating the `%s` address book for domain %s".formatted(DOMAIN_ADDRESS_BOOK_ID, domainId.value()), errorBody)));
                }))
            .then();
    }

    public Mono<Void> upsertContactDomainMembers(OpenPaaSId domainId, String vcardUid, byte[] vcardPayload) {
        return upsertContactDomainMembers(domainId, vcardUid, vcardPayload, true);
    }

    public Mono<Void> upsertContactDomainMembers(OpenPaaSId domainId, String vcardUid, byte[] vcardPayload, boolean readable) {
        Preconditions.checkArgument(StringUtils.isNotEmpty(vcardUid), "vcardUid must not be empty");
        Preconditions.checkArgument(vcardPayload != null && vcardPayload.length > 0, "vcardPayload must not be empty");

        AddressBookURL addressBookURL = new AddressBookURL(domainId, DOMAIN_MEMBERS_ADDRESS_BOOK_ID);
        return httpClientWithTechnicalToken(domainId)
            .flatMap(client -> upsertContact(client, addressBookURL, vcardUid, vcardPayload)
                .onErrorResume(DavClientException.class, exception -> {
                    if (isNotFoundPathResourceError(exception)) {
                        return createDomainMembersAddressBook(domainId, readable)
                            .then(upsertContact(client, addressBookURL, vcardUid, vcardPayload))
                            .doOnSubscribe(s
                                -> LOGGER.info("Creating domain members address book for domain {} and retrying to upsert contact", domainId.value()));
                    }
                    return Mono.error(exception);
                }));
    }

    public Mono<byte[]> retrieveContactDomainMembers(OpenPaaSId domainId, String vcardUid) {
        Preconditions.checkArgument(StringUtils.isNotEmpty(vcardUid), "vcardUid must not be empty");

        AddressBookURL addressBookURL = new AddressBookURL(domainId, DOMAIN_MEMBERS_ADDRESS_BOOK_ID);
        return httpClientWithTechnicalToken(domainId)
            .flatMap(client -> retrieveContact(client, addressBookURL, new ContactUid(vcardUid)));
    }

    /**
     * The domain member cards whose preferred email is the given one, ignoring case.
     * Empty when the domain members address book does not exist.
     */
    public Flux<DomainMemberCard> findContactsDomainMembersByEmail(OpenPaaSId domainId, MailAddress mail) {
        AddressBookURL addressBookURL = new AddressBookURL(domainId, DOMAIN_MEMBERS_ADDRESS_BOOK_ID);
        String uri = addressBookURL.asUri().toASCIIString() + ".json?email=" + URLEncoder.encode(mail.asString(), StandardCharsets.UTF_8);
        return httpClientWithTechnicalToken(domainId)
            .flatMap(client -> client.headers(headers -> headers
                    .add(HttpHeaderNames.ACCEPT, HttpHeaderValues.APPLICATION_JSON))
                .get()
                .uri(uri)
                .responseSingle((response, buf) -> switch (response.status().code()) {
                    case HttpStatus.SC_OK -> buf.asByteArray()
                        .map(this::parseDomainMemberCards);
                    case HttpStatus.SC_NOT_FOUND -> Mono.just(List.<DomainMemberCard>of());
                    default -> responseBodyAsString(buf)
                        .flatMap(errorBody -> Mono.error(new DavClientException(
                            "Unexpected status code: %d when finding contacts %s\n%s"
                                .formatted(response.status().code(), uri, errorBody))));
                }))
            .flatMapMany(Flux::fromIterable);
    }

    private List<DomainMemberCard> parseDomainMemberCards(byte[] json) {
        try {
            JsonNode items = OBJECT_MAPPER.readTree(json).path("_embedded").path("dav:item");
            return Streams.stream(items.elements())
                .flatMap(item -> AddressBookContact.parseJCard(item.path("data").toString()).stream()
                    .limit(1)
                    .map(contact -> new DomainMemberCard(cardName(item.path("_links").path("self").path("href").asText()), contact)))
                .toList();
        } catch (IOException e) {
            throw new DavClientException("Unable to parse contact list", e);
        }
    }

    private String cardName(String href) {
        // href: /addressbooks/{domainId}/domain-members/{vcardUid}.vcf
        return StringUtils.removeEnd(StringUtils.substringAfterLast(href, "/"), ".vcf");
    }

    public Mono<Void> deleteContactDomainMembers(OpenPaaSId domainId, String vcardUid) {
        Preconditions.checkArgument(StringUtils.isNotEmpty(vcardUid), "vcardUid must not be empty");

        AddressBookURL addressBookURL = new AddressBookURL(domainId, DOMAIN_MEMBERS_ADDRESS_BOOK_ID);
        return httpClientWithTechnicalToken(domainId)
            .flatMap(client -> client.headers(headers
                    -> headers.add(HttpHeaderNames.ACCEPT, HttpHeaderValues.TEXT_PLAIN))
                .delete()
                .uri(addressBookURL.vcardUri(vcardUid).toASCIIString())
                .responseSingle((response, byteBufMono) -> {
                    int statusCode = response.status().code();

                    if (statusCode == HttpStatus.SC_NO_CONTENT) {
                        LOGGER.debug("Delete successful for domain {} and vcardUid {}", domainId.value(), vcardUid);
                        return Mono.empty();
                    }
                    return responseBodyAsString(byteBufMono)
                        .filter(bodyStr -> !(bodyStr.contains("Card not found") && statusCode == HttpStatus.SC_NOT_FOUND))
                        .switchIfEmpty(Mono.empty())
                        .flatMap(bodyStr -> Mono.error(new DavClientException(String.format(
                            "Unexpected status code: %d when deleting contact for domain %s and vcardUid: %s\n%s",
                            statusCode, domainId.value(), vcardUid, bodyStr))));
                }));
    }

    public Mono<byte[]> listContactDomainMembers(OpenPaaSId domainId) {
        return listContactDomainMembers(domainId, true);
    }

    public Mono<byte[]> listContactDomainMembers(OpenPaaSId domainId, boolean readable) {
        return tryListContactDomainMembers(domainId)
            .onErrorResume(DavClientException.class, exception -> {
                if (isNotFoundPathResourceError(exception)) {
                    return createDomainMembersAddressBook(domainId, readable)
                        .then(tryListContactDomainMembers(domainId))
                        .doOnSubscribe(s
                            -> LOGGER.info("Creating domain members address book for domain {} and retrying to list contacts", domainId.value()));
                }
                return Mono.error(exception);
            });
    }

    public Mono<byte[]> listContactDomainMembersIfExists(OpenPaaSId domainId) {
        return tryListContactDomainMembers(domainId)
            .onErrorResume(DavClientException.class, exception ->
                isNotFoundPathResourceError(exception) ? Mono.empty() : Mono.error(exception));
    }

    private boolean isNotFoundPathResourceError(DavClientException ex) {
        return Strings.CI.startsWith(ex.getMessage(), "Unexpected status code: 404")
            && (Strings.CI.contains(ex.getMessage(), "Could not find node at path: calendars/")
            || Strings.CI.contains(ex.getMessage(), "Could not find node at path: addressbooks/")
            || (Strings.CI.contains(ex.getMessage(), "Addressbook with name '")
                && Strings.CI.contains(ex.getMessage(), "' could not be found")));
    }

    private Mono<byte[]> tryListContactDomainMembers(OpenPaaSId domainId) {
        return exportDomainAddressBook(domainId, new AddressBookURL(domainId, DOMAIN_MEMBERS_ADDRESS_BOOK_ID));
    }

    /**
     * Lists canonical books from a home as the requester. Sabre filters each book by DAV:read, including team
     * delegations (personal/shared) and subscriptions; mirrors point to the source that owns the indexed cards.
     */
    public Flux<AddressBookURL> listCanonicalAddressBookCandidates(Username requester, OpenPaaSId homeId) {
        return listAddressBooksAsBytes(Mono.just(httpClientWithImpersonation(requester)), homeId, Map.of("contactsCount", "false"))
            .switchIfEmpty(Mono.error(() -> new DavClientException("Empty address book candidates for " + homeId.value())))
            .onErrorResume(DavResponseException.class, error -> switch (error.statusCode()) {
                case HttpStatus.SC_FORBIDDEN, HttpStatus.SC_NOT_FOUND -> Mono.empty();
                default -> Mono.error(error);
            })
            .flatMapMany(bytes -> Mono.fromCallable(() -> AddressBookListResponse.parse(bytes).canonicalAddressBookURLs())
                .onErrorMap(error -> new DavClientException("Invalid address book candidates for " + homeId.value(), error))
                .flatMapMany(Flux::fromIterable));
    }

    public Flux<AddressBook> listUserAddressBookIds(Username username, OpenPaaSId userId) {
        String uri = ADDRESS_BOOK_LIST_URI_TEMPLATE.formatted(userId.value());
        return httpClientWithImpersonation(username).headers(headers -> headers
                .add(HttpHeaderNames.ACCEPT, "application/json"))
            .get()
            .uri(uri)
            .responseSingle((response, buf) -> {
                if (response.status().code() == HttpStatus.SC_OK) {
                    return buf.asString(StandardCharsets.UTF_8).map(this::extractAddressBookIdsWithType)
                        .onErrorResume(e -> Mono.error(new DavClientException(
                            "Failed to parse address book list JSON for user %s".formatted(userId.value()), e)));
                }
                return buf.asString(StandardCharsets.UTF_8)
                    .defaultIfEmpty(StringUtils.EMPTY)
                    .flatMap(errorBody -> Mono.error(new DavClientException(
                        "Unexpected status code %d when listing address books for user %s\n%s"
                            .formatted(response.status().code(), userId.value(), errorBody))));
            }).flatMapMany(Flux::fromIterable);
    }

    private List<AddressBook> extractAddressBookIdsWithType(String json) {
        return extractAddressBooks(json).stream()
            .map(jsonNode -> {
                String href = jsonNode.path("_links").path("self").path("href").asText();
                String type = jsonNode.path("type").asText();
                return new AddressBook(extractAddressBookId(href), AddressBookType.from(type));
            })
            .toList();
    }

    private List<JsonNode> extractAddressBooks(String json) {
        try {
            JsonNode node = OBJECT_MAPPER.readTree(json);
            ArrayNode books = (ArrayNode) node.path("_embedded").path("dav:addressbook");
            return Streams.stream(books.elements()).toList();
        } catch (JsonProcessingException e) {
            throw new DavClientException("Unable to parse address book list", e);
        }
    }

    public Flux<AddressBookURL> listUserAddressBookUrls(Username username, OpenPaaSId userId, MirrorAddressBooks mirrorAddressBooks) {
        return listAddressBookUrls(Mono.just(httpClientWithImpersonation(username)), userId, mirrorAddressBooks);
    }

    public Flux<AddressBookURL> listDomainAddressBookUrls(OpenPaaSId domainId, MirrorAddressBooks mirrorAddressBooks) {
        return listAddressBookUrls(httpClientWithTechnicalToken(domainId), domainId, mirrorAddressBooks);
    }

    private Flux<AddressBookURL> listAddressBookUrls(Mono<HttpClient> authenticatedClient, OpenPaaSId baseId, MirrorAddressBooks mirrorAddressBooks) {
        String uri = ADDRESS_BOOK_LIST_URI_TEMPLATE.formatted(baseId.value());
        return authenticatedClient.flatMap(client -> client.headers(headers -> headers
                .add(HttpHeaderNames.ACCEPT, "application/json"))
            .get()
            .uri(uri)
            .responseSingle((response, buf) -> {
                if (response.status().code() == HttpStatus.SC_OK) {
                    return buf.asString(StandardCharsets.UTF_8).map(json -> extractAddressBookUrls(json, mirrorAddressBooks))
                        .onErrorResume(e -> Mono.error(new DavClientException(
                            "Failed to parse address book list JSON for %s".formatted(baseId.value()), e)));
                }
                return buf.asString(StandardCharsets.UTF_8)
                    .defaultIfEmpty(StringUtils.EMPTY)
                    .flatMap(errorBody -> Mono.error(new DavClientException(
                        "Unexpected status code %d when listing address books for %s\n%s"
                            .formatted(response.status().code(), baseId.value(), errorBody))));
            })).flatMapMany(Flux::fromIterable);
    }

    private List<AddressBookURL> extractAddressBookUrls(String json, MirrorAddressBooks mirrorAddressBooks) {
        return extractAddressBooks(json).stream()
            .filter(jsonNode -> mirrorAddressBooks == MirrorAddressBooks.INCLUDE || !isMirror(jsonNode))
            .map(jsonNode -> jsonNode.path("_links").path("self").path("href").asText())
            .map(href -> AddressBookURL.parse(StringUtils.removeEnd(href, ".json")))
            .toList();
    }

    private boolean isMirror(JsonNode addressBook) {
        JsonNode source = addressBook.path(ADDRESS_BOOK_SOURCE_PROPERTY);
        return !source.isMissingNode() && !source.isNull();
    }

    private String extractAddressBookId(String href) {
        // href: /addressbooks/{userId}/{addressBookId}.json
        String[] parts = href.split("/");
        if (parts.length == 4 && parts[1].equals("addressbooks") && parts[3].endsWith(".json")) {
            return parts[3].substring(0, parts[3].length() - 5);
        }
        throw new DavClientException("Invalid address book href: " + href);
    }

    public Mono<Void> deleteUserAddressBook(Username username, AddressBookURL addressBookURL) {
        return deleteAddressBook(httpClientWithImpersonation(username), addressBookURL, false);
    }

    public Mono<Void> deleteDomainAddressBook(OpenPaaSId domainId, AddressBookURL addressBookURL) {
        return httpClientWithTechnicalToken(domainId)
            .flatMap(client -> deleteAddressBook(client, addressBookURL, true));
    }

    private Mono<Void> deleteAddressBook(HttpClient authenticatedClient, AddressBookURL addressBookURL, boolean ignoreMissing) {
        return authenticatedClient.headers(headers -> headers
                .add(HttpHeaderNames.ACCEPT, CONTENT_TYPE_VCARD_JSON))
            .delete()
            .uri(addressBookURL.asUri().toASCIIString())
            .responseSingle((response, buf) -> {
                if (response.status().code() == HttpStatus.SC_NO_CONTENT) {
                    return Mono.empty();
                }
                if (ignoreMissing && response.status().code() == HttpStatus.SC_NOT_FOUND) {
                    return buf.then();
                }
                if (response.status().code() == HttpStatus.SC_NOT_IMPLEMENTED) {
                    return Mono.error(new SystemAddressBookException(addressBookURL));
                }
                return buf.asString(StandardCharsets.UTF_8)
                    .defaultIfEmpty(StringUtils.EMPTY)
                    .flatMap(errorBody -> Mono.error(new DavResponseException(response.status().code(),
                        "deleting address book %s".formatted(addressBookURL.asUri().toASCIIString()), errorBody)));
            });
    }

    public Mono<Void> deleteContact(Username username, AddressBookURL addressBookURL, String vcardUid) {
        return httpClientWithImpersonation(username).headers(headers -> headers
                .add(HttpHeaderNames.ACCEPT, CONTENT_TYPE_VCARD_JSON))
            .delete()
            .uri(addressBookURL.vcardUri(vcardUid).toASCIIString())
            .responseSingle((response, buf) -> {
                if (response.status().code() == HttpStatus.SC_NO_CONTENT) {
                    return Mono.empty();
                }
                return buf.asString(StandardCharsets.UTF_8)
                    .defaultIfEmpty(StringUtils.EMPTY)
                    .flatMap(errorBody -> Mono.error(new DavClientException(
                        "Unexpected status code: %d when deleting contact %s\n%s"
                            .formatted(response.status().code(),
                                addressBookURL.vcardUri(vcardUid).toASCIIString(),
                                errorBody))));
            });
    }

    /**
     * Deletes the contact located at {@code contactUri} - typically an href returned by an addressbook-query REPORT -
     * from an address book owned by a domain. Deleting an already deleted contact is a no-op.
     */
    public Mono<Void> deleteDomainContact(OpenPaaSId domainId, URI contactUri) {
        return httpClientWithTechnicalToken(domainId)
            .flatMap(client -> deleteContactByHref(client, contactUri));
    }

    /**
     * Deletes the contact located at {@code contactUri} - typically an href returned by {@link #listUserContactHrefs} -
     * from an address book of the user. Deleting an already deleted contact is a no-op.
     */
    public Mono<Void> deleteUserContact(Username username, URI contactUri) {
        return deleteContactByHref(httpClientWithImpersonation(username), contactUri);
    }

    private Mono<Void> deleteContactByHref(HttpClient client, URI contactUri) {
        return client.headers(headers -> headers
                .add(HttpHeaderNames.ACCEPT, HttpHeaderValues.TEXT_PLAIN))
            .delete()
            .uri(contactUri.toASCIIString())
            .responseSingle((response, buf) -> {
                int statusCode = response.status().code();
                if (statusCode == HttpStatus.SC_NO_CONTENT || statusCode == HttpStatus.SC_NOT_FOUND) {
                    return Mono.empty();
                }
                return responseBodyAsString(buf)
                    .flatMap(errorBody -> Mono.error(new DavClientException(
                        "Unexpected status code: %d when deleting contact %s\n%s"
                            .formatted(statusCode, contactUri.toASCIIString(), errorBody))));
            });
    }

    /**
     * Lists the hrefs of the contacts of an address book of the user: the names under which the cards are stored,
     * which need not be their UID.
     */
    public Flux<URI> listUserContactHrefs(Username username, AddressBookURL addressBookURL) {
        return reportAddressBookContacts(Mono.just(httpClientWithImpersonation(username)), addressBookURL, ADDRESS_BOOK_ETAG_REPORT)
            .flatMapIterable(AddressBookReportXmlResponse::extractHrefs);
    }

    public Mono<byte[]> listUserAddressBooksAsBytes(Username username, OpenPaaSId userId) {
        return listAddressBooksAsBytes(Mono.just(httpClientWithImpersonation(username)), userId);
    }

    public Mono<byte[]> listDomainAddressBooksAsBytes(OpenPaaSId domainId, OpenPaaSId baseId) {
        return listAddressBooksAsBytes(httpClientWithTechnicalToken(domainId), baseId);
    }

    private Mono<byte[]> listAddressBooksAsBytes(Mono<HttpClient> authenticatedClient, OpenPaaSId baseId) {
        return listAddressBooksAsBytes(authenticatedClient, baseId, Map.of());
    }

    private Mono<byte[]> listAddressBooksAsBytes(Mono<HttpClient> authenticatedClient, OpenPaaSId baseId, Map<String, String> queryParams) {
        URIBuilder uriBuilder = new URIBuilder(URI.create(ADDRESS_BOOK_LIST_URI_TEMPLATE.formatted(baseId.value())));
        queryParams.forEach(uriBuilder::setParameter);
        return authenticatedClient.flatMap(client -> client
            .headers(headers -> headers.add(HttpHeaderNames.ACCEPT, "application/json"))
            .get()
            .uri(uriBuilder.toString())
            .responseSingle((response, buf) -> {
                if (response.status().code() == HttpStatus.SC_OK) {
                    return buf.asByteArray();
                }
                return buf.asString(StandardCharsets.UTF_8)
                    .defaultIfEmpty(StringUtils.EMPTY)
                    .flatMap(errorBody -> Mono.error(new DavResponseException(response.status().code(),
                        "listing address books for %s".formatted(baseId.value()), errorBody)));
            }));
    }

    public Mono<Boolean> addressBookExists(Username username, OpenPaaSId userId, String addressBookId) {
        String uri = new AddressBookURL(userId, addressBookId).asUri().toASCIIString();
        return httpClientWithImpersonation(username)
            .headers(headers -> headers.add(HttpHeaderNames.ACCEPT, "application/json"))
            .get()
            .uri(uri)
            .responseSingle((response, buf) -> switch (response.status().code()) {
                case HttpStatus.SC_OK -> Mono.just(true);
                case HttpStatus.SC_NOT_FOUND, HttpStatus.SC_UNAUTHORIZED, HttpStatus.SC_FORBIDDEN -> Mono.just(false);
                default -> buf.asString(StandardCharsets.UTF_8)
                    .defaultIfEmpty(StringUtils.EMPTY)
                    .flatMap(errorBody -> Mono.error(new DavClientException(
                        "Unexpected status code: %d when checking existence of address book %s/%s\n%s"
                            .formatted(response.status().code(), userId.value(), addressBookId, errorBody))));
            });
    }

    public Mono<AddressBookType> addressBookType(Username username, AddressBookURL addressBookURL) {
        String uri = addressBookURL.asUri().toASCIIString();
        byte[] payload = "{\"properties\":[\"%s\",\"%s\"]}"
            .formatted(ADDRESS_BOOK_TYPE_PROPERTY, ADDRESS_BOOK_SUBSCRIPTION_TYPE_PROPERTY)
            .getBytes(StandardCharsets.UTF_8);
        return httpClientWithImpersonation(username)
            .headers(headers -> headers
                .add(HttpHeaderNames.CONTENT_TYPE, "application/json")
                .add(HttpHeaderNames.ACCEPT, "application/json"))
            .request(PROPFIND_METHOD)
            .uri(uri)
            .send(Mono.fromCallable(() -> Unpooled.wrappedBuffer(payload)))
            .responseSingle((response, buf) -> switch (response.status().code()) {
                case HttpStatus.SC_OK -> buf.asByteArray()
                    .flatMap(bytes -> Mono.fromCallable(() -> OBJECT_MAPPER.readTree(bytes))
                        .onErrorMap(JsonProcessingException.class, e -> new DavClientException("Failed to parse address book type for " + uri, e)))
                    .map(json -> {
                        if (json.hasNonNull(ADDRESS_BOOK_TYPE_PROPERTY)) {
                            return AddressBookType.from(json.get(ADDRESS_BOOK_TYPE_PROPERTY).asText());
                        }
                        return json.hasNonNull(ADDRESS_BOOK_SUBSCRIPTION_TYPE_PROPERTY)
                            ? AddressBookType.USER
                            : AddressBookType.SYSTEM;
                    });
                case HttpStatus.SC_NOT_FOUND -> Mono.empty();
                default -> responseBodyAsString(buf)
                    .flatMap(errorBody -> Mono.error(new DavClientException(
                        "Unexpected status code: %d when retrieving type of address book %s\n%s"
                            .formatted(response.status().code(), uri, errorBody))));
            });
    }

    /**
     * Counts the contacts of an address book. Empty when the address book does not exist.
     */
    public Mono<Long> countContacts(Username username, OpenPaaSId userId, String addressBookId) {
        return countContacts(Mono.just(httpClientWithImpersonation(username)), new AddressBookURL(userId, addressBookId));
    }

    /**
     * Counts the contacts of an address book owned by a domain, using the domain technical token.
     * Empty when the address book does not exist.
     */
    public Mono<Long> countDomainContacts(OpenPaaSId domainId, String addressBookId) {
        return countContacts(httpClientWithTechnicalToken(domainId), new AddressBookURL(domainId, addressBookId));
    }

    public Mono<Boolean> domainAddressBookExists(OpenPaaSId domainId, String addressBookId) {
        return retrieveAddressBookMetadata(httpClientWithTechnicalToken(domainId), new AddressBookURL(domainId, addressBookId))
            .hasElement();
    }

    public Mono<Long> countContacts(OpenPaaSId domainId, AddressBookURL addressBookURL) {
        return countContacts(httpClientWithTechnicalToken(domainId), addressBookURL);
    }

    private Mono<Long> countContacts(Mono<HttpClient> authenticatedClient, AddressBookURL addressBookURL) {
        return retrieveAddressBookMetadata(authenticatedClient, addressBookURL)
            .flatMap(addressBook -> Optional.of(addressBook.path(NUMBER_OF_CONTACTS_PROPERTY))
                .filter(JsonNode::isNumber)
                .map(JsonNode::asLong)
                .map(Mono::just)
                // Mirrors of shared and subscribed address books carry no contact count: count them explicitly.
                .orElseGet(() -> countContactsViaReport(authenticatedClient, addressBookURL)));
    }

    public Mono<JsonNode> fetchAddressBookMetadata(Username username, AddressBookURL addressBookURL) {
        return retrieveAddressBookMetadata(Mono.just(httpClientWithImpersonation(username)), addressBookURL);
    }

    public Mono<JsonNode> fetchAddressBookMetadata(OpenPaaSId domainId, AddressBookURL addressBookURL) {
        return retrieveAddressBookMetadata(httpClientWithTechnicalToken(domainId), addressBookURL);
    }

    private Mono<JsonNode> retrieveAddressBookMetadata(Mono<HttpClient> authenticatedClient, AddressBookURL addressBookURL) {
        String href = addressBookURL.asUri().toASCIIString() + ".json";
        return listAddressBooksAsBytes(authenticatedClient, addressBookURL.baseId())
            .flatMapIterable(json -> extractAddressBooks(new String(json, StandardCharsets.UTF_8)))
            .filter(addressBook -> href.equals(addressBook.path("_links").path("self").path("href").asText()))
            .next();
    }

    private Mono<Long> countContactsViaReport(Mono<HttpClient> authenticatedClient, AddressBookURL addressBookURL) {
        return reportAddressBookContacts(authenticatedClient, addressBookURL, ADDRESS_BOOK_ETAG_REPORT)
            .map(AddressBookReportXmlResponse::countContacts);
    }

    private static byte[] userAddressBookPayload(Map<String, String> properties) {
        Map<String, Object> payload = new LinkedHashMap<>(properties);
        payload.put("dav:acl", List.of("dav:read", "dav:write"));
        payload.put("type", "user");
        try {
            return OBJECT_MAPPER.writeValueAsBytes(payload);
        } catch (JsonProcessingException e) {
            throw new UncheckedIOException(e);
        }
    }

    public Mono<Void> createUserAddressBook(Username username, OpenPaaSId userId, NewAddressBook newAddressBook) {
        String description = newAddressBook.description().isBlank() ? "" : newAddressBook.description();
        byte[] payload = userAddressBookPayload(ImmutableMap.of(
            "id", newAddressBook.id(),
            "dav:name", newAddressBook.name(),
            "carddav:description", description));

        return httpClientWithImpersonation(username).headers(headers -> headers
                .add(HttpHeaderNames.CONTENT_TYPE, "application/json")
                .add(HttpHeaderNames.ACCEPT, "application/json"))
            .post()
            .uri("/addressbooks/%s".formatted(userId.value()))
            .send(Mono.fromCallable(() -> Unpooled.wrappedBuffer(payload)))
            .responseSingle((response, buf) -> {
                if (response.status().code() == HttpStatus.SC_CREATED) {
                    return Mono.empty();
                }
                return buf.asString(StandardCharsets.UTF_8)
                    .defaultIfEmpty(StringUtils.EMPTY)
                    .flatMap(errorBody -> Mono.error(new DavResponseException(response.status().code(),
                        "creating address book for user %s".formatted(userId.value()), errorBody)));
            });
    }

    /**
     * Updates address book properties ({@code dav:name}, {@code carddav:description})
     * through a PROPPATCH on the address book JSON endpoint.
     */
    public Mono<Void> updateAddressBookProperties(Username username, AddressBookURL addressBookURL, AddressBookPropertiesUpdate update) {
        return updateAddressBookProperties(httpClientWithImpersonation(username), addressBookURL, update);
    }

    public Mono<Void> updateAddressBookProperties(OpenPaaSId domainId, AddressBookURL addressBookURL, AddressBookPropertiesUpdate update) {
        return httpClientWithTechnicalToken(domainId)
            .flatMap(client -> updateAddressBookProperties(client, addressBookURL, update));
    }

    private Mono<Void> updateAddressBookProperties(HttpClient authenticatedClient, AddressBookURL addressBookURL, AddressBookPropertiesUpdate update) {
        String uri = addressBookURL.asUri().toASCIIString();
        return authenticatedClient
            .headers(headers -> headers
                .add(HttpHeaderNames.CONTENT_TYPE, "application/json")
                .add(HttpHeaderNames.ACCEPT, "application/json"))
            .request(PROPPATCH_METHOD)
            .uri(uri)
            .send(Mono.fromCallable(() -> Unpooled.wrappedBuffer(OBJECT_MAPPER.writeValueAsBytes(update))))
            .responseSingle((response, buf) -> switch (response.status().code()) {
                case HttpStatus.SC_OK, HttpStatus.SC_NO_CONTENT, HttpStatus.SC_MULTI_STATUS -> Mono.empty();
                case HttpStatus.SC_FORBIDDEN -> Mono.error(new SystemAddressBookException(addressBookURL));
                default -> responseBodyAsString(buf)
                    .flatMap(errorBody -> Mono.error(new DavResponseException(response.status().code(),
                        "updating properties of address book %s".formatted(uri), errorBody)));
            });
    }

    public Mono<Void> updateAddressBookPublicRight(Username username, AddressBookURL addressBookURL, boolean publish) {
        return updateAddressBookPublicRight(httpClientWithImpersonation(username), addressBookURL, publish);
    }

    public Mono<Void> updateAddressBookPublicRight(OpenPaaSId domainId, AddressBookURL addressBookURL, boolean publish) {
        return httpClientWithTechnicalToken(domainId)
            .flatMap(client -> updateAddressBookPublicRight(client, addressBookURL, publish));
    }

    private Mono<Void> updateAddressBookPublicRight(HttpClient authenticatedClient, AddressBookURL addressBookURL, boolean publish) {
        String uri = addressBookURL.asUri().toASCIIString();
        byte[] payload = publish
            ? "{\"dav:publish-addressbook\":{\"privilege\":\"{DAV:}read\"}}".getBytes(StandardCharsets.UTF_8)
            : "{\"dav:unpublish-addressbook\":true}".getBytes(StandardCharsets.UTF_8);

        return authenticatedClient
            .headers(headers -> headers
                .add(HttpHeaderNames.CONTENT_TYPE, "application/json")
                .add(HttpHeaderNames.ACCEPT, "application/json"))
            .post()
            .uri(uri)
            .send(Mono.fromCallable(() -> Unpooled.wrappedBuffer(payload)))
            .responseSingle((response, buf) -> switch (response.status().code()) {
                case HttpStatus.SC_OK, HttpStatus.SC_NO_CONTENT -> Mono.empty();
                default -> buf.asString(StandardCharsets.UTF_8)
                    .defaultIfEmpty(StringUtils.EMPTY)
                    .flatMap(errorBody -> Mono.error(new DavResponseException(response.status().code(),
                        "updating public right of address book %s".formatted(uri), errorBody)));
            });
    }

    public Mono<Void> updateAddressBookShares(Username username, AddressBookURL addressBookURL,
                                              List<AddressBookSharee> sharees) {
        return updateAddressBookShares(httpClientWithImpersonation(username), addressBookURL,
            new AddressBookSharingUpdate(new AddressBookSharingUpdate.ShareResource(sharees)));
    }

    public Mono<Void> updateAddressBookShares(OpenPaaSId domainId, AddressBookURL addressBookURL,
                                              AddressBookSharingUpdate update) {
        return httpClientWithTechnicalToken(domainId)
            .flatMap(client -> updateAddressBookShares(client, addressBookURL, update));
    }

    private Mono<Void> updateAddressBookShares(HttpClient authenticatedClient, AddressBookURL addressBookURL,
                                               AddressBookSharingUpdate update) {
        String uri = addressBookURL.asUri().toASCIIString();
        byte[] payload;
        try {
            payload = OBJECT_MAPPER.writeValueAsBytes(update);
        } catch (JsonProcessingException e) {
            return Mono.error(new DavClientException("Failed to serialize address book sharing request", e));
        }

        return authenticatedClient
            .headers(headers -> headers
                .add(HttpHeaderNames.CONTENT_TYPE, "application/json")
                .add(HttpHeaderNames.ACCEPT, "application/json"))
            .post()
            .uri(uri)
            .send(Mono.fromCallable(() -> Unpooled.wrappedBuffer(payload)))
            .responseSingle((response, buf) -> switch (response.status().code()) {
                case HttpStatus.SC_OK, HttpStatus.SC_NO_CONTENT -> Mono.empty();
                default -> buf.asString(StandardCharsets.UTF_8)
                    .defaultIfEmpty(StringUtils.EMPTY)
                    .flatMap(errorBody -> Mono.error(new DavResponseException(response.status().code(),
                        "updating shares of address book %s".formatted(uri), errorBody)));
            });
    }

    @VisibleForTesting
    public Mono<Void> createUserAddressBook(Username username, OpenPaaSId userId, String addressBookId, String name) {
        byte[] payload = userAddressBookPayload(ImmutableMap.of(
            "id", addressBookId,
            "dav:name", name));

        return httpClientWithImpersonation(username).headers(headers -> headers
                .add(HttpHeaderNames.CONTENT_TYPE, "application/json")
                .add(HttpHeaderNames.ACCEPT, "application/json"))
            .post()
            .uri("/addressbooks/%s".formatted(userId.value()))
            .send(Mono.fromCallable(() -> Unpooled.wrappedBuffer(payload)))
            .responseSingle((response, buf) -> {
                if (response.status().code() == HttpStatus.SC_CREATED) {
                    return Mono.empty();
                }
                return buf.asString(StandardCharsets.UTF_8)
                    .defaultIfEmpty(StringUtils.EMPTY)
                    .flatMap(errorBody -> Mono.error(new DavResponseException(response.status().code(),
                        "creating user address book for user %s".formatted(userId.value()), errorBody)));
            });
    }

    private Mono<String> responseBodyAsString(ByteBufMono byteBufMono) {
        return byteBufMono.asString(StandardCharsets.UTF_8)
            .defaultIfEmpty(StringUtils.EMPTY);
    }

    public Mono<byte[]> exportAddressBook(Username userRequest, AddressBookURL url, Map<String, String> queryParams) {
        URIBuilder uriBuilder = new URIBuilder(url.asUri());
        Optional.ofNullable(queryParams)
            .orElse(Map.of())
            .forEach(uriBuilder::addParameter);

        String uriRequest = uriBuilder.toString();

        return httpClientWithImpersonation(userRequest)
            .headers(headers -> headers.add(HttpHeaderNames.ACCEPT, CONTENT_TYPE_VCARD_JSON))
            .get()
            .uri(uriRequest)
            .responseSingle((response, byteBufMono) -> {
                if (response.status().code() == HttpStatus.SC_OK) {
                    return byteBufMono.asByteArray();
                }
                return responseBodyAsString(byteBufMono)
                    .flatMap(body -> Mono.error(new CardDavExportException(
                        "Unexpected error when exporting address book from %s\n%s"
                            .formatted(uriRequest, body), response.status().code())));
            });
    }

    public Mono<SyncToken> retrieveSyncToken(Username username, AddressBookURL addressBookURL) {
        return retrieveSyncToken(Mono.just(httpClientWithImpersonation(username)), username.asString(), addressBookURL);
    }

    public Mono<SyncToken> retrieveDomainAddressBookSyncToken(OpenPaaSId domainId, AddressBookURL addressBookURL) {
        return retrieveSyncToken(httpClientWithTechnicalToken(domainId), "technical user of domain " + domainId.value(), addressBookURL);
    }

    private Mono<SyncToken> retrieveSyncToken(Mono<HttpClient> authenticatedClient, String requester, AddressBookURL addressBookURL) {
        String uri = addressBookURL.asUri().toASCIIString() + "?" + LIMIT_PARAM + "=0";

        return authenticatedClient.flatMap(client -> client
            .headers(headers -> headers.add(HttpHeaderNames.ACCEPT, HttpHeaderValues.APPLICATION_JSON))
            .get()
            .uri(uri)
            .responseSingle((response, content) -> content.asString(StandardCharsets.UTF_8)
                .defaultIfEmpty(StringUtils.EMPTY)
                .flatMap(body -> switch (response.status().code()) {
                    case HttpStatus.SC_OK -> Mono.fromCallable(() -> parseSyncToken(body))
                        .flatMap(Mono::justOrEmpty)
                        .switchIfEmpty(Mono.error(() -> new DavClientException("Missing '%s' when retrieving sync token for: %s".formatted(SYNC_TOKEN_PROPERTY, uri))));
                    case HttpStatus.SC_NOT_FOUND -> Mono.error(new AddressBookNotFoundException(addressBookURL));
                    case HttpStatus.SC_FORBIDDEN -> {
                        LOGGER.debug("{} has no rights to read address book {}", requester, uri);
                        yield Mono.empty();
                    }
                    default -> Mono.error(new DavClientException("""
                        Unexpected response when retrieving sync-token for '%s'
                        Status: %d
                        Body: %s
                        """.formatted(uri, response.status().code(), body)));
                })));
    }

    private Optional<SyncToken> parseSyncToken(String body) throws JsonProcessingException {
        return Optional.ofNullable(OBJECT_MAPPER.readTree(body))
            .map(node -> node.path(SYNC_TOKEN_PROPERTY).asText(null))
            .filter(StringUtils::isNotEmpty)
            .map(SyncToken::new);
    }

    public Mono<ContactSearchResponse> searchContacts(Username requester, AddressBookURL addressBook, String query, int limit) {
        String context = "Contact search failed for requester " + requester.asString() + " and address book " + addressBook.asUri();
        return Mono.fromCallable(() -> {
                URIBuilder uriBuilder = new URIBuilder(addressBook.asUri());
                // Sabre applies its minimum search length when the search parameter is present.
                if (StringUtils.isNotEmpty(query)) {
                    uriBuilder.addParameter("search", query);
                }
                // Sabre sorts on the full name initial then _id, keeping offset pages stable; it refuses sort=uri.
                return uriBuilder.addParameter("sort", "fn")
                    .addParameter("offset", "0")
                    .addParameter("limit", Integer.toString(limit))
                    .build().toASCIIString();
            })
            .flatMap(uri -> httpClientWithImpersonation(requester)
                .headers(headers -> headers.set(HttpHeaderNames.ACCEPT, "application/json"))
                .get()
                .uri(uri)
                .responseSingle((response, body) -> {
                    int status = response.status().code();
                    if (status != 200) {
                        return body.then(Mono.error(() -> new CardDavSearchException(context, status == 403 || status == 404 ? status : 502, null)));
                    }
                    return body.asString(StandardCharsets.UTF_8)
                        .defaultIfEmpty("")
                        .flatMap(payload -> Mono.fromCallable(() -> ContactSearchResponse.parse(payload))
                            .onErrorMap(InvalidContactSearchResponseException.class,
                                error -> new CardDavSearchException(context + ": invalid DAV response", 502, error)));
                }))
            .onErrorMap(error -> !(error instanceof DavClientException), error -> new DavClientException(context, error));
    }

}
