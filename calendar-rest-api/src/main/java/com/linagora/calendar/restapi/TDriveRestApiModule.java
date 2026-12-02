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

package com.linagora.calendar.restapi;

import java.util.Set;

import jakarta.inject.Named;

import org.apache.james.jmap.JMAPRoutes;
import org.apache.james.jmap.http.AuthenticationStrategy;
import org.apache.james.jmap.http.Authenticator;
import org.apache.james.metrics.api.MetricFactory;

import com.google.common.collect.ImmutableSet;
import com.google.inject.AbstractModule;
import com.google.inject.Provides;
import com.google.inject.Singleton;
import com.google.inject.multibindings.Multibinder;
import com.google.inject.multibindings.OptionalBinder;
import com.linagora.calendar.restapi.auth.DavImpersonationAuthenticationStrategy;
import com.linagora.calendar.restapi.routes.AttachmentUploadRoute;
import com.linagora.calendar.restapi.routes.ImportAttachmentOffloader;
import com.linagora.calendar.restapi.routes.ImportIcsRewriter;

public final class TDriveRestApiModule extends AbstractModule {
    @Override
    protected void configure() {
        Multibinder.newSetBinder(binder(), JMAPRoutes.class)
            .addBinding().to(AttachmentUploadRoute.class);

        OptionalBinder.newOptionalBinder(binder(), ImportIcsRewriter.class)
            .setBinding().to(ImportAttachmentOffloader.class);
    }

    @Provides
    @Singleton
    @Named(AttachmentUploadRoute.AUTHENTICATOR)
    Authenticator provideAttachmentUploadAuthenticator(MetricFactory metricFactory,
                                                       DavImpersonationAuthenticationStrategy davImpersonation,
                                                       Set<AuthenticationStrategy> authenticationStrategies) {
        // DAV impersonation first: with basic auth enabled, the user strategy rejects 'admin&user' logins.
        return Authenticator.of(metricFactory, ImmutableSet.<AuthenticationStrategy>builder()
            .add(davImpersonation)
            .addAll(authenticationStrategies)
            .build());
    }
}
