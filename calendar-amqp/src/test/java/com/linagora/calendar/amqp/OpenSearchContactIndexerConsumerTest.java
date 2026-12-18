/********************************************************************
 *  As a subpart of Twake Mail, this file is edited by Linagora.    *
 *                                                                  *
 *  This file is subject to the Affero Gnu Public License           *
 *  version 3.                                                      *
 ********************************************************************/

package com.linagora.calendar.amqp;

import java.io.IOException;

import org.apache.james.backends.opensearch.DockerOpenSearchExtension;
import org.apache.james.backends.opensearch.OpenSearchConfiguration;
import org.apache.james.backends.opensearch.ReactorOpenSearchClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.linagora.calendar.storage.opensearch.ContactAutocompleteIndexMappingFactory;
import com.linagora.calendar.storage.opensearch.ContactAutocompleteOpenSearchConfiguration;
import com.linagora.calendar.storage.opensearch.OpenSearchContactAutocompleteService;
import com.linagora.tmail.james.jmap.OpenSearchContactConfiguration;

class OpenSearchContactIndexerConsumerTest extends ContactIndexerConsumerContract {
    @RegisterExtension
    final DockerOpenSearchExtension openSearch = new DockerOpenSearchExtension();

    @BeforeEach
    void setUp() throws IOException {
        ReactorOpenSearchClient client = openSearch.getDockerOpenSearch().clientProvider().get();
        ContactAutocompleteOpenSearchConfiguration configuration = new ContactAutocompleteOpenSearchConfiguration(
            ContactAutocompleteOpenSearchConfiguration.DEFAULT_INDEX_NAME,
            ContactAutocompleteOpenSearchConfiguration.DEFAULT_READ_ALIAS_NAME,
            ContactAutocompleteOpenSearchConfiguration.DEFAULT_WRITE_ALIAS_NAME,
            1, 0, ContactAutocompleteOpenSearchConfiguration.DEFAULT_MAX_ROUTING_KEYS);
        new ContactAutocompleteIndexMappingFactory.IndexCreator(configuration, OpenSearchConfiguration.DEFAULT_CONFIGURATION,
            OpenSearchContactConfiguration.DEFAULT_CONFIGURATION, client).createIndexMapping();
        startConsumer(new OpenSearchContactAutocompleteService(client, configuration));
    }
}
