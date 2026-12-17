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
import org.opensearch.client.opensearch._types.analysis.Analyzer;
import org.opensearch.client.opensearch._types.analysis.CustomAnalyzer;
import org.opensearch.client.opensearch._types.mapping.KeywordProperty;
import org.opensearch.client.opensearch._types.mapping.Property;
import org.opensearch.client.opensearch._types.mapping.TypeMapping;
import org.opensearch.client.opensearch.indices.IndexSettings;
import org.opensearch.client.opensearch.indices.IndexSettingsAnalysis;

import com.google.common.collect.ImmutableMap;
import com.linagora.tmail.james.jmap.ContactMappingFactory;
import com.linagora.tmail.james.jmap.OpenSearchContactConfiguration;

public class ContactAutocompleteIndexMappingFactory {

    interface ContactFields {
        String DOMAIN_ID = "domainId";
        String COLLECTION_TYPE = "collectionType";
        String COLLECTION_ID = "collectionId";
        String COLLECTION_KEY = "collectionKey";
        String CONTACT_ID = "contactId";
        String SYNC_TOKEN = "syncToken";
        String DELETED = "deleted";
        String DISPLAY_NAME = "displayName";
        String AUTOCOMPLETE_DISPLAY_NAME = "displayName.autocomplete";
        String AUTOCOMPLETE_IDENTIFIER_VALUE = "identifierValue.autocomplete";
        String FIRSTNAME = "firstname";
        String SURNAME = "surname";
        String IDENTIFIER_TYPE = "identifierType";
        String IDENTIFIER_VALUE = "identifierValue";
    }

    static final String LOWERCASE_NORMALIZER = "contact_autocomplete_lowercase";

    private final OpenSearchContactConfiguration contactConfiguration;
    private final ContactMappingFactory tmailMappingFactory;

    public ContactAutocompleteIndexMappingFactory(OpenSearchContactConfiguration contactConfiguration) {
        this.contactConfiguration = contactConfiguration;
        this.tmailMappingFactory = new ContactMappingFactory(OpenSearchConfiguration.DEFAULT_CONFIGURATION, contactConfiguration);
    }

    public IndexSettings indexSettings(ContactAutocompleteOpenSearchConfiguration configuration) {
        var analysis = tmailMappingFactory.generalContactIndicesSetting().analysis();
        return new IndexSettings.Builder()
            .numberOfShards(configuration.nbShards())
            .numberOfReplicas(configuration.nbReplicas())
            .maxNgramDiff(contactConfiguration.getMaxNgramDiff())
            .analysis(new IndexSettingsAnalysis.Builder()
                .analyzer(analysis.analyzer())
                // Each identifier already contains one complete email, including reserved or international domains.
                .analyzer(ContactMappingFactory.EMAIL_AUTO_COMPLETE_ANALYZER, new Analyzer(new CustomAnalyzer.Builder()
                    .tokenizer("keyword")
                    .filter(ContactMappingFactory.NGRAM_FILTER, ContactMappingFactory.LOWERCASE)
                    .build()))
                .filter(analysis.filter())
                .normalizer(LOWERCASE_NORMALIZER, normalizer -> normalizer.custom(custom -> custom.filter("lowercase")))
                .build())
            .build();
    }

    public TypeMapping createTypeMapping() {
        Property keyword = new Property(new KeywordProperty.Builder().build());
        Property lowerCasedKeyword = new Property(new KeywordProperty.Builder().normalizer(LOWERCASE_NORMALIZER).build());
        var tmailProperties = tmailMappingFactory.userContactMappingContent().properties();
        Property name = new Property(new KeywordProperty.Builder().normalizer(LOWERCASE_NORMALIZER)
            .fields("autocomplete", tmailProperties.get(ContactMappingFactory.FIRSTNAME))
            .build());
        Property identifierValue = new Property(new KeywordProperty.Builder().normalizer(LOWERCASE_NORMALIZER)
            .fields("autocomplete", tmailProperties.get(ContactMappingFactory.EMAIL))
            .build());

        return new TypeMapping.Builder()
            .properties(ImmutableMap.<String, Property>builder()
                .put(ContactFields.DOMAIN_ID, keyword)
                .put(ContactFields.COLLECTION_TYPE, keyword)
                .put(ContactFields.COLLECTION_ID, keyword)
                .put(ContactFields.COLLECTION_KEY, keyword)
                .put(ContactFields.CONTACT_ID, keyword)
                .put(ContactFields.SYNC_TOKEN, new Property.Builder().long_(value -> value).build())
                .put(ContactFields.DELETED, new Property.Builder().boolean_(value -> value).build())
                .put(ContactFields.DISPLAY_NAME, name)
                .put(ContactFields.FIRSTNAME, lowerCasedKeyword)
                .put(ContactFields.SURNAME, lowerCasedKeyword)
                .put(ContactFields.IDENTIFIER_TYPE, keyword)
                .put(ContactFields.IDENTIFIER_VALUE, identifierValue)
                .build())
            .build();
    }

    public static class IndexCreator implements Startable {
        private final ContactAutocompleteOpenSearchConfiguration configuration;
        private final OpenSearchConfiguration openSearchConfiguration;
        private final ReactorOpenSearchClient client;
        private final OpenSearchContactConfiguration contactConfiguration;

        @Inject
        public IndexCreator(ContactAutocompleteOpenSearchConfiguration configuration,
                            OpenSearchConfiguration openSearchConfiguration,
                            OpenSearchContactConfiguration contactConfiguration,
                            ReactorOpenSearchClient client) {
            this.configuration = configuration;
            this.openSearchConfiguration = openSearchConfiguration;
            this.client = client;
            this.contactConfiguration = contactConfiguration;
        }

        public void createIndexMapping() {
            ContactAutocompleteIndexMappingFactory mappingFactory = new ContactAutocompleteIndexMappingFactory(contactConfiguration);
            new IndexCreationFactory(openSearchConfiguration)
                .useIndex(configuration.indexName())
                .addAlias(configuration.writeAliasName())
                .addAlias(configuration.readAliasName())
                .createIndexAndAliases(client, Optional.of(mappingFactory.indexSettings(configuration)),
                    Optional.of(mappingFactory.createTypeMapping()));
        }
    }
}
