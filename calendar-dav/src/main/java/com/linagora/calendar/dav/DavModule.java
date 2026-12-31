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

package com.linagora.calendar.dav;

import java.io.FileNotFoundException;

import javax.net.ssl.SSLException;

import org.apache.commons.configuration2.ex.ConfigurationException;
import org.apache.james.user.api.DeleteUserDataTaskStep;
import org.apache.james.utils.PropertiesProvider;

import com.google.inject.AbstractModule;
import com.google.inject.Provides;
import com.google.inject.Singleton;
import com.google.inject.multibindings.Multibinder;
import com.linagora.calendar.storage.TechnicalTokenService;

public class DavModule extends AbstractModule {
    @Override
    protected void configure() {
        bind(ContactSearchSourceResolver.class)
            .to(SabreContactSearchSourceResolver.class)
            .in(Singleton.class);

        Multibinder<DeleteUserDataTaskStep> multibinder = Multibinder.newSetBinder(binder(), DeleteUserDataTaskStep.class);
        multibinder.addBinding().to(ContactAutocompleteDeletionTaskStep.class);
        multibinder.addBinding().to(DavCalendarDeletionTaskStep.class);
        multibinder.addBinding().to(DavContactDeletionTaskStep.class);
        multibinder.addBinding().to(DavDomainMemberDeletionTaskStep.class);
        multibinder.addBinding().to(DavSyncChangeLogDeletionTaskStep.class);
    }

    @Singleton
    @Provides
    public DavConfiguration provideDavConfiguration(PropertiesProvider propertiesProvider) throws ConfigurationException, FileNotFoundException {
        return DavConfiguration.from(propertiesProvider.getConfiguration("configuration"));
    }

    @Provides
    @Singleton
    public CalDavClient provideCalDavClient(DavConfiguration configuration, TechnicalTokenService technicalTokenService) throws SSLException {
        return new CalDavClient(configuration, technicalTokenService);
    }

    @Provides
    @Singleton
    public CardDavClient provideCardDavClient(DavConfiguration configuration,
                                              TechnicalTokenService technicalTokenService) throws SSLException {
        return new CardDavClient(configuration, technicalTokenService);
    }

    @Provides
    @Singleton
    public SyncChangeLogClient provideSyncChangeLogClient(DavConfiguration configuration,
                                                          TechnicalTokenService technicalTokenService) throws SSLException {
        return new SyncChangeLogClient(configuration, technicalTokenService);
    }
}
