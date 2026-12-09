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

package com.linagora.calendar.amqp;

import java.io.IOException;

import org.apache.james.backends.opensearch.DockerOpenSearchExtension;
import org.apache.james.backends.opensearch.OpenSearchConfiguration;
import org.apache.james.backends.opensearch.ReactorOpenSearchClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.linagora.calendar.storage.opensearch.ContactSearchIndexMappingFactory;
import com.linagora.calendar.storage.opensearch.ContactSearchOpensearchConfiguration;
import com.linagora.calendar.storage.opensearch.OpenSearchContactSearchService;

/**
 * Sabre contact messages through a real RabbitMQ into the dedicated OpenSearch contact search index.
 */
class OpenSearchContactIndexerConsumerTest extends ContactIndexerConsumerContract {
    @RegisterExtension
    final DockerOpenSearchExtension openSearch = new DockerOpenSearchExtension();

    @BeforeEach
    void setUp() throws IOException {
        ReactorOpenSearchClient client = openSearch.getDockerOpenSearch().clientProvider().get();
        ContactSearchOpensearchConfiguration configuration = ContactSearchOpensearchConfiguration.DEFAULT;
        new ContactSearchIndexMappingFactory.IndexCreator(configuration, OpenSearchConfiguration.DEFAULT_CONFIGURATION, client)
            .createIndexMapping();

        startConsumer(new OpenSearchContactSearchService(client, configuration));
    }
}
