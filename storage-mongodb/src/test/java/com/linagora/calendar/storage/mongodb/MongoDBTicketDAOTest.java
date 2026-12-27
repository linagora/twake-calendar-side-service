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

package com.linagora.calendar.storage.mongodb;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;

import org.apache.james.core.Username;
import org.apache.james.jmap.core.UTCDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.linagora.tmail.james.jmap.ticket.Ticket;
import com.linagora.tmail.james.jmap.ticket.TicketStore;
import com.linagora.tmail.james.jmap.ticket.TicketStoreContract;
import com.linagora.tmail.james.jmap.ticket.TicketValue;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public class MongoDBTicketDAOTest implements TicketStoreContract {

    @RegisterExtension
    static DockerMongoDBExtension mongo = new DockerMongoDBExtension(List.of(MongoDBTicketDAO.COLLECTION));

    private MongoDBTicketDAO mongoDBTicketDAO;

    @BeforeEach
    void setUp() {
        mongoDBTicketDAO = new MongoDBTicketDAO(mongo.getDb());
    }

    @Override
    public TicketStore testee() {
        return mongoDBTicketDAO;
    }

    @Test
    void aTicketShouldBeRetrievedOnceByConcurrentRequests() throws Exception {
        ZonedDateTime now = ZonedDateTime.now(ZoneId.of("UTC"));
        Ticket ticket = new Ticket(InetAddress.getByName("127.0.0.1"), TicketValue.generate(), new UTCDate(now), new UTCDate(now.plusMinutes(1)),
            Username.of("bob@domain.tld"));
        Mono.from(testee().persist(ticket)).block();

        List<Ticket> retrieved = Flux.range(0, 50)
            .flatMap(i -> testee().retrieve(ticket.value()), 50)
            .collectList()
            .block();

        assertThat(retrieved).hasSize(1);
    }
}
