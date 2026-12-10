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

package com.linagora.calendar.webadmin.task;

import java.time.Instant;

import org.apache.james.json.DTOModule;
import org.apache.james.server.task.json.dto.AdditionalInformationDTO;
import org.apache.james.server.task.json.dto.AdditionalInformationDTOModule;

public record UnsentMailPurgeTaskAdditionalInformationDTO(String type,
                                                          Instant timestamp,
                                                          Instant createdBefore,
                                                          long deletedCount,
                                                          long failedCount) implements AdditionalInformationDTO {
    @Override
    public String getType() {
        return type;
    }

    @Override
    public Instant getTimestamp() {
        return timestamp;
    }

    public static AdditionalInformationDTOModule<UnsentMailPurgeTask.Details, UnsentMailPurgeTaskAdditionalInformationDTO> module() {
        return DTOModule.forDomainObject(UnsentMailPurgeTask.Details.class)
            .convertToDTO(UnsentMailPurgeTaskAdditionalInformationDTO.class)
            .toDomainObjectConverter(UnsentMailPurgeTaskAdditionalInformationDTO::toDomainObject)
            .toDTOConverter(UnsentMailPurgeTaskAdditionalInformationDTO::fromDomainObject)
            .typeName(UnsentMailPurgeTask.PURGE_UNSENT_MAILS.asString())
            .withFactory(AdditionalInformationDTOModule::new);
    }

    private static UnsentMailPurgeTaskAdditionalInformationDTO fromDomainObject(UnsentMailPurgeTask.Details details, String type) {
        return new UnsentMailPurgeTaskAdditionalInformationDTO(
            type,
            details.instant(),
            details.createdBefore(),
            details.deletedCount(),
            details.failedCount());
    }

    private UnsentMailPurgeTask.Details toDomainObject() {
        return new UnsentMailPurgeTask.Details(timestamp, createdBefore, deletedCount, failedCount);
    }
}
