/********************************************************************
 *  As a subpart of Twake Mail, this file is edited by Linagora.    *
 *                                                                  *
 *  https://twake-mail.com/                                        *
 *  https://linagora.com                                           *
 *                                                                  *
 *  This file is subject to The Affero Gnu Public License           *
 *  version 3.                                                     *
 *                                                                  *
 *  https://www.gnu.org/licenses/agpl-3.0.en.html                   *
 ********************************************************************/

package com.linagora.calendar.webadmin;

import org.apache.james.server.task.json.dto.AdditionalInformationDTO;
import org.apache.james.server.task.json.dto.AdditionalInformationDTOModule;
import org.apache.james.task.TaskExecutionDetails;
import org.apache.james.webadmin.Routes;
import org.apache.james.webadmin.dto.DTOModuleInjections;

import com.google.inject.AbstractModule;
import com.google.inject.Scopes;
import com.google.inject.multibindings.Multibinder;
import com.google.inject.multibindings.ProvidesIntoSet;
import com.google.inject.name.Named;
import com.linagora.calendar.webadmin.service.ContactAutocompleteReindexService;
import com.linagora.calendar.webadmin.task.ContactAutocompleteReindexTaskAdditionalInformationDTO;

public class ContactAutocompleteRouteModule extends AbstractModule {
    @Override
    protected void configure() {
        Multibinder.newSetBinder(binder(), Routes.class)
            .addBinding().to(ContactAutocompleteRoutes.class);
        bind(ContactAutocompleteReindexService.class).in(Scopes.SINGLETON);
        bind(ContactAutocompleteRoutes.ReindexRequestToTask.class).in(Scopes.SINGLETON);
    }

    @Named(DTOModuleInjections.WEBADMIN_DTO)
    @ProvidesIntoSet
    public AdditionalInformationDTOModule<? extends TaskExecutionDetails.AdditionalInformation, ? extends AdditionalInformationDTO> contactAutocompleteReindexTaskAdditionalInformation() {
        return ContactAutocompleteReindexTaskAdditionalInformationDTO.module();
    }
}
