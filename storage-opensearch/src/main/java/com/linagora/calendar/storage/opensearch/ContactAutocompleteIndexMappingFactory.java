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
import org.opensearch.client.opensearch._types.mapping.KeywordProperty;
import org.opensearch.client.opensearch._types.mapping.Property;
import org.opensearch.client.opensearch._types.mapping.TypeMapping;
import org.opensearch.client.opensearch.indices.IndexSettings;
import org.opensearch.client.opensearch.indices.IndexSettingsAnalysis;

import com.google.common.base.Preconditions;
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
        String DISPLAY_NAME = "displayName";
        String AUTOCOMPLETE_DISPLAY_NAME = "displayName.autocomplete";
        String AUTOCOMPLETE_IDENTIFIER_VALUE = "identifierValue.autocomplete";
        String FIRSTNAME = "firstname";
        String SURNAME = "surname";
        String IDENTIFIER_TYPE = "identifierType";
        String IDENTIFIER_VALUE = "identifierValue";
        String SUGGESTION_KEY = "suggestionKey";
    }

    static final String LOWERCASE_NORMALIZER = "contact_autocomplete_lowercase";
    static final String NAME_KEYWORD_IGNORE_ABOVE_PROPERTY = "opensearch.contact.autocomplete.name.ignore.above";
    static final int DEFAULT_NAME_KEYWORD_IGNORE_ABOVE = 8191;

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
                .filter(analysis.filter())
                .normalizer(LOWERCASE_NORMALIZER, normalizer -> normalizer.custom(custom -> custom.filter("lowercase")))
                .build())
            .build();
    }

    public TypeMapping createTypeMapping() {
        int nameKeywordIgnoreAbove = Integer.parseInt(System.getProperty(NAME_KEYWORD_IGNORE_ABOVE_PROPERTY,
            Integer.toString(DEFAULT_NAME_KEYWORD_IGNORE_ABOVE)));
        Preconditions.checkArgument(nameKeywordIgnoreAbove > 0, "%s must be greater than zero", NAME_KEYWORD_IGNORE_ABOVE_PROPERTY);
        Property keyword = new Property(new KeywordProperty.Builder().build());
        Property lowerCasedKeyword = new Property(new KeywordProperty.Builder().normalizer(LOWERCASE_NORMALIZER)
            .ignoreAbove(nameKeywordIgnoreAbove).build());
        var tmailProperties = tmailMappingFactory.userContactMappingContent().properties();
        Property name = new Property(new KeywordProperty.Builder().normalizer(LOWERCASE_NORMALIZER)
            .ignoreAbove(nameKeywordIgnoreAbove)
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
                .put(ContactFields.DISPLAY_NAME, name)
                .put(ContactFields.FIRSTNAME, lowerCasedKeyword)
                .put(ContactFields.SURNAME, lowerCasedKeyword)
                .put(ContactFields.IDENTIFIER_TYPE, keyword)
                .put(ContactFields.IDENTIFIER_VALUE, identifierValue)
                .put(ContactFields.SUGGESTION_KEY, keyword)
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
