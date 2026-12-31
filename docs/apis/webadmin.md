# Webadmin API

The Side server exposes a webadmin based administration Rest API that follows overall 
[the one](https://james.staged.apache.org/james-project/3.9.0/servers/distributed/operate/webadmin.html)
implemented in Apache James.

This includes:

 - [Domain routes](https://james.staged.apache.org/james-project/3.9.0/servers/distributed/operate/webadmin.html#_administrating_domains)
   (Without domain alias support)
 - [User routes](https://james.staged.apache.org/james-project/3.9.0/servers/distributed/operate/webadmin.html#_administrating_users)
   (only user crud, no support for delegation, from header, and JMAP identites). 
 - [Webamin tasks routes](https://james.staged.apache.org/james-project/3.9.0/servers/distributed/operate/webadmin.html#_task_management) 
    backed by an InMemory, node local, task manager.
 - [Healthchecks routes](https://james.staged.apache.org/james-project/3.9.0/servers/distributed/operate/webadmin.html#_healthcheck) 
    The following healthchecks are implemented: `Guice application lifecycle`, `LDAP User Server`, `RabbitMQ backend`, `OpenSearch Backend`, `Redis backend`, `MongoDB`, `UnsentMails`

It embeds a [Prometheus compatible](https://prometheus.io/) metric endpoint available via `GET /metrics`.

Additionally, the following endpoints are implemented, and are detailed below.

## Back-channel logout endpoint

```
POST /add-revoked-token
```

Can be configured in OpenID identity provider in order to support back-channel logout.

## Calendar users routes

Allow to oversee users that registered and used the DAV server.

### Listing registered users

```
GET /registeredUsers
```

Will return the list of registered users:

```
[
  {
   "email": "james@linagora.com",
   "firstname": "James",
   "lastname": "Bond",
   "id": "248y230r2c"
  },
  ...
]
```

### Registration of a new user

```
POST /registeredUsers
{
 "email": "james@linagora.com",
 "firstname": "James",
 "lastname": "Bond",
 "id": "248y230r2c"
}
```

Returns 201 created status code.

### Testing existence of a user

```
HEAD /registeredUsers?email=james@linagora.com
```

Returns a status code of 200 if the user is registered, 400 instead.

### Deleting a registered user

```
DELETE /registeredUsers?email=james@linagora.com
```

Deletes the registered user matching the given email.

The user is first removed from the sharees of every calendar delegated to them (user, team and resource calendars),
so that these calendars stay writable once the user is gone. The delegations the user granted on their own calendars
are revoked too, so that their delegates do not keep a copy of a calendar whose owner no longer exists.

Status codes:
- 204 if deleted
- 400 if the email query parameter is missing
- 404 if the user does not exist

### Updating a user registration

```
PATCH /registeredUsers?=248y230r2c
{
 "email": "james2@linagora.com",
 "firstname": "James2",
 "lastname": "Bond2"
}
```

Will set the fields of the user to the following value.

Status code: 204

### Import LDAP users

```
POST /registeredUsers/tasks?task=importFromLDAP&usersPerSecond=100
```

Will collect all users from LDAP and add them to twake calendar if not exist.

The query parameter `usersPerSecond` controls the concurrency. Defaults to 100.

This endpoint returns a webdmin task with the following additional information:

- processedUserCount: integer
- failedUserCount: integer
- runningOptions.usersPerSecond: integer

### Add missing fields to registered users

```
POST /registeredUsers?action=addMissingFields
```

Will add missing `email` and `firstnames` fields to existing registered users that don't have them.
This is a migration task to update legacy user documents.

The `email` field is extracted from `accounts.emails[0]`.
The `firstnames` field is computed by splitting the `firstname` field by spaces (e.g., "Jean Paul" becomes ["Jean", "Paul"]).

This endpoint returns a webadmin task with the following additional information:

```json
{
  "type": "add-missing-fields",
  "timestamp": "2025-11-24T10:15:30.00Z",
  "processedUsers": 100,
  "upgradedUsers": 25,
  "errorCount": 0
}
```

Where:
- `processedUsers`: Total number of users processed
- `upgradedUsers`: Number of users that were updated with missing fields
- `errorCount`: Number of errors encountered during migration

Status codes:
- `201`: Task successfully submitted
- `400`: Invalid action parameter

## Domain member synchronisation

Only enabled if LDAP is configured.

### 1. Synchronize all domains
```
POST /addressbook/domain-members?task=sync
```

Synchronizes LDAP members for **all existing domains**.

Both sync routes synchronize all user search modes, including `disabled`. A missing address book is created with member read access only when the resolved `userSearchMode` is `enabled`.

Optional query parameters:
- `ignoredDomains` : [String] Comma-separated list of domains to exclude from synchronization
- `ldapFilter` : [String] Optional, URL-encoded LDAP search filter (RFC 4515). See [Restricting members with an LDAP filter](#restricting-members-with-an-ldap-filter).

Example:

```
POST /addressbook/domain-members?task=sync&ignoredDomains=twake.app,example.org
```

### 2. Synchronize a single domain
```
POST /addressbook/domain-members/{domain}?task=sync
```

Synchronizes LDAP members only for the specified domain.

Optional query parameters:
- `ldapFilter` : [String] Optional, URL-encoded LDAP search filter (RFC 4515). See [Restricting members with an LDAP filter](#restricting-members-with-an-ldap-filter).

### Restricting members with an LDAP filter

By default the synchronization selects every LDAP entry whose `objectClass` matches the configured user
object class and whose `mail` belongs to the domain. The optional `ldapFilter` parameter lets you narrow
that selection: the provided filter is **AND-combined** with the default one.

A typical use case is hiding a *secret department* from the global `Domain Members` address book while still
synchronizing everyone else. Pass an exclusion filter so the secret department is never projected:

```
POST /addressbook/domain-members?task=sync&ldapFilter=(!(departmentNumber=SECRET))
```

> ⚠️ The synchronization computes a diff and **removes** from the `Domain Members` address book every
> contact that is no longer returned by LDAP. As a consequence, a filtered synchronization deletes the
> excluded members from the address book. You must therefore **always** run the synchronization with the
> same filter — a subsequent unfiltered synchronization would re-add the previously excluded members.

An invalid `ldapFilter` value results in a `400 Bad Request`.

### Task additional information

Both endpoints will return a webadmin task with the following additional information:

```
"additionalInformation": {
    "type": "sync-domain-members-contacts-ldap-to-dav",
    "domain": null,
    "ignoredDomains": [ "twake.app" ],
    "ldapFilter": "(!(departmentNumber=SECRET))",
    "timestamp": "${json-unit.any-string}",
    "addedCount": 1,
    "addFailureContacts": [],
    "updatedCount": 0,
    "updateFailureContacts": [],
    "deletedCount": 0,
    "deleteFailureContacts": []
}
```

`ldapFilter` is only present when the parameter was supplied.

## Delete domain members contacts

Removes the contacts stored in the `Domain Members` address book. This does **not** touch LDAP; it only
clears the contacts that were projected into the DAV (CardDav) `domain-members` address book.
If the address book does not exist, the task completes without creating it.

Only enabled if LDAP is configured.

### 1. Delete contacts of all domains
```
DELETE /addressbook/domain-members
```

Removes the `Domain Members` contacts of **all existing domains**.

Optional query parameters:
- `ignoredDomains` : [String] Comma-separated list of domains to exclude from the deletion

Example:

```
DELETE /addressbook/domain-members?ignoredDomains=twake.app,example.org
```

### 2. Delete contacts of a single domain
```
DELETE /addressbook/domain-members/{domain}
```

Removes the `Domain Members` contacts only for the specified domain.

Status codes:
- `201`: Task successfully submitted
- `400`: Invalid domain or `ignoredDomains` parameter
- `404`: The specified domain does not exist (single-domain endpoint only)

### Task additional information

Both endpoints will return a webadmin task with the following additional information:

```
"additionalInformation": {
    "type": "clear-domain-members-contacts-dav",
    "domain": "twake.app",
    "ignoredDomains": null,
    "timestamp": "${json-unit.any-string}",
    "deletedCount": 12,
    "deleteFailureContacts": []
}
```

Where `domain` is set for the single-domain endpoint and `ignoredDomains` is set for the all-domains endpoint.

## Common contacts routes

Only enabled when common contacts are enabled (`common.contacts.enabled=true`).

### Republish all contacts

```
POST /contacts?action=republish&contactsPerSecond=100
POST /contacts?action=republish&scope=domain
POST /contacts?action=republish&scope=user
```

Iterates all registered users and all domains, lists the contacts of their CardDav address books through an
`addressbook-query` REPORT, and republishes every contact as an `ADD` JSContact event on the `twake:contacts:common`
exchange. The `revision` of these events is the sync token of the address book, read before its contacts, see
[Common Contacts](../features/common-contacts.md#common-contacts-event).

The contacts of each address book are sent between a `SYNC_START` and a `SYNC_END` event, see
[Republication of an address book](../features/common-contacts.md#republication-of-an-address-book). Address books are
sent one at a time.

Address books shared with, or delegated to, a user are listed under that user as mirrors of the owner's address book
(`openpaas:source`): they are skipped, so each contact is published once, with its owner as audience.

Optional query parameter:
- `contactsPerSecond` controls the publishing rate. Defaults to 100.
- `scope` : `domain`, `user`. `domain` restricts the republication to the address books owned by the domains, `user` to
the address books owned by the users

### Republish the contacts of a user

```
POST /users/btellier@linagora.com/contacts?action=republish&contactsPerSecond=100
```

Republishes the contacts of the address books owned by that user.

### Republish the contacts of a domain

```
POST /domains/linagora.com/contacts?action=republish&contactsPerSecond=100
POST /domains/linagora.com/contacts?action=republish&scope=domain
POST /domains/linagora.com/contacts?action=republish&scope=user
```

Republishes the contacts of the address books owned by the users of that domain, as well as the contacts of the
address books owned by the domain itself.

Optional query parameter:
- `scope` : `domain`, `user`. `domain` restricts the republication to the address books owned by the domain, `user` to
the address books owned by the users of that domain

### Status codes

- `201`: Task successfully submitted
- `400`: Invalid `action`, `scope` or `contactsPerSecond` parameter
- `404`: The specified user or domain does not exist

### Task additional information

All endpoints return a webadmin task with the following additional information:

```
"additionalInformation": {
    "type": "republish-common-contacts",
    "timestamp": "${json-unit.any-string}",
    "processedContactCount": 12,
    "failedContactCount": 0,
    "failedAddressBookCount": 0,
    "failedUserCount": 0,
    "failedDomainCount": 0,
    "contactsPerSecond": 100
}
```

`username` is added for the user endpoint, `domain` for the domain endpoint, and `scope` echoes the `scope` query
parameter. Those fields are omitted when they do not apply.

## Contact autocomplete

Reindex Sabre contacts for all users and domains, one user, or one domain (including its users and team address books):

```
POST /contacts/autocomplete?task=reindex
POST /users/{username}/contacts/autocomplete?task=reindex
POST /domains/{domain}/contacts/autocomplete?task=reindex
```

Indexes owned user, domain and team address books; skips shared, delegated and subscribed mirrors and team mailboxes.

Returns `201 Created` with `{"taskId":"..."}`. Track progress with `GET /tasks/{taskId}`.
Task details include `processedContactCount`, `failedContactCount`, `failedAddressBookCount`, `failedUserCount` and
`failedDomainCount`. Failures result in `PARTIAL` rather than `COMPLETED`.

## Calendar events

### Calendar event reindexing

```
POST /calendars?task=reindex&eventsPerSecond=100&calendarsConcurrency=1
```

Will iterate all registered user calendars and reindex their events.

The query parameter `eventsPerSecond` controls the indexing rate. Defaults to 100.

The query parameter `calendarsConcurrency` controls how many calendars can be exported and parsed concurrently for a user. Defaults to 1.

This endpoint returns a webdmin task with the following additional information:

 - processedEventCount: integer
 - failedEventCount: integer
 - runningOptions.eventsPerSecond: integer
 - runningOptions.calendarsConcurrency: integer
 

### Alarm rescheduling

```
POST /calendars?task=scheduleAlarms?eventsPerSecond=100
```

Will iterate all registered user calendar and reschedule future alarms.

The query parameter `eventsPerSecond` controls the concurrency. Defaults to 100.

This endpoint returns a webdmin task with the following additional information:

- processedEventCount: integer
- failedEventCount: integer
- runningOptions.eventsPerSecond: integer

### Calendar event archival

Calendar events can be archived into a dedicated archival calendar using the Webadmin task framework.
This operation is asynchronous and supports both **all users** and **single user** modes.

#### Archive events of all users

```
POST /calendars?task=archive
```

This endpoint iterates over **all registered users** and archives their calendar events matching the provided criteria.

##### Supported query parameters

| Parameter             | Type     | Optional | Description                                                                 |
|-----------------------|----------|----------|-----------------------------------------------------------------------------|
| `createdBefore`       | duration | yes      | Archive events whose `DTSTAMP` is before now minus the given duration (e.g. `5d`, `12h`, `1y`) |
| `lastModifiedBefore`  | duration | yes      | Archive events whose `LAST-MODIFIED` is before now minus the given duration (e.g. `5d`, `12h`, `1y`) |
| `masterDtStartBefore` | duration | yes      | Archive events whose master `DTSTART` is before now minus the given duration (e.g. `5d`, `12h`, `1y`) |
| `isRejected`          | boolean  | yes      | When `true`, archive only events rejected by the user                         |
| `isNotRecurring`      | boolean  | yes      | When `true`, archive only non-recurring events (events without RRULE, RDATE, or RECURRENCE-ID) |
| `eventsPerSecond`     | integer  | yes      | Throttling parameter controlling processing speed (default: `100`)          |

- When **no criteria parameter is provided**, all events are archived.
- All criteria are combined using **AND** logic.

Example:

```
POST /calendars?task=archive&createdBefore=5d&isRejected=true
```

#### Archive events of a single user

```
POST /calendars/{username}?task=archive
```

Archives calendar events **only for the specified user**.

The same query parameters are supported as for the all-users endpoint.

- When **no criteria parameter is provided**, all events of the user are archived.
- If the user does not exist, the request fails.

Example:

```
POST /calendars/john.doe@linagora.com?task=archive&lastModifiedBefore=30d
```

#### Task response

Both endpoints return a Webadmin task:

```json
{
  "taskId": "b7c8c3b0-5c5b-4e89-9e56-1a9f0d2e3a42"
}
```

Task details can be retrieved via:

```
GET /tasks/{taskId}
GET /tasks/{taskId}/await
```

Example task result:

```json
{
  "status": "completed",
  "additionalInformation": {
    "archivedEventCount": 12,
    "failedEventCount": 0,
    "runningOptions": {
      "eventsPerSecond": 100
    },
    "criteria": {
      "createdBefore": "2025-12-22T00:00:00Z",
      "lastModifiedBefore": null,
      "masterDtStartBefore": null,
      "rejectedOnly": true,
      "isNotRecurring": true
    }
  }
}
```

Where:
- `archivedEventCount`: Number of events successfully archived
- `failedEventCount`: Number of events that failed to be archived
- `runningOptions.eventsPerSecond`: Effective throttling parameter used by the task
- `criteria`: Effective archival criteria applied for the task

**Note:** When using the single-user archival endpoint (`POST /calendars/{username}?task=archive`),
the task `additionalInformation` also contains a `targetUser` property indicating the archived user.

#### Validation and error cases

| Scenario | Status |
|--------|--------|
| Unknown user (single-user endpoint) | `404 Not Found` |
| Invalid query parameter | `400 Bad Request` |

## Resource routes

All resource routes are scoped under a domain: `/domains/{domain}/resources`.

### Listing resources

```
GET /domains/linagora.com/resources
```

Will list existing resources for that domain:

```
[
  {
    "name": "Resource name",
    "deleted": false,
    "description": "Descripting",
    "id": "RESOURCE_ID_1",
    "icon": "laptop",
    "domain": "linagora.com",
    "creator":"user1@linagora.com",
    "administrators": [
      {
        "email": "user1@linagora.com",
        "davRight": "dav:read-write"
      },
      {
        "email": "user2@linagora.com",
        "davRight": "dav:administration"
      }
    ]
  }
]
```

Status codes:
 - 200 when returning results
 - 400 when domain name is malformed
 - 404 when domain does not exist

### Getting a specific resource

```
GET /domains/linagora.com/resources/RESOURCE_ID
```

Will return the corresponding resource:

```
  {
    "name": "Resource name",
    "deleted": false,
    "description": "Descripting",
    "id": "RESOURCE_ID",
    "creator":"user1@linagora.com",
    "icon": "laptop",
    "domain": "linagora.com",
    "administrators": [
      {
        "email": "user1@linagora.com",
        "davRight": "dav:read-write"
      },
      {
        "email": "user2@linagora.com",
        "davRight": "dav:administration"
      }
    ]
  }
```

Status codes: 404 if domain or resource not found (or resource belongs to another domain), 200 otherwise.

### Marking a resource as deleted

```
DELETE /domains/linagora.com/resources/RESOURCE_ID
```

Will mark the resource as deleted.

Status codes: 404 if domain or resource not found, 204 otherwise.

### Creating a resource

```
POST /domains/linagora.com/resources
{
  "name": "Resource name",
  "description": "Descripting",
  "creator":"user1@linagora.com",
  "icon": "laptop",
  "administrators": [
    {
      "email": "user1@linagora.com",
      "davRight": "dav:read-write"
    },
    {
      "email": "user2@linagora.com",
      "davRight": "dav:administration"
    }
  ]
}
```

The `administrators` field is optional. Omitting it (or providing an empty list) creates a resource with no administrator:

```
POST /domains/linagora.com/resources
{
  "name": "Resource name",
  "description": "Descripting",
  "creator":"user1@linagora.com",
  "icon": "laptop"
}
```

Will create the following resource.

Status codes:
 - 201 if created. Location header contains the URL to read resource details
 - 400 if invalid: missing or blank `name`, unsupported `icon`, creator/administrator do not exist, or extra fields / invalid JSON
 - 404 if domain does not exist

`name` is required and must not be blank. `icon` is optional; when provided, it must be one of the icons served by
`GET /images/icon/{icon}.svg` (see [the icon list](https://github.com/linagora/twake-calendar-side-service/tree/main/calendar-rest-api/src/main/resources/icons/resources)),
without the `.svg` extension, e.g. `laptop` or `meeting-room`.

A resource without administrator is not subject to the validation flow: any event request with this resource is
automatically accepted.

An administrator has `email` and an optional `davRight`: `dav:read-write` (access 3, default) or
`dav:administration` (access 5). Responses return `davRight`.

### Updating a resource

```
PATCH /domains/linagora.com/resources/RESOURCE_ID
{
  "name": "Resource name 2",
  "description": "Descripting 2",
  "icon": "battery",
  "administrators": [
    {
      "email": "user2@linagora.com",
      "davRight": "dav:administration"
    }
  ]
}
```

Would update the resource accordingly. Each field is optional; omitting a field leaves it unchanged.

When provided, `name` must not be blank nor hold control characters, and `icon` must be a supported icon, as for creation.

Status codes: 204 if updated, 400 if invalid (e.g. blank name, unsupported icon, administrator not found), 404 if domain or resource not found.

Both rights can update event participation; only `dav:administration` can manage the resource ACL.

### Counting the events of a resource

```
GET /domains/linagora.com/resources/RESOURCE_ID/eventCount
```

Returns the number of calendar objects (`.ics` files) booked on this resource. A recurring event counts
as a single event.

```json
{"count": 805}
```

**Status codes**:
- `200`: the event count is returned
- `400`: the domain name is invalid
- `404`: the domain or the resource does not exist

### Exporting the content of a resource calendar

```
POST /domains/linagora.com/resources/RESOURCE_ID?action=export
```

Returns a `text/calendar` ICS document holding all the events booked on this resource, in the format
described in [Exporting the content of a calendar](#exporting-the-content-of-a-calendar).

**Status codes**:
- `200`: the ICS content of the resource calendar
- `400`: the `action` query parameter is missing or is neither `export` nor `import` (the value is case-sensitive)
- `404`: the domain or the resource does not exist

### Importing events into a resource calendar

```
POST /domains/linagora.com/resources/RESOURCE_ID?action=import
```

The request body is an ICS document, typically the one returned by the export route. The VEVENTs are
grouped by UID - a master event and its recurrence overrides thus yield a single event - and each
resulting event is created in the resource calendar, alongside the time zones it relies on. Events
already present in the calendar are overwritten.

This triggers a task, and returns its identifier:

```json
{"taskId": "6d3bb34e-9dfc-4ecc-a5d0-05a6f2a0e6d6"}
```

The task details are available on `GET /tasks/{taskId}`:

```json
{
  "type": "domain-calendar-import",
  "additionalInformation": {
    "domain": "linagora.com",
    "calendarType": "resource",
    "calendarId": "64f1c2b8e4b0a1d2c3f4e5a6",
    "totalEventCount": 12,
    "importedEventCount": 12,
    "failedEventCount": 0,
    "timestamp": "2026-06-01T08:00:00Z"
  }
}
```

**Status codes**:
- `201`: the import task was created
- `400`: the body is not a valid ICS document, or holds no event to import, or more than `webadmin.import.max.items` events
- `408`: the body was not received within 2 minutes
- `413`: the body is over `webadmin.import.max.size`
- `429`: `webadmin.import.max.pending` imports are already waiting or running: retry once one is over
- `404`: the domain or the resource does not exist, or the resource is marked as deleted

Resources marked as deleted keep their calendar: their content stays readable through the counting and
export routes, but may no longer be written to.

### Changing the public visibility of a resource

```
POST /domains/linagora.com/resources/RESOURCE_ID/publicRight
{
  "public_right": "{DAV:}read"
}
```

Supported `public_right` values, as for [user calendars](#changing-the-public-visibility-of-a-calendar):
- `"{DAV:}read"`: anyone authenticated can read the calendar (public calendar)
- `""`: removes public rights (private calendar)

**Status codes**:
- `204`: the public visibility was updated
- `400`: the domain name is invalid, or the `public_right` value is missing or unsupported
- `404`: the domain or the resource does not exist, or the resource is marked as deleted

## Team calendar routes

Team calendar routes manage team calendar metadata.
Use the `id` as the stable identifier.

All routes are scoped under a domain: `/domains/{domain}/team-calendars`.

### Creating a team calendar

```
POST /domains/linagora.com/team-calendars
{
  "name": "sales",
  "displayName": "Sales Team"
}
```

Returns `201 Created` with a `Location` header and the created entity:

```json
{
  "id": "64f1c2...",
  "domainId": "6501a9...",
  "domainName": "linagora.com",
  "name": "sales",
  "displayName": "Sales Team",
  "creation": "2026-06-23T08:00:00Z",
  "updated": "2026-06-23T08:00:00Z"
}
```

Status codes:
- `201` when created
- `400` when the domain name or request body is invalid
- `404` when the domain does not exist

Creation is not idempotent.
The `name` lookup can return several team calendars.

### Listing team calendars

```
GET /domains/linagora.com/team-calendars
```

Returns all team calendars of the domain:

```json
[
  {
    "id": "64f1c2...",
    "domainId": "6501a9...",
    "domainName": "linagora.com",
    "name": "sales",
    "displayName": "Sales Team",
    "creation": "2026-06-23T08:00:00Z",
    "updated": "2026-06-23T08:00:00Z"
  }
]
```

Status codes:
- `200` on success
- `400` when the domain name is invalid
- `404` when the domain does not exist

### Getting a team calendar by id

```
GET /domains/linagora.com/team-calendars/64f1c2...
```

Returns the matching team calendar.

Status codes:
- `200` on success
- `400` when the domain name is invalid
- `404` when the domain or team calendar does not exist

### Updating a team calendar display name

```
PATCH /domains/linagora.com/team-calendars/64f1c2...
{
  "displayName": "Global Sales"
}
```

Only `displayName` is updated. It must not be blank nor hold control characters.

Status codes:
- `200` on success
- `400` when the domain name or request body is invalid
- `404` when the domain or team calendar does not exist

### Deleting a team calendar

```
DELETE /domains/linagora.com/team-calendars/64f1c2...
```

Deletes the team calendar metadata.

Status codes:
- `204` on success
- `400` when the domain name is invalid
- `404` when the domain does not exist

### Counting the events of a team calendar

```
GET /domains/linagora.com/team-calendars/64f1c2.../eventCount
```

Returns the number of calendar objects (`.ics` files) stored in this team calendar. A recurring event
counts as a single event.

```json
{"count": 805}
```

**Status codes**:
- `200`: the event count is returned
- `400`: the domain name is invalid
- `404`: the domain or the team calendar does not exist

### Exporting the content of a team calendar

```
POST /domains/linagora.com/team-calendars/64f1c2...?action=export
```

Returns a `text/calendar` ICS document holding all the events of the team calendar, in the format
described in [Exporting the content of a calendar](#exporting-the-content-of-a-calendar).

**Status codes**:
- `200`: the ICS content of the team calendar
- `400`: the `action` query parameter is missing or is neither `export` nor `import` (the value is case-sensitive)
- `404`: the domain or the team calendar does not exist

### Importing events into a team calendar

```
POST /domains/linagora.com/team-calendars/64f1c2...?action=import
```

The request body is an ICS document, typically the one returned by the export route. The VEVENTs are
grouped by UID - a master event and its recurrence overrides thus yield a single event - and each
resulting event is created in the team calendar, alongside the time zones it relies on. Events already
present in the calendar are overwritten.

This triggers a task, and returns its identifier:

```json
{"taskId": "6d3bb34e-9dfc-4ecc-a5d0-05a6f2a0e6d6"}
```

The task details are available on `GET /tasks/{taskId}`:

```json
{
  "type": "domain-calendar-import",
  "additionalInformation": {
    "domain": "linagora.com",
    "calendarType": "team-calendar",
    "calendarId": "64f1c2b8e4b0a1d2c3f4e5a6",
    "totalEventCount": 12,
    "importedEventCount": 12,
    "failedEventCount": 0,
    "timestamp": "2026-06-01T08:00:00Z"
  }
}
```

**Status codes**:
- `201`: the import task was created
- `400`: the body is not a valid ICS document, or holds no event to import, or more than `webadmin.import.max.items` events
- `408`: the body was not received within 2 minutes
- `413`: the body is over `webadmin.import.max.size`
- `429`: `webadmin.import.max.pending` imports are already waiting or running: retry once one is over
- `404`: the domain or the team calendar does not exist

### Changing the public visibility of a team calendar

```
POST /domains/linagora.com/team-calendars/64f1c2.../publicRight
{
  "public_right": "{DAV:}read"
}
```

Supported `public_right` values, as for [user calendars](#changing-the-public-visibility-of-a-calendar):
- `"{DAV:}read"`: anyone authenticated can read the calendar (public calendar)
- `""`: removes public rights (private calendar)

**Status codes**:
- `204`: the public visibility was updated
- `400`: the domain name is invalid, or the `public_right` value is missing or unsupported
- `404`: the domain or the team calendar does not exist

### Listing team calendar members

```
GET /domains/linagora.com/team-calendars/64f1c2.../members
```

Returns the Team Calendar members derived from DAV sharing rights:

```json
[
  {
    "username": "alice@linagora.com",
    "role": "viewer",
    "davRight": "dav:read"
  },
  {
    "username": "bob@linagora.com",
    "role": "manager",
    "davRight": "dav:administration"
  }
]
```

Role mapping:
- `viewer`: `dav:read`
- `member`: `dav:read-write`
- `manager`: `dav:administration`

Status codes:
- `200` on success
- `400` when the domain name is invalid
- `404` when the domain or team calendar does not exist
- `500` when the DAV server cannot be reached or rejects the read operation

### Adding / removing team calendar members

```
POST /domains/linagora.com/team-calendars/64f1c2.../members/invitee
{
  "share": {
    "set": [
      {"dav:href": "mailto:alice@linagora.com", "dav:read": true},
      {"dav:href": "mailto:bob@linagora.com", "dav:read-write": true},
      {"dav:href": "mailto:cedric@linagora.com", "dav:administration": true}
    ],
    "remove": [
      {"dav:href": "mailto:david@linagora.com"}
    ]
  }
}
```

Each set entry grants or updates the right for the given user; each remove entry revokes
the sharing for the given user.
This is a partial update: `set` grants or updates member rights, while `remove` revokes them. Omitted members are left
unchanged.

Status codes:
- `204`: the sharees were updated
- `400`: invalid domain name, malformed request body,candidate member is invalid or unknown...
- `404`: the domain or team calendar does not exist
- `500`: the DAV server cannot be reached or rejects the update operation

## Domain registered users routes

Domain-scoped mirror of the `/registeredUsers` routes, allowing multi-tenant safe access.
The global `/registeredUsers` routes remain available for global admin operations.

### Listing users of a domain

```
GET /domains/linagora.com/registeredUsers
```

Returns only users whose email belongs to `linagora.com`:

```json
[
  {
    "email": "james@linagora.com",
    "firstname": "James",
    "lastname": "Bond",
    "id": "248y230r2c"
  }
]
```

Optional `?email=` filter to retrieve a single user:

```
GET /domains/linagora.com/registeredUsers?email=james@linagora.com
```

Returns 404 if the user does not exist or belongs to another domain.

Status codes:
- 200 on success
- 400 if domain name is malformed
- 404 if domain does not exist

### Adding a user to a domain

```
POST /domains/linagora.com/registeredUsers
{
  "email": "james@linagora.com",
  "firstname": "James",
  "lastname": "Bond"
}
```

The email domain must match the URL domain.

Status codes:
- 201 if created
- 400 if a required field is missing or the email domain does not match the URL domain
- 404 if domain does not exist
- 409 if a user with that email already exists

### Testing existence of a user within a domain

```
HEAD /domains/linagora.com/registeredUsers?email=james@linagora.com
HEAD /domains/linagora.com/registeredUsers?id=248y230r2c
```

Returns 200 if the user exists and belongs to that domain, 404 otherwise.

### Updating a user within a domain

```
PATCH /domains/linagora.com/registeredUsers?id=248y230r2c
{
  "email": "james2@linagora.com",
  "firstname": "James2",
  "lastname": "Bond2"
}
```

Status codes:
- 204 if updated
- 400 if required fields are missing
- 404 if the user does not exist or belongs to another domain
- 409 if the new email is already taken

### Deleting a user within a domain

```
DELETE /domains/linagora.com/registeredUsers?email=james@linagora.com
```

Deletes the registered user matching the given email when the user belongs to the domain in the URL.

The user is first removed from the sharees of every calendar delegated to them (user, team and resource calendars),
so that these calendars stay writable once the user is gone. The delegations the user granted on their own calendars
are revoked too, so that their delegates do not keep a copy of a calendar whose owner no longer exists.

Status codes:
- 204 if deleted
- 400 if the domain name is malformed or the email query parameter is missing
- 404 if the domain does not exist, the user does not exist, or the user belongs to another domain

## Domain admins routes

Manage the list of administrators (admins) for each domain.

### Listing domain administrators

```
GET /domains/{domainName}/admins
```

Example:

```
GET /domains/linagora.com/admins
```

Returns the list of admins of the domain:

```json
[
  "user1@linagora.com",
  "user2@linagora.com"
]
```

**Status codes**:
- `200` when returning the list (can be empty if the domain exists but has no admins).
- `404` when the domain does not exist.
- `400` when `domainName` has an invalid format.

---

### Adding a domain administrator

```
PUT /domains/{domainName}/admins/{username}
```

Example:

```
PUT /domains/linagora.com/admins/user1@linagora.com
```

Adds the user `user1@linagora.com` as an admin of domain `linagora.com`. The user must belong to the domain: a user of another domain cannot administer it.

**Status codes**:
- `204` if successfully added (idempotent: calling multiple times with the same user still returns `204`).
- `404` if the domain does not exist, or if the user belongs to the domain and does not exist.
- `400` if `domainName` or `username` has an invalid format, or if the user does not belong to the domain, whether or not they exist.

---

### Revoking domain administrator rights

```
DELETE /domains/{domainName}/admins/{username}
```

Example:

```
DELETE /domains/linagora.com/admins/user1@linagora.com
```

Revokes administrator rights of user `user1@linagora.com` for domain `linagora.com`.

**Status codes**:
- `204` if successful, even if the user exists but was not an admin (idempotent). A user of another domain always gets `204`, whether or not they exist, so that the accounts of other domains are not disclosed; their administrator rights on the domain, if any, are revoked.
- `404` if the domain does not exist, or if the user belongs to the domain and does not exist.
- `400` if `domainName` or `username` has an invalid format.

## Domain settings routes

Manage per-domain configuration settings.

### Retrieving domain settings

```
GET /domains/{domain}/settings
```

Example:

```
GET /domains/linagora.com/settings
```

Returns the explicitly configured settings for the domain alongside the effective resolved values. Fields at the top level set to `null` are not configured for this domain. The `resolved` object always contains the effective value after applying configuration file and system defaults as fallback.

```json
{
  "userSearchMode": "limited",
  "resourceSearchEnabled": null,
  "defaultCalendarPublicVisibility": null,
  "calendarPublicVisibilitySettingEnabled": null,
  "resolved": {
    "userSearchMode": "limited",
    "resourceSearchEnabled": true,
    "defaultCalendarPublicVisibility": "read",
    "calendarPublicVisibilitySettingEnabled": true
  }
}
```

**Field values** (top-level and `resolved`):
- `userSearchMode`: `"enabled"` | `"limited"` | `"disabled"` (top-level also allows `null`)
- `resourceSearchEnabled`: `true` | `false` (top-level also allows `null`)
- `defaultCalendarPublicVisibility`: `"read"` | `"private"` (top-level also allows `null`)
- `calendarPublicVisibilitySettingEnabled`: `true` | `false` (top-level also allows `null`)

**Status codes**:
- `200`: settings returned (all fields `null` when nothing has been configured)
- `400`: domain name has an invalid format
- `404`: domain does not exist

---

### Updating domain settings

```
PUT /domains/{domain}/settings
{
  "userSearchMode": "limited",
  "resourceSearchEnabled": false,
  "defaultCalendarPublicVisibility": null,
  "calendarPublicVisibilitySettingEnabled": true
}
```

All fields are required. A `null` value clears the setting for that field, causing it to fall back to the system default.

**Status codes**:
- `204`: settings saved
- `400`: a required field is missing, an unknown field is present, or a field value is invalid
- `404`: domain does not exist

---

### Partially updating domain settings

```
PATCH /domains/{domain}/settings
{
  "userSearchMode": "limited",
  "resourceSearchEnabled": null,
  "calendarPublicVisibilitySettingEnabled": false
}
```

All fields are optional. Only the fields present in the body are updated:
- A non-null value updates that field to the given value
- A `null` value clears that field (reverts to system default at resolution time)
- An absent field is left unchanged

**Status codes**:
- `204`: patch applied
- `400`: a field value is invalid
- `404`: domain does not exist

`PUT`/`PATCH` with `userSearchMode` also update the `domain-members` ACL: `enabled` grants member read access; `limited`/`disabled` revokes it while retaining administrator access and existing cards. Requires [esn-sabre#931](https://github.com/linagora/esn-sabre/issues/931).

The ACL is applied before saving settings. If the book is missing, `enabled`/`limited` creates it first; `disabled` saves the setting without creating it. On `500`, retry the same request idempotently. Sending the current mode reapplies its ACL; `null` uses the configuration fallback.

New books created by LDAP sync or SaaS provisioning grant member read access only in `enabled` mode.

**Upgrade:** Existing books are not migrated automatically. Admins must reapply the current `userSearchMode` via `PUT`/`PATCH /domains/{domain}/settings` for each existing `limited`/`disabled` domain to update its ACL.

---

## User calendar management routes

Administrative management of user calendars. These routes proxy the esn-sabre JSON API:
each call is translated into the corresponding DAV server call, authenticated by impersonating
the targeted user. The user is identified by his email address; the associated technical user
id is resolved automatically.

All routes return:
- `400`: the username is invalid or the request body is malformed
- `404`: the user is not registered (`User does not exist`)

### Listing the calendars of a user

```
GET /users/{usernameToBeUsed}/calendars
```

Example:

```
GET /users/btellier@linagora.com/calendars
```

Proxies `GET /calendars/{userId}.json?personal=true&sharedDelegationStatus=accepted&sharedPublicSubscription=true&withRights=true`
on the DAV server and returns the DAV server response verbatim. This includes personal calendars,
accepted delegations and public subscriptions, with their rights (`acl` and `invite` fields).

```json
{
  "_links": {"self": {"href": "/calendars/5f50a663bdaffe002629099c.json"}},
  "_embedded": {
    "dav:calendar": [
      {
        "_links": {"self": {"href": "/calendars/5f50a663bdaffe002629099c/5f50a663bdaffe002629099c.json"}},
        "dav:name": "#default",
        "apple:color": "#006400",
        "caldav:description": "",
        "acl": ["..."],
        "invite": ["..."]
      }
    ]
  }
}
```

**Status codes**:
- `200`: the calendar list is returned

### Counting the events of a calendar

```
GET /users/{usernameToBeUsed}/calendars/{calendarId}/eventCount
```

Example:

```
GET /users/btellier@linagora.com/calendars/0c5413b9-2ca3-4669-ae44-0d8083344ca8/eventCount
```

Returns the number of calendar objects (`.ics` files) stored in this calendar. A recurring event
counts as a single event. If several calendar objects share the same UID, each of them is counted.

```json
{"count": 805}
```

**Status codes**:
- `200`: the event count is returned
- `404`: the user or the calendar does not exist

### Creating a calendar

```
POST /users/{usernameToBeUsed}/calendars
{
  "id": "0e26ee47-cc4b-4aaa-8447-12588fdb11f1",
  "dav:name": "My calendar",
  "apple:color": "#F5CFD0",
  "caldav:description": "Some description"
}
```

Supported fields:
- `id` (optional): the collection identifier of the calendar to create. Generated (random UUID) when absent.
- `dav:name` (required): display name of the calendar
- `apple:color` (optional): color of the calendar
- `caldav:description` (optional): description of the calendar

Returns the identifier of the created calendar:

```json
{"id": "0e26ee47-cc4b-4aaa-8447-12588fdb11f1"}
```

**Status codes**:
- `201`: the calendar was created
- `400`: `dav:name` is missing or an unknown field is present

### Deleting a calendar

```
DELETE /users/{usernameToBeUsed}/calendars/{calendarId}
```

Example:

```
DELETE /users/btellier@linagora.com/calendars/0c5413b9-2ca3-4669-ae44-0d8083344ca8
```

Where `{calendarId}` is the collection identifier of the calendar, as returned by the listing route.

Also works for calendars obtained through delegation and subscriptions to public calendars:
deleting them removes the delegated copy / the subscription of this user, not the source calendar.

**Status codes**:
- `204`: the calendar was deleted
- `404`: the user or the calendar does not exist

### Exporting the content of a calendar

```
POST /users/{usernameToBeUsed}/calendars/{calendarId}?action=export
```

Example:

```
POST /users/btellier@linagora.com/calendars/0c5413b9-2ca3-4669-ae44-0d8083344ca8?action=export
```

Returns a `text/calendar` ICS document holding all the events of the calendar:

```
BEGIN:VCALENDAR
VERSION:2.0
PRODID:-//Sabre//Sabre VObject 4.5.6//EN
CALSCALE:GREGORIAN
BEGIN:VEVENT
UID:0f5f3f2e-4a1e-4c4e-9e9a-9d7f1b3c2a11
DTSTART:20260601T100000Z
DTEND:20260601T110000Z
SUMMARY:Sprint review
END:VEVENT
END:VCALENDAR
```

Exporting a subscription to a public calendar returns the content of the source calendar.

**Status codes**:
- `200`: the ICS content of the calendar
- `400`: the `action` query parameter is missing or is neither `export` nor `import` (the value is case-sensitive)
- `404`: the user or the calendar does not exist

### Importing events into a calendar

```
POST /users/{usernameToBeUsed}/calendars/{calendarId}?action=import
```

The request body is an ICS document, typically the one returned by the export route:

```
POST /users/btellier@linagora.com/calendars/0c5413b9-2ca3-4669-ae44-0d8083344ca8?action=import

BEGIN:VCALENDAR
VERSION:2.0
PRODID:-//Linagora//Twake Calendar//EN
BEGIN:VEVENT
UID:0f5f3f2e-4a1e-4c4e-9e9a-9d7f1b3c2a11
DTSTAMP:20260601T080000Z
DTSTART:20260601T100000Z
DTEND:20260601T110000Z
SUMMARY:Sprint review
END:VEVENT
END:VCALENDAR
```

The VEVENTs are grouped by UID - a master event and its recurrence overrides thus yield a single event -
and each resulting event is created in the calendar, alongside the time zones it relies on. Events already
present in the calendar are overwritten.

This triggers a task, and returns its identifier:

```json
{"taskId": "6d3bb34e-9dfc-4ecc-a5d0-05a6f2a0e6d6"}
```

The task details are available on `GET /tasks/{taskId}`:

```json
{
  "type": "calendar-import",
  "additionalInformation": {
    "username": "btellier@linagora.com",
    "calendarId": "0c5413b9-2ca3-4669-ae44-0d8083344ca8",
    "totalEventCount": 12,
    "importedEventCount": 12,
    "failedEventCount": 0,
    "timestamp": "2026-06-01T08:00:00Z"
  }
}
```

**Status codes**:
- `201`: the import task was created
- `400`: the body is not a valid ICS document, or holds no event to import, or more than `webadmin.import.max.items` events
- `408`: the body was not received within 2 minutes
- `413`: the body is over `webadmin.import.max.size`
- `429`: `webadmin.import.max.pending` imports are already waiting or running: retry once one is over
- `404`: the user or the calendar does not exist

### Updating details of a calendar

```
PATCH /users/{usernameToBeUsed}/calendars/{calendarId}
{
  "dav:name": "B test 2",
  "caldav:description": "sample desc",
  "apple:color": "#F5CFD0"
}
```

Proxies a `PROPPATCH` on the calendar. All fields are optional but at least one must be present.
Unknown fields are rejected.

**Status codes**:
- `204`: the calendar was updated
- `400`: empty body or unknown field
- `404`: the user or the calendar does not exist

### Changing the public visibility of a calendar

```
POST /users/{usernameToBeUsed}/calendars/{calendarId}/publicRight
{
  "public_right": "{DAV:}read"
}
```

Supported `public_right` values:
- `"{DAV:}read"`: anyone authenticated can read the calendar (public calendar)
- `""`: removes public rights (private calendar)

**Status codes**:
- `204`: the public visibility was updated
- `400`: missing or unsupported `public_right` value
- `404`: the user or the calendar does not exist

### Adding / removing invitees (delegation)

```
POST /users/{usernameToBeUsed}/calendars/{calendarId}/invitee
{
  "share": {
    "set": [
      {"dav:href": "mailto:twake-calendar-dev@linagora.com", "dav:administration": true},
      {"dav:href": "mailto:cmoussu@linagora.com", "dav:read": true},
      {"dav:href": "mailto:xguimard@linagora.com", "dav:read-write": true}
    ],
    "remove": [
      {"dav:href": "mailto:xxx@linagora.com"}
    ]
  }
}
```

The body is proxied verbatim to the DAV server. Each `set` entry grants a right to the given
user (`dav:read`, `dav:read-write` or `dav:administration`), each `remove` entry revokes
the sharing for the given user.

**Status codes**:
- `204`: the sharees were updated
- `400`: missing `share` field, `dav:href` is not a `mailto:` URI, or a `set` entry carries no right
- `404`: the user or the calendar does not exist

## Domain address book routes

Administrative access to the address books owned by a domain, namely the domain address book (`dab`)
and the `Domain Members` address book (`domain-members`). These routes proxy the Sabre DAV server,
authenticated with the technical token of the domain.

### Counting the contacts of a domain address book

```
GET /domains/{domain}/addressbooks/{addressBookId}/contactCount
```

Where `{addressBookId}` can have the values `dab` and `domain-members`:

 - `domain-members` holds the contact, often extracted by LDAP, of the members of the domain
 - `dab` stands for `Domain Address Book` holds extra contacts visible by all members of the domain

```
GET /domains/linagora.com/addressbooks/dab/contactCount
GET /domains/linagora.com/addressbooks/domain-members/contactCount
```

Returns the number of contacts of the address book:

```json
{"count": 805}
```

**Status codes**:
- `200`: the contact count is returned
- `400`: the domain is invalid
- `404`: the domain (`Domain does not exist`) or the address book (`Address book does not exist`) does not exist
- `500`: error while calling the DAV server

### Exporting the content of a domain address book

```
POST /domains/{domain}/addressbooks/{addressBookId}?action=export
```


```
POST /domains/linagora.com/addressbooks/dab?action=export
POST /domains/linagora.com/addressbooks/domain-members?action=export
```

Returns, as `text/vcard`, the vCards of all the contacts of the address book:

```
BEGIN:VCARD
VERSION:4.0
UID:3f1a1c8e-1c1a-4a0e-9a5f-0b5f4a2b1c0d
FN:John Doe
EMAIL:john.doe@linagora.com
END:VCARD
```

The response body is empty when the address book holds no contact.

**Status codes**:
- `200`: the content of the address book is returned
- `400`: the domain is invalid, or the `action` query parameter is missing or unsupported. Only `export` and `import` are supported, case-sensitively.
- `404`: the domain or the address book does not exist
- `500`: error while calling the DAV server

### Importing contacts into a domain address book

```
POST /domains/{domain}/addressbooks/{addressBookId}?action=import
```

The request body holds the vCards to import, typically the ones returned by the export route:

```
POST /domains/linagora.com/addressbooks/dab?action=import

BEGIN:VCARD
VERSION:4.0
UID:3f1a1c8e-1c1a-4a0e-9a5f-0b5f4a2b1c0d
FN:John Doe
EMAIL:john.doe@linagora.com
END:VCARD
```

Contacts are stored under their UID - a random one is generated for those carrying none - hence re-importing
an exported address book updates its contacts rather than duplicating them.

The `domain-members` address book is fed by the LDAP synchronization of the domain members, hence imports into it
are rejected. Import is supported solely by the `dab` Domain Address Book. Neither Sabre nor the side service creates
`dab` with the domain, hence the import creates it, readable by the members of the domain, when it is missing.

This triggers a task, and returns its identifier:

```json
{"taskId": "6d3bb34e-9dfc-4ecc-a5d0-05a6f2a0e6d6"}
```

The task details are available on `GET /tasks/{taskId}`:

```json
{
  "type": "domain-addressbook-import",
  "additionalInformation": {
    "domain": "linagora.com",
    "addressBookId": "dab",
    "totalContactCount": 12,
    "importedContactCount": 12,
    "failedContactCount": 0,
    "timestamp": "2026-06-01T08:00:00Z"
  }
}
```

**Status codes**:
- `201`: the import task was created
- `400`: the domain is invalid, the body holds no contact to import, the address book is `domain-members`, or more than `webadmin.import.max.items` contacts
- `408`: the body was not received within 2 minutes
- `413`: the body is over `webadmin.import.max.size`
- `429`: `webadmin.import.max.pending` imports are already waiting or running: retry once one is over
- `404`: the domain does not exist, or the address book does not exist and is not `dab`
- `500`: error while calling the DAV server

### Copying the users of another domain into a domain address book

```
POST /domains/{domain}/addressbooks/{addressBookId}?action=copyFrom&sourceDomain={sourceDomain}[&ldapFilter={ldapFilter}]
```

```
POST /domains/teachers.school.org/addressbooks/dab?action=copyFrom&sourceDomain=students.school.org
POST /domains/teachers.school.org/addressbooks/dab?action=copyFrom&sourceDomain=students.school.org&ldapFilter=(employeeType=student)
```

Adds the users of `sourceDomain` as contacts of the address book, so that the members of `{domain}` can auto-complete
them. Typically, a school holding teachers and students in separate domains copies the students into the teachers
domain address book: teachers auto-complete students, and not the other way around.

Only enabled if LDAP is configured.

The users are read from the LDAP, with their LDAP names and phone numbers. When `ldapFilter` (an RFC 4515 LDAP filter)
is specified, only the users matching it are copied.

Each contact UID derives from the user mail address, hence copying again updates the previously copied contacts rather
than duplicating them. Contacts are never deleted: combine with the clear route
(`DELETE /domains/{domain}/addressbooks/{addressBookId}/contacts?sourceDomain={sourceDomain}`) to drop users that left
the source domain.

The `domain-members` address book is fed by the LDAP synchronization of the domain members, hence copying into it is
rejected.

This triggers a task, and returns its identifier:

```json
{"taskId": "6d3bb34e-9dfc-4ecc-a5d0-05a6f2a0e6d6"}
```

The task details are available on `GET /tasks/{taskId}`:

```json
{
  "type": "domain-addressbook-copy",
  "additionalInformation": {
    "domain": "teachers.school.org",
    "addressBookId": "dab",
    "sourceDomain": "students.school.org",
    "ldapFilter": "(employeeType=student)",
    "copiedContactCount": 120,
    "failedContactCount": 0,
    "timestamp": "2026-06-01T08:00:00Z"
  }
}
```

`ldapFilter` is omitted when no LDAP filter was specified.

**Status codes**:
- `201`: the copy task was created
- `400`: the domain, `sourceDomain` or `ldapFilter` is invalid, `sourceDomain` is missing, LDAP is not configured, or
  the address book is `domain-members`
- `404`: the domain or the address book does not exist
- `500`: error while calling the DAV server

### Clearing the contacts of a domain address book

```
DELETE /domains/{domain}/addressbooks/{addressBookId}/contacts[?sourceDomain={sourceDomain}]
```

```
DELETE /domains/linagora.com/addressbooks/dab/contacts
DELETE /domains/school.org/addressbooks/dab/contacts?sourceDomain=student.school.org
```

Deletes all the contacts of the address book. When `sourceDomain` is specified, solely the contacts having at least
one mail address within that domain (case-insensitively) are deleted.

The `domain-members` address book is fed by the LDAP synchronization of the domain members, hence clearing it
through this route is rejected.

This triggers a task, and returns its identifier:

```json
{"taskId": "6d3bb34e-9dfc-4ecc-a5d0-05a6f2a0e6d6"}
```

The task details are available on `GET /tasks/{taskId}`:

```json
{
  "type": "domain-addressbook-clear",
  "additionalInformation": {
    "domain": "school.org",
    "addressBookId": "dab",
    "sourceDomain": "student.school.org",
    "deletedContactCount": 12,
    "failedContactCount": 0,
    "timestamp": "2026-06-01T08:00:00Z"
  }
}
```

`sourceDomain` is omitted when all the contacts are cleared.

**Status codes**:
- `201`: the clear task was created
- `400`: the domain or the `sourceDomain` is invalid, or the address book is `domain-members`
- `404`: the domain or the address book does not exist
- `500`: error while calling the DAV server

## Team address book management routes

A team address book belongs to a domain, independently of any user. Routes are scoped under
`/domains/{domain}/team-addressbooks` and use that domain's technical token to call Sabre.
Team address books are private by default. Their metadata is stored separately in `team_addressbooks`
(`_id`, `domainId`, `displayName`); Sabre owns the DAV books, contacts and sharing rights.
The canonical DAV path is `/addressbooks/{id}/{id}`.

All routes return `400` for an invalid domain name and `404` for an unknown domain.
Except for idempotent deletion, an unknown book or a book belonging to another domain returns `404`.
DAV refusals retain the existing address-book error mapping; an unavailable DAV server returns `500`.

### Creating a team address book

```http
POST /domains/linagora.com/team-addressbooks
Content-Type: application/json

{
  "dav:name": "Partners",
  "carddav:description": "Partner contacts"
}
```

`dav:name` is required and must not be blank. `carddav:description` is optional.
The repository generates a new ObjectId for every creation. Do not send an `id` in the request: the endpoint rejects it with `400 Bad Request`.

Returns `201 Created`:

```json
{"id": "507f1f77bcf86cd799439011"}
```

Creation inserts metadata before initializing the DAV book and applying its properties. A failed
initialization triggers cleanup of both DAV and metadata. Posting the same properties twice creates two separate books.
Malformed bodies return `400`.

### Listing team address books

```http
GET /domains/linagora.com/team-addressbooks
```

Returns `200 OK`, with the same HAL structure as the user address-book listing:

```json
{
  "_links": {
    "self": {"href": "/domains/linagora.com/team-addressbooks"}
  },
  "_embedded": {
    "dav:addressbook": [
      {
        "_links": {"self": {"href": "/addressbooks/507f1f77bcf86cd799439011/507f1f77bcf86cd799439011.json"}},
        "dav:name": "Partners",
        "carddav:description": "Partner contacts",
        "type": "team"
      }
    ]
  }
}
```

The example omits additional Sabre fields for brevity: each book's representation is preserved,
including its DAV links, ACLs and contact count. Only books belonging to the requested domain are
included. An empty domain returns `"dav:addressbook": []`.

### Retrieving a team address book

```http
GET /domains/linagora.com/team-addressbooks/507f1f77bcf86cd799439011
```

Returns `200 OK` with the full Sabre book representation used in the listing, not its vCards and not
a custom metadata DTO.

### Updating a team address book

```http
PATCH /domains/linagora.com/team-addressbooks/507f1f77bcf86cd799439011
Content-Type: application/json

{
  "dav:name": "Customers",
  "carddav:description": "Customer contacts"
}
```

Returns `204 No Content`. At least one supported property is required; omitted properties stay
unchanged, and unknown properties are rejected with `400`. A blank name is rejected. Properties are
updated in Sabre first, then `dav:name`, when supplied, is saved as metadata `displayName`.

### Deleting a team address book

```http
DELETE /domains/linagora.com/team-addressbooks/507f1f77bcf86cd799439011
```

Returns `204 No Content`. The DAV book, contacts and delegated/subscribed copies are deleted before
the metadata, so Sabre can still resolve the team principal during cleanup. A failed DAV deletion
leaves the metadata in place. Like team-calendar deletion, deleting an absent book, or an id outside
the requested domain, is a no-op returning `204`.

### Counting, importing and exporting team contacts

```http
GET /domains/linagora.com/team-addressbooks/507f1f77bcf86cd799439011/contactCount
```

Returns `200 OK` and `{"count": 805}` (zero for an empty book).

```http
POST /domains/linagora.com/team-addressbooks/507f1f77bcf86cd799439011?action=export
```

Returns `200 OK` and `text/vcard; charset=utf-8`, empty when there are no contacts.

```http
POST /domains/linagora.com/team-addressbooks/507f1f77bcf86cd799439011?action=import
Content-Type: text/vcard

BEGIN:VCARD
VERSION:4.0
UID:partner-contact
FN:Partner Contact
EMAIL:partner@example.com
END:VCARD
```

Import follows the [domain address-book import](#importing-contacts-into-a-domain-address-book):
contacts are written under their UID, overwriting existing contacts of that UID. Returns `201` with
`{"taskId": "..."}` and a `Location` header. `GET /tasks/{taskId}` exposes the existing
`domain-addressbook-import` details, including the domain, team book id and imported/failed counts.
No separate team import task type is introduced.

Missing or unsupported `action` values return `400`; `export` and `import` are case-sensitive.
An import with no contact, more than `webadmin.import.max.items` of them or an invalid vCard returns `400` without
starting a task, `413` over `webadmin.import.max.size`, and `429` when `webadmin.import.max.pending` imports are already
waiting or running.

### Changing the public visibility of a team address book

```http
POST /domains/linagora.com/team-addressbooks/507f1f77bcf86cd799439011/publicRight
Content-Type: application/json

{"public_right": "{DAV:}read"}
```

Returns `204`. As for other address books, `"{DAV:}read"` publishes the book and `""` unpublishes it;
missing or unsupported values return `400`. For a team address book, Sabre restricts public access
to authenticated users of the owning domain. Unpublishing removes subscriptions but preserves
explicit delegations.

### Adding, changing or removing team address book members

```http
POST /domains/linagora.com/team-addressbooks/507f1f77bcf86cd799439011/invitee
Content-Type: application/json

{
  "dav:share-resource": {
    "dav:sharee": [
      {"dav:href": "mailto:alice@linagora.com", "dav:share-access": 2},
      {"dav:href": "mailto:bob@linagora.com", "dav:share-access": 3},
      {"dav:href": "mailto:cedric@linagora.com", "dav:share-access": 5},
      {"dav:href": "mailto:david@linagora.com", "dav:share-access": 4}
    ]
  }
}
```

Uses Sabre's CardDAV `dav:share-resource` request body:
`2` grants read access, `3` read-write, `5` administration, and `4` revokes sharing.
Returns `204`; changes are incremental and omitted members are left unchanged. Added members must
exist and belong to the book's domain (`400` otherwise). Revocation does not require the user to
still exist. Sabre automatically accepts these delegations; no separate membership metadata is stored.

## User address book management routes

Administrative management of user address books. These routes proxy the Sabre DAV server,
impersonating the targeted user. The user is identified by their email address; the associated
technical user id is resolved automatically.

All routes return:
- `400`: the username is invalid or the request body is malformed
- `404`: the user is not registered (`User does not exist`)

### Listing the address books of a user

```
GET /users/{username}/addressbooks
```

Example:

```
GET /users/btellier@linagora.com/addressbooks
```

Returns the DAV server response verbatim, including the default `contacts` address book and any custom ones.

```json
{
  "_links": {"self": {"href": "/addressbooks/5f50a663bdaffe002629099c.json"}},
  "_embedded": {
    "dav:addressbook": [
      {
        "_links": {"self": {"href": "/addressbooks/5f50a663bdaffe002629099c/contacts.json"}},
        "dav:name": "My contacts",
        "carddav:description": ""
      }
    ]
  }
}
```

**Status codes**:
- `200`: the address book list is returned

### Counting the contacts of an address book

```
GET /users/{username}/addressbooks/{addressBookId}/contactCount
```

Example:

```
GET /users/btellier@linagora.com/addressbooks/contacts/contactCount
```

Returns the number of contacts of the address book:

```json
{"count": 805}
```

Address books shared with, or subscribed by, the user are supported: the contacts of the source address book are counted.

**Status codes**:
- `200`: the contact count is returned
- `404`: the user or the address book does not exist

### Creating an address book

```
POST /users/{username}/addressbooks
{
  "id": "0e26ee47-cc4b-4aaa-8447-12588fdb11f1",
  "dav:name": "My Contacts",
  "carddav:description": "Personal contacts"
}
```

Supported fields:
- `id` (optional): the collection identifier of the address book to create. Generated (random UUID) when absent.
- `dav:name` (required): display name of the address book
- `carddav:description` (optional): description of the address book

Returns the identifier of the created address book:

```json
{"id": "0e26ee47-cc4b-4aaa-8447-12588fdb11f1"}
```

**Status codes**:
- `201`: the address book was created
- `400`: `dav:name` is missing or the request body is malformed
- `404`: the user does not exist

### Deleting an address book

```
DELETE /users/{username}/addressbooks/{addressBookId}
```

Example:

```
DELETE /users/btellier@linagora.com/addressbooks/0e26ee47-cc4b-4aaa-8447-12588fdb11f1
```

**Status codes**:
- `204`: the address book was deleted
- `400`: attempting to delete a system address book (e.g. `contacts`)
- `404`: the user or the address book does not exist

### Updating details of an address book

```
PATCH /users/{username}/addressbooks/{addressBookId}
{
  "dav:name": "My Contacts",
  "carddav:description": "Personal contacts"
}
```

Proxies a `PROPPATCH` on the address book. All fields are optional but at least one must be present.
Unknown fields are rejected. Omitted fields are left unchanged.

**Status codes**:
- `204`: the address book was updated
- `400`: empty body, unknown field, or attempting to update a system address book (e.g. `contacts`)
- `404`: the user or the address book does not exist

### Exporting the content of an address book

```
POST /users/{username}/addressbooks/{addressBookId}?action=export
```

Example:

```
POST /users/btellier@linagora.com/addressbooks/0e26ee47-cc4b-4aaa-8447-12588fdb11f1?action=export
```

Returns, as `text/vcard`, the vCards of all the contacts of the address book:

```
BEGIN:VCARD
VERSION:4.0
UID:3f1a1c8e-1c1a-4a0e-9a5f-0b5f4a2b1c0d
FN:John Doe
EMAIL:john.doe@linagora.com
END:VCARD
```

The response body is empty when the address book holds no contact.

**Status codes**:
- `200`: the content of the address book is returned
- `400`: the `action` query parameter is missing or unsupported. Only `export` and `import` are supported, case-sensitively.
- `404`: the user or the address book does not exist

### Importing contacts into an address book

```
POST /users/{username}/addressbooks/{addressBookId}?action=import
```

The request body holds the vCards to import, typically the ones returned by the export route:

```
POST /users/btellier@linagora.com/addressbooks/0e26ee47-cc4b-4aaa-8447-12588fdb11f1?action=import

BEGIN:VCARD
VERSION:4.0
UID:3f1a1c8e-1c1a-4a0e-9a5f-0b5f4a2b1c0d
FN:John Doe
EMAIL:john.doe@linagora.com
END:VCARD
```

Contacts are stored under their UID - a random one is generated for those carrying none - hence re-importing
an exported address book updates its contacts rather than duplicating them.

This triggers a task, and returns its identifier:

```json
{"taskId": "6d3bb34e-9dfc-4ecc-a5d0-05a6f2a0e6d6"}
```

The task details are available on `GET /tasks/{taskId}`:

```json
{
  "type": "addressbook-import",
  "additionalInformation": {
    "username": "btellier@linagora.com",
    "addressBookId": "0e26ee47-cc4b-4aaa-8447-12588fdb11f1",
    "totalContactCount": 12,
    "importedContactCount": 12,
    "failedContactCount": 0,
    "timestamp": "2026-06-01T08:00:00Z"
  }
}
```

**Status codes**:
- `201`: the import task was created
- `400`: the body holds no contact to import, or more than `webadmin.import.max.items` contacts
- `408`: the body was not received within 2 minutes
- `413`: the body is over `webadmin.import.max.size`
- `429`: `webadmin.import.max.pending` imports are already waiting or running: retry once one is over
- `404`: the user or the address book does not exist

### Changing the public visibility of an address book

```
POST /users/{username}/addressbooks/{addressBookId}/publicRight
{
  "public_right": "{DAV:}read"
}
```

Supported `public_right` values:
- `"{DAV:}read"`: anyone authenticated can read the address book (public)
- `""`: removes public rights (private)

**Status codes**:
- `204`: the public visibility was updated
- `400`: missing or unsupported `public_right` value
- `404`: the user or the address book does not exist

### Adding / removing invitees (sharing)

```
POST /users/{username}/addressbooks/{addressBookId}/invitee
{
  "dav:sharee": [
    {"dav:href": "mailto:alice@linagora.com", "dav:share-access": 3},
    {"dav:href": "mailto:bob@linagora.com", "dav:share-access": 4}
  ]
}
```

Each entry in `dav:sharee` sets the access level for the given user. The `dav:share-access` field
accepts integer values between 2 and 5, matching the Sabre sharing constants:
- `2`: read access
- `3`: read-write access
- `4`: no access (revokes sharing)
- `5`: administration access

A sharee of the owner's domain who is no user is rejected, unless the entry revokes sharing (`4`).

**Status codes**:
- `204`: the sharees were updated
- `400`: missing or malformed `dav:sharee` array, an invalid `dav:share-access` value, a sharee of the
  owner's domain who is no user, or the owner itself
- `404`: the user or the address book does not exist

## User booking link routes

These routes let an administrator manage the [booking links](bookingLink.md) of a given user.
They mirror the end-user `/api/booking-links` API but are scoped to an explicit `{username}`
path parameter.

Differences with the end-user API:

- No per-user settings resolution happens here. Availability rules without an explicit
  `timeZone` are interpreted in **UTC**, and an omitted `availabilityRules` on creation stores
  no rule (instead of defaulting to the user's business hours).
- Authentication is the standard WebAdmin one (not the end-user token).

The booking link object and the availability rule object share the same shape as the
[Booking Link API](bookingLink.md#data-model).

### Listing the booking links of a user

```
GET /users/{username}/booking-links
```

Returns the booking links of the user, sorted by update time (most recent first).

```
HTTP/1.1 200 OK
Content-Type: application/json

[
  {
    "publicId": "550e8400-e29b-41d4-a716-446655440000",
    "calendarUrl": "/calendars/67c3a792e4b0884b05ef8aef/67c3a792e4b0884b05ef8aef",
    "durationMinutes": 30,
    "active": true,
    "autoAccept": false,
    "name": "Intro call",
    "description": "Book a 30-minute introduction call",
    "color": "#6B4ECC",
    "location": "Room 3, Building A",
    "visibility": "PRIVATE",
    "transparency": "TRANSPARENT",
    "resources": ["68a1b2c3d4e5f60718293a4b"],
    "alarm": [ { "period": "-PT10M", "action": "EMAIL" } ],
    "availabilityRules": [
      { "type": "weekly", "dayOfWeek": "MON", "start": "09:00", "end": "17:00", "timeZone": "UTC" }
    ]
  }
]
```

`availabilityRules`, `extraAttendees`, `name`, `description`, `location`, `visibility`, `transparency`,
`resources` and `alarm` are omitted from an entry when not set. The `color` field is always present, defaulting
to `#6B4ECC` when not set.

**Status codes**:
- `200`: the list is returned (possibly empty)
- `400`: invalid `username`
- `404`: the user does not exist

### Getting a booking link

```
GET /users/{username}/booking-links/{publicId}
```

**Status codes**:
- `200`: the booking link is returned
- `400`: invalid `username` or `publicId` (not a UUID)
- `404`: the user does not exist, or the booking link does not exist for that user

### Creating a booking link

```
POST /users/{username}/booking-links
{
  "calendarUrl": "/calendars/67c3a792e4b0884b05ef8aef/67c3a792e4b0884b05ef8aef",
  "durationMinutes": 30,
  "active": true,
  "autoAccept": false,
  "name": "Intro call",
  "description": "Book a 30-minute introduction call",
  "color": "#6B4ECC",
  "location": "Room 3, Building A",
  "visibility": "PRIVATE",
  "transparency": "TRANSPARENT",
  "resources": ["68a1b2c3d4e5f60718293a4b"],
  "alarm": [ { "period": "-PT10M", "action": "EMAIL" } ],
  "extraAttendees": { "and": [{ "participant": "67c3a792e4b0884b05ef8af0" }] },
  "availabilityRules": [
    { "type": "weekly", "dayOfWeek": "MON", "start": "09:00", "end": "12:00", "timeZone": "Europe/Paris" }
  ]
}
```

`calendarUrl`, `durationMinutes` and `active` are required. `autoAccept` (default `false`), `availabilityRules`, `extraAttendees` (empty by default), `name`, `description`, `color` (default `#6B4ECC`), `location`, `visibility` (`PUBLIC`/`PRIVATE`), `transparency` (`OPAQUE`/`TRANSPARENT`), `resources` and `alarm` are optional.

`extraAttendees` holds a tree of the registered users invited on every booked event, and whose availability
narrows down the offered slots. Only a single `and` of `participant` leaves is supported today. See the 
[booking link API](bookingLink.md#extra-attendees) for details.

`resources` are resource ids of the owner's domain added as attendees, and `alarm` is an array of `{period, action}` alarms added to the booked events.

```
HTTP/1.1 201 Created
Location: /users/{username}/booking-links/550e8400-e29b-41d4-a716-446655440000
Content-Type: application/json

{
  "bookingLinkPublicId": "550e8400-e29b-41d4-a716-446655440000"
}
```

**Status codes**:
- `201`: the booking link was created
- `400`: invalid `username`, missing/invalid field, unknown rule type, invalid `timeZone`, the calendar does not exist for that user, an extra attendee is unknown or is the owner, invalid `visibility`/`transparency`/`alarm`, or a resource is unknown or in another domain
- `404`: the user does not exist

### Updating a booking link

```
PATCH /users/{username}/booking-links/{publicId}
{
  "durationMinutes": 60,
  "active": false
}
```

Only the fields present in the body are updated. At least one field must be provided.
Set `availabilityRules` to `null` to remove all rules. Set `extraAttendees` to `null` or `{"and": []}` to
remove them all. Set `resources` to `null` or `[]` to remove them all. Set `name`, `description`, `location`,
`visibility`, `transparency` or `alarm` to `null` or a blank value to remove them.

**Status codes**:
- `204`: the booking link was updated
- `400`: invalid `username` or `publicId`, no field provided, invalid value, invalid `timeZone`, the calendar does not exist for that user, invalid `visibility`/`transparency`/`alarm`, or a resource is unknown or in another domain
- `404`: the user does not exist, or the booking link does not exist for that user

### Deleting a booking link

```
DELETE /users/{username}/booking-links/{publicId}
```

**Status codes**:
- `204`: the booking link was deleted
- `400`: invalid `username` or `publicId`
- `404`: the user does not exist, or the booking link does not exist for that user

### Resetting the public id of a booking link

```
POST /users/{username}/booking-links/{publicId}/reset
```

Generates a new public id for the booking link, invalidating the old one.

```
HTTP/1.1 200 OK
Content-Type: application/json

{
  "bookingLinkPublicId": "9f4f2166-95c4-4d3e-b421-23dc5e8a1fbb"
}
```

**Status codes**:
- `200`: a new public id was generated and returned
- `400`: invalid `username` or `publicId`
- `404`: the user does not exist, or the booking link does not exist for that user

### Deleting all events created by a booking link

```
POST /users/{username}/booking-links/{publicId}?action=deleteEvents
```

Schedules an asynchronous task that deletes all events that were created through the given booking
link (matched on the `X-OPENPAAS-BOOKING-LINK` property indexed for the booking link calendar).
This is convenient for a mass clean up, for example after a booking link has been compromised.

**Query parameters**

| Parameter | Required | Description |
|-----------|----------|-------------|
| `action`  | yes      | Must be `deleteEvents` |
| `since`   | no       | ISO-8601 instant (e.g. `2026-01-26T00:00:00Z`). When provided, only events created (or last modified) at or after this instant are deleted. Defaults to no filtering, i.e. all events of the booking link are deleted. |

```
HTTP/1.1 201 Created
Content-Type: application/json

{
  "taskId": "6d2b6c0c-9c6a-4f4f-9c2e-1b7d2b0b0a1a"
}
```

The scheduled task has the following `additionalInformation`:

| Field                  | Description                                       |
|------------------------|---------------------------------------------------|
| `username`             | The owner of the booking link                     |
| `bookingLinkPublicId`  | The public id of the booking link                 |
| `since`                | The `since` instant when provided                 |
| `deletedEventCount`    | Number of events successfully deleted             |
| `failedEventCount`     | Number of events that could not be deleted        |

**Status codes**:
- `201`: the task was created, the response holds its `taskId`
- `400`: invalid `username` or `publicId`, unsupported `action`, or invalid `since`
- `404`: the user does not exist, or the booking link does not exist for that user

## Domain-scoped task routes

These routes provide domain-filtered access to the standard webadmin task management endpoints. They are intended for WebAdmin proxies that enforce multi-tenancy based on the domain in the URL. A task is only accessible if it belongs to the specified domain; otherwise a `404` is returned (to avoid leaking task IDs across domains).

The following task types are domain-scoped:

| Task type | Domain resolution |
|-----------|-------------------|
| `calendar-archival` (single-user) | domain extracted from `targetUser` |
| `calendar-import` | domain extracted from `username` |
| `addressbook-import` | domain extracted from `username` |
| `domain-calendar-import` | `domain` field in additional information |
| `domain-addressbook-import` | `domain` field in additional information |
| `domain-addressbook-clear` | `domain` field in additional information |
| `domain-addressbook-copy` | `domain` field in additional information |
| `DeleteUserDataTask` | domain extracted from `username` |
| `sync-domain-members-contacts-ldap-to-dav` (single-domain) | `domain` field in additional information |
| `clear-domain-members-contacts-dav` (single-domain) | `domain` field in additional information |

Multi-domain tasks (e.g. archive all users, sync all domains) are not attributed to any specific domain and are therefore not accessible through these routes.

### Get task status

```
GET /domains/{domain}/tasks/{taskId}
```

Returns the task execution details if the task belongs to the domain. Same response body as `GET /tasks/{taskId}`.

**Status codes**:
- `200`: task found and belongs to the domain
- `400`: invalid task id format
- `404`: domain does not exist, task not found, or task does not belong to the domain

### Await task completion

```
GET /domains/{domain}/tasks/{taskId}/await?timeout=3600s
```

Waits for the task to complete and returns the final execution details. Same semantics as `GET /tasks/{taskId}/await`.

Optional query parameter:
- `timeout`: maximum wait duration (e.g. `3600s`, `1d`). Defaults to 365 days.

**Status codes**:
- `200`: task completed and belongs to the domain
- `400`: invalid task id or timeout format
- `404`: domain does not exist, task not found, or task does not belong to the domain
- `408`: timeout reached before task completion

### Cancel a task

```
DELETE /domains/{domain}/tasks/{taskId}
```

Cancels the task if it belongs to the domain.

**Status codes**:
- `204`: task cancelled (or already completed/cancelled)
- `400`: invalid task id format
- `404`: domain does not exist, task not found, or task does not belong to the domain

## User data deletion

Allows deleting all data associated with a user. This is an asynchronous task that executes multiple deletion steps.

### Deleting user data

```
POST /users/{username}?action=deleteData
```

Example:

```
POST /users/james@linagora.com?action=deleteData
```

Will delete all data associated with the user `james@linagora.com`.

**Query parameters**:
- `action=deleteData` (required): Triggers the deletion task
- `fromStep={stepName}` (optional): Start execution from a specific step, skipping previous ones

**Response**:

Returns a task ID for async tracking:

```json
{
  "taskId": "464269f0-9314-11ef-a339-d76792bfb514"
}
```

**Status codes**:
- `201`: Task successfully submitted
- `400`: Invalid action or missing parameter

### Deletion steps

The deletion task executes the following steps in priority order. Autocomplete cleanup uses
`DavContactDeletionTaskStep.PRIORITY - 1` to run before DAV contact deletion; steps with equal priority have no guaranteed relative order.

| Step Name | Priority | Description |
|-----------|----------|-------------|
| `ContactAutocompleteDeletionTaskStep` | 1 | Purges the user's address-book autocomplete collections before DAV books or ownership metadata are deleted, and the user's card from the indexed `domain-members` collection |
| `DavCalendarDeletionTaskStep` | 1 | Deletes user's calendars and calendar events |
| `DavContactDeletionTaskStep` | 2 | Deletes user's contacts and address books |
| `DavDomainMemberDeletionTaskStep` | 3 | Deletes user's cards from the domain member address book of their domain |
| `DavSyncChangeLogDeletionTaskStep` | 4 | Deletes the sync change logs Sabre keeps for the user's calendars and address books (`DELETE /changelogs/{userId}` on Sabre) |
| `CalendarSearchDeletionTaskStep` | 10 | Removes indexed calendar events from OpenSearch |
| `BookingLinkDeletionTaskStep` | 20 | Deletes user's booking links |
| `UserConfigurationDeletionTaskStep` | 30 | Deletes user's settings (language, timezone, business hours...) |
| `SecretLinkDeletionTaskStep` | 40 | Deletes the secret links of user's private ICS feeds |
| `UnsentMailDeletionTaskStep` | 50 | Deletes the unsent mails the user sent, and removes the user from the recipients of the others (a mail left without recipient is deleted) |
| `OpenPaaSUserDeletionTaskStep` | 1000 | Deletes user from the OpenPaaS user database |

### Running from a specific step

To skip certain deletion steps, use the `fromStep` parameter:

```
POST /users/james@linagora.com?action=deleteData&fromStep=CalendarSearchDeletionTaskStep
```

This will skip `ContactAutocompleteDeletionTaskStep`, `DavCalendarDeletionTaskStep`, `DavContactDeletionTaskStep`, `DavDomainMemberDeletionTaskStep` and `DavSyncChangeLogDeletionTaskStep`, starting directly from `CalendarSearchDeletionTaskStep`.

## Sync change logs routes

Sabre keeps, for each calendar and address book, the log of its changes (`calendarchanges`, `addressbookchanges`)
that `sync-collection` clients synchronize from. Each change names the item it affects: the log is bounded by a
retention configured on Sabre (`SABRE_CALENDAR_CHANGES_RETENTION_IN_DAYS`, `SABRE_ADDRESSBOOK_CHANGES_RETENTION_IN_DAYS`).
A client whose sync token is older than the pruned changes resynchronizes in full.

### Pruning the sync change logs

```
POST /syncChanges?action=prune
```

Schedules a task that asks Sabre to delete the changes older than the retention, of every calendar and address
book (`POST /changelogs?action=prune` on Sabre, with the `dav.admin.user` / `dav.admin.password` credentials, without
impersonation). It is meant to be called periodically, for instance by a Kubernetes `CronJob`. The task ends `failed`
when Sabre fails.

Returns a task ID for async tracking:

```json
{
  "taskId": "464269f0-9314-11ef-a339-d76792bfb514"
}
```

**Status codes**:
- `201`: Task successfully submitted
- `400`: Missing or invalid action

#### Task details

```json
{
  "type": "prune-sync-changes",
  "additionalInformation": {
    "type": "prune-sync-changes",
    "timestamp": "2026-08-27T10:05:00Z",
    "calendarChangesDeleted": 5321,
    "addressBookChangesDeleted": 87
  }
}
```

## Unsent mails routes

The mails the side service fails to deliver over SMTP - the SMTP server being unreachable, a recipient being
rejected... - are retained in storage, along with the failed sending trials, and can be inspected and re-emitted
through the following routes.

A retained mail is kept until it is deleted or successfully resent. Mails bigger than 1MB are not retained -
calendar related mails are vowed to be small.

The `UnsentMails` healthcheck reports `degraded` as long as mails await a resend, and tells how many:

```json
{
  "componentName": "UnsentMails",
  "escapedComponentName": "UnsentMails",
  "status": "degraded",
  "cause": "3 mail(s) could not be delivered. Resend them with POST /unsentMails?action=resend or discard them with POST /unsentMails?action=delete"
}
```

### Listing unsent mails

```
GET /unsentMails
GET /unsentMails?sender=btellier@linagora.com
GET /unsentMails?recipient=btellier@linagora.com
GET /unsentMails?limit=100
```

Returns the ids of the retained mails, oldest first:

```json
[
  {"id": "b1b1ec9c-8d47-4a1e-9c5e-2f2d0d16d0f6"},
  {"id": "8e4b1ec2-4a76-4a2e-9b64-8f5e0f2a2c31"}
]
```

**Query parameters**:
- `sender` (optional): only the mails whose SMTP `MAIL FROM` matches this address
- `recipient` (optional): only the mails having this address amongst their SMTP `RCPT TO`
- `limit` (optional): caps the number of returned ids. Must be strictly positive.

**Status codes**:
- `200`: success
- `400`: invalid mail address or limit

### Getting an unsent mail

```
GET /unsentMails/b1b1ec9c-8d47-4a1e-9c5e-2f2d0d16d0f6
```

Returns the envelope, the MIME message and the failed sending trials:

```json
{
  "id": "b1b1ec9c-8d47-4a1e-9c5e-2f2d0d16d0f6",
  "mailFrom": "btellier@linagora.com",
  "rcptTo": ["btellier@linagora.com"],
  "body": "From: btellier@linagora.com\r\nTo: ...",
  "createdAt": "2026-08-27T10:00:00Z",
  "sendingTrials": [
    {
      "date": "2026-08-27T10:00:00Z",
      "errorMessage": "Connection refused"
    }
  ]
}
```

`mailFrom` is `null` for a null reverse-path. Only the 10 most recent sending trials are retained.

**Status codes**:
- `200`: success
- `404`: no such unsent mail

### Deleting unsent mails

```
DELETE /unsentMails/b1b1ec9c-8d47-4a1e-9c5e-2f2d0d16d0f6
DELETE /unsentMails
```

Deletes a single unsent mail, respectively all of them.

Deleting a single unsent mail is idempotent: deleting a mail that does not exist (any more) succeeds.

`DELETE /unsentMails` is unconditional: it accepts none of the `sender`, `recipient` and `limit` query parameters,
and rejects them with a `400` instead of deleting every mail. Use `POST /unsentMails?action=delete` to delete a
selection of mails.

**Status codes**:
- `204`: the mails had been deleted
- `400`: `DELETE /unsentMails` was called with a `sender`, `recipient`, `limit` or `olderThan` query parameter

### Deleting unsent mails as a task

```
POST /unsentMails?action=delete
POST /unsentMails?action=delete&limit=5
POST /unsentMails?action=delete&sender=btellier@linagora.com
POST /unsentMails?action=delete&recipient=btellier@linagora.com
```

Schedules a task dropping the matching mails from the storage. Contrary to `DELETE /unsentMails`, which is
synchronous and unconditional, this allows discarding a selection of mails and tracking the progress - which is
handy when a lot of mails had been retained.

The same `sender`, `recipient` and `limit` query parameters as the listing route select the mails to delete. The
mails are **not** sent: use `action=resend` for that.

Returns a task ID for async tracking:

```json
{
  "taskId": "464269f0-9314-11ef-a339-d76792bfb514"
}
```

**Status codes**:
- `201`: Task successfully submitted
- `400`: Invalid action or parameter

#### Task details

```json
{
  "type": "delete-unsent-mails",
  "additionalInformation": {
    "type": "delete-unsent-mails",
    "timestamp": "2026-08-27T10:05:00Z",
    "deletedCount": 5,
    "failedCount": 0,
    "sender": null,
    "recipient": null,
    "limit": 5
  }
}
```

### Purging the unsent mails past their retention

```
POST /unsentMails?action=purge
POST /unsentMails?action=purge&olderThan=15d
```

Schedules a task deleting, **without sending them**, the unsent mails created more than `olderThan` ago. `olderThan`
is optional and defaults to `30d`; it takes a duration (`s`, `m`, `h`, `d`... units) of at most 36500 days, a bare
number being read as days. The cutoff (`now - olderThan`, truncated to the millisecond) is computed when the task is
submitted. `olderThan` is refused by the other unsent mails routes.

Unsent mails hold meeting details and the addresses of their recipients: this route bounds how long they are kept.
It is meant to be called periodically, for instance by a Kubernetes `CronJob`.

The `sender`, `recipient` and `limit` query parameters are refused: use `action=delete` for a selective deletion.

Returns a task ID for async tracking:

```json
{
  "taskId": "464269f0-9314-11ef-a339-d76792bfb514"
}
```

**Status codes**:
- `201`: Task successfully submitted
- `400`: `olderThan` is not a strictly positive duration of at most 36500 days, or a `sender`, `recipient` or `limit` query parameter was given

#### Task details

```json
{
  "type": "purge-unsent-mails",
  "additionalInformation": {
    "type": "purge-unsent-mails",
    "timestamp": "2026-09-26T10:05:00Z",
    "createdBefore": "2026-08-27T10:05:00Z",
    "deletedCount": 5,
    "failedCount": 0
  }
}
```

### Resending unsent mails

```
POST /unsentMails?action=resend
POST /unsentMails?action=resend&limit=5
POST /unsentMails?action=resend&sender=btellier@linagora.com
POST /unsentMails/b1b1ec9c-8d47-4a1e-9c5e-2f2d0d16d0f6?action=resend
```

Schedules a task re-emitting the matching mails, respectively that single mail. The very MIME message that had
been submitted is pushed anew: no template is rendered again. A mail successfully sent is dropped from the
storage, a mail failing anew has an extra sending trial recorded and is retained.

The same `sender`, `recipient` and `limit` query parameters as the listing route select the mails to resend.

Returns a task ID for async tracking:

```json
{
  "taskId": "464269f0-9314-11ef-a339-d76792bfb514"
}
```

**Status codes**:
- `201`: Task successfully submitted
- `400`: Invalid action or parameter
- `404`: `POST /unsentMails/{id}?action=resend` targets an unsent mail that does not exist: no task is submitted

The task **succeeds only if every selected mail could be sent**: it completes as `failed` as soon as one mail
could not be re-emitted, which makes it fit for a periodic CRON.

#### Task details

```json
{
  "type": "resend-unsent-mails",
  "additionalInformation": {
    "type": "resend-unsent-mails",
    "timestamp": "2026-08-27T10:05:00Z",
    "sentCount": 12,
    "failedCount": 0,
    "unsentMailId": null,
    "sender": null,
    "recipient": null,
    "limit": 5
  }
}
```
