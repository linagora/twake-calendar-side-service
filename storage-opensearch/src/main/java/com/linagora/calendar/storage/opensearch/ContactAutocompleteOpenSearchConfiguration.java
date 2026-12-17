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

import java.util.Optional;

import org.apache.commons.configuration2.Configuration;
import org.apache.james.backends.opensearch.IndexName;
import org.apache.james.backends.opensearch.OpenSearchConfiguration;
import org.apache.james.backends.opensearch.ReadAliasName;
import org.apache.james.backends.opensearch.WriteAliasName;

import com.google.common.base.Preconditions;

public record ContactAutocompleteOpenSearchConfiguration(IndexName indexName,
                                                         ReadAliasName readAliasName,
                                                         WriteAliasName writeAliasName,
                                                         int nbShards,
                                                         int nbReplicas,
                                                         int maxRoutingKeys) {

    public static final IndexName DEFAULT_INDEX_NAME = new IndexName("contact-autocomplete");
    public static final ReadAliasName DEFAULT_READ_ALIAS_NAME = new ReadAliasName("contact-autocomplete-read");
    public static final WriteAliasName DEFAULT_WRITE_ALIAS_NAME = new WriteAliasName("contact-autocomplete-write");
    public static final int DEFAULT_MAX_ROUTING_KEYS = 32;

    private static final String PROPERTY_INDEX_NAME = "opensearch.index.contact.autocomplete.name";
    private static final String PROPERTY_ALIAS_READ_NAME = "opensearch.alias.read.contact.autocomplete.name";
    private static final String PROPERTY_ALIAS_WRITE_NAME = "opensearch.alias.write.contact.autocomplete.name";
    private static final String PROPERTY_MAX_ROUTING_KEYS = "opensearch.contact.autocomplete.max.routing.keys";

    public ContactAutocompleteOpenSearchConfiguration {
        Preconditions.checkArgument(indexName != null, "indexName must not be null");
        Preconditions.checkArgument(readAliasName != null, "readAliasName must not be null");
        Preconditions.checkArgument(writeAliasName != null, "writeAliasName must not be null");
        Preconditions.checkArgument(nbShards > 0, "nbShards must be greater than 0");
        Preconditions.checkArgument(nbReplicas >= 0, "nbReplicas must be greater than or equal to 0");
        Preconditions.checkArgument(maxRoutingKeys >= 0, "maxRoutingKeys must be greater than or equal to 0");
    }

    public static ContactAutocompleteOpenSearchConfiguration fromProperties(Configuration configuration) {
        return new ContactAutocompleteOpenSearchConfiguration(
            Optional.ofNullable(configuration.getString(PROPERTY_INDEX_NAME)).map(IndexName::new).orElse(DEFAULT_INDEX_NAME),
            Optional.ofNullable(configuration.getString(PROPERTY_ALIAS_READ_NAME)).map(ReadAliasName::new).orElse(DEFAULT_READ_ALIAS_NAME),
            Optional.ofNullable(configuration.getString(PROPERTY_ALIAS_WRITE_NAME)).map(WriteAliasName::new).orElse(DEFAULT_WRITE_ALIAS_NAME),
            configuration.getInteger(OpenSearchConfiguration.OPENSEARCH_NB_SHARDS, OpenSearchConfiguration.DEFAULT_NB_SHARDS),
            configuration.getInteger(OpenSearchConfiguration.OPENSEARCH_NB_REPLICA, OpenSearchConfiguration.DEFAULT_NB_REPLICA),
            configuration.getInteger(PROPERTY_MAX_ROUTING_KEYS, DEFAULT_MAX_ROUTING_KEYS));
    }
}
