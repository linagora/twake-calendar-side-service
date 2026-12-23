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

package com.linagora.calendar.webadmin.task;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

import org.apache.james.task.Task;
import org.apache.james.task.TaskExecutionDetails;
import org.apache.james.task.TaskType;

import com.linagora.calendar.storage.OpenPaaSDomain;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.webadmin.service.ContactAutocompleteReindexService;

import reactor.core.publisher.Mono;

public class ContactAutocompleteReindexTask implements Task {
    public record Details(Instant instant, Optional<String> username, Optional<String> domain,
                          long processedContactCount, long failedContactCount,
                          long failedAddressBookCount, long failedUserCount,
                          long failedDomainCount) implements TaskExecutionDetails.AdditionalInformation {
        @Override
        public Instant timestamp() {
            return instant;
        }
    }

    public sealed interface Scope permits Scope.All, Scope.ForUser, Scope.ForDomain {
        record All() implements Scope {
        }

        record ForUser(OpenPaaSUser user) implements Scope {
        }

        record ForDomain(OpenPaaSDomain domain) implements Scope {
        }
    }

    public static final TaskType REINDEX_CONTACT_AUTOCOMPLETE = TaskType.of("reindex-contact-autocomplete");

    private final ContactAutocompleteReindexService service;
    private final Scope scope;
    private final ContactAutocompleteReindexService.Context context;

    public ContactAutocompleteReindexTask(ContactAutocompleteReindexService service, Scope scope) {
        this.service = service;
        this.scope = scope;
        this.context = new ContactAutocompleteReindexService.Context();
    }

    @Override
    public Mono<Result> runAsync() {
        return service.reindex(context, scope);
    }

    @Override
    public Result run() {
        return runAsync().block();
    }

    @Override
    public TaskType type() {
        return REINDEX_CONTACT_AUTOCOMPLETE;
    }

    @Override
    public Optional<TaskExecutionDetails.AdditionalInformation> details() {
        ContactAutocompleteReindexService.Context.Snapshot snapshot = context.snapshot();
        return Optional.of(new Details(Clock.systemUTC().instant(), scopedUsername(), scopedDomain(),
            snapshot.processedContactCount(), snapshot.failedContactCount(), snapshot.failedAddressBookCount(),
            snapshot.failedUserCount(), snapshot.failedDomainCount()));
    }

    private Optional<String> scopedUsername() {
        return switch (scope) {
            case Scope.ForUser forUser -> Optional.of(forUser.user().username().asString());
            default -> Optional.empty();
        };
    }

    private Optional<String> scopedDomain() {
        return switch (scope) {
            case Scope.ForDomain forDomain -> Optional.of(forDomain.domain().domain().asString());
            default -> Optional.empty();
        };
    }
}
