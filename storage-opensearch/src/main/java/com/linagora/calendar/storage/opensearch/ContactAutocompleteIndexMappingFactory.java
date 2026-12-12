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

import jakarta.inject.Inject;

import org.apache.james.backends.opensearch.IndexCreationFactory;
import org.apache.james.backends.opensearch.OpenSearchConfiguration;
import org.apache.james.backends.opensearch.ReactorOpenSearchClient;
import org.apache.james.lifecycle.api.Startable;
import org.opensearch.client.opensearch._types.analysis.CustomNormalizer;
import org.opensearch.client.opensearch._types.analysis.Normalizer;
import org.opensearch.client.opensearch._types.mapping.KeywordProperty;
import org.opensearch.client.opensearch._types.mapping.Property;
import org.opensearch.client.opensearch._types.mapping.TypeMapping;
import org.opensearch.client.opensearch.indices.IndexSettings;
import org.opensearch.client.opensearch.indices.IndexSettingsAnalysis;

import com.google.common.collect.ImmutableMap;

public class ContactAutocompleteIndexMappingFactory {

    interface ContactFields {
        String DOMAIN_ID = "domainId";
        String PHONES = "phones";
        String MATRIX_IDS = "matrixIds";
        String COLLECTION_TYPE = "collectionType";
        String COLLECTION_ID = "collectionId";
        String CONTACT_ID = "contactId";
        String DISPLAY_NAME = "displayName";
        String EMAILS = "emails";
    }

    // Lower case only, without ASCII folding, so that OpenSearch matches as ContactAutocompleteText does in memory.
    static final String LOWERCASE_NORMALIZER = "contact_autocomplete_lowercase";

    public IndexSettings indexSettings(ContactAutocompleteOpenSearchConfiguration configuration) {
        return new IndexSettings.Builder()
            .numberOfShards(configuration.nbShards())
            .numberOfReplicas(configuration.nbReplicas())
            .analysis(new IndexSettingsAnalysis.Builder()
                .normalizer(LOWERCASE_NORMALIZER, new Normalizer.Builder()
                    .custom(new CustomNormalizer.Builder()
                        .filter("lowercase")
                        .build())
                    .build())
                .build())
            .build();
    }

    // Name and emails are lower-cased keywords: a case-insensitive "contains" is a wildcard query on them,
    // and the display name sorts case-insensitively.
    public TypeMapping createTypeMapping() {
        Property keyword = new Property(new KeywordProperty.Builder().build());
        Property lowerCasedKeyword = new Property(new KeywordProperty.Builder().normalizer(LOWERCASE_NORMALIZER).build());

        return new TypeMapping.Builder()
            .properties(ImmutableMap.of(
                ContactFields.DOMAIN_ID, keyword,
                ContactFields.PHONES, keyword,
                ContactFields.MATRIX_IDS, keyword,
                ContactFields.COLLECTION_TYPE, keyword,
                ContactFields.COLLECTION_ID, keyword,
                ContactFields.CONTACT_ID, keyword,
                ContactFields.DISPLAY_NAME, lowerCasedKeyword,
                ContactFields.EMAILS, lowerCasedKeyword))
            .build();
    }

    public static class IndexCreator implements Startable {
        private final ContactAutocompleteOpenSearchConfiguration configuration;
        private final OpenSearchConfiguration openSearchConfiguration;
        private final ReactorOpenSearchClient client;

        @Inject
        public IndexCreator(ContactAutocompleteOpenSearchConfiguration configuration,
                            OpenSearchConfiguration openSearchConfiguration,
                            ReactorOpenSearchClient client) {
            this.configuration = configuration;
            this.openSearchConfiguration = openSearchConfiguration;
            this.client = client;
        }

        public void createIndexMapping() {
            ContactAutocompleteIndexMappingFactory mappingFactory = new ContactAutocompleteIndexMappingFactory();
            new IndexCreationFactory(openSearchConfiguration)
                .useIndex(configuration.indexName())
                .addAlias(configuration.writeAliasName())
                .addAlias(configuration.readAliasName())
                .createIndexAndAliases(client, Optional.of(mappingFactory.indexSettings(configuration)),
                    Optional.of(mappingFactory.createTypeMapping()));
        }
    }
}
