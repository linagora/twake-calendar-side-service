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

package com.linagora.calendar.webadmin.task;

import java.time.Instant;
import java.util.Optional;

import org.apache.james.json.DTOModule;
import org.apache.james.server.task.json.dto.AdditionalInformationDTO;
import org.apache.james.server.task.json.dto.AdditionalInformationDTOModule;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_ABSENT)
public record ContactAutocompleteReindexTaskAdditionalInformationDTO(String type,
                                                                     Instant timestamp,
                                                                     Optional<String> username,
                                                                     Optional<String> domain,
                                                                     long processedContactCount,
                                                                     long failedContactCount,
                                                                     long failedAddressBookCount,
                                                                     long failedUserCount,
                                                                     long failedDomainCount) implements AdditionalInformationDTO {

    @Override
    public String getType() {
        return type;
    }

    @Override
    public Instant getTimestamp() {
        return timestamp;
    }

    public static AdditionalInformationDTOModule<ContactAutocompleteReindexTask.Details, ContactAutocompleteReindexTaskAdditionalInformationDTO> module() {
        return DTOModule.forDomainObject(ContactAutocompleteReindexTask.Details.class)
            .convertToDTO(ContactAutocompleteReindexTaskAdditionalInformationDTO.class)
            .toDomainObjectConverter(ContactAutocompleteReindexTaskAdditionalInformationDTO::toDomainObject)
            .toDTOConverter(ContactAutocompleteReindexTaskAdditionalInformationDTO::fromDomainObject)
            .typeName(ContactAutocompleteReindexTask.REINDEX_CONTACT_AUTOCOMPLETE.asString())
            .withFactory(AdditionalInformationDTOModule::new);
    }

    private static ContactAutocompleteReindexTaskAdditionalInformationDTO fromDomainObject(
        ContactAutocompleteReindexTask.Details details, String type) {
        return new ContactAutocompleteReindexTaskAdditionalInformationDTO(type, details.instant(), details.username(),
            details.domain(), details.processedContactCount(), details.failedContactCount(), details.failedAddressBookCount(),
            details.failedUserCount(), details.failedDomainCount());
    }

    private ContactAutocompleteReindexTask.Details toDomainObject() {
        return new ContactAutocompleteReindexTask.Details(timestamp, username, domain, processedContactCount,
            failedContactCount, failedAddressBookCount, failedUserCount, failedDomainCount);
    }
}
