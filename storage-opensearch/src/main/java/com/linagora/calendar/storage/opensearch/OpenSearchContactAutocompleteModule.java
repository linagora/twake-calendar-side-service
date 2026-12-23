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
 *                                                                  *
 *  https://www.gnu.org/licenses/agpl-3.0.en.html                   *
 ********************************************************************/

package com.linagora.calendar.storage.opensearch;

import java.io.FileNotFoundException;

import jakarta.inject.Singleton;

import org.apache.commons.configuration2.BaseConfiguration;
import org.apache.commons.configuration2.ex.ConfigurationException;
import org.apache.james.utils.InitializationOperation;
import org.apache.james.utils.InitilizationOperationBuilder;
import org.apache.james.utils.PropertiesProvider;

import com.google.inject.AbstractModule;
import com.google.inject.Provides;
import com.google.inject.Scopes;
import com.google.inject.multibindings.ProvidesIntoSet;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteService;

public class OpenSearchContactAutocompleteModule extends AbstractModule {
    @Override
    protected void configure() {
        bind(OpenSearchContactAutocompleteService.class).in(Scopes.SINGLETON);
        bind(ContactAutocompleteService.class).to(OpenSearchContactAutocompleteService.class);
    }

    @Provides
    @Singleton
    ContactAutocompleteOpenSearchConfiguration configuration(PropertiesProvider propertiesProvider) throws ConfigurationException {
        try {
            return ContactAutocompleteOpenSearchConfiguration.fromProperties(propertiesProvider.getConfiguration("opensearch"));
        } catch (FileNotFoundException e) {
            return ContactAutocompleteOpenSearchConfiguration.fromProperties(new BaseConfiguration());
        }
    }

    @ProvidesIntoSet
    InitializationOperation createIndex(ContactAutocompleteIndexMappingFactory.IndexCreator creator) {
        return InitilizationOperationBuilder
            .forClass(ContactAutocompleteIndexMappingFactory.IndexCreator.class)
            .init(creator::createIndexMapping);
    }
}
