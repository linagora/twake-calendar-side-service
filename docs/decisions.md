# Decisions

Decisions taken on twake-calendar-side-service, oldest first. Append only: a decision that changes gets a new entry that replaces the old one and cites it. Entry format: the `twake-decisions` skill of [linagora/twake-guidelines](https://github.com/linagora/twake-guidelines/blob/main/skills/twake-decisions/SKILL.md).

Categories: UX, UI, Product, Architecture, Infra, Tech.

## 2026-11-22, [Tech] iTIP local delivery parses the message once per recipient

- Decision: `ItipLocalDeliveryConsumer` parses `localDelivery.message()` once and hands the `Calendar` to `ItipEmailNotificationPublisher`, which also checks expiry on the in-memory calendar of each payload instead of parsing it again; neither side may modify that shared `Calendar` (derived payloads are built through copies such as `CalendarUtil.withVEvents` and `CalendarEventUtils.withoutUnreadableDates`).
- Decided by: chibenwa, [issue #1626](https://github.com/linagora/twake-calendar-side-service/issues/1626); read-only sharing chosen by agent (PR for #1626), to be confirmed by chibenwa
- Why: `CalendarUtil.parseIcs` was 29.7% of the side service allocations, two thirds of it re-parsing a text just parsed.
- Scope: calendar-amqp, iTIP local delivery and its email notifications.

## 2026-11-22, [Tech] Search index writes never force an OpenSearch refresh

- Decision: indexing and deletions (`_delete_by_query`) of the calendar search index do not ask OpenSearch for a refresh; the periodic refresh makes them visible, and tests that read their own write wait for it.
- Decided by: Benoit Tellier, [issue #1627](https://github.com/linagora/twake-calendar-side-service/issues/1627)
- Why: a forced refresh made each deletion cost 25 ms (six times an indexing) and published a new segment per deletion, while the search index is written asynchronously by the AMQP consumers and gives no read-your-write guarantee anyway.
- Scope: `storage-opensearch`, `OpensearchCalendarSearchService`.

## 2026-11-22, [Architecture] Pending: verify the signature of back-channel logout tokens

- Options: (a) add `oidc.jwks.url` (and optionally `oidc.issuer`) and validate the logout token as OpenID Connect Back-Channel Logout 1.0 section 2.6 requires (signature with the provider's JWKS, `alg: none` refused, `iss`, `aud`, `iat`, `events`, no `nonce`), refusing every token while the JWKS is not configured; (b) the same, but keep today's unverified behaviour with a startup warning when `oidc.jwks.url` is not configured; (c) keep `POST /add-revoked-token` as it is.
- Today: the route only base64-decodes the token payload to read its `sid`. It is a WebAdmin route (not public in a usual deployment) and an attacker must know the victim's `sid`, which limits the exploitation. The same code is in james-project (`OidcBackchannelLogoutRoutes`, used by tmail-backend) and in webadmin-proxy (`BackchannelLogoutRoutes`).
- To decide: Benoit Tellier (maintainer), who keeps the route as it is for now (session 7717c82f-49cb-473b-9970-18a578db177b, 2026-11-22).
- Scope: WebAdmin `POST /add-revoked-token`, and the matching routes of james-project, tmail-backend and webadmin-proxy.

## 2026-11-22, [Architecture] Concurrent imports of the same vCards are not serialised by the side service

- Decision: the side service does not queue or serialise concurrent `POST /api/import` of the same cards; the duplicate rows they create are an esn-sabre storage issue (no uniqueness on address book and card URI).
- Decided by: Benoit Tellier (maintainer), session 7717c82f-49cb-473b-9970-18a578db177b, 2026-11-22, on QA report "vcard-reimport-duplicates-contacts".
- Why: a lock in the side service only covers one instance; the fix belongs to the DAV storage.
- Scope: vCard and ICS imports (`ImportProcessor`), and other flows that PUT the same card URI concurrently.

## 2026-11-22, [Product] Bounds of booking link fields

- Decision: a booking link's `durationMinutes` is at most 86400 (60 days, the longest range the slots route accepts), `name` and `location` at most 255 characters, `description` at most 2000 characters, and a JSON number is refused for a boolean or a string field; on creation, PATCH and the WebAdmin routes alike.
- Decided by: agent (session 7717c82f-49cb-473b-9970-18a578db177b, PR qa-rest-batch), to be confirmed by Benoit Tellier (maintainer).
- Why: a longer duration gives a public link that can never offer a slot; the text bounds are those of the reservation route (title 255, notes 2000).
- Scope: `POST` and `PATCH /api/booking-links`, WebAdmin booking link routes.

## 2026-11-22, [Tech] A conflicting event deletion in OpenSearch is retried after one refresh interval

- Decision: completes "Search index writes never force an OpenSearch refresh" (issue #1627): a delete-by-query that met a version conflict is retried after one index refresh interval (1 s, OpenSearch default), so the retry snapshots the documents rewritten concurrently; an explicit refresh is not possible since the James-managed reactive client (main, #1612) exposes none.
- Decided by: agent (session 7717c82f-49cb-473b-9970-18a578db177b, PR qa-rest-batch), to be confirmed by Benoit Tellier (maintainer).
- Why: without a forced refresh, an immediate retry would snapshot the same stale documents and hit the same conflicts.
- Scope: `OpensearchCalendarSearchService` delete of an event, stale occurrences of a series, and whole-calendar deletion.

## 2026-11-23, [Tech] The DAV proxy authenticates first and streams the request body; the booking route body is capped at 64 KiB

- Decision: `DavProxy` authenticates the caller before reading any byte of the body, then streams the body to Sabre chunk by chunk (forwarding `Content-Length` when the client gave one, with HTTP client retries off since a streamed body cannot be sent twice) instead of aggregating it. The anonymous `POST /api/booking-links/{id}/book` reads at most 64 KiB and answers 413 `PayloadTooLarge` beyond, whether announced by `Content-Length` or counted on a chunked body. The authenticated routes that aggregate their body are left unchanged.
- Decided by: chibenwa, [issue #1630](https://github.com/linagora/twake-calendar-side-service/issues/1630); streaming instead of a configured size cap, and the 64 KiB value, chosen by agent (PR for #1630), to be confirmed by chibenwa
- Why: an anonymous client could make the JVM hold multi-gigabyte or endless uploads before getting its 401, bringing the whole service down. Streaming keeps legitimate DAV uploads (imports, large calendars) unbounded without memory cost; a valid reservation (20 attendees, 255 characters title, 2000 characters notes) fits far below 64 KiB.
- Scope: `calendar-rest-api`, `DavProxy`, `BookingLinkReservationRoute`, `BoundedRequestBody`.

## 2026-11-23, [Tech] Inline ATTACH values are decoded on the heap

- Decision: the side service builds `ATTACH` properties through `InMemoryAttach`, registered ahead of the ical4j factories in `CalendarUtil` and used by `CalendarUtil.copyOf`: a value with an `ENCODING` parameter is decoded into a heap buffer, never into a file.
- Decided by: agent (session e2aca2a3-2d1e-4ac1-8ff0-43617824effd, PR ical4j-hardening), to be confirmed by Benoit Tellier (maintainer), on the twake-qa deep dependency review of ical4j 4.4.0 (SEV-3).
- Why: ical4j 4.4.0 decodes it into an `ical4j-attach*.tmp` file it only deletes on JVM exit, so each parse or copy of an ICS sent by a user or a remote iTIP sender left a file in `java.io.tmpdir`, and a path in the JVM wide delete-on-exit set. To drop once ical4j stops doing so.
- Scope: `CalendarUtil.parseIcs` and `CalendarUtil.copyOf`, hence every ICS the side service reads.

## 2026-11-23, [Tech] Recurrence expansions are bounded by the candidates ical4j builds

- Decision: before ical4j expands an RRULE or EXRULE to find an occurrence (`EventParseUtils.createInstanceVEvent`, used by the calendar diff and iTIP notifications) or the next alarm (`AlarmInstantFactory`), `RecurSkipGuard.canExpand` bounds the walked periods times the product of the BY* list sizes (repeated values included) to 1,000,000 (`tcalendar.recur.max.expanded.candidates`). A rule with a COUNT is counted from DTSTART (at most COUNT periods), the lookup is widened by the span of the event (DURATION or DTEND minus DTSTART), and a rule over the bound gives no occurrence (an `IllegalArgumentException`) and no alarm.
- Decided by: agent (session e2aca2a3-2d1e-4ac1-8ff0-43617824effd, PR ical4j-hardening), to be confirmed by Benoit Tellier (maintainer), on the twake-qa deep dependency review of ical4j 4.4.0 (SEV-1, SEV-2).
- Why: ical4j builds the whole BY* product of a period in memory before filtering it, does not skip ahead for a COUNT rule, and walks every period of the span: a few hundred bytes of RRULE threw an `OutOfMemoryError` in the AMQP consumers serving every tenant. Refusing rather than truncating the rule, as `capCount` does for alarms, avoids a silently wrong diff.
- Scope: `storage-api` `RecurSkipGuard`, `EventParseUtils`, `AlarmInstantFactory`. The expiry check of `CalendarEventUtils` keeps its own bounds.

## 2026-11-23, [Tech] Text from outside an ICS is cleaned before ical4j writes it

- Decision: text written in a TEXT value that does not come from an ICS goes through `IcsText.sanitize` (line breaks to LF, other control characters but HTAB and unpaired surrogates dropped), and a single line value such as a UID through `IcsText.sanitizeSingleLine`; Twake Space meeting requests now do so for their title, description and UID, like booking links already did.
- Decided by: agent (session e2aca2a3-2d1e-4ac1-8ff0-43617824effd, PR ical4j-hardening), to be confirmed by Benoit Tellier (maintainer), on the twake-qa deep dependency review of ical4j 4.4.0 (SEV-4).
- Why: ical4j writes a lone CR verbatim and its parser reads it as a line break, so a meeting title could add attendees, an organizer or alarms to the event as read back.
- Scope: `calendar-api` `IcsText`, booking link events, Twake Space `MeetingRequest`.

## 2026-11-23, [Tech] Recurrence expansion bounds weigh BYDAY, BYMONTHDAY and sparse rules

- Decision: replaces the counting of "Recurrence expansions are bounded by the candidates ical4j builds" (same day): BYDAY counts 53 days per value in a YEARLY rule without BYMONTH nor BYWEEKNO, 5 in a MONTHLY or YEARLY one, BYMONTHDAY 12 per value in a YEARLY rule without BYMONTH, BYWEEKNO 7. COUNT bounds the walked periods only when every period holds an occurrence (no filtering BY* part, ordinal BYDAY, BYMONTHDAY, BYYEARDAY, BYWEEKNO nor BYSETPOS); and the next alarms of such a sparse rule are bounded over the whole year they are looked up in.
- Decided by: agent (session e2aca2a3-2d1e-4ac1-8ff0-43617824effd, PR ical4j-hardening review), to be confirmed by Benoit Tellier (maintainer).
- Why: counting BYDAY by its values let `FREQ=YEARLY;BYDAY=MO,...,SU;BYHOUR=0..23;BYMINUTE=0..59;BYSECOND=0..59` through at 604,800 candidates while ical4j builds 31.5 million dates in its first period.
- Scope: `storage-api` `RecurSkipGuard`, `AlarmInstantFactory`.

## 2026-11-23, [Tech] A Twake Space meeting UID with control characters is refused

- Decision: replaces the UID part of "Text from outside an ICS is cleaned before ical4j writes it" (same day): a meeting request whose UID holds a control character or an unpaired surrogate is refused (unprocessable event) instead of being cleaned; title and description are still cleaned.
- Decided by: agent (session e2aca2a3-2d1e-4ac1-8ff0-43617824effd, PR ical4j-hardening review), to be confirmed by Benoit Tellier (maintainer).
- Why: the UID identifies the meeting for Twake Space and for the lookups of the side service: cleaning it could merge two distinct meetings into one event.
- Scope: Twake Space `MeetingRequest`.

## 2026-11-23, [Tech] Contact search lists each address book by full name

- Decision: `CardDavClient.searchContacts` asks Sabre for `sort=fn` instead of `sort=uri`, so `POST /api/contacts/search` keeps the address book order of the request and lists the contacts of each book by the first letter of their full name (`fn` as Sabre stores it: ASCII folded, lower case, `#` for a non letter; ties in `_id` order), no longer by card URI.
- Decided by: agent (PR #1633, esn-sabre 2.5.0.7 bump), to be confirmed by Benoit Tellier (maintainer).
- Why: esn-sabre 2.5.0.7 answers 400 to a contact listing sorted on anything but `fn`, `email` or `_id`, which broke every contact search. Sabre adds `_id` as tie-breaker, so `offset` pages stay stable; `_id` alone is not even insertion order (the ObjectIds come from several PHP workers), and contacts often have no email. Sorting by the whole full name would need an esn-sabre change (`fn_sort` is only used by the cursor listing).
- Scope: `calendar-dav` `CardDavClient`, the contact search route.

## 2026-11-24, [Infra] The Docker Hub credential is bound only while pushing the image

- Decision: the `Jenkinsfile` binds no credential at pipeline level. `dockerHub` is bound with `withCredentials` inside the `Deliver Docker images` stage (main and tags only), the login reads the password on stdin, the Docker client configuration lives in the workspace (`DOCKER_CONFIG=$WORKSPACE/.docker`) and is logged out after the push. A credential is never put in a pipeline-level `environment` block.
- Decided by: Benoit Tellier, on the twake-qa security review of `e26eece1e897` (SEV-1).
- Why: a pipeline-level binding exported the push credential to every step, including the `mvn` builds, the tests and `ci/summarize-test-failures.py` of fork pull requests; the `when { branch 'main' }` of the push stage did not gate the binding, and log masking does not stop a process from reading its environment.
- Scope: `Jenkinsfile`. Rotating the credential, fork trust checks and isolating the shared `~/.m2` of PR builds are follow-ups.

## 2026-11-24, [Infra] A fork pull request runs no code before a linagora member vouches for its head commit

- Decision: replaces the fork part of "The Docker Hub credential is bound only while pushing the image" (2026-11-24): the Jenkinsfile starts with an `Authorize fork` stage: a pull request from a fork runs nothing of its own (build, tests, scripts, post actions) unless the fork owner is a linagora member, or a member approved its head commit, submitted a review "Build this please" on it, or commented "Build this please <sha>" with its full id. No credential is bound at pipeline level; `github` and `dockerHub` are bound only around the steps that use them (`withGithubCredential`, `withDockerHubLogin` with a throwaway Docker config). The block holding these helpers is the same in the Jenkinsfiles of twake-contacts-frontend, twake-calendar-frontend, twake-calendar-side-service, webadmin-proxy, tmail-flutter, esn-sabre, tmail-backend and twake-mail-admin, and is changed in all of them.
- Decided by: Benoit Tellier, after the twake-qa security review of twake-calendar-side-service (SEV-1, 2026-11-23); the pipeline of twake-contacts-frontend is the model.
- Why: the agents are persistent and shared, so code of a pull request that runs before the check can read a credential bound later in the same build, or leave a process behind for a later one. A review is tied to a commit by GitHub, unlike a comment, so a commit pushed after the approval is not built until a member reviews it again.
- Scope: `Jenkinsfile`, including the failed test summary run in `post`.

## 2026-11-25, [Product] A domain administrator belongs to the domain they administer

- Decision: `PUT /domains/{domainName}/admins/{username}` answers `400` "`<username>` does not belong to domain `<domainName>`" when the domain part of the user differs from the domain, and grants nothing. `DELETE` stays allowed for such a user, so grants made before this check can be revoked.
- Decided by: chibenwa, [issue #1640](https://github.com/linagora/twake-calendar-side-service/issues/1640); keeping `DELETE` permissive chosen by agent (PR for #1640), to be confirmed by chibenwa
- Why: the other cross-domain grants (team calendar members, resource administrators) are already refused, and the admin console relies on the server to refuse invalid admins.
- Scope: calendar-webadmin `DomainAdminRoutes`, `docs/apis/webadmin.md`.
## 2026-11-24, [Tech] Each WebAdmin task route dispatches only its own task registrations

- Decision: the `/calendars` tasks (`reindex`, `scheduleAlarms`, `archive`) are bound in a set named `CALENDAR` and the `/addressbook/domain-members` tasks (`sync`) in a set named `domainMembersTasks`; no route injects the unnamed `TaskRegistration` set any more. `POST /addressbook/domain-members[/{domain}]` answers 400 to `task=archive|reindex|scheduleAlarms`, and `POST /calendars` to `task=sync`.
- Decided by: agent (branch qa-findings-24-11-2026), to be confirmed by Benoit Tellier (maintainer), on the twake-qa security review of `e26eece1e897` (webadmin SEV-1).
- Why: both routes shared the unnamed set, so the per-domain route that webadmin-proxy opens to domain administrators also started the archival, reindex and alarm tasks of every tenant.
- Scope: `calendar-webadmin` `CalendarRoutesModule`, `CalendarRoutes`, `DomainMembersSyncRouteModule`, `DomainMembersAddressBookRoutes`.

## 2026-11-24, [Infra] The SMTP client checks the relay host name on SMTPS and STARTTLS

- Decision: `MailSender` turns on commons-net endpoint checking, so the relay certificate must match `smtp.host` when `smtp.ssl.enabled` or `smtp.starttls.enabled` is set. `smtp.ssl.verifyHostname=false` (default `true`) opts out of the host name check only; `smtp.ssl.trustAllCerts=true` skips every certificate check.
- Decided by: agent (branch qa-findings-24-11-2026), to be confirmed by Benoit Tellier (maintainer), on the twake-qa security review of `e26eece1e897` (outbound clients SEV-2).
- Why: commons-net leaves endpoint checking off, so any certificate a trusted CA issued for another name completed the handshake, and a man in the middle got the relay credentials and every outgoing mail.
- Scope: `calendar-smtp` `MailSender`. A deployment reaching its relay through a name or IP its certificate does not hold must fix the name or set `smtp.ssl.verifyHostname=false`.

## 2026-11-24, [Tech] Recurrence expansion counts the year ical4j walks for BYWEEKNO below YEARLY

- Decision: completes "Recurrence expansion bounds weigh BYDAY, BYMONTHDAY and sparse rules" (2026-11-23): for a rule with BYWEEKNO and a frequency other than YEARLY, `RecurSkipGuard.canExpand` counts the walk up to 373 days (a week-based year and a week) past its end; a rule then over the bound gives no occurrence (an `IllegalArgumentException`) and no alarm, while a cheap one such as `FREQ=DAILY;BYWEEKNO=20` is still expanded. Every rule with BYWEEKNO or an ordinal BYDAY also counts one more walked period, and BYWEEKNO weighs 1 candidate per value below WEEKLY, where it only filters. An ordinal BYDAY below MONTHLY gets no overrun: measured on ical4j 4.4.0, it only filters the candidates of its period.
- Decided by: agent (branch qa-findings-24-11-2026), to be confirmed by Benoit Tellier (maintainer), on the twake-qa security review of `e26eece1e897` (2026-11-24, SEV-1); counting rather than refusing these RFC-invalid rules, and leaving ordinal BYDAY out, after the code reviews of the branch.
- Why: ical4j stops a walk only once a candidate passes its end; BYWEEKNO maps every candidate back to a week of the year, so it walked up to a year of periods whatever end it was given, past the counted bound: `FREQ=HOURLY;BYWEEKNO=1,...,20;BYMINUTE=0..59;BYSECOND=0..59` with an override built about 390 million dates in the alarm consumer. Refusing these rules would have dropped the alarms and iTIP notifications of cheap ones some clients write.
- Scope: `storage-api` `RecurSkipGuard`, hence `EventParseUtils.createInstanceVEvent` and `AlarmInstantFactory`. `CalendarEventUtils` keeps its own check.

## 2026-11-24, [Tech] An alarm record is never replaced from another calendar home

- Decision: `EventAlarmHandler` looks an alarm record up by its own `(eventUid, recipient)`, no longer by the calendar owner's address, and does not replace a record whose `eventPath` lies in another calendar home than the object being processed, unless that object belongs to the recipient: it logs a warning instead. A record without a parsable `eventPath` (written before the field was stored) stays replaceable. The unique index stays `(eventUid, recipient)`: no migration.
- Decided by: Benoit Tellier (post filtering on the stored `eventPath`, no index change), on the twake-qa security review of `e26eece1e897` (AMQP SEV-2).
- Why: a user could put another user's event UID in their own object with an EMAIL VALARM naming that user, and the second write replaced the victim's reminder with the attacker's content, path and trigger time. UIDs are only unique within a calendar home.
- Scope: `calendar-amqp` `EventAlarmHandler`. Two users keeping the same UID cannot both schedule an alarm for the same recipient: the recipient's own object wins, otherwise the first record.

## 2026-11-24, [Product] Resources are booked only from their own domain

- Decision: iTIP local delivery does not deliver a REQUEST or ADD to a resource whose domain differs from the sender's domain (warning logged, no `/itip` call), unless the resource already holds an object with that UID: a booking made before can still be updated or cancelled, and a CANCEL always goes through; and `EventResourceHandler` neither accepts nor mails the administrators a booking whose ORGANIZER is not in the resource domain or cannot be read (a booking without ORGANIZER keeps the usual handling).
- Decided by: Benoit Tellier, on the twake-qa security review of `e26eece1e897` (AMQP SEV-3).
- Why: a user of tenant X could book any resource of tenant Y, auto-accepted when it has no administrator, while booking links and `GET /api/resources/{id}` already treat resources as domain scoped.
- Scope: `calendar-amqp` `ItipLocalDeliveryConsumer`, `EventResourceHandler`. Cross-domain booking, if ever wanted, needs an explicit option.

## 2026-11-25, [Tech] An alarm record is replaced from another calendar home only by an atomic conditional write

- Decision: replaces the 2026-11-24 entry "An alarm record is never replaced from another calendar home" for how the rule is enforced, not for the rule itself. `EventAlarmHandler` no longer reads the record and then writes it. The recipient's own object upserts their alarm as before. Any other object goes through `AlarmEventDAO.upsertIfReplaceableFrom(alarm, calendarHome)`: MongoDB runs a `replaceOne` upsert whose filter on `(eventUid, recipient)` also requires the stored `eventPath` to lie in that calendar home or not to be a calendar object path (`AlarmEventPaths`). A record of another home thus fails the filter and the insert hits the unique index; on that duplicate key, a plain conditional replace covers a record a concurrent write created meanwhile. The rule now holds without a parsable incoming `eventPath`: when there is none, nothing is written.
- Decided by: agent (branch qa-findings-24-11-2026), on vttranlina's review of PR #1635, to be confirmed by Benoit Tellier (maintainer).
- Why: with the check and the write in separate requests, an update from another home could pass the check, pause, and then overwrite the recipient's alarm saved in the meantime, replacing its path, ICS and trigger time (reproduced on MongoDB).
- Scope: `storage-api` `AlarmEventDAO`, `AlarmEventPaths`, `MemoryAlarmEventDAO`; `storage-mongodb` `MongoDBAlarmEventDAO`; `calendar-amqp` `EventAlarmHandler`. No index change, no migration.

## 2026-11-25, [Tech] A failed booking lookup retries a cross-domain resource delivery

- Decision: amends the 2026-11-24 entry "Resources are booked only from their own domain". The check for an existing booking calls `CalDavClient.calendarReportByUid` directly: only a 404 or an empty answer means no booking. Any other failure (5xx, timeout) fails the delivery, which the consumer retries and then sends to its dead letter queue, instead of skipping it as not booked.
- Decided by: agent (branch qa-findings-24-11-2026), on vttranlina's review of PR #1635, to be confirmed by Benoit Tellier (maintainer).
- Why: `retrieveRecipientEventHref` turns every error into an empty result, so a DAV 503 silently dropped valid updates of existing cross-domain bookings.
- Scope: `calendar-amqp` `ItipLocalDeliveryConsumer`. The event-path lookup used for email notifications keeps its fallback.

## 2026-11-25, [Tech] Multipart file uploads bound each part kind while decoding it

- Decision: `POST /api/files` decodes multipart bodies with Netty's `HttpPostMultipartRequestDecoder`, fed from `request.receive()`, instead of reactor-netty's `receiveForm`. Its data factory (`BoundedMultipartForm.PartBoundingDataFactory`) caps the file part at the declared size and every other field at 16 KiB as the bytes arrive (part header parameters, such as the file name, fall under the field limit). At most 16 fields are accepted before the file. The decoding runs on `Schedulers.boundedElastic()`, chunks retained and offered in order, as the decoder writes parts past 16 KiB to disk and must not block the event loop. A file larger than its declared size is now refused while it is decoded, so the error no longer reports the size actually sent (`expected: N`, without `got`).
- Decided by: agent (branch qa-findings-24-11-2026), on vttranlina's review of PR #1635, to be confirmed by Benoit Tellier (maintainer).
- Why: `receiveForm` takes a single `maxSize` for every part, so an ordinary field could fill a temporary file up to the declared file size (307,200 bytes measured with `size=2097152`) before the 16 KiB check ran on the completed field.
- Scope: `calendar-rest-api` `FileUploadRoute`, `BoundedMultipartForm`. `AttachmentUploadRoute` keeps `receiveForm`.

## 2026-11-25, [Tech] A resource whose administrators cannot be shared is rolled back

- Decision: `ResourceService.create` soft deletes the resource it just inserted when the CalDAV share of its administrators fails, then propagates the share error; a failing rollback is logged and does not hide that error. Administrators of another domain are already refused with a 400 before any write (ISSUE-1545).
- Decided by: chibenwa, [issue #1643](https://github.com/linagora/twake-calendar-side-service/issues/1643); soft delete rather than a hard delete chosen by agent (PR for #1643), to be confirmed by chibenwa
- Why: the resource was inserted in MongoDB before the share, so every failed creation (500) left one more resource behind. Soft delete is what `DELETE` does, and needs no new DAO operation.
- Scope: `calendar-dav` `ResourceService.create`, WebAdmin `POST /domains/{domain}/resources`.
  
## 2026-12-02, [Tech] A team calendar whose DAV calendar cannot be set up is rolled back

- Decision: `TeamCalendarService.create` deletes the team calendar it just inserted (`TeamCalendarRepository.delete`, then `CalDavClient.deleteCalendarHome`) when setting up its DAV calendar fails, then propagates the DAV error; a failing rollback is logged and does not hide that error. Hard delete, as team calendars have no soft delete and `DELETE` removes both. The display name is not validated upfront: any DAV failure (Sabre down, timeout) needs the rollback anyway.
- Decided by: chibenwa, [issue #1678](https://github.com/linagora/twake-calendar-side-service/issues/1678), following the resource rollback of #1643; rollback only (no display name validation) chosen by agent (PR for #1678), to be confirmed by chibenwa.
- Why: the team calendar was inserted in MongoDB before its DAV calendar was set up, so every failed creation (500) left an orphan team calendar behind, and a retry made a duplicate.
- Scope: `calendar-dav` `TeamCalendarService.create`, WebAdmin `POST /domains/{domain}/team-calendars` and the team calendar creations going through this service.

## 2026-11-24, [Tech] VALARM recipients are lower-cased

- Decision: `AlarmInstantFactory` lower-cases (`Locale.US`) the address of each VALARM `ATTENDEE`, so alarm records (`twake_calendar_alarm_events`) are keyed on the lower-cased recipient and matched by plain equality by `EventAlarmHandler`, which already looks a record up by the recipient of the alarm (2026-11-24 "An alarm record is never replaced from another calendar home"). No migration: a record written before with a mixed-case recipient is no longer matched. An update of its event adds a lower-cased record beside it instead of replacing it, so its recipient gets the stale reminder too, until that record fires its last occurrence or the event is deleted (`deleteByEventPath`); this is accepted.
- Decided by: Benoit Tellier, [issue #1636](https://github.com/linagora/twake-calendar-side-service/issues/1636) (no regex on MongoDB, no backward compatibility, addresses are lower case).
- Why: the local part of a VALARM `ATTENDEE` kept its case, so `Bob@domain` in one version of an event and `bob@domain` in the next made a second record and two reminders. A case-insensitive regex would have cost every alarm lookup the recipient index. A migration task was judged overkill: no mixed-case recipient is stored as of today.
- Scope: `storage-api` `AlarmInstantFactory`. Alarm emails go to the lower-cased address.

## 2026-11-25, [Tech] A WebAdmin request body that is the JSON literal `null` is refused with 400

- Decision: every WebAdmin route reading a JSON object body answers 400 `InvalidArgument` when the body is `null`. Routes parsing with James' `JsonExtractor` rely on it: it refuses `null` since apache/james-project@32255c6f34, and the route answers `"JSON payload of the request is not valid"`. Routes parsing with their own `ObjectMapper` go through `WebAdminRouteUtils.parseDtoBody`, and PATCH routes reading a `JsonNode` check `isObject()`: both answer `"Request body must be a JSON object"`.
- Decided by: chibenwa, [issue #1644](https://github.com/linagora/twake-calendar-side-service/issues/1644); the shared helper chosen by agent (PR for #1644), to be confirmed by chibenwa. Relying on James' `JsonExtractor` rather than double-checking it: agent, after chibenwa pointed at the James upstream change on PR #1649.
- Why: Jackson read `null` as a `null` DTO without error, which ended in a 500 carrying a NullPointerException message. James now fixes it upstream for `JsonExtractor`; a second null check behind it is dead code.
- Scope: `calendar-webadmin` routes: users, registered users, domain settings, resources, team calendars and their members, user calendars and address books, booking links.

## 2026-11-26, [Tech] A token verification error never carries the token nor the JWT library message

- Decision: the participation, booked-event and resource-participation token checks report a failed verification with a fixed message (`Invalid participation token`, `Invalid booked event token`, `JWT verification failed`): neither the token nor the java-jwt / jjwt message is copied into the exception, as `TechnicalTokenService` already does since 13cfed83.
- Decided by: Benoit Tellier, [issue #1657](https://github.com/linagora/twake-calendar-side-service/issues/1657)
- Why: these tokens come percent-decoded from the query string of public routes and their failures are logged as plain text, so anyone could write line breaks and terminal escapes into the log; the JWT libraries also copy the decoded header or payload into their messages.
- Scope: `calendar-api` `ParticipationTokenSigner`, `BookedEventTokenSigner`; `calendar-rest-api` `ResourceParticipationRoute`.

## 2026-11-28, [Architecture] A logged-out OIDC session is remembered for the token cache expiration

- Decision: `OIDCTokenCache.invalidate(sid)` records the session as logged out for the token cache expiration (`oidc.token.cache.expiration`), before reading the sid -> tokens index; a token of that session is refused (`UnauthorizedException`, 401) and evicted for that duration, even when the identity provider still vouches for it. `CaffeineOIDCTokenCache` checks the mark on every lookup (a local read) and does not bound the marks by `oidc.token.cache.maxSize` (an evicted mark would reopen the race; marks are small and expire with the cache); `RedisOIDCTokenCache` writes a `tcal_oidc_logged_out_sid_<sid>` key (`SET ... EX`) and checks it with `EXISTS` on every lookup carrying a sid, cache hits included (a token cached but missed by the logout, not yet indexed or whose eviction failed, is refused too), each command a single key awaited before the next (Redis Cluster compatible). A failed `EXISTS` lets the token through, like the rest of the cache falls back when Redis is down.
- Decided by: agent (fix of the logout / token validation race), to be confirmed by Benoit Tellier
- Why: the index only knows a token once its validation answered; a logout landing while the validation was in flight (or, for Caffeine, while an expired token was reloaded before its asynchronous removal listener unindexed it) evicted nothing, and the token kept authenticating until the cache expiration. With the mark written before the index is read, and the index written before the mark is read, one side always sees the other.
- Scope: storage-api `CaffeineOIDCTokenCache`, calendar-redis `RedisOIDCTokenCache`, the WebAdmin back-channel logout route.
  
## 2026-11-26, [Tech] Event search text is NFC-normalized at indexing and at query time

- Decision: the calendar event search brings summary, location, description and the organizer, attendee and resource common names and addresses to Unicode NFC when indexing (`CalendarEventsDocument`), and the free text query to NFC before searching (`EventSearchQuery.withNfcQuery`), in OpenSearch and in memory alike. The index mapping is unchanged and documents indexed before are not rewritten: they are fixed by their next update or a reindexing.
- Decided by: Benoit Tellier, following linagora/tmail-backend#3184 which does the same for mail search.
- Why: a decomposed (NFD) text, as some clients send, was found neither by a composed query nor by an ASCII one (`reunion`, `hel` for "Réunion Hélène"), since ASCII folding only folds precomposed letters and leaves the combining marks in the token; a composed text was not found by a decomposed query either, and a decomposed summary reached the 7 code point prefix cap sooner (each combining mark counts).
- Scope: `storage-opensearch` `CalendarEventsDocument`, `OpensearchCalendarSearchService`; `storage-api` `MemoryCalendarSearchService`, `EventSearchQuery`, `SearchTextNormalizer`.

## 2026-11-27, [Tech] The back-channel logout route never echoes the logout token in its errors

- Decision: extends the 2026-11-26 decision "A token verification error never carries the token nor the JWT library message" to the WebAdmin back-channel logout route: every logout token parse failure is reported as a fixed `Invalid logout token`, without the token and without chaining the Base64 or Jackson cause.
- Decided by: Benoit Tellier, [issue #1663](https://github.com/linagora/twake-calendar-side-service/issues/1663)
- Why: the route is public, Spark percent-decodes its form body, and James' WebAdmin logs the `IllegalArgumentException` with its cause as plain text, so anyone reaching WebAdmin could write line breaks and terminal escapes into the log; the chained decoding exceptions can quote the decoded payload.
- Scope: `calendar-webadmin` `CalendarChannelLogoutRoutes`.

## 2026-12-01, [Tech] The domain-members address book is granted to the domain principal

- Decision: since esn-sabre 2.5.0.10, the `acl` of the `domain-members` address book lists the stored group grant (`principals/domains/{domainId}`, `{DAV:}read`, not protected) instead of a protected grant to the requesting user; `CardDavClientTest` expects this. The side service reads neither `acl` nor `dav:acl` of address books, so nothing else changes.
- Decided by: agent (PR #1667, esn-sabre 2.5.0.10 bump), to be confirmed by Benoit Tellier (maintainer).
- Why: esn-sabre ISSUE-931 makes the domain-members ACL replaceable through the WebDAV `ACL` method and exposes group grants in JSON ACL responses; the grant was always to the domain, the per-user entry was synthetic.
- Scope: `calendar-dav` `CardDavClientTest`.

## 2026-11-27, [Architecture] Domain-members access uses ACLs

- Decision: WebAdmin userSearchMode updates apply ACLs before saving, with idempotent retries; a missing book is created unless the resolved mode is disabled. LDAP sync and SaaS provisioning create missing books with member read access only in enabled mode. Clearing a missing book is a no-op. For existing books, admins reapply the mode through PUT/PATCH; no automatic migration.
- Decided by: Tung, [PR #1665](https://github.com/linagora/twake-calendar-side-service/pull/1665).
- Why: control access without deleting cards or introducing a complex migration tool.
- Scope: calendar-dav, calendar-webadmin, saas-rabbitmq; esn-sabre#931.

## 2026-11-27, [Product] LDAP and SaaS synchronize contacts in every user search mode

- Decision: LDAP sync and SaaS provisioning keep domain-members contacts up to date in every user search mode, including disabled; ACLs control member read access.
- Decided by: Tung, following [chibenwa's review of PR #1665](https://github.com/linagora/twake-calendar-side-service/pull/1665#discussion_r4736851771).
- Why: keep directory data current independently of whether members may read it.
- Scope: calendar-webadmin, saas-rabbitmq.
  
## 2026-12-01, [Architecture] The Redis logout evicts the session's tokens even when recording the logout fails

- Decision: completes the 2026-11-28 decision "A logged-out OIDC session is remembered for the token cache expiration": `RedisOIDCTokenCache.invalidate(sid)` still writes the `tcal_oidc_logged_out_sid_<sid>` mark first, but a failure of that `SET` is logged and recovered on its own, and the sid -> tokens index is then read and its tokens evicted as before the mark existed. The logout route keeps answering success when the invalidation fails. A Redis ACL restricting the side service to its key prefixes must allow `tcal_oidc_hash_*`, `tcal_oidc_sid_*` and `tcal_oidc_logged_out_sid_*`.
- Decided by: Benoit Tellier, [issue #1669](https://github.com/linagora/twake-calendar-side-service/issues/1669)
- Why: the eviction was chained after the `SET` behind a single error handler, so a Redis refusing writes of new keys (`maxmemory` under `noeviction`, an ACL limited to the former prefixes) while still serving `LRANGE` and `DEL` evicted nothing, and the cached tokens of a logged-out session kept authenticating until the cache expiration.
- Scope: calendar-redis `RedisOIDCTokenCache`.

## 2026-12-01, [Product] A SaaS domain is provisioned without waiting for its DNS validation

- Decision: `SaaSDomainSubscriptionHandler` creates the domain upon any domain message, the `domain.subscription.changed` one included, whatever `dnsOwnershipValidated` and `mailDnsConfigurationValidated`. Its members get calendar and the common contacts right away; until its mail DNS is validated, the invitations and notifications sent from it may bounce, which is accepted. `DomainSubscriptionMessage.isOwnershipValidated` is gone.
- Decided by: Benoit Tellier (maintainer), on [issue #1671](https://github.com/linagora/twake-calendar-side-service/issues/1671), rather than a contacts-only domain state that keeps calendar disabled until validation.
- Why: the domain is only provisioned once its DNS ownership is validated, so until then its members could neither use calendar nor find each other through the common contacts search, which answered an empty list and kept cozy-stack from its fallback. A contacts-only state would have needed a check at every place that enables calendar (OIDC provisioning, `UserProvisioner`, the user subscription, mail sending).
- Scope: `saas-rabbitmq` `SaaSDomainSubscriptionHandler`, `DomainSubscriptionMessage`, and `SaaSUserProvisioner`, which now logs a member it skips because its domain is not provisioned yet; replaces the ownership condition of #1055; `docs/configuration/configuration.md`.

## 2026-12-01, [Infra] The app test forks get 60 minutes each

- Decision: `forkedProcessTimeoutInSeconds` of the `app` Surefire configurations (default and `ci` profile) goes from 1800 to 3600; the two reused forks and the Jenkins 3 hours build timeout are unchanged.
- Decided by: Benoit Tellier, on [PR #1672](https://github.com/linagora/twake-calendar-side-service/pull/1672), whose CI timed out three times.
- Why: the app test classes took 3409 s on Jenkins (build PR-1672 #3), about 1705 s per fork against an 1800 s limit, so a few more tests made a fork time out with every test green ("There was a timeout in the fork"); `failFast` then interrupted the module tests, whose shared SabreDAV stack the dying JVM closed, reporting webadmin failures (`MongoDB not initialized`) unrelated to the change. A third fork would add a full stack of containers to a host already running the module tests.
- Scope: `app/pom.xml`.

## 2026-12-02, [Product] A WebAdmin address book sharee of the owner's domain must be a user, except to revoke sharing

- Decision: `POST /users/{user}/addressbooks/{id}/invitee` answers `400 "Sharee not found: <address>"` and shares nothing when a sharee of the owner's domain is no user, as the calendar invitee route does since #1586. Entries revoking sharing (`dav:share-access` `4`, Sabre's `ACCESS_NOACCESS`) are not checked, so a delegation to a deleted user can still be removed. Other domains and invalid addresses are still left to Sabre. The WebAdmin documentation now gives `4` as revocation and `5` as administration, as Sabre reads them.
- Decided by: chibenwa, [issue #1676](https://github.com/linagora/twake-calendar-side-service/issues/1676); exemption of revocations chosen by agent (PR for #1676), to be confirmed by chibenwa
- Why: Sabre silently ignores a sharee resolving to no principal, so the route answered 204 while nothing was shared.
- Scope: calendar-webadmin `UserAddressBookRoutes`, `WebAdminRouteUtils`.
  
## 2026-12-02, [Tech] Unsent mails WebAdmin: no task for an unknown mail, no filter on `DELETE /unsentMails`

- Decision: `POST /unsentMails/{id}?action=resend` answers 404 `notFound` (same message as `GET /unsentMails/{id}`) and submits no task when the mail does not exist. `DELETE /unsentMails` stays unconditional and refuses the `sender`, `recipient` and `limit` query parameters with 400 `InvalidArgument`, pointing to `POST /unsentMails?action=delete` for a selective deletion. `DELETE /unsentMails/{id}` stays idempotent: 204 for an unknown id.
- Decided by: chibenwa, [issue #1677](https://github.com/linagora/twake-calendar-side-service/issues/1677); refusing the filters (rather than honouring them) and keeping the idempotent single delete chosen by agent (PR for #1677), to be confirmed by chibenwa.
- Why: a filter silently dropped on a destructive route deleted every unsent mail; the task-based delete already applies the filters with progress tracking, so a synchronous copy of it is not needed. Resending a mail another operator already removed must say it does not exist instead of starting a task that fails.
- Scope: calendar-webadmin `UnsentMailRoutes`, `docs/apis/webadmin.md`.
  
## 2026-12-02, [Product] Deleting a user's data deletes their booking links

- Decision: the user data deletion task (WebAdmin `POST /users/{username}?action=deleteData`, and the Twake Workplace user deletion events) gets a `BookingLinkDeletionTaskStep` (priority 20, after the search index and before the OpenPaaS user record) which deletes every booking link stored under the username, through a new `BookingLinkDAO.deleteAll(Username)`. Links left behind by a deletion run before this change are not cleaned up: rerun the task for those users.
- Decided by: chibenwa, [issue #1675](https://github.com/linagora/twake-calendar-side-service/issues/1675); priority and no migration chosen by agent (PR for #1675), to be confirmed by chibenwa
- Why: booking links are keyed by username, so they survived the task and came back, still pointing at the calendar of the deleted user id, when the same address was registered again, while Twake Calendar Admin tells the operator they are deleted.
- Scope: storage-api `BookingLinkDAO` (memory, MongoDB, event bus), user data deletion task.

## 2026-12-02, [Product] A SaaS domain cancellation message provisions nothing

- Decision: `SaaSDomainSubscriptionHandler` skips a domain message whose `enabled` is `false` (a `domain.subscription.changed` cancellation); a message with `enabled: true` or without `enabled` (the DNS configuration messages) still provisions the domain. An existing domain is left as is.
- Decided by: Benoit Tellier (maintainer), on the review of [PR #1672](https://github.com/linagora/twake-calendar-side-service/pull/1672#issuecomment-7335327938).
- Why: since the DNS condition is gone (#1671), a cancellation of a domain absent from Calendar would have created it, while TMail treats that message as a cancellation.
- Scope: `saas-rabbitmq` `SaaSDomainSubscriptionHandler`, `DomainSubscriptionMessage`; `docs/configuration/configuration.md`.
  
## 2026-12-02, [Architecture] `POST /api/attachments` accepts the DAV impersonation credentials Sabre forwards

- Decision: the attachment upload route gets its own authenticator, which tries a `DavImpersonationAuthenticationStrategy` before the usual strategies. It accepts Basic `<dav.admin.user>&<user>:<dav.admin.password>` (the credential `DavClient` sends to Sabre, so also what the DAV proxy sends) and authenticates as `<user>`, who must exist (401 otherwise). A wrong DAV admin password answers 401; any other login is left to the usual strategies. Other routes do not accept these credentials. The fix is on the side service, Sabre keeps forwarding the incoming `Authorization` header.
- Decided by: vttranlina, [issue #1684](https://github.com/linagora/twake-calendar-side-service/issues/1684); scoping to the attachment route and requiring an existing user chosen by agent (PR for #1684), to be confirmed by vttranlina
- Why: with `CALDAV_BINARY_ATTACHMENT_MODE=offload`, an event PUT through the DAV proxy reached Sabre with the impersonation credential, Sabre forwarded it to `/api/attachments`, `BasicAuthenticationStrategy` rejected it, and the save failed with 503. Limiting it to this route keeps the DAV admin credential from impersonating users on the rest of the REST API.
- Scope: calendar-rest-api `DavImpersonationAuthenticationStrategy`, `TDriveRestApiModule`, `AttachmentUploadRoute`; `docs/apis/tdrive-attachment-upload.md`.

## 2026-11-26, [Architecture] Twake integrations live under `twake/`, apart from the SaaS connectors

- Decision: the modules integrating Twake Workplace move out of `saas/` into `twake/`: `twake/extension` (the former `saas/twake-space`, artifact renamed from `twake-space-extension` to `twake-extension`, hosting TwakeSpace and later the other Twake Workplace integrations), `twake/drive`, `twake/meet` and `twake/saas-rabbitmq`. `saas/common-contacts-api` stays in `saas/`. Other artifact ids, Java packages and configuration properties (`twakespace.*`, ...) are kept, so that no deployment changes its configuration.
- Decided by: Benoit Tellier (maintainer), session 6af3ff61-fac3-4072-9e09-31d266a09ba3 and [PR #1661](https://github.com/linagora/twake-calendar-side-service/pull/1661); keeping the other artifact ids, packages and properties: agent, to be confirmed by Benoit Tellier.
- Why: Twake Workplace can be deployed on premise, without the SaaS connectors but with the Twake ones.
- Scope: Maven modules and folders, `app` dependencies, links to `twake/drive/README.md`.

## 2026-11-26, [Product] Event and contact creations are published as user activity

- Decision: when `twake.activity.enabled=true`, each event created in a calendar and each contact created in an address book publishes a CloudEvent 1.0 (`application/cloudevents+json`, persistent, AMQP `messageId` = CloudEvent `id`) on the `activity` topic exchange of the Twake Workplace broker, with routing key `{application}.{type}` (`calendar.eventCreated`, `contacts.contactCreated`) and type `com.twake.{application}.{type}.v1`. It carries `source` (`twake://calendar`, `twake://contacts`), `subject` (the DAV path), the extensions `twakeactor` (a mail address string) and `twakedomain`, and `data` holding `path` and `calendar` or `addressbook`. Updates and deletions publish nothing yet. Contract: [Twake activity](configuration/twake-activity.md).
- Decided by: Benoit Tellier (maintainer), session 6af3ff61-fac3-4072-9e09-31d266a09ba3: the exchange, a CloudEvent envelope, the `{application}.{type}` routing key and creations only. Agent, to be confirmed by Benoit Tellier: `data` is one object rather than an array (sabre sends one message per resource), the `id` is a UUID named after type, path and etag, `twakeactor` is a string (a CloudEvent extension cannot be an object), `contactCreated` in the singular with `addressbook` and an `addressbooks/...` path.
- Why: Twake Workplace builds its activity feed from it. The routing key lets a consumer bind `#` for everything or filter one application, where publishing on `#` itself would forbid any filter. A named `id` lets a consumer drop the duplicates of a redelivery.
- Scope: `twake/extension` `UserActivities`, `UserActivityConsumer`, `UserActivityPublisher`; `twake.activity.enabled`, `twake.activity.exchange`.

## 2026-11-26, [Product] Who the actor of a user activity is, and what tells no activity

- Decision: the actor is the user sabre names in `connectedUser`; without one, or for a technical principal, the owner of the calendar home or of the address book; when neither is a known user, nothing is published. Calendar imports (`import: true`) and the copies sabre sends for subscribed or delegated address books (`sourcePath`) publish nothing. A vCard import, which sabre does not flag, publishes one activity per contact, and an event landing in several calendars (sharing, scheduling to local attendees) may publish one activity per calendar.
- Decided by: agent (session 6af3ff61-fac3-4072-9e09-31d266a09ba3, PR for the user activity), to be confirmed by Benoit Tellier (maintainer).
- Why: the author of a delegated change is the delegate, as for the audit log; an imported calendar would flood the feed; a mirror copy repeats a change already told.
- Scope: `twake/extension` `UserActivities`.

## 2026-11-26, [Product] A user activity names the owner of the resource

- Decision: the user activity CloudEvent carries the `twakeresourceowner` extension: the mail address of the user owning the calendar home or the address book of the created resource. It is absent when that calendar or address book belongs to no user (domain address book, resource calendar). Completes "Event and contact creations are published as user activity".
- Decided by: Benoit Tellier (maintainer), session 6af3ff61-fac3-4072-9e09-31d266a09ba3; omitting it rather than publishing an empty value: agent, to be confirmed by Benoit Tellier.
- Why: `twakeactor` is who made the change; a consumer needs whose data changed to tell a delegated change, and to show the activity to the owner.
- Scope: `twake/extension` `UserActivity`, `UserActivities`.

## 2026-11-26, [Product] User activity types and routing keys follow Twake ADR-067

- Decision: replaces the type and routing key of "Event and contact creations are published as user activity". The CloudEvent `type` is `com.twake.{application}.{object}.{action}.v1` (`com.twake.calendar.event.created.v1`, `com.twake.contacts.contact.created.v1`) and the routing key is the `type`, as [Twake ADR-067](https://github.com/linagora/twake-adr/blob/main/adrs/adr-067.md#events) names and routes events. The user activity stays on the `activity` exchange, where TwakeSpace publishes its team calendar activity with the same `type` and routing key but another `data` and a `twakeorg`: consumers tell them apart by content.
- Decided by: Benoit Tellier (maintainer), session 6af3ff61-fac3-4072-9e09-31d266a09ba3, after zatteo's [review](https://github.com/linagora/twake-calendar-side-service/pull/1661#issuecomment-7197039477) on PR #1661.
- Why: one naming for every Twake Workplace event, as the ADR recommends.
- Scope: `twake/extension` `UserActivity`; consumers of the `activity` exchange.

## 2026-11-30, [Architecture] Generic Twake Workplace consumers live in `twake/extension`; `twake/saas-rabbitmq` keeps the SaaS subscriptions

- Decision: the Twake Workplace consumers that an on-premise deployment needs move from `twake/saas-rabbitmq` to `twake/extension`: settings sync (`TWPCalendarSettingsModule`, `CalendarSettingUpdater`), user creation (`TWPCalendarUserCreationModule`, `TWPUserCreation*`), user deletion (`TWPCalendarUserDeletionModule`), user provisioning (`SaaSUserProvisioner`) and the common contacts sync (`contact/`). `twake/saas-rabbitmq` keeps only the SaaS domain and user subscriptions (`TWPCalendarSubscriptionModule`, `SaaS*SubscriptionHandler`, `SaaSCalendarSubscriptionDeserializer`, `*SubscriptionMessage`, `SaasFeatures`) and depends on `twake-extension`. `saas/common-contacts-api` moves to `twake/common-contacts-api`, `saas/` is gone. Java packages, artifact ids and properties are kept.
- Decided by: Benoit Tellier (maintainer), [PR #1661](https://github.com/linagora/twake-calendar-side-service/pull/1661).
- Why: only the subscriptions are SaaS specific; a Twake Workplace deployed on premise also syncs settings, users and common contacts.
- Scope: `twake/extension`, `twake/saas-rabbitmq`, `twake/common-contacts-api` Maven modules; `calendar-webadmin` now depends on `twake-extension`.

## 2026-11-30, [Tech] The user activity `id` includes the sync token sabre sends with a contact

- Decision: the `id` of a user activity is a UUID named after the type, the path, the etag and, when the sabre message carries one, the `syncToken` of the collection. Sabre sends it with `sabre:contact:created`, not with `calendar:event:created`: the id of an event activity is unchanged and picks the sync token up once sabre sends it.
- Decided by: Benoit Tellier (maintainer), [review of PR #1661](https://github.com/linagora/twake-calendar-side-service/pull/1661#pullrequestreview-6107750889).
- Why: the sabre etag is content based, so a contact deleted then recreated at the same path with the same content had the same `id`, and a consumer deduplicating by `id` dropped the second creation. The sync token grows with each change of the address book and is in the message, so a redelivery keeps its `id`.
- Scope: `twake/extension` `UserActivities`, `ResourceChange`; `docs/configuration/twake-activity.md`.

## 2026-12-02, [Tech] The date changes of an email notification name the zone by the event's TZID

- Decision: the `timezone` of a `dtstart` / `dtend` change in the email notification message is the `TZID` the event writes the date with (DTSTART's for a DTEND given by a DURATION); only a date without TZID uses the id of its parsed zone (`Z` for UTC).
- Decided by: agent fixing the twake-calendar-integration-tests failure of [PR #457](https://github.com/linagora/twake-calendar-integration-tests/pull/457), to be confirmed by Benoit Tellier (maintainer).
- Why: since ISSUE-1536 the dates are read in the zone ical4j parses, which for an embedded VTIMEZONE has a generated id (`ical4j~<uuid>`) that the mail templates cannot use; the TZID is what esn-sabre sent before.
- Scope: `calendar-amqp` `CalendarDiffCalculator`.

## 2026-12-04, [Tech] Calendar attachment offloading is tested through a reusable cozy-stack extension

- Decision: `DockerCozyStackExtension` in the Drive module's test-JAR manages the cozy-stack image pinned in tmail-backend PR #3221, CouchDB 3.5.2 and a token broker returning CLI-issued tokens, creates and destroys a fresh instance per test, and is reused by Calendar attachment import tests written as Given/When/Then scenarios against real storage and public permissions.
- Decided by: Tung Tran, Codex chat, 2026-12-04, requesting Benoit's cozy-stack setup and a reusable extension following the existing test fixtures.
- Why: mocked Drive responses cannot establish that uploaded files and public links work with cozy-stack; a shared fixture avoids duplicated setup and isolates test data.
- Scope: twake/drive test fixtures and calendar-rest-api attachment import tests.

## 2026-12-04, [Architecture] The Drive instance is never guessed from the email: the `local-part` resolver is removed

- Decision: `LocalPartTDriveInstanceResolver`, `twp.drive.instance.resolver=local-part` and `twp.drive.local-part.domain` are removed; only the resolvers reading the real mapping remain (`cloudery`, the default, and `ldap`). `twp.drive.instance.resolver=local-part` fails at startup with a message pointing to `cloudery` or `ldap` instead of falling back to another resolver; `twp.drive.local-part.domain` is ignored. A resolved hostname must be a valid multi-label hostname, and the public URL `{instanceLabel}` / `{instanceSuffix}` split it on its first dot. `twake/drive/README.md` documents only the remaining resolvers, without a migration section for `local-part`.
- Decided by: vttranlina, [issue #1692](https://github.com/linagora/twake-calendar-side-service/issues/1692) and [PR #1693 review](https://github.com/linagora/twake-calendar-side-service/pull/1693#discussion_r4798218075) (no migration section in the README); first-dot split and ignoring the leftover domain property chosen by agent (PR for #1692), to be confirmed by vttranlina
- Why: the provisioned hostname does not follow the local-part rule (`btellier.ext@abc.com` lives on `btellierextvsorae9c796.twake.app`, not `btellierext.twake.app`) and distinct emails can collide on the same slug, so the guess could send attachments to the wrong instance.
- Scope: twake/drive `TDriveConfiguration`, `TDriveModule`, `TDriveAttachmentStore`, `TDriveApiClient`, `twake/drive/README.md`, `app/src/main/conf/configuration.properties`.

## 2026-12-04, [Tech] Live search indexing computes each field as the reindexing does

- Decision: `EventFieldConverter`, which indexes the jCal Sabre publishes, gives every field of a search document the value `EventFields.fromVEvent` gives it from the ICS of the same event (the WebAdmin reindexing): the reindexing, which reads the ICS through ical4j and `EventParseUtils` like the rest of the side service, is the reference, and the live converter reuses `EventParseUtils` rules where it can. A RECURRENCE-ID makes an override whatever the order of the properties, even next to an RRULE.
- Decided by: agent (PR fixing the twake-qa fuzzing scenario 34 findings, jCal vs ICS indexing differential), to be confirmed by Benoit Tellier (maintainer).
- Why: the two paths write the same documents; any difference makes the index change after a reindex, and a difference in the UID or the recurrence id changes the document id, duplicating events in search.
- Scope: `calendar-amqp` `EventFieldConverter`, `EventProperty`.

## 2026-12-04, [Tech] The recurrence id of a search document is the RECURRENCE-ID ical4j writes

- Decision: completes "Live search indexing computes each field as the reindexing does" (same day): the `recurrenceId` of a search document, part of its id, is the RECURRENCE-ID value ical4j writes from the ICS, in the basic format of RFC 5545 (`20250319`, `20250319T100000Z`, local `20250319T100000` for a TZID, moved past a DST gap as ical4j moves it); the live indexing converts the jCal value to it. Documents indexed live before keep their id until a reindexing, which `upgrade-instructions.md` asks for.
- Decided by: agent (PR fixing the twake-qa fuzzing scenario 34 findings), to be confirmed by Benoit Tellier (maintainer).
- Why: the reindexing and the iTIP and alarm code already use the ICS value; the jCal format gave an occurrence indexed by both paths two documents, shown twice by search.
- Scope: `calendar-amqp` `EventFieldConverter`; search document ids of `storage-opensearch` and `MemoryCalendarSearchService`.

## 2026-12-04, [Tech] An ICS parameter value holding a double quote is read back from the form ical4j writes

- Decision: before ical4j parses an ICS, `CalendarUtil.parseIcs` quotes an unquoted parameter value holding the RFC 6868 escape `^'` (as it already quotes one holding a backslash), so `X-A=^'`, which ical4j writes for the value `"`, reads back as `"` instead of failing the parse. An import keeps such a value rather than refusing it.
- Decided by: agent (PR fixing the twake-qa fuzzing scenario 33 findings), to be confirmed by Benoit Tellier (maintainer).
- Why: ical4j removes the quotes of a value after decoding its RFC 6868 escapes, also from an unquoted value: the ICS an import wrote, and every later parse of the stored event, failed with a `StringIndexOutOfBoundsException`. Fixing the reading also covers events already stored that way. ical4j still misreads a literal `^'` written as `^^'`; not addressed.
- Scope: `calendar-api` `ParameterBackslashes`, hence every ICS the side service reads.

## 2026-12-04, [Tech] An offloaded attachment keeps a file name holding double quotes; one ical4j cannot write back is refused

- Decision: the Drive offload of an imported inline ATTACH writes back the X-FILENAME of the uploaded file exactly, double quotes included (the name is quoted before ical4j's `XParameter`, which removes the outer quotes of its value). Before any upload it refuses (`IllegalArgumentException`, the event is a failed import item) a name holding `^'` or `^n`, which ical4j cannot write in a form it reads back.
- Decided by: agent (PR fixing the twake-qa fuzzing scenario 33 findings), to be confirmed by Benoit Tellier (maintainer).
- Why: a name `"` failed after its upload, leaving an orphan file in the user's Drive, and a name `"x"` was written back as `x`. Keeping the quote rather than refusing it keeps the import rules aligned with `POST /api/attachments`, which accepts it; the parse fix of the same day reads the `^'` ical4j writes for it.
- Scope: `calendar-rest-api` `ImportAttachmentOffloader`.

## 2026-12-04, [Tech] A cal-address is read by one parser, the reindexing's, also for live indexing

- Decision: completes "Live search indexing computes each field as the reindexing does" (same day): the live indexing reads an ORGANIZER or ATTENDEE as the reindexing does, through `EventParseUtils#getEmail` applied to the value ical4j gives the property (`new Organizer(text).getValue()`, which URI-encodes what a URI cannot hold). A percent-encoded address (`mailto:x%40example.org`, `mailto:Name%20%3Cx@example.org%3E`) is thus decoded on both paths, and a doubled prefix (`mailto:mailto:x@example.org`) is dropped on both. The percent-decoded fallback tries `MailAddress` before mime4j's `LenientAddressParser`, which truncates an address holding non-ASCII characters.
- Decided by: agent (PR fixing the twake-qa fuzzing scenario 34 findings), to be confirmed by Benoit Tellier (maintainer).
- Why: the two parsers disagreed on percent-encoded and doubly prefixed addresses since ISSUE-401, so a participant showed in search only before or only after a reindex. The doubled prefix is not a valid `mailto` URI; real clients send percent-encoded ones (ISSUE-401).
- Scope: `calendar-amqp` `EventProperty`; `storage-api` `EventParseUtils`.

## 2026-12-04, [Tech] An ICS parameter value starting with `=` is read back from the form ical4j writes

- Decision: completes "An ICS parameter value holding a double quote is read back from the form ical4j writes" (same day): `CalendarUtil.parseIcs` also quotes an unquoted parameter value starting with `=`, so `X-FILENAME==:https://…`, which ical4j writes for the name `=`, reads back as the name `=` and the URI. The offload and the import keep such a name rather than refusing it.
- Decided by: agent (PR fixing the twake-qa fuzzing scenario 33 findings), to be confirmed by Benoit Tellier (maintainer).
- Why: ical4j reads that `=` as a separator and loses the rest of the line: the ATTACH of an offloaded file, or of an imported URI, no longer pointed to the file. `=` is a valid parameter character (RFC 5545 SAFE-CHAR), and fixing the reading also covers events already stored that way.
- Scope: `calendar-api` `ParameterBackslashes`, hence every ICS the side service reads.

## 2026-12-04, [Tech] An FMTTYPE that is not a `type/subtype` media type is kept as written

- Decision: `CalendarUtil.parseIcs` reads an FMTTYPE parameter whose value is not exactly `type/subtype` (`a/b/c`, `//x`, `/`, `E/`, `x`) as a plain parameter holding the value as written (`LenientFmtType`), instead of ical4j's `FmtType`, which keeps the first two parts of the value. A `type/subtype` value is still an `FmtType`. The import stores such a value as written; the Drive offload refuses it as a MIME type before any upload, as it refused other invalid ones. It is written back as ical4j writes an `FmtType`: quoted when it holds `;`, `:` or `,`, and with a `"` written `^'` (RFC 6868), so it is read back as the same single parameter.
- Decided by: agent (PR fixing the twake-qa fuzzing scenario 33 findings), to be confirmed by Benoit Tellier (maintainer).
- Why: ical4j rewrote `a/b/c` as `a/b`, so an offloaded file got a content type it did not declare, and `//x` as `/`, which its own parser then fails on: every later read of the stored event failed. Refusing the value instead would have made the events already stored with it unreadable; keeping it changes nothing for sabre, which does not validate FMTTYPE.
- Scope: `calendar-api` `CalendarUtil`, `LenientFmtType`, hence every ICS the side service reads.

## 2026-12-04, [Tech] A TZID defined by several VTIMEZONEs resolves to the first one

- Decision: when a calendar defines a custom TZID several times, `CalendarUtil.CustomizedTimeZoneRegistry` registers the first definition it accepts and skips the later ones, so every read of the ICS (reindexing, iTIP, alarms, import) and the live indexing (`JCalTimeZones`, which parses the VTIMEZONEs through it) resolve the TZID to that first definition.
- Decided by: agent (PR fixing the twake-qa fuzzing scenario 34 findings), to be confirmed by Benoit Tellier (maintainer).
- Why: ical4j keeps every definition under a random internal id and resolves the TZID to whichever its `HashMap` iterates first: the same ICS gave a date one offset or another from one parse to the next, and the live indexing and the reindexing could disagree. The first definition is consistent with the first of a repeated property winning.
- Scope: `calendar-api` `CalendarUtil.CustomizedTimeZoneRegistry`; `calendar-amqp` `JCalTimeZones`.

## 2026-12-06, [Tech] The JSON bodies of the authenticated routes are capped at 1 MiB; the DAV proxy drops GET, HEAD and DELETE bodies

- Decision: replaces "The authenticated routes that aggregate their body are left unchanged" in "The DAV proxy authenticates first and streams the request body; the booking route body is capped at 64 KiB" (2026-11-23): every authenticated route reading a JSON body (`/api/configurations` POST, PUT and PATCH, `/api/import`, the calendar, contact and people searches, booking link creation and patch, event token creation) and the common contacts API search read it through `BoundedRequestBody.AUTHENTICATED_JSON` (1 MiB), whether announced by `Content-Length` or counted on a chunked body. Beyond, `CalendarRestApiServer` and `CommonContactsApiServer` answer 413 `PayloadTooLarge`. The configuration routes log the size of a body they cannot parse, not the body. `DavProxy` forwards no body, nor `Content-Length`, for GET, HEAD and DELETE.
- Decided by: agent (branch security/dependency-review-20261205), to be confirmed by Benoit Tellier (maintainer), on the twake-qa deep dependency reviews of jackson-databind (SEV-1) and reactor-netty-http (SEV-2), 2026-12-05.
- Why: `receive().aggregate()` keeps every chunk with no limit, so any account holder could exhaust the JVM memory of the whole service with one multi-GB body; reactor-netty's client collects the whole body of a GET, HEAD or DELETE before sending it, so the streaming proxy buffered those. 1 MiB is far above any legitimate request of these routes (the import body only names an uploaded file) while one request can no longer threaten the heap.
- Scope: `calendar-rest-api` routes listed above, `BoundedRequestBody`, `CalendarRestApiServer`, `DavProxy`; `twake/common-contacts-api` `CommonContactsSearchRoute`, `CommonContactsApiServer`.

## 2026-12-06, [Tech] Reactor-netty server meters are tagged with the route template, and capped like client meters

- Decision: when `james.jmap.reactor.netty.metrics.enabled` is set, the `uri` tag of the reactor-netty server meters is the template of the route serving the path (`RouteTemplateUriTag`: the path of an `Endpoint` equal to it first, else the first template matching it, such as `/api/booking-links/{bookingLinkPublicId}`), `/dav/*` for the DAV proxy and `UNKNOWN` otherwise, instead of the raw path. As defence in depth, `CalendarRestApiServer` also registers `maximumAllowableTags` (100 `uri` values, then deny) for the `reactor.netty.http.server` prefix, not only for the client one.
- Decided by: Benoit Tellier (maintainer), review of PR #1708 (route templates, cap kept as defence in depth), on the twake-qa deep dependency review of reactor-netty-http (SEV-1), 2026-12-05.
- Why: the server meters were tagged with the raw request path, before routing and authentication, so an anonymous client requesting random paths created meters that are never evicted until the heap ran out; per raw path they were also of no use. The route template bounds them by construction and groups them per endpoint (the method and status are separate tags); the cap stays should a template ever not bound them. The James timers named after each route class are unchanged.
- Scope: `CalendarRestApiServer`, `RouteTemplateUriTag`. The same mismatch lives in James' `JMAPServer`.

## 2026-12-06, [Tech] Contact vCards are bounded before jscontact-tools converts them, and JSPROP cannot shadow JSContact members

- Decision: `VCardToJSContact.convert` refuses (`CardException`) a vCard with more than 1,000 properties or more than 100 name components (summed over its N properties, the given name counted per comma); the contact event is then not published, and a collected contact is not read. `CommonContactEventConverter` removes, before converting, every `JSPROP` whose `JSPTR` does not end with a vendor-prefixed name (containing `:`, RFC 9553 §1.8.1): `JSPTR=uid`, `@type`, `name/full`... are dropped, `JSPTR="example.com:color"` is kept.
- Decided by: agent (branch security/dependency-review-20261205), to be confirmed by Benoit Tellier (maintainer), on the twake-qa deep dependency review of jscontact-tools 2.1.0 (SEV-1 and SEV-2), 2026-12-05.
- Why: jscontact-tools 2.1.0 converts in quadratic time in the name components and in the grouped and extension properties, so one card of a few hundred KB stored over CardDAV held a common contact worker for minutes; and it turns any JSPROP into an extension serialized after the declared members, so `JSPTR=uid` replaced the payload `uid`, `@type` and `name.full` published to `twake:contacts:common`. No legitimate contact comes close to these bounds; only vendor extensions are legitimate JSPROP names a member cannot have.
- Scope: `twake/extension` `VCardToJSContact` (common contact events, collected contacts), `CommonContactEventConverter`.
  
## 2026-12-07, [Product] An OIDC user of a domain absent from Calendar gets a 403 `DomainNotProvisioned`

- Decision: when OIDC user provisioning fails because the domain of the user does not exist in Calendar (`DomainNotFoundException`), the REST API (DAV proxy included) answers `403` with the error body `{"error": {"code": 403, "type": "DomainNotProvisioned", "message": "Calendar is not enabled for your domain.", "details": "Domain <domain> is not provisioned in Calendar"}}`, logged as a warning instead of an error. The domain is never created from an OIDC login. Other provisioning failures (MongoDB, user name resolution) keep answering `500`. The `503` asked for a domain entitled to Calendar but whose provisioning is pending is not implemented: the side service has no record of such an entitlement, so a missing domain always reads as not enabled.
- Decided by: vttranlina, [issue #1711](https://github.com/linagora/twake-calendar-side-service/issues/1711); error body in the existing `ErrorResponse` envelope (rather than the flat object of the issue) and no `503` chosen by agent (PR for #1711), to be confirmed by vttranlina
- Why: a generic `500`, repeated at each request, neither told the client that Calendar is unavailable for its domain nor told operators it was not an infrastructure failure.
- Scope: calendar-rest-api `OidcEndpointsInfoResolver`, `CalendarRestApiServer`, `DomainNotProvisionedException`, `ErrorType`; `docs/apis/errorTypes.md`, `docs/features.md`.

## 2026-12-07, [Tech] The alarm consumer skips calendar objects without VEVENT

- Decision: `EventAlarmHandler` returns without doing anything, logging at debug level, when the object of a create, update or delete message has no VEVENT (e.g. a VTODO), before looking up its owner, fetching it from DAV or touching alarm records. A VEVENT without UID still logs the "Event UID not found" error. The VEVENT presence check only reads the component names, never deserializes properties: an unparseable DTSTART must not prevent a delete from removing alarm records (vttranlina, PR #1710 review).
- Decided by: vttranlina, [issue #1709](https://github.com/linagora/twake-calendar-side-service/issues/1709); skipping at the message level (create, update and delete alike) chosen by agent (PR for #1709), to be confirmed by vttranlina
- Why: only VEVENT alarms are scheduled (`AlarmInstantFactory`), so such an object has no alarm record; its update looked one up by a VEVENT UID it does not have and logged a misleading error, and its delete failed the message.
- Scope: calendar-amqp `EventAlarmHandler`, `CalendarAlarmMessageDTO`. Same rule as the indexer (`EventIndexerConsumer`).

## 2026-12-07, [Product] The WebSocket ticket routes answer 403 `DomainNotProvisioned` too

- Decision: extends the 2026-12-07 decision "An OIDC user of a domain absent from Calendar gets a 403 `DomainNotProvisioned`" to `POST /ws/ticket` and `DELETE /ws/ticket/{ticket}`: they answer the same `403` `DomainNotProvisioned` body, logged as a warning, and never create the domain. `CalendarTicketRoutes` authenticates the request once before delegating to the inherited TMail `TicketRoutes`: a `DomainNotProvisionedException` propagates to the shared error handler of `CalendarRestApiServer`, while any other outcome (session or error) is replayed to `TicketRoutes` through the Reactor context, so its other responses (`401`, `403`, `500` problem details) are unchanged. `TicketRoutes` in tmail-backend is left untouched.
- Decided by: vttranlina, [issue #1713](https://github.com/linagora/twake-calendar-side-service/issues/1713); authenticating in `CalendarTicketRoutes` rather than changing tmail-backend chosen by agent (PR for #1713), to be confirmed by vttranlina
- Why: `TicketRoutes` turns every unknown error into a `500` before it reaches the shared handler, so the frontend could not get a ticket to open the WebSocket and operators saw an unexpected error for each attempt.
- Scope: calendar-rest-api `CalendarTicketRoutes`.

## 2026-12-08, [Tech] `JwtVerifier` never puts the token in its failure message

- Decision: extends the 2026-11-26 decision "A token verification error never carries the token nor the JWT library message" to the shared `JwtVerifier`: a token that no configured key verifies fails with the fixed message `Invalid JWT token` (`JwtVerifier.INVALID_JWT_MESSAGE`), without the token and without a cause. The technical token path (`TechnicalTokenService`, fixed in 13cfed83) is unchanged. The upstream java-jwt behaviour (decoded header or payload copied into `JWTDecodeException`) is not patched here; the console log pattern is left unchanged.
- Decided by: chibenwa, [issue #1705](https://github.com/linagora/twake-calendar-side-service/issues/1705); fixing at the `JwtVerifier` source rather than only in its callers chosen by agent (PR for #1705), to be confirmed by chibenwa
- Why: every current caller already replaces the message, but the verifier is shared and handles tokens from public routes; a new caller logging it as is would let anyone write line breaks and terminal escapes into the log, and leak a bearer token.
- Scope: `calendar-api` `JwtVerifier`.

## 2026-12-08, [Product] Importing into the domain address book creates it when it is missing

- Decision: `POST /domains/{domain}/addressbooks/dab?action=import` creates the `dab` address book of the domain when Sabre does not list it (`CardDavClient.createDomainAddressBook`, technical token of the domain: `dav:acl` `{DAV:}read` for the domain members, `type` `group`, `state` `enabled`; an "already exists" answer counts as success) instead of answering `404 Address book does not exist`. The body is parsed first, so an import holding no contact answers 400 without creating it. Any other missing address book id still answers 404; export, count, clear and `copyfrom` still require `dab` to exist.
- Decided by: Benoit Tellier (maintainer), 2026-12-08 session (import into `dab` of mintshelter.twake-demo.app answered 404); ACL and properties copied from the test helper by agent, to be confirmed by Benoit Tellier.
- Why: esn-sabre provisions only the `contacts` and `collected` address books (`Esn::ensureDefaultAddressBooks`) and the side service never created `dab`, so on a domain without one the documented import route could never succeed short of a hand-made call to Sabre with the technical token.
- Scope: `calendar-dav` `CardDavClient`; `calendar-webadmin` `DomainAddressBookRoutes`; `docs/apis/webadmin.md`.

## 2026-12-09, [Architecture] The Twake Workplace RabbitMQ connection comes from tmail's `TWPRabbitMQModule`

- Decision: when `twp.settings.enabled=true` (which every other Twake Workplace feature requires), `TwakeCalendarMain.chooseTWPCalendarSetting` installs tmail's `TWPRabbitMQModule` (`data-rabbitmq`), which provides `TWPCommonRabbitMQConfiguration` and the `@Named("twp")` `RabbitMQConfiguration`, `SimpleConnectionPool`, `ReactorRabbitMQChannelPool`, `Sender` and `ReceiverProvider`. It is installed once there, and not by each feature module, since Guice refuses duplicated bindings.
- Decided by: Benoit Tellier (maintainer), 2026-12-09 session (origin/main broken: 90 integration tests failing on Guice `MissingImplementation` for `@Named("twp")`); placement chosen by agent, to be confirmed by Benoit Tellier.
- Why: tmail moved these bindings out of `TWPSettingsRabbitmqModule` (`tmail-saas-rabbitmq`) into a standalone `TWPRabbitMQModule` in its `1.0.0-SNAPSHOT`, so the side service no longer got them for free and no TWP consumer or publisher could be injected.
- Scope: `app` `TwakeCalendarMain`.

## 2026-12-09, [Tech] The domain-wide user data deletion task exposes its details and belongs to its domain

- Decision: the side service registers James' `DeleteUsersDataOfDomainTaskAdditionalInformationDTO` (default and `webadmin-dto` sets) so that the task submitted by `POST /domains/{domain}?action=deleteData` reports `domain`, `successfulUsersCount`, `failedUsersCount`, `failedUsers` and `timestamp`, and binds a `TaskBelongsToDomainPredicate` so that it is listed under `/domains/{domain}/tasks`; same handling as the per-user `DeleteUserDataTask`.
- Decided by: chibenwa, [issue #1726](https://github.com/linagora/twake-calendar-side-service/issues/1726); the domain predicate chosen by agent (PR for #1726), to be confirmed by chibenwa
- Why: `DomainsRoutes` was bound without the DTO of the task it submits, so its details were `null` and the admin console could not name the target domain.
- Scope: `app` `DeleteUserDataRoutesModule`.

## 2026-12-10, [Tech] User erasure deletes the cards of the system address books by their stored name

- Decision: `DavContactDeletionTaskStep` lists the cards of the `contacts` and `collected` books with an etag-only `addressbook-query` REPORT (`CardDavClient.listUserContactHrefs`) and deletes each one by its href (`CardDavClient.deleteUserContact`, 404 counted as done), instead of exporting the book and deleting `<UID>.vcf`. A failing card does not stop the others: the step fails at the end with the hrefs left, and a failing address book does not stop the other books. Each card is still deleted through CardDAV, so Sabre emits `sabre:contact:deleted` for it.
- Decided by: chibenwa, [issue #1731](https://github.com/linagora/twake-calendar-side-service/issues/1731); per-card DELETE (remediation 1-2) preferred by agent over a new esn-sabre "clear address book" operation (remediation 3), to be confirmed by chibenwa
- Why: CardDAV stores a card under the name its client chose, which need not be its UID: cards written by other clients, or without a UID, answered 404 and survived the erasure of their owner (GDPR Art. 17).
- Scope: `calendar-dav` `DavContactDeletionTaskStep`, `CardDavClient`, `AddressBookReportXmlResponse`; `upgrade-instructions.md`.

## 2026-12-10, [Tech] Unsent mails past their retention are purged by a dedicated WebAdmin task, called periodically

- Decision: `POST /unsentMails?action=purge[&olderThan=30d]` submits a `purge-unsent-mails` task deleting, without sending them, the unsent mails created strictly before `now - olderThan` (default 30 days, at most 36500 days, a bare number read as days, the cutoff truncated to the millisecond as MongoDB stores it); it refuses the `sender`, `recipient` and `limit` filters, and the other unsent mails routes refuse `olderThan` rather than silently dropping it. Deployments call it periodically (a CronJob of the Helm chart). No TTL index, no retention setting, and reads are left unchanged.
- Decided by: chibenwa, [issue #1733](https://github.com/linagora/twake-calendar-side-service/issues/1733), in place of the TTL index of PR #1736
- Why: the expiry must not piggyback on existing operations (startup, reads); a dedicated task is visible, auditable (deleted count in its details) and scheduled by the deployment.
- Scope: `storage-api` `UnsentMailQuery.createdBefore`; `storage-mongodb` `MongoDBUnsentMailRepository`; `calendar-webadmin` `UnsentMailRoutes`, `UnsentMailPurgeTask`.

## 2026-12-11, [Tech] Calendar ignores the removal of a SaaS plan override

- Decision: `TWPCalendarSubscriptionModule` gives tmail's `SaaSSubscriptionConsumer` a handler that acknowledges and ignores the `subscription.override.removed` messages.
- Decided by: chibenwa, 2026-12-11 session (origin/main broken by linagora/tmail-backend@f6d4ea3060)
- Why: tmail made that handler mandatory. It drops the storage quota and the rate limits of the user, which Calendar does not have.
- Scope: `twake/saas-rabbitmq` `TWPCalendarSubscriptionModule`.

## 2026-12-11, [Infra] The tmail-backend version is pinned by a git submodule

- Decision: the CI builds the tmail snapshots from the `tmail-backend` submodule, no longer from the latest `master`. The `update-tmail-submodule.yml` GitHub action opens a pull request when tmail moves, daily or on demand. The submodule is for the CI: developers and agents initialize it only when the compilation fails on a tmail incompatibility.
- Decided by: chibenwa, 2026-12-11 session; the daily schedule chosen by agent, to be confirmed by chibenwa
- Why: a change of tmail broke `main`, the release tags and every pull request at once; now only the update pull request breaks. Tags become rebuildable against the tmail they were released with (not those before this decision).
- Scope: `.gitmodules`, `Jenkinsfile`, `.github/workflows/update-tmail-submodule.yml`, `AGENTS.md`, `docs/run/run-cli.md`.

## 2026-12-10, [Tech] The sync change logs are pruned by a WebAdmin task calling a global Sabre route

- Decision: `POST /syncChanges?action=prune` submits a `prune-sync-changes` task making one call to Sabre's `POST /changelogs?action=prune`, authenticated with the DAV admin credentials alone (no impersonation, `SyncChangeLogClient`), which prunes every calendar and address book. Sabre owns the retention (`SABRE_CALENDAR_CHANGES_RETENTION_IN_DAYS`, `SABRE_ADDRESSBOOK_CHANGES_RETENTION_IN_DAYS`, 90 days by default) and the watermark that makes stale sync tokens resync. The task fails when Sabre fails. Deployments call the route periodically (a CronJob of the Helm chart).
- Decided by: chibenwa (an explicit route on Sabre, proxied by a WebAdmin task, rather than the periodic loop of esn-sabre#999; a global route with the admin credentials rather than one call per user, which covered neither domain, resource nor team calendar collections)
- Why: change logs name the items of the collections; bounding their retention must not piggyback on Sabre startup, and is scheduled and audited (task details) like the other WebAdmin maintenance.
- Scope: `calendar-dav` `DavClient`, `SyncChangeLogClient`, `DavModule`; `calendar-webadmin` `SyncChangeLogRoutes`, `SyncChangeLogPruneTask`.

## 2026-12-10, [Tech] The user data deletion drops the sync change logs of the user's collections

- Decision: a `DavSyncChangeLogDeletionTaskStep` (priority 4, after the other DAV steps and before the OpenPaaS user record) calls Sabre's `DELETE /changelogs/{userId}`, impersonating the user, which deletes every change of the calendars and address books the user owns. Collections owned by a domain, a resource or a team calendar keep their changes until the periodic pruning.
- Decided by: chibenwa; the step, its priority and the Sabre route chosen by agent, to be confirmed by chibenwa
- Why: the DAV steps keep the primary calendar and the system address books and delete their items one by one, which logs a change per item: the change logs of a deleted user stayed, and grew.
- Scope: `calendar-dav` `DavSyncChangeLogDeletionTaskStep`, `DavModule`.

## 2026-12-10, [Product] A change of a registered user's address follows to their booking links, uploads and domain member card

- Decision: the WebAdmin `PATCH /registeredUsers?id=` and `PATCH /domains/{domain}/registeredUsers?id=` go through `RegisteredUserUpdateService`: when the address changes, the booking links (`booking_links.username`, public ids kept) of the previous address are moved to the new one, its uploaded files (`twake_calendar_uploaded_files`, short lived pending an import) are deleted rather than moved, and the domain member cards of the previous address are replaced by a single card of the new address, carrying the names of the edit and keeping the telephone and extended properties of the previous card (written before the previous cards are deleted; a user without card keeps having none). Booking links stay keyed by address (option 1 of the issue), not by OpenPaaS id.
- Decided by: chibenwa, [issue #1732](https://github.com/linagora/twake-calendar-side-service/issues/1732); uploads deleted rather than moved by chibenwa (PR #1737 review); the card content and the choice of option 1 by agent (PR for #1732), to be confirmed by chibenwa
- Why: only the `users` row was rewritten, leaving booking links unmanageable by their owner and out of reach of a later erasure by the new address (GDPR Art. 16, 5(1)(d), 17), and colleagues inviting a stale address. Re-keying by id needs a migration for no gain once the address change is carried.
- Scope: `calendar-webadmin` registered user routes, `BookingLinkDAO.reassign`, `UploadedFileDAO.deleteFiles`. Not covered: the admin dialog note on past events and invitations (twake-mail-admin), and the task listing orphan booking links of past address changes.
  
## 2026-12-10, [Product] Deleting a user's data deletes their settings, secret links and unsent mails

- Decision: the user data deletion task (WebAdmin `POST /users/{username}?action=deleteData`, and the Twake Workplace user deletion events) gets three more steps, all before the OpenPaaS user record (priority 1000) since they resolve the user's id from it: `UserConfigurationDeletionTaskStep` (30) deletes the user's `configurations` document through `UserConfigurationDAO.delete(Username)`; `SecretLinkDeletionTaskStep` (40) deletes every secret link of the user through `SecretLinkStore.deleteAll(Username)`; `UnsentMailDeletionTaskStep` (50) deletes the unsent mails the user sent, then removes the user from the envelope recipients of the other unsent mails through `UnsentMailRepository.removeRecipient`, which deletes a mail left without recipient. Unsent mails keep the addresses as received, and MongoDB compares them ignoring their case (collation), as `MailAddress` and the memory implementation do; this also applies to the `sender` and `recipient` filters of the unsent mails routes. The MIME content of a mail kept for its other recipients is not rewritten: it is what those recipients are still due to receive. Data left behind by a deletion run before this change is not cleaned up by this change (no orphan-cleanup task yet); the steps of the calendar admin (`twake-mail-admin`) are to be updated in that repository.
- Decided by: chibenwa, [issue #1734](https://github.com/linagora/twake-calendar-side-service/issues/1734); the `Username`-keyed DAO methods, the priorities, keeping the MIME of shared mails and deferring the orphan cleanup chosen by agent (PR for #1734), to be confirmed by chibenwa; mixed-case addresses reported by vttranlina in review (PR #1735), the collation chosen by agent
- Why: these records outlived the account (GDPR Art. 5(1)(e), Art. 17): settings and ICS feed tokens keyed by the user id, and full copies of the invitations the user sent or should have received.
- Scope: storage-api `UserConfigurationDAO`, `SecretLinkStore`, `UnsentMailRepository` (memory, MongoDB), user data deletion task, `docs/apis/webadmin.md`.

## 2026-12-12, [Product] An attendee of a hosted domain added through an event token is always needing action

- Decision: `POST /api/events/addAttendee` keeps the requested `participationStatus` (`ACCEPTED`, `TENTATIVE`) only for addresses of domains the platform does not host. An address whose domain is a Calendar domain (`OpenPaaSDomainDAO`), so a user or a resource, is added as `NEEDS-ACTION` whatever was requested; the request still answers 204, and the invitation is mailed as before. External self-registration (twake-calendar-frontend#2288) is unchanged.
- Decided by: chibenwa, [issue #1752](https://github.com/linagora/twake-calendar-side-service/issues/1752) (the "at minimum" remediation); the domain-level check rather than a user and resource lookup, and the silent downgrade rather than a 400, chosen by agent (PR for #1752), to be confirmed by chibenwa
- Why: the route is anonymous and nothing ties the address to the caller. A forged `ACCEPTED` for a local user landed in their own calendar as accepted and armed its reminders (`AlarmInstantFactory` alarms only accepted attendees), without them ever answering. Elsewhere a status is only set with a proof of ownership (signed participation tokens). The domain check covers users and resources without telling the caller which addresses exist. An external address can still be registered as accepted by the link holder: the organizer shares the link for that purpose, and the platform holds no calendar of that address.
- Scope: `calendar-rest-api` `EventTokenAttendees`, `EventTokenAddAttendeeRoute`, `docs/apis/eventLink.md`.

## 2026-12-14, [Product] An attendee added through an event token may register as declined

- Decision: `POST /api/events/addAttendee` also accepts `DECLINED` as `participationStatus`, besides `NEEDS-ACTION`, `ACCEPTED` and `TENTATIVE`. Like the other answers it is kept only for addresses of domains the platform does not host; an address of a hosted domain is still added as `NEEDS-ACTION`. The invitation is still mailed (the organizer side Sabre iTip broker does not skip declined attendees). Other values (`DELEGATED`, lowercase...) are still rejected with 400.
- Decided by: hungphan227, [review of PR #1754](https://github.com/linagora/twake-calendar-side-service/pull/1754#pullrequestreview-6324794005), on behalf of the frontend team
- Why: requested by the frontend team, so that an external guest registering through the event link can give any answer, declining included. A forged decline of an external address only affects the organizer's view, as a forged acceptance does.
- Scope: `calendar-rest-api` `EventTokenAddAttendeeRoute`, `docs/apis/eventLink.md`.

## 2026-12-14, [Tech] vCard 3.0 TYPE values unknown to vCard 4.0 are dropped before a contact is converted to JSContact

- Decision: `VCardToJSContact.convert` (common contact events, collected contacts) removes, before converting, the TYPE values that ez-vcard knows for vCard 2.1 or 3.0 but not for vCard 4.0 from the EMAIL (`internet`, `x400`, `aol`...), TEL (`car`, `bbs`, `modem`...) and ADR (`dom`, `intl`, `postal`, `parcel`) properties (`VCardLegacyTypes`). `pref`, other TYPE values, unknown TYPE values and the other parameters are kept; the jscontact-tools validation stays enabled.
- Decided by: vttranlina, [issue #1757](https://github.com/linagora/twake-calendar-side-service/issues/1757) (the `internet` EMAIL type); the extension to the other legacy values of EMAIL, TEL and ADR by agent (PR for #1757), to be confirmed by chibenwa
- Why: jscontact-tools validates every card against vCard 4.0 and refused the whole contact (`W09`) for `EMAIL;TYPE=internet`, written by many vCard 3.0 clients, so its common contact event was never published. These values carry nothing JSContact keeps (`internet` is the default kind of an address), and the other legacy values of the same properties failed the same way.
- Scope: `twake/extension` `VCardToJSContact`, `VCardLegacyTypes`.

## 2026-12-15, [Infra] GitHub Actions are pinned to a full commit SHA

- Decision: every `uses:` of a GitHub workflow names a full 40-character commit SHA, followed by the release it is as a comment (`# v7.0.11`), for GitHub's own actions as well as third-party ones. The pins are moved by hand, by a commit updating the SHA and the comment together; no Dependabot for now.
- Decided by: Benoit Tellier (maintainer), on a semgrep finding (`github-actions-mutable-action-tag`) of the twake-qa security review (2026-12-15); pinning `actions/checkout` too and leaving out Dependabot chosen by agent, to be confirmed by chibenwa
- Why: `update-tmail-submodule.yml` ran `peter-evans/create-pull-request@v7` with a `contents: write` and `pull-requests: write` token; whoever controls that repository can move the tag to code that pushes to this repository. A SHA cannot be moved. With a single workflow, Dependabot would bring more pull requests than the pins it saves.
- Scope: `.github/workflows/update-tmail-submodule.yml` (`actions/checkout` v4.4.0, `peter-evans/create-pull-request` v7.0.11, the commits `v4` and `v7` pointed to). The Jenkinsfile uses no GitHub action.

## 2026-12-16, [Tech] An auto-accepted booking is written as a scheduled event, not imported

- Decision: `POST /api/booking-links/{id}/book` on an `autoAccept` booking link writes the event with a plain PUT as the link owner (`CalDavClient.createCalendarEvent`, `If-None-Match: *`) instead of a `?import` PUT, so sabre schedules it and the regular iMIP flow sends the REQUEST to the booker and the other attendees. A booking that is not auto-accepted is still imported: its attendees are invited once the owner accepts the proposal.
- Decided by: chibenwa, [issue #1767](https://github.com/linagora/twake-calendar-side-service/issues/1767) (option "plain PUT" of the issue chosen by agent, PR for #1767, to be confirmed by chibenwa)
- Why: esn-sabre never schedules an import, so an auto-accepted booking sent no mail at all, while #856 specifies that the regular iMIP flow applies; the booker had no record of the meeting nor a way to cancel it. Letting sabre schedule reuses the iMIP mails and local deliveries of any event instead of a booking specific mail.
- Scope: `calendar-rest-api` `BookingLinkReservationService`.

## 2026-12-16, [Tech] A malformed user id on the WebAdmin registered user PATCH routes answers 400

- Decision: `PATCH /registeredUsers?id=` and `PATCH /domains/{domain}/registeredUsers?id=` let the `IllegalArgumentException` of the user DAO reach the WebAdmin exception handler, which answers `400 InvalidArgument` with the reason in `details` ("Invalid id '<id>': expected a 24-character hexadecimal id" on MongoDB). The id format is checked by the storage (`MongoIds.asObjectId`, now also used by `MongoDBOpenPaaSUserDAO.update`), not by the route, as the memory storage uses UUIDs.
- Decided by: chibenwa, [issue #1768](https://github.com/linagora/twake-calendar-side-service/issues/1768); leaving the check to the storage chosen by agent (PR for #1768), to be confirmed by chibenwa
- Why: the catch-all of `CalendarUserRoutes.updateUser` turned the ObjectId error into a `500 ServerError`, while `HEAD /registeredUsers?id=` already answered 400.
- Scope: calendar-webadmin `CalendarUserRoutes`, `DomainRegisteredUsersRoutes`; storage-mongodb `MongoDBOpenPaaSUserDAO`.

## 2026-12-19, [Tech] Imported events only hold the time zones they refer to

- Decision: each calendar object split out of an imported ICS file holds the VTIMEZONEs its VEVENTs refer to (`TZID` parameter of any property, of the event, of its overrides and of their alarms, or `TZID` property), along with those the parts of the file copied to each object refer to (its properties, `X-WR-TIMEZONE` included, and its components other than VEVENT). A TZID spelled differently (case, quotes, backslashes) still finds its VTIMEZONE. They keep the order of the file. Of several VTIMEZONEs sharing a TZID, only the one the file is read with is kept, the first one when none can be used.
- Decided by: agent, to be confirmed by chibenwa
- Why: every VTIMEZONE of the file was copied to each of its events, while RFC 5545 only requires the ones an event refers to, once each.
- Scope: calendar-api `CalendarUtil`, calendar-dav `EventToImport`, `ImportedCalendar`. The calendars emitted by the notifications are unchanged.

## 2026-12-19, [Functional] A contact search requests at most 256 address books

- Decision: `POST /contacts/api/contacts/search` answers 400 when `addressBooks` holds more than `contact.search.max.address.books` distinct entries (default 256, `-1` for no limit). A repeated address book is searched, and counted, once.
- Decided by: chibenwa, 2026-12-19 session; `-1` to disable the limit chosen by agent, to be confirmed by chibenwa
- Why: each address book requested is a DAV request, and nothing bounded their count.
- Scope: calendar-rest-api `ContactSearchRoute`, `ContactSearchConfiguration`. twake-contacts-frontend requests every address book of the user in a single search.

## 2026-12-19, [Functional] An event search requests at most 256 calendars, as configured

- Decision: `POST /calendar/api/events/search` answers 400 when `calendars` holds more than `calendar.search.max.calendars` distinct entries (default 256, `-1` for no limit). A repeated calendar counts once. The request is refused before any DAV, MongoDB or OpenSearch call; the search services no longer hold a limit of their own.
- Decided by: chibenwa, 2026-12-19 session
- Why: the limit of 256 was hard-coded in the search services, and checked once the calendars were resolved.
- Scope: calendar-rest-api `CalendarSearchRoute`, `CalendarSearchConfiguration`; storage-api `MemoryCalendarSearchService`; storage-opensearch `OpensearchCalendarSearchService`.

## 2026-12-19, [Functional] A user stores at most 500 settings

- Decision: `PATCH` and `PUT /api/configurations` answer 400 and store nothing when the user would end up with more than `user.settings.max.count` settings (default 500, `-1` for no limit), unless their count does not grow. `POST /api/configurations` answers 400 when it looks up more distinct keys. The settings written by the service itself (Twake Workplace settings) are not limited.
- Decided by: chibenwa, 2026-12-19 session
- Why: the count of stored settings was not bounded and grew with each `PATCH`, while the known settings are about ten.
- Scope: calendar-rest-api `UserConfigurationPatchRoute`, `UserConfigurationsRoute`, `ConfigurationRoute`, `UserSettingsConfiguration`.

## 2026-12-19, [Functional] A websocket connection registers to at most 512 calendars and address books

- Decision: a websocket message holding more than `websocket.max.subscriptions` entries (default 512, `-1` for no limit), `register` and `unregister` together, is answered with an error and changes nothing. So is a message that would leave the connection registered to more calendars and address books. The messages of a connection are handled one after the other, and the DAV server receives a bounded count of concurrent calls for each.
- Decided by: chibenwa, 2026-12-19 session
- Why: each registered entry calls the DAV server. 512 is 256 calendars and 256 address books.
- Scope: calendar-rest-api `WebsocketRoute`, `WebsocketSubscriptionConfiguration`.

## 2026-12-18, [Architecture] Sabre publishes its messages through a dedicated side service API

- Decision: a new `amqp-publish-rest-api` module serves `POST /publish` on its own port (`amqp.publish.api.port`, disabled when unset), authenticated by Bearer secrets (`amqp.publish.api.secrets`, mandatory with the port), checked before routing, as the Common Contacts API (ADR-0002). The body is newline delimited JSON, one message per line: `{"exchange": ..., "routingKey": ..., "body": {...}}`, the exchange being one of the exchanges Sabre publishes to (`AmqpPublishApiConfiguration.SABRE_EXCHANGES`, replaced by `amqp.publish.api.exchanges` when set), the routing key empty by default, the body published as the bytes it has in the line, without properties. Sabre gathers the messages of a request and sends them in one call at its end; the side service publishes each line as soon as it reads it, in order, on one channel of `ReactorRabbitMQChannelPool`, off the event loop (`boundedElastic`, 32 messages read ahead at most), and answers `202` once the whole body is received, without waiting for the publish: best effort, as Sabre's direct AMQP publish, without the 10 second retry of reactor-rabbitmq's default exception handler (a failure before the end of the body answers `500`). Unreadable lines and lines naming another exchange are skipped and named in a `400`, the others being published. Sabre uses the API when `SIDE_SERVICE_PUBLISH_URL` and `SIDE_SERVICE_PUBLISH_SECRET` are set, and keeps its direct AMQP publish otherwise.
- Decided by: chibenwa, [esn-sabre#946](https://github.com/linagora/esn-sabre/issues/946) (side service `/publish` endpoint); the exchange and routing key on each line rather than in `X-EXCHANGE` / `X-ROUTING-KEY` headers, one call per Sabre request, publishing each line as it is read and answering once the body is received, decided by hungphan227 on the PR for esn-sabre#946; the exchange whitelist asked by chibenwa on [#1773](https://github.com/linagora/twake-calendar-side-service/pull/1773), its configuration property chosen by agent; the dedicated port and Bearer secrets rather than the DAV admin credential, the 10 MiB line limit, publishing off the event loop and not retrying chosen by agent, to be confirmed by chibenwa
- Why: Sabre opened an AMQP connection and a channel on every PUT / DELETE / iTIP request, about 4 ms of a 30 ms write and a constant connection churn on RabbitMQ. A request publishes several messages to several exchanges (one per attendee for the iTIP deliveries, one per calendar instance, subscriber and alarm for the realtime ones): one HTTP call per message grew with their count (about 9 ms for 11 messages with a 0.5 ms network latency, as slow as the direct publish), one call per exchange still costs a round trip per exchange, one call per request stays flat (about 2.5 ms whatever the count, faster than amqproxy under concurrency, which still opens and closes an upstream channel per request). Publishing each line as it is read overlaps receiving and publishing for large requests, and holds one line rather than the whole body in memory. The default exception handler of reactor-rabbitmq retries a failed publish for 10 seconds with `Thread.sleep`: on the event loop a channel closed by RabbitMQ held the request, and every connection of that loop, for 10 seconds, beyond Sabre's 2 second timeout. A dedicated port keeps the API off the public REST API; the DAV admin credential is not reused as it can impersonate any user. The exchanges are whitelisted because the messages are published with the RabbitMQ user of the side service, which RabbitMQ cannot tell from Sabre (the Helm chart gives both the same user): without the whitelist a secret would allow publishing to the exchanges of the side service itself, such as `calendar:event:notificationEmail:send` which sends emails. The default list spares a configuration change to every deployment, and the property spares a side service release when Sabre publishes to a new exchange.
- Scope: new `amqp-publish-rest-api` module, `app` (`TwakeCalendarMain`), `docs/apis/amqpPublishApi.md`, configuration and features pages. Helm chart and compose files are to be updated separately.

## 2026-12-23, [Tech] `RecurSkipGuard` also checks the rule `SharedRecur` gives to ical4j

- Decision: `SharedRecur` only gives ical4j its rule without COUNT when `RecurSkipGuard.canExpand` accepts it up to the end of the expanded period, and the original rule with its COUNT otherwise. Any rule rebuilt without its COUNT must go through the guard.
- Decided by: agent (fix of a security review finding), to be confirmed by Benoit Tellier
- Why: the guard was only asked about the original rule. ical4j does not skip ahead for a COUNT rule, but does without it, and up to 4.4.0 that skip never ended past what an int holds (`FREQ=SECONDLY;COUNT=2` from 1990 looked up in 2030). The ical4j 4.5.0 currently inherited from James fixes it, so this is defence in depth: the guard has to see the rule that is expanded, whatever the version.
- Scope: storage-api `SharedRecur`, hence `RecurringSeries` and the iTIP notifications.

## 2026-12-23, [Tech] The REST API logs its request URIs without the tokens they carry

- Decision: the REST API logs a request URI through `LoggableUri`, which replaces the value of the token query parameters (`jwt`, `ticket` and any name ending with `token`) and the event token of `/api/eventTokens/{eventToken}` by `***`. The rest of the URI is kept, percent-encoded as sent. New logs of a request URI go through it. The id of an event token, which is the credential itself, is not logged either.
- Decided by: agent (fix of a static analysis finding), to be confirmed by Benoit Tellier
- Why: a failed download of a calendar by its secret link (calendar not found, DAV server failing) logged the URI with its valid token, which gives whoever reads the logs access to the calendar until the link is reset.
- Scope: calendar-rest-api `LoggableUri`, `DownloadCalendarRoute`, `ResourceParticipationRoute`, `CalendarRestApiServer`, `LemonCookieAuthenticationStrategy`, `EventTokenAttendees`.

## 2026-12-23, [Tech] The OIDC session id is not logged

- Decision: the logs of the Redis OIDC token cache and of the back-channel logout route no longer hold the `sid`, nor do the errors on unreadable cache entries and `TokenInfo.asString()`.
- Decided by: agent (fix of a static analysis finding), to be confirmed by Benoit Tellier
- Why: the `sid` comes from a logout token whose signature is not verified (pending decision of 2026-11-22), so anyone reaching WebAdmin could write line breaks into the log; knowing the `sid` of a user is also enough to log them out. The cause of the failure, Redis, is still logged.
- Scope: storage-api `TokenInfo`, calendar-redis `RedisOIDCTokenCache`, calendar-webadmin `CalendarChannelLogoutRoutes`.

## 2026-12-23, [Tech] Authenticated user and domain lookups are only cached by the browser

- Decision: `GET /api/users`, `/api/users/{userId}`, `/api/users/{userId}/profile/avatar` and `/api/domains/{domainId}` answer `Cache-Control: private`, with the same `max-age` as before (60 seconds, 30 minutes for the avatar). `public` is kept for the answers that are the same for everyone: theme, logo, resource icons and generated avatars.
- Decided by: agent (fix of a security review finding), to be confirmed by Benoit Tellier
- Why: these answers require authentication and depend on the domain of the requester, while `public` allows a shared cache to serve them to anyone.
- Scope: calendar-rest-api `UsersRoute`, `UserRoute`, `ProfileAvatarRoute`, `DomainRoute`.

## 2026-12-23, [Tech] The work number of a member card is read from a configurable LDAP attribute

- Decision: `ldap.vcard.telephone.attribute` names the LDAP attribute written as `TEL;TYPE=WORK` on the cards of the `domain-members` address book. It defaults to `telephoneNumber`, so existing deployments keep their cards. There is no fallback: a user without the configured attribute gets a card without a telephone number.
- Decided by: agent, to be confirmed by Benoit Tellier
- Why: Twake Workplace keeps the work number of a member in `twakeWorkPhone`, apart from `telephoneNumber`. A fallback would publish `telephoneNumber` to the whole domain as the work number.
- Scope: storage-ldap `LdapVCardPropertiesConfiguration`, `LdapUser`, `LdapUserDAO`, `DefaultLdapDomainMemberProvider`.

## 2026-12-24, [Tech] The public id of a booking link is not logged

- Decision: completes "The REST API logs its request URIs without the tokens they carry" (2026-12-23): `LoggableUri` also replaces the public id of `/api/booking-links/{publicId}…` by `***`, and the public slots and booking routes log their request URI through it. The logs of the booking links name their owner instead of their public id, and so do the messages of the internal reservation failures. The message of an unavailable slot keeps the public id, as it is answered to the caller, who already holds it, but it is no longer logged.
- Decided by: agent ([issue #1796](https://github.com/linagora/twake-calendar-side-service/issues/1796)), to be confirmed by chibenwa
- Why: the public id is the credential of the anonymous booking link routes: whoever reads the logs could read the owner's availability and book meetings in their calendar until the link is reset. These routes catch their own errors, so the redaction of the generic error handler never applied to them.
- Scope: calendar-rest-api `LoggableUri`, `BookingLinkSlotsRoute`, `BookingLinkReservationRoute`, `BookingLinkReservationException`, `BookingLinkSlotsService`, `BookingLinkRequestAcknowledgementNotifier`.

## 2026-12-26, [Tech] The expiry check of iTIP and event notifications weighs BYDAY as the other recurrence bounds do

- Decision: completes "Recurrence expansion bounds weigh BYDAY, BYMONTHDAY and sparse rules" (2026-11-23), whose scope left the expiry check of `CalendarEventUtils` out: the walked candidates of this check are counted with `EventParseUtils.expandedCandidatesPerPeriod`, the count of `RecurSkipGuard` (BYDAY 53 days per value in a YEARLY rule without BYMONTH nor BYWEEKNO, 5 in a MONTHLY or YEARLY one, BYMONTHDAY 12 per value in a YEARLY rule without BYMONTH, BYWEEKNO 7), against its own bound `tcalendar.itip.max.walked.candidates`. BYSETPOS, which only filters the built dates, no longer multiplies the count. A rule over the bound is not walked and its event is kept as not expired, as before.
- Decided by: agent ([issue #1801](https://github.com/linagora/twake-calendar-side-service/issues/1801)), to be confirmed by chibenwa
- Why: counting BYDAY by its values let `FREQ=YEARLY;BYDAY=MO,...,SU` with 14 BYHOUR values and a DTSTART in year 1 through at 98 candidates per period, while ical4j built about 5,000 dates in each of some 2,000 periods: seconds of CPU on the AMQP consumer for each notification.
- Scope: calendar-amqp `CalendarEventUtils`; storage-api `EventParseUtils`, `RecurSkipGuard`.

## 2026-12-26, [Tech] The booking link event deletion task does not log the public id

- Decision: extends "The public id of a booking link is not logged" (2026-12-24) to calendar-webadmin: the booking link event deletion task logs the owner and the calendar URL, not the public id, both when it starts and when it fails. The task's `AdditionalInformation` and its DTO, persisted by the task manager and returned by the tasks routes, keep the public id: only administrators read them, they can already read every booking link of every user, and the task needs the id to run.
- Decided by: agent ([issue #1800](https://github.com/linagora/twake-calendar-side-service/issues/1800)), to be confirmed by chibenwa
- Why: the task is meant to clean up after a compromised link, often before the owner resets it, so its logs would hand a still usable credential, with its owner, to whoever reads them.
- Scope: calendar-webadmin `BookingLinkEventDeletionService`; `BookingLinkEventDeletionTaskAdditionalInformationDTO` unchanged.

## 2026-12-27, [Tech] A vCard embedded in an AGENT property is dropped at import

- Decision: the vCard imports (`POST /api/import` and WebAdmin) remove the AGENT properties holding a vCard before writing the contact. An AGENT given by its URI is kept. The rest of the contact is imported.
- Decided by: agent (fix of a security review finding), to be confirmed by Benoit Tellier
- Why: vCard 3.0 escapes an embedded vCard again at each level of nesting, which doubles its backslashes: a file of about 1 KB with 30 levels asked for gigabytes when written back, and took the whole JVM down. vCard 4.0 no longer has AGENT, so dropping it loses nothing a client displays, where refusing the contact would.
- Scope: calendar-dav `ContactToImport`.

## 2026-12-27, [Tech] An imported event only holds a few properties of its file, and the copies are bounded

- Decision: replaces the part of "Imported events only hold the time zones they refer to" (2026-12-19) on what is copied to each calendar object. Beside its VEVENTs, an object split out of an imported ICS file only holds the VTIMEZONEs it refers to and the `PRODID`, `VERSION`, `CALSCALE` and `X-WR-TIMEZONE` of the file. The other properties (`METHOD`, `X-WR-CALNAME`...) and components (VTODO, VJOURNAL...) of the file are not imported. A file whose copied time zones and properties would add up to more than 256 Mi characters is refused before its first event is written.
- Decided by: Benoit Tellier, 2026-12-27 session
- Why: everything was copied to each event, so an upload of 16 MB with one large property or VTODO and many small events became hundreds of GB written to Sabre. RFC 4791 allows a single component type per calendar object, and no METHOD. 256 Mi is 50,000 events with a time zone of 5 KB each.
- Scope: calendar-dav `ImportedCalendar`, `EventToImport`, hence `POST /api/import` and the WebAdmin calendar imports.

## 2026-12-27, [Tech] The upload quota is enforced once the file is stored

- Decision: `POST /api/files` stores the file, then deletes the first created files of the user until they fit `upload.user.total.limit`. Only the ids and sizes are read for it. The files are ordered by their creation date, then by their id: ids alone are not ordered between nodes within a second, and could have deleted the file just stored. The user may be over the quota for the time of the request.
- Decided by: agent (fix of a security review finding), to be confirmed by Benoit Tellier
- Why: checked before storing, the quota let any number of concurrent uploads through, and summing the sizes loaded the content of every stored file in the heap. Checked after, the last upload stored sees the others, and concurrent uploads delete the same files. A usage counter kept beside the files would have to be repaired whenever a file expires or a request fails.
- Scope: calendar-rest-api `FileUploadRoute`; storage-api `UploadQuota`, `UploadedFileDAO`, storage-mongodb `MongoDBUploadedFileDAO`.

## 2026-12-27, [Functional] An uploaded file is imported once, and a user has at most 5 files, those being imported included

- Decision: `POST /api/import` marks the uploaded file as being imported, in a single atomic update, and deletes it once the import is done: a second call with the same `fileId` answers 400, as for an unknown file. A request refused after that (wrong target, no write access) makes the file available again. Once the file is marked, the request goes on even when its client has gone. A user can have `upload.user.max.files` files (default 5, `-1` for no limit), counted in the database, hence for the whole cluster. `POST /api/files` deletes the oldest files not being imported to stay within it and within `upload.user.total.limit`, and answers 429 when the files being imported leave no room, or when concurrent uploads took it. After a crash, or for an import longer than `upload.expiration`, the expiration of the file gives its place back. Concurrent imports of the same contacts are still not serialised (2026-11-22).
- Decided by: Benoit Tellier, 2026-12-27 session
- Why: an import goes on once the request is answered, holding the parsed file, and one upload could be imported any number of times during its hour of life: a few dozen requests filled the heap. A counter in the memory of each node was rejected, as we run a cluster. A random delay before checking the count was considered, but uploads checked before the first ones are written would still pass: checked after storing, before the id is returned, none does, without a transaction.
- Scope: calendar-rest-api `ImportRoute`, `FileUploadRoute`; storage-api `UploadQuota`, `UploadedFileDAO`, `FileUploadConfiguration`; storage-mongodb `MongoDBUploadedFileDAO`.

## 2026-12-27, [Functional] A contact search returns at most 256 contacts, among the first 1000 by default

- Decision: `POST /contacts/api/contacts/search` answers 400 when `limit` is over 256 or `offset + limit` over `contact.search.max.offset.plus.limit` (default 1000, at least the default page of 30, `-1` for no limit). The bound of `limit` alone is not configurable.
- Decided by: agent (fix of a security review finding), to be confirmed by Benoit Tellier, who asked for the bound of `offset + limit` to be configurable
- Why: each address book is asked for `offset + limit` contacts, all held in memory until they are merged: `limit=1000000`, or an offset as large, loaded whole address books. 256 is the bound of the people search. The contacts application asks for 30 contacts.
- Scope: calendar-rest-api `ContactSearchRoute`, `ContactSearchConfiguration`. Completes "A contact search requests at most 256 address books" (2026-12-19).

## 2026-12-27, [Functional] A user has at most 50 websocket connections, each holding at most 1024 pending messages

- Decision: a node closes a new websocket connection with the status 1008 when its user already has `websocket.user.max.connections.per.node` open on it (default 50, `-1` for no limit). A connection whose client leaves 1024 messages unread is closed. Neither is refused before the upgrade.
- Decided by: agent (fix of a security review finding), to be confirmed by Benoit Tellier, who chose the name of the property
- Why: connections were not counted, and each kept every notification its client did not read, so one user could fill the heap. 50 leaves room for many tabs and devices. Dropping messages instead of closing would leave the client believing it is up to date, where a client that connects again synchronizes. A browser does not show the status of a refused upgrade, where it gives the close code. The limit is per node, unlike the one of the uploaded files: a connection only takes the memory of the node holding it, and a count shared by the nodes would have to be repaired after each crash.
- Scope: calendar-rest-api `WebsocketRoute`, `WebsocketConnectionConfiguration`. Completes "A websocket connection registers to at most 512 calendars and address books" (2026-12-19).

## 2026-12-27, [Tech] The calendar of a secret link is streamed

- Decision: `GET /api/calendars/{homeId}/{calendarId}/calendar.ics` sends the export of Sabre as it is received, at the pace of the client, and does not hold it in memory. The status is sent with the first bytes: an export that fails later closes the connection without ending the response. These exports have 50 connections of their own to Sabre per node, and are given up after a minute without reading anything (or `dav.rest.client.response.timeout` when longer), a client that stops reading included. The WebAdmin exports and imports still hold the calendar.
- Decided by: agent (fix of a security review finding), to be confirmed by Benoit Tellier
- Why: the route needs no account beyond the link, and each download held the whole calendar twice, for as long as its client took to read it.
- Scope: calendar-dav `CalDavClient.export`; calendar-rest-api `DownloadCalendarRoute`.

## 2026-12-27, [Product] A booking link has at most 100 availability rules, and slots of at least 5 minutes

- Decision: creating or updating a booking link, WebAdmin included, is refused with a 400 beyond 100 `availabilityRules` or below a `durationMinutes` of 5. The links already stored keep working, and can be updated as long as the update leaves these fields out. Completes "Bounds of booking link fields" (2026-11-22).
- Decided by: agent (fix of a security review finding), to be confirmed by Benoit Tellier
- Why: the public slots route computes the slots of each rule over up to 60 days: 1-minute slots and thousands of overlapping rules made a single anonymous request compute hundreds of millions of slots. 100 rules is 14 for each day of the week.
- Scope: storage-api `BookingLinkLimits`; `POST` and `PATCH /api/booking-links`, WebAdmin booking link routes.

## 2026-12-27, [Tech] An invalid basic auth username is answered 401, and never quoted

- Decision: extends the 2026-11-26 decision "A token verification error never carries the token nor the JWT library message" to the basic authentication: a login that is not a valid username fails with the fixed message `Invalid username in basic auth credentials`, without its cause. The answer becomes a 401, where it was a 400 quoting the login.
- Decided by: agent (fix of a security review finding), to be confirmed by Benoit Tellier
- Why: the login is decoded from Base64 and logged before any authentication, even with `basic.auth.enabled=false`: anyone could write line breaks and terminal escapes into the log.
- Scope: calendar-rest-api `BasicAuthenticationStrategy`.

## 2026-12-27, [Functional] An external attendee only sees the occurrences they are invited to

- Decision: a participation link used by an external attendee, and the link of a booked event, answer the event without the VEVENTs the attendee (the booker) takes no part in, and without the `SCHEDULE-*` parameters of the others. An occurrence left out is added to the EXDATE of the series. The booker is known from the `X-PUBLICLY-CREATOR` of the event: a booked event that lost it, or whose booker was removed, answers 404. An internal attendee still gets their own copy as is, and the iTIP REPLY to the organizer is unchanged.
- Decided by: agent (fix of a security review finding), to be confirmed by Benoit Tellier
- Why: an external attendee has no copy of the event, so it is read from the calendar of the organizer: they received occurrences held without them, with their title, notes and guests, which the invitation mails never show.
- Scope: calendar-dav `VCalendarDto.visibleTo`; calendar-rest-api `EventParticipationRoute`, `BookedEventGetRoute`.

## 2026-12-27, [Tech] A participation link never answers the message of an internal error

- Decision: an unexpected failure of `/calendar/api/calendars/event/participation` answers a real 500 with the generic `Something went wrong.`, where it answered a 400 holding a body of code 500 and the message of the exception. An event that no longer exists answers a fixed message. The details stay in the log.
- Decided by: agent (fix of a security review finding), to be confirmed by Benoit Tellier
- Why: the route is public, and the messages of the DAV client hold the internal URL of Sabre, the calendar path and the body of its answer.
- Scope: calendar-rest-api `EventParticipationRoute`.

## 2026-12-27, [Tech] Reading a websocket ticket from MongoDB takes it out of the store

- Decision: `MongoDBTicketDAO.retrieve` finds and deletes the ticket in a single operation. The later `delete` of the ticket manager has nothing left to delete. A ticket read from another address, once expired, or by another user trying to revoke it, is consumed too: whoever does so already holds its value.
- Decided by: agent (fix of a security review finding), to be confirmed by Benoit Tellier
- Why: the `TicketManager` of tmail-backend retrieves a ticket, checks it, then deletes it: concurrent requests all read a single use ticket before the first one deleted it. The contract of `TicketStore` has no atomic operation, so the store is where this project can close it.
- Scope: storage-mongodb `MongoDBTicketDAO`. The memory store of tmail-backend, used without MongoDB, is unchanged.

## 2026-12-27, [Architecture] The slot of a booking link is claimed while it is booked

- Decision: booking a slot first claims it, by the link and the start of the slot, in the new collection `twake_calendar_booking_slot_claims` (in memory without MongoDB). A concurrent booking of the same slot is refused at once with the 422 of a busy slot. The claim is released once the event is written, or the booking has failed or was given up by its client before writing it, and expires after 2 minutes otherwise. Two bookings that overlap without starting at the same time, or made through two links of the same owner, can still both pass.
- Decided by: Benoit Tellier, 2026-12-27 session: a claim by slot rather than a lock by owner. Agent, to be confirmed by Benoit Tellier: the claim is released after the booking rather than kept.
- Why: the free/busy check and the writing of the event are two requests to Sabre, on any node. A lock by owner would also cover the overlaps, but makes the second request wait. A claim kept after the booking would forbid booking again a slot whose event was cancelled.
- Scope: storage-api `BookingSlotClaimDAO`, storage-mongodb `MongoDBBookingSlotClaimDAO`; calendar-rest-api `BookingLinkReservationService`.

## 2026-12-27, [Tech] An error caused by a client is logged on a single line, without its stack trace

- Decision: extends the 2026-11-26 decision "A token verification error never carries the token nor the JWT library message". The REST API logs the errors answered 400, 401, 403 or 404 through `LoggableError`: the class and message of the error and of its causes, control and format characters replaced by `?`, cut at 1000 characters, without the stack trace. The event token routes also answer fixed messages, which no longer quote the token, the mail address nor the participation status.
- Decided by: agent (fix of a security review finding), to be confirmed by Benoit Tellier
- Why: many of these messages quote the request, on public routes too, and a stack trace prints them again: anyone could write forged lines and terminal escapes into the log. Fixing each message alone would leave the next one open. A new route logging a client error uses `LoggableError` as well, as `LoggableUri` for its URI.
- Scope: calendar-rest-api `LoggableError`, `CalendarRestApiServer` and the public routes; storage-api `EventTokenId`.

## 2026-12-27, [Tech] WebAdmin logs neither the bodies nor the ids of booking links, unsent mails and imports

- Decision: the requests on `/users/{user}/booking-links`, `/unsentMails` and those with `action=import` are logged without their body nor query, the public id of a booking link replaced by `***`, in the logging context (`action`) too. The shipped `logback.xml` files set the James `LoggingResponseFilter` to WARN, as it writes the body of each answer and has no other setting: a deployment with its own logback configuration has to do the same.
- Decided by: agent (fix of a security review finding), to be confirmed by Benoit Tellier
- Why: whoever reads the logs got the public ids of the booking links, enough to book, and the content of the calendars and mails that WebAdmin imports, exports and lists.
- Scope: calendar-webadmin `SensitiveRequestLogger`; `logback.xml` of the app and of the docker sample.

## 2026-12-27, [Functional] The read-only settings are read-only on PUT too, and the version of the Twake Workplace settings always is

- Decision: `PUT /api/configurations` refuses with a 400 to change a read-only setting, as PATCH does, and keeps the stored ones it is not given. A client may send them back unchanged, as it replaces everything it has read. One that is not stored is ignored rather than refused, as the client sends back the default value it was given. `core.language_version`, the version of the Twake Workplace settings last applied, is read-only on both, whether `twp.settings.enabled` or not. A stored version that is not an integer is ignored and overwritten by the next settings received. An integer is trusted, as nothing tells a version too high from a real one: a user who once stored such a version needs it removed from the database.
- Decided by: agent (fix of a security review finding), to be confirmed by Benoit Tellier
- Why: PUT had no check, so a user could change a setting managed by Twake Workplace, or write a version so high, or not a number, that its settings were never applied again.
- Scope: calendar-rest-api `ReadOnlySettings`, `UserConfigurationsRoute`, `UserConfigurationPatchRoute`; twake/extension `CalendarSettingUpdater`.

## 2026-12-27, [Product] The answer to a resource request stays a single click

- Decision: `GET /calendar/api/resources/{resourceId}/{eventId}/participation` keeps applying the answer carried by the link of the mail, without a confirmation page.
- Decided by: Benoit Tellier, 2026-12-27 session
- Why: a confirmation, served here or by the calendar application, costs the administrators of a resource one more click for each request. An answer given by mistake can be changed in the calendar of the resource.
- Scope: calendar-rest-api `ResourceParticipationRoute`; calendar-amqp `EventResourceHandler`. No code change.

## 2026-12-27, [Tech] The `action` of the WebAdmin export and import routes is matched exactly

- Decision: the routes exporting, importing or copying a calendar or an address book (users, domains, team calendars, team address books, resources) only accept `export`, `import` and `copyFrom` as written here, read from the query string alone and given once. Another case, a space, an action sent in a form body or given twice answers 400. The actions of the registered users and of the booking links are read the same way.
- Decided by: Benoit Tellier for the exact match, 2026-12-27 session. Agent, to be confirmed by Benoit Tellier: the query string alone, and a single action.
- Why: webadmin-proxy compares the action of the query string exactly to authorize a request. A profile refused `export` obtained it with `Export` or `%20export`, and any other difference between the two readings gives the same bypass.
- Scope: calendar-webadmin `WebAdminRouteUtils.action`, the routes above, `CalendarUserRoutes` and `BookingLinkUserRoutes`.

## 2026-12-27, [Functional] The WebAdmin imports are bounded in size, count and number

- Decision: the WebAdmin calendar and address book imports refuse a body over `webadmin.import.max.size` (default 20 MiB) with a 413, checked on its declared length then while reading it, more than `webadmin.import.max.items` events or contacts (default 50,000, each occurrence of a series being counted) with a 400, a body not received within 2 minutes with a 408, and a new import with a 429 when `webadmin.import.max.pending` (default 10) wait or run on the node. The limit is shared by all callers, and there is no value to turn them off. A waiting task only holds the raw file, parsed again once it runs; the request still parses it to refuse an invalid file at once, one request at a time. A cancelled import gives its place back once it leaves the queue.
- Decided by: Benoit Tellier for the bounds, 2026-12-27 session. Agent, to be confirmed by Benoit Tellier: the default values, and 429 rather than 503.
- Why: the parsed file waited in the unbounded queue of the `MemoryTaskManager`, where a few imports of 100 MB, what webadmin-proxy lets through, filled the heap shared by all tenants. The count is per node, as this queue is. It relies on the state of the tasks, as one cancelled while it waits never runs.
- Scope: calendar-webadmin `PendingImports`, `WebAdminImportConfiguration`, `ImportPayload` and the import routes and tasks. The exports still hold the calendar.

## 2026-12-27, [Tech] A name the DAV server refuses is answered 400 by the resource and team calendar routes

- Decision: WebAdmin refuses control characters in the `name` of a resource and in the `name` and `displayName` of a team calendar with a 400, on creation as on update, before calling Sabre. Any other refusal of Sabre on these updates is answered as on the user calendar routes (`WebAdminRouteUtils.davError`), instead of a 500.
- Decided by: Benoit Tellier, 2026-12-27 session. Agent, to be confirmed by Benoit Tellier: the same check on creation.
- Why: these names are written in the XML sent to Sabre, where control characters are invalid. An invalid request must not look like a failure of the server.
- Scope: calendar-webadmin `ResourceRoutes`, `TeamCalendarRoutes`.

## 2026-12-27, [Functional] The link of a booked event stops working once the owner removes the booker, and only then

- Decision: completes the entry "An external attendee only sees the occurrences they are invited to" of the same day. `GET` and `DELETE /api/booked-event` answer 404 when the event tells who booked it and that they are no longer an attendee. This replaces the 404 of that entry for an event that lost its `X-PUBLICLY-CREATOR`: it is answered whole, and can be cancelled, as before. The alarms of the owner are left out of what a booker or an external attendee is shown. The link keeps working after the event is over, and the other attendees, the notes and the video link stay visible.
- Decided by: Benoit Tellier for the fix and for not breaking the links in use, 2026-12-27 session. Agent, to be confirmed by Benoit Tellier: how this is told apart, and what stays visible.
- Why: the token never expires, and the owner may remove the booker and reuse the event. Calendar clients rewrite the events they edit and may drop `X-PUBLICLY-CREATOR`: refusing these would break the link of a legitimate booker. A limit in time would do the same to who opens their link late, for little: while invited, the mails already give them the same data.
- Scope: calendar-dav `VCalendarDto`; calendar-rest-api `BookedEventGetRoute`, `BookedEventCancelRoute`. The token itself is unchanged.

## 2026-12-23, [Tech] A member update event rebuilds the member card from LDAP

- Decision: the service consumes `b2b.member.updated` from the `b2b` topic exchange of Twake Workplace and rebuilds the card of the member in the `domain-members` address book. Only `email` is read from the event, the values come from LDAP. An event without `email`, a member LDAP does not know and a member without a card are ignored: an update must not bring back the card of a deleted member, nor add the card of a member excluded by the `ldapFilter` of the domain members synchronization. The consumer starts with `twp.settings.enabled=true`, as user creation and deletion do.
- Decided by: agent, to be confirmed by Benoit Tellier
- Why: a work number or an extension changed in the admin panel reaches Contacts without waiting for the next LDAP synchronization. Reading LDAP keeps the card right when events arrive twice or out of order.
- Scope: twake-extension `TWPCalendarMemberUpdateModule`, `TWPMemberUpdate*`.

## 2026-12-28, [Tech] A WebAdmin import body found too large while read is discarded before the 413

- Decision: completes "The WebAdmin imports are bounded in size, count and number" (2026-12-27): once a body read without a declared length goes over `webadmin.import.max.size`, `PendingImports` reads and discards the rest of it, within the read timeout of the import (2 minutes), before answering 413. A body refused on its declared length (413) or for want of a place (429) is still not read: a client sending a large file learns the refusal for sure only by sending `Expect: 100-continue` (which curl does above 1 MiB).
- Decided by: agent (flaky `WebAdminImportLimitTest#shouldAnswerTheClientsSendingALargeFile`, seen on PR #1809), to be confirmed by Benoit Tellier
- Why: Jetty 9.4 aborts a connection whose body is left unread, and the bytes the client still sends make the kernel reset it, which can drop the answer before the client reads it (`HTTP/1.1 header parser received no bytes`). Discarding takes no memory, and the place the request holds keeps bounding how many do so; reading a body refused before any read would instead let any number of clients hold threads.
- Scope: calendar-webadmin `PendingImports`.

## 2026-12-28, [Tech] The download of a secret link lasts at most 5 minutes

- Decision: completes "The calendar of a secret link is streamed" (2026-12-27). `GET /api/calendars/{homeId}/{calendarId}/calendar.ics` is given up 5 minutes after it started (`secret.link.download.max.duration`), however steadily its client reads: the export to Sabre is cancelled, which frees its connection, and the connection of the client is closed. The 50 connections per node and the timeout of a minute without reading are unchanged. No limit of concurrent downloads per link, per owner or per IP address is added: rate limiting is out of scope, to be addressed generically. Small calendars are not sent through the aggregated path, for simplicity.
- Decided by: chibenwa, [issue #1806](https://github.com/linagora/twake-calendar-side-service/issues/1806); 5 minutes chosen by agent (PR for #1806), to be confirmed by Benoit Tellier; configurable as asked by vttranlina on PR #1807
- Why: a client reading a few tens of KB per minute never triggered the timeout without reading, and held a connection of the pool for as long as the calendar lasted: a handful of slow readers of one large calendar blocked the secret-link downloads of every tenant of the node.
- Scope: calendar-rest-api `DownloadCalendarRoute`, `SecretLinkDownloadConfiguration`.

## 2026-12-28, [Functional] Every CLASS but PUBLIC is private for the search and the event tokens

- Decision: the event search of the calendars hiding private events (delegated, shared, subscribed) keeps only the events indexed with the `PUBLIC` classification, which the indexer writes for a missing or empty `CLASS`. Every other value, `PRIVATE`, `CONFIDENTIAL` but also `X-PERSONAL` or any unknown value, in any case, is private. The event token routes apply the same rule. This replaces the list of private values (`PRIVATE`, `CONFIDENTIAL`) of the side service with a list of public values.
- Decided by: chibenwa, [issue #1808](https://github.com/linagora/twake-calendar-side-service/issues/1808). Agent, to be confirmed by chibenwa: the same rule for the event tokens.
- Why: esn-sabre treats every `CLASS` but `PUBLIC` or empty as private since linagora/esn-sabre#1043 (RFC 5545 section 3.8.1.3), and masks these events as busy to delegates, sharees and subscribers; the side-service search still returned them in full and matched their free text.
- Scope: storage-api `EventSearchQuery`, `MemoryCalendarSearchService`; storage-opensearch `OpensearchCalendarSearchService`; calendar-rest-api `EventTokenSharing`.
## 2026-12-29, [Tech] A deleted team address book keeps metadata until autocomplete cleanup

- Decision: deleting a team address book removes its DAV book and marks its side-service metadata as a tombstone instead of deleting the MongoDB record. The tombstone is excluded from WebAdmin operations and autocomplete reindex listings, but retains the team address-book ID and `domainId` until MongoDB's 30-day TTL removes it. When the unchanged `sabre:addressbook:deleted` event arrives, the AMQP handler uses that metadata to resolve and purge the routed autocomplete collection. A purge failure is propagated so the message is retried and the metadata remains available.
- Decided by: Tung, issue #1810; soft-delete metadata selected by the requester.
- Why: the Sabre deletion event carries the address-book path and owner but no `domainId`. Hard-deleting metadata first makes the efficient routed OpenSearch deletion impossible and would require an expensive un-routed `delete_by_query` across all shards.
- Scope: `storage-api`, `storage-mongodb` and `calendar-dav` team address-book metadata; `calendar-amqp` address-book deletion handling. The Sabre event contract is unchanged.

## 2026-12-31, [Tech] Team, user and domain address books share deletion tombstones

- **Decision** — This supersedes the team address book soft delete of 2026-12-29. `TombstoneRepository` stores the canonical address book URL, `domainId` and deletion time in `tombstones` with a 30-day TTL. WebAdmin saves the tombstone before removing the `team_addressbooks` record. No migration is needed because this feature has not run in production.
- **Decided by** — Tung.
- **Why** — The deletion handler needs `domainId` to route OpenSearch purges and retries. Contact events can arrive after a purge. The indexer skips books with a tombstone without querying Sabre for each event. Recreating a user or domain book clears its tombstone.
- **Scope** — The sealed `Key` interface currently supports only `Key.AddressBook(AddressBookURL)`. MongoDB handles key serialization. The Sabre event contract is unchanged.
## 2026-12-31, [Tech] Every plain-text vCard is bounded before ez-vcard parses it

- Decision: completes "A vCard embedded in an AGENT property is dropped at import" (2026-12-27). A shared guard of calendar-dav, `VCardParseGuard`, runs before each plain-text vCard parse. A single stored card read for indexing or for the domain address book clear is refused when it exceeds 1 Mi characters, has more than 10,000 LABEL x ADR pairs, or has an AGENT property; the clear task counts such a contact as failed and goes on with the others. A file of many cards (the imports, `AddressBookContact.parse`) is first stripped of its embedded vCards, in their escaped vCard 3.0 form as in their vCard 2.1 form following the AGENT line, then refused when one of its cards has more than 10,000 pairs; its length is bounded by the import limits only. The cards converted by the contact notification and collected contact consumers are bounded in length, stripped of their embedded vCards and bounded in pairs, so that a card with an AGENT is still converted without it. An AGENT given with a VALUE parameter (its URI) is kept; ez-vcard reads any other AGENT as an embedded vCard.
- Decided by: chibenwa, [issue #1820](https://github.com/linagora/twake-calendar-side-service/issues/1820)
- Why: ez-vcard compares each LABEL with every ADR of a card and parses an embedded vCard recursively: a few hundred KB imported by any user kept a worker thread and a CPU core busy, with no timeout. The pairs are counted per card so that the export of a normal address book stays importable.
- Scope: calendar-dav `VCardParseGuard`, `ContactToImport`, `AddressBookContact.parse`; calendar-amqp `VCardContactAutocompleteDocumentFactory`; calendar-webadmin `DomainAddressBookClearService`; twake/extension `CommonContactEventConverter`, `CollectedContact`. `AddressBookContact.parseJCard` (jCard) is unchanged.

## 2026-12-31, [Tech] Erasing a user purges the contact autocomplete index before the DAV steps

- Decision: the user data deletion runs `ContactAutocompleteDeletionTaskStep` at priority `DavContactDeletionTaskStep.PRIORITY - 1` (1), before the DAV contact steps and the removal of the user record. It empties, in the contact autocomplete index, every address book `CardDavClient.listUserAddressBookIds` lists for the user, and deletes the documents of the `domain-members` collection holding the user's email, registered or not. A failure on one side does not stop the other; it is logged and fails the step. A domain that is not registered has nothing to purge.
- Decided by: chibenwa, [issue #1822](https://github.com/linagora/twake-calendar-side-service/issues/1822); the address book purge landed first with issue #1794, the `domain-members` purge in the same step chosen by agent, to be confirmed by chibenwa.
- Why: no step removed these contacts, the address book deletion events do not reach the default books, nor the user's own books once the user record is gone, and the reindex only lists existing users. Running before the DAV contact steps keeps both the book listing and the user record available. `DavDomainMemberDeletionTaskStep` removes the member cards through DAV only, so their indexed copy stayed until the next domain reindex.
- Scope: `calendar-dav` `ContactAutocompleteDeletionTaskStep`, registered in `DavModule`; `docs/apis/webadmin.md`; `upgrade-instructions.md`.

## 2026-12-31, [Product] Naming a user of another domain on the domain administrators routes does not tell whether they exist

- Decision: completes "A domain administrator belongs to the domain they administer" (2026-11-25). `DELETE /domains/{domainName}/admins/{username}` answers `204` for a user of another domain whether or not they exist, and still revokes their rights on the domain if they have any. `PUT` checks the domain before looking the user up, so it answers `400` for a user of another domain whether or not they exist. A missing user of the domain itself still gets `404` on both.
- Decided by: Benoit Tellier (maintainer), on a Twake model check finding of webadmin-proxy (2026-12-31)
- Why: webadmin-proxy lets the administrator of a domain name a user of another domain on this route. The `204` or `404` of `DELETE` told them which addresses of other tenants have an account, which `/api/users` hides. `PUT` told the same with `400` or `404`; webadmin-proxy already refuses it for another domain, so this is defence in depth.
- Scope: calendar-webadmin `DomainAdminRoutes`, `docs/apis/webadmin.md`.

## 2026-12-31, [Tech] The token parameter name of `LoggableUri` does not span a `?`

- Decision: completes "The REST API logs its request URIs without the tokens they carry" (2026-12-23): the name of a redacted query parameter cannot hold a `?`, so a match starts at the last `?`, `&` or `;` before the name. The redacted output is unchanged (`?a?token=secret` still gives `?a?token=***`), and the URI length is still not limited.
- Decided by: agent ([issue #1819](https://github.com/linagora/twake-calendar-side-service/issues/1819)), to be confirmed by chibenwa
- Why: the parameter name could consume the `?` that starts the next attempt, so a URI made of many `?` was redacted in quadratic time, on the Netty event loop, by any anonymous request to an unknown path. The request-line limit (4 KB) bounded it, but the cost was paid even with debug logs off.
- Scope: calendar-rest-api `LoggableUri`.

## 2026-12-31, [Product] The URLs of a deployment are mandatory, without vendor defaults

- Decision: `RestApiConfiguration` refuses to start when `spa.calendar.url`, `spa.contacts.url`, `self.url`, `dav.url` or `visio.url` is missing (`IllegalArgumentException` "Expecting '<key>' to be specified", as for `admin.password`), instead of falling back to `https://e-calendrier.avocat.fr`, `https://e-contacts.avocat.fr`, `https://twcalendar.linagora.com`, `https://dav.linagora.com` and `https://jitsi.linagora.com`. `visio.url` stays mandatory even for deployments that generate their links through Twake Meet: the front ends still read it as `jitsiInstanceUrl`. The internal `keycloak` defaults of `oidc.userInfo.url` and `oidc.introspect.url` are kept.
- Decided by: chibenwa, [issue #1818](https://github.com/linagora/twake-calendar-side-service/issues/1818); `visio.url` mandatory rather than optional chosen by agent (PR for #1818), to be confirmed by chibenwa
- Why: a deployment omitting one of these keys started without warning, then sent its users, their secret calendar tokens and their meetings to Linagora or avocat.fr hosts, and trusted these hosts as CSRF origins for the LemonLDAP cookie.
- Scope: calendar-rest-api `RestApiConfiguration`; `app/docker-sample` configuration; `docs/configuration/configuration.md`; `upgrade-instructions.md`.

## 2026-12-31, [Tech] A contact file name holding a control character is refused by the autocomplete reindex

- Decision: `ContactId.fromHref` refuses a decoded file name holding a control character (`Character.isISOControl`), as the AMQP path (`ContactIndexingMessage`) already does; its refusal quotes the href, still percent-encoded. The reindex counts such a contact as failed and goes on. The refusals of `ContactIndexingMessage` quote the path or segment percent-encoded instead of decoded. Extends to contact file names the 2026-12-27 rule that client errors are logged through `LoggableError`.
- Decided by: chibenwa, [issue #1823](https://github.com/linagora/twake-calendar-side-service/issues/1823) (remediation of the security review finding).
- Why: a user names the card it creates over CardDAV; decoded, `%0A` or `%1B` wrote forged lines and terminal escapes into the plain text log, through the identifier limiter warning and the indexing failure messages.
- Scope: storage-api `ContactId`; calendar-amqp `ContactIndexingMessage`.

## 2026-12-31, [Tech] The Redis OIDC token cache stores each audience URL-encoded in a new `aud-list` field

- Decision: `RedisOIDCTokenCache` writes the audiences of a token to the `aud-list` hash field, each one URL-encoded (UTF-8) and prefixed by `;`, so that an audience containing `;`, an empty audience and an empty list read back as written. The former `aud` field, joined with `;` without encoding, is no longer written nor read: an entry without `aud-list`, written by a previous version, is a cache miss and the token is validated again with the identity provider, with no migration. An empty `aud-list` is a valid empty list, refused by the audience check.
- Decided by: chibenwa, [issue #1821](https://github.com/linagora/twake-calendar-side-service/issues/1821)
- Why: a token whose only audience is `other;tcalendar` was refused on its first validation but read back from the cache as `other` and `tcalendar`, and accepted on the next requests: the audience restriction was bypassed for the cache expiration. James' `RedisOidcTokenCache` already uses this format.
- Scope: calendar-redis `RedisOIDCTokenCache`, `RedisOIDCModule`.
