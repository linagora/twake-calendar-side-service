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

import java.io.FileNotFoundException;

import jakarta.inject.Singleton;

import org.apache.commons.configuration2.Configuration;
import org.apache.commons.configuration2.ex.ConfigurationException;
import org.apache.james.utils.InitializationOperation;
import org.apache.james.utils.InitilizationOperationBuilder;
import org.apache.james.utils.PropertiesProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.inject.AbstractModule;
import com.google.inject.Provides;
import com.google.inject.Scopes;
import com.google.inject.multibindings.ProvidesIntoSet;
import com.linagora.calendar.storage.contactsearch.ContactSearchService;

public class OpenSearchContactSearchModule extends AbstractModule {
    private static final Logger LOGGER = LoggerFactory.getLogger(OpenSearchContactSearchModule.class);

    @Override
    protected void configure() {
        bind(OpenSearchContactSearchService.class).in(Scopes.SINGLETON);
        bind(ContactSearchService.class).to(OpenSearchContactSearchService.class);
    }

    @ProvidesIntoSet
    InitializationOperation createIndex(ContactSearchIndexMappingFactory.IndexCreator instance) {
        return InitilizationOperationBuilder
            .forClass(ContactSearchIndexMappingFactory.IndexCreator.class)
            .init(instance::createIndexMapping);
    }

    @Provides
    @Singleton
    private ContactSearchOpensearchConfiguration provideContactSearchOpensearchConfiguration(PropertiesProvider propertiesProvider) {
        try {
            Configuration configuration = propertiesProvider.getConfiguration("opensearch");
            return ContactSearchOpensearchConfiguration.fromProperties(configuration);
        } catch (FileNotFoundException | ConfigurationException e) {
            LOGGER.warn("Could not find opensearch configuration file. Using default contact search configuration");
            return ContactSearchOpensearchConfiguration.DEFAULT;
        }
    }
}
