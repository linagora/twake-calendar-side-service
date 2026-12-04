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

package com.linagora.calendar.restapi.routes;

import java.time.Instant;
import java.util.Optional;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.linagora.calendar.storage.eventtoken.EventToken;

/**
 * An event token as its creation and its listing return it.
 */
@JsonInclude(JsonInclude.Include.NON_ABSENT)
record EventTokenDTO(@JsonProperty("eventToken") String eventToken,
                     @JsonProperty("right") String right,
                     @JsonProperty("expiration") Optional<String> expiration) {

    static EventTokenDTO from(EventToken eventToken) {
        return new EventTokenDTO(eventToken.id().asString(), eventToken.right().name(), eventToken.expiration().map(Instant::toString));
    }
}
