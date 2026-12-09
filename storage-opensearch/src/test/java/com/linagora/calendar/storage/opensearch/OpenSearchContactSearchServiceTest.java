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

package com.linagora.calendar.storage.opensearch;

import org.apache.james.backends.opensearch.DockerOpenSearchExtension;
import org.apache.james.backends.opensearch.OpenSearchConfiguration;
import org.apache.james.backends.opensearch.ReactorOpenSearchClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.linagora.calendar.storage.contactsearch.ContactSearchService;
import com.linagora.calendar.storage.contactsearch.ContactSearchServiceContract;

class OpenSearchContactSearchServiceTest implements ContactSearchServiceContract {
    @RegisterExtension
    final DockerOpenSearchExtension openSearch = new DockerOpenSearchExtension();

    private OpenSearchContactSearchService testee;

    @BeforeEach
    void setUp() {
        ReactorOpenSearchClient client = openSearch.getDockerOpenSearch().clientProvider().get();
        ContactSearchOpensearchConfiguration configuration = ContactSearchOpensearchConfiguration.DEFAULT;

        new ContactSearchIndexMappingFactory.IndexCreator(configuration, OpenSearchConfiguration.DEFAULT_CONFIGURATION, client)
            .createIndexMapping();

        testee = new OpenSearchContactSearchService(client, configuration);
    }

    @Override
    public ContactSearchService testee() {
        return testee;
    }
}
