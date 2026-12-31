# OpenPaaS API

The project, in an attempt to be compatible with OpenPaaS legacy Single Page Applications, implement a subset of the
webadmin API.

## Authentication mechanisms

### OIDC

The current project implement [OpenID connect](https://openid.net/specs/openid-connect-core-1_0.html) as an authentication mechanism.

[User auto-provisioning](../features.md#automatic-user-provisioning) is supported but requires specific claims.

Opaque tokens are needed in order to be distinguished from the OpenPaa legacy JWT authentication.

The side service need to be able to introspect those tokens. It also needs to discover user information through the use of 
userinfo endpoint.

The side service caches introspect/userinfo data for a configurable amount of time either locally or in redis. Back 
channel logout will act as a cache invalidation mechanism.

### Basic auth

[Basic auth](https://datatracker.ietf.org/doc/html/rfc7617) is supported.

Additionally, the side service allows BASIC AUTH through a configurable admin account for usage by thrid party apps like
Twake Mail.

### Legacy OpenPaaS JWT tokens

The side service allows to generate OpenPaaS compatible JWTs and accepts them in BEARER HTTP authentication scheme.

Those tokens are gnerated by calling `POST /api/jwt/generate`

This is the mechanism used by legacy Single Page Application to authenticate with esn-sabre DAV server.

### Lemon cookies

Some broken legacy SPA feature (import) do rely directly on the lemon cookie and not i OpenID connect.

In order to fix the implementation of the SPA atop the side service, we provide this authentication mechanism.

### Ticket Authentication

The side service supports ticket-based authentication for cross-API access and WebSocket connections. This mechanism allows users to generate short-lived authentication tickets using their existing credentials (OIDC, Basic Auth, etc.) and then use these tickets to authenticate subsequent requests without re-providing credentials.

**Key features:**
- Short-lived tickets (default: 1 minute validity)
- IP address validation to prevent ticket theft
- Persistent storage support (in-memory or MongoDB)
- Used primarily for WebSocket authentication and cross-API access

Tickets can be used as authentication credentials by passing them as a query parameter (`?ticket=TICKET_v1_xxx`) or in the Authorization header.

For detailed endpoint documentation, see [Ticket Authentication API](ticketAuthentication.md).

### WebSocket API

The side service exposes a WebSocket endpoint used by Twake Calendar and external clients to receive real‑time calendar updates.

WebSocket connections rely on the Ticket Authentication mechanism described above.  
A client must first obtain a short‑lived ticket, then use it in the WebSocket handshake.

For complete documentation (handshake, message formats, register/unregister semantics, and event push samples), see:

- [Calendar WebSocket API](websocket.md)

## Endpoints

### GET /api/user

```
GET /api/user
```

Will return user details and configuration:

```
{
"id": "abcdef",
"_id": "abcdef",
"accounts": [
    {
        "hosted": true,
        "preferredEmailIndex": 0,
        "type": "email",
        "timestamps": {
            "creation": "1970-01-01T00:00:00.000Z"
        },
        "emails": [
            "btellier@linagora.com"
        ]
    }
],
"isPlatformAdmin": false,
"login": {
    "success": "1970-01-01T00:00:00.000Z",
    "failures": []
},
"configurations": { "modules" : [
    {
        "name": "core",
        "configurations": [
            {
                "name": "davserver",
                "value": {
"frontend": {
    "url": "https://dav.linagora.com"
},
"backend": {
    "url": "https://dav.linagora.com"
}
                }
            },
            {
                "name": "allowDomainAdminToManageUserEmails",
                "value": null
            },
            {
                "name": "homePage",
                "value": null
            },
            {
                "name": "language",
                "value": "en"
            },
            {
                "name": "datetime",
                "value": {
"timeZone": "Europe/Paris",
"use24hourFormat": true,
"autoDetect": true
                }
            },
            {
                "name": "businessHours",
                "value": [
                   {
                     "start": "8:0",
                     "end": "19:0",
                     "daysOfWeek": [1, 2, 3, 4, 5]
                   }
                ]
            }
        ]
    },
    {
        "name": "linagora.esn.calendar",
        "configurations": [
            {
                "name": "features",
                "value": {
                  "isSharingCalendarEnabled": true
                }
            },
            {
                "name": "workingDays",
                "value": null
            },
            {
                "name": "hideDeclinedEvents",
                "value": null
            }
        ]
    },
    {
        "name": "linagora.esn.videoconference",
        "configurations": [
            {
                "name": "jitsiInstanceUrl",
                "value": "https://jitsi.linagora.com"
            },
            {
                "name": "openPaasVideoconferenceAppUrl",
                "value": "https://jitsi.linagora.com"
            }
        ]
    },
    {
        "name": "linagora.esn.contact",
        "configurations": [
            {
                "name": "features",
                "value": {
                  "isVirtualFollowingAddressbookEnabled": false,
                  "isVirtualUserAddressbookEnabled": false,
                  "isSharingAddressbookEnabled": true,
                  "isDomainMembersAddressbookEnabled": true
                }
            }
        ]
    },
    {
        "configurations": [
            {
                "name": "alarmEmails",
                "value": true
            }
        ],
        "name": "calendar"
    }
]},
"preferredEmail": "btellier@linagora.com",
"state": [],
"domains": [
    {
        "domain_id": "%s",
        "joined_at": "1970-01-01T00:00:00.000Z"
    }
],
"main_phone": "",
"followings": 0,
"following": false,
"followers": 0,
"emails": [
    "btellier@linagora.com"
],
"firstname": "btellier@linagora.com",
"lastname": "btellier@linagora.com",
"objectType": "user"
}
```

Called by the SPA in order to retrieve user context from an authenticated user.

Extra fields are faked in order to satisfy OpenPaaS legcy SPAs.

### GET /api/users?email=james@bond.fr

```
GET /api/users?email=james@bond.fr
```

Will lookup user with this mail address.

```
[{
   "preferredEmail": "btellier@linagora.com",
    "_id": "abcdef",
    "state": [],
    "domains": [
      {
        "domain_id": "%s",
        "joined_at": "1970-01-01T00:00:00.000Z"
      }
    ],
    "main_phone": "",
    "followings": 0,
    "following": false,
    "followers": 0,
    "emails": [ "btellier@linagora.com" ],
    "firstname": "btellier@linagora.com",
    "lastname": "btellier@linagora.com",
    "objectType": "user"
}]
```

Used by twake mail to retrieve the id of a user from its email prior interacting with its DAV data.

### GET /api/users/{id}

```
GET /api/users/{id}
```

Allows to retrieve user details based on its id.

```
{
   "preferredEmail": "btellier@linagora.com",
    "_id": "abcdef",
    "state": [],
    "domains": [
      {
        "domain_id": "%s",
        "joined_at": "1970-01-01T00:00:00.000Z"
      }
    ],
    "main_phone": "",
    "followings": 0,
    "following": false,
    "followers": 0,
    "emails": [ "btellier@linagora.com" ],
    "firstname": "btellier@linagora.com",
    "lastname": "btellier@linagora.com",
    "objectType": "user"
}
```

Used by the SPAs in order to name ones calendar from its id.

### GET /api/themes/{domainId}

Return always

```
{"logos":{},"colors":{}}
```

Naive implementation to please OpenPaaS SPAs.

### POST /api/configurations

```
POST /api/configurations
[{"name":"core","keys":["davserver"]}]
```

Allows looking up for configuration keys. At most 500 distinct ones by default (`user.settings.max.count` in the
[configuration](../configuration/configuration.md)), beyond which the request is refused with a `400`.

```
   [
    {"name":"core","configurations":[
     {"name":"davserver",
       "value":{
         "backend":{"url":"https://dav.linagora.com"},
         "frontend":{"url":"https://dav.linagora.com"}
        }
       }
      ]
     }
    ]
```

Supported configuration keys:

 - `core`
   - `davserver`: advertise to the OpenPaaS SPA dav server location. Server from configuration.
   - `language`: stored in user settings, eg `en`
   - `datetime`: stored in user settings, eg `{"timeZone":"Europe/Paris","use24hourFormat":true,"autoDetect":false}`

     `timeZone` is always populated: when the user never configured it, the deployment wide `default.timezone` is
     advertised, along with `autoDetect: true`. The server needs a concrete time zone in order to render emails.

     `autoDetect` tells whether the user pinned that time zone (`false`) or lets his client detect it (`true`). It
     defaults to `true` when absent. A client detecting the time zone is expected to keep pushing the detected value
     along with `autoDetect: true`, so that server side rendering follows the user around.

     Note that writes replace the whole `datetime` object: a client updating it needs to resend all its fields,
     otherwise the omitted ones fall back to their defaults.
   - `businessHours`: stored in user settings, eg `[{"start":"8:0","end":"19:0","daysOfWeek":[1,2,3,4,5]}]`
   - `theme`: stored in user settings, optional string: the theme the front should use. Expected values are `dark`,
     `light` and `auto` (follow the system theme), but values are not validated. Defaults to `null`, meaning the user
     did not express a preference and the front is free to pick one.
   - `highContrastMode`: stored in user settings, optional boolean: should the front use a high contrast theme?
     Defaults to `null`, meaning the user did not express a preference.
 - `linagora.esn.contact`
   - `features`: advertised from configuration `{"isVirtualFollowingAddressbookEnabled":false,"isSharingAddressbookEnabled":true,"isVirtualUserAddressbookEnabled":false,"isDomainMembersAddressbookEnabled":true}`
 - `linagora.esn.calendar"`
   - `features`: advertised from configuration `{"isSharingCalendarEnabled": true}`
   - `workingDays`
   - `hideDeclinedEvents`
 - `calendar`
   - `alarmEmails`: allows the user to disable alarm emails.
  - `displayWeekNumbers`: Should the front display week numbers? Defaults to true.
 - `linagora.esn.videoconference`
   - `jitsiInstanceUrl`: URL of the jitsi server. Advertised from configuration
   - `openPaasVideoconferenceAppUrl`: legacy. Points to the jisi url.

### PUT /api/configurations

```
PUT /api/configurations?scope=user
[
 {
  "name": "core",
  "configurations": [
   {
    "name": "language",
    "value": "vi"
   }
  ]
 }
]
```

Allows to update configuration of a user.

This sets the whole configuration object. At most 500 settings can be stored by default (`user.settings.max.count` in the
[configuration](../configuration/configuration.md)): beyond, the request is refused with a `400` and nothing is stored,
unless the user already stores as many settings.

The settings managed by Twake Workplace (`core.language` with `twp.settings.enabled`), and `core.language_version` in any case,
are read-only: they are kept when left out, and changing them is refused with a `400`.

Status code: 201

### PATCH /api/configurations

```
PATCH /api/configurations?scope=user
[
 {
  "name": "core",
  "configurations": [
   {
    "name": "language",
    "value": "vi"
   }
  ]
 }
]
```

Allows to update configuration of a user. This updates only the specified modules and configuration keys, leaving others 
untouched.

The limit of `PUT /api/configurations` applies to the settings stored once updated. A user already beyond it can still
update the settings it stores, but not add any.

A read-only setting is refused with a `400`.


### GET /calendar/api/calendars/{calendarHomeId}/{calendarId}/secret-link

```
GET /calendar/api/calendars/{calendarHomeId}/{calendarId}/secret-link
```

Allows to retrieve the secret link associated with a calendar. The link is created on first access.

Secret links are authenticated with a random string stored and thus the URL is self supportive.

Response:

```json
{ "secretLink": "https://calendar.example.com/api/calendars/{calendarHomeId}/{calendarId}/calendar.ics?token=xyz" }
```

Returns `403` if the user is not allowed to read the calendar.

**Deprecated:** the `shouldResetLink` query parameter (boolean default to false) still overrides the existing secret link,
for compatibility with older clients. It will be removed: use `POST .../secret-link` below to reset the link.

### POST /calendar/api/calendars/{calendarHomeId}/{calendarId}/secret-link

```
POST /calendar/api/calendars/{calendarHomeId}/{calendarId}/secret-link
```

Regenerates the secret link of a calendar. No request body is needed. The previous link stops working.

Response: `200` with the same body as the `GET` above, holding the new link.

Returns `403` if the user is not allowed to read the calendar (the link is left unchanged), `401` if unauthenticated.

Example of generated secret link:

```
GET /api/calendars/{userId}/{calendarId}/calendar.ics?token=xyz
```

### GET /api/calendars/{userId}/{calendarId}/calendar.ics?token=xyz

(no further authenticating needed)

Will return calendar data in an ICS format

### GET /api/resources/{resourceId}

```
GET /api/resources/{resourceId}
```

Allows retrieving the details of a resource by its id. Cross-domain access is denied (returns 404).

Example response:

```json
{
  "_id": "abc123",
  "name": "Meeting Room A",
  "description": "Ground floor meeting room",
  "type": "room",
  "icon": "laptop",
  "deleted": false,
  "creator": "userId123",
  "administrators": [
    {
      "_id": "adminId",
      "id": "adminId",
      "objectType": "user",
      "davRight": "dav:read-write",
      "access": 3
    }
  ],
  "timestamps": {
    "creation": "2024-01-01T00:00:00.000Z",
    "updatedAt": "2024-06-01T00:00:00.000Z"
  },
  "domain": { ... },
  "__v": 0
}
```

`davRight` and integer `access` are resolved from Sabre: 3 is `dav:read-write`, 5 is `dav:administration`.

### GET /linagora.esn.resource/api/resources/{resourceId} (Deprecated)

Deprecated in favor of `GET /api/resources/{resourceId}`. It returns the same administrator fields.


### GET /images/icon/{icon}.svg

```
GET /images/icon/{icon}.svg
```

Serves binary content corresponding to the SVG of the icon

This [link](https://github.com/linagora/twake-calendar-side-service/tree/main/calendar-rest-api/src/main/resources/icons/resources) 
references all usable icons.

### GET /linagora.esn.resource/images/icon/{icon}.svg (Deprecated)

Deprecated in favor of `GET /images/icon/{icon}.svg`, kept for OpenPaaS backward compatibility.

### GET /api/users/{userId}/profile/avatar

Redirects to the user avatar

### GET /api/avatars?emil=btellier@linagora.com

Computes the user avatar by rendering first letter in a fixed color square.

### POST /api/people/search

This badly named HTTP method allows looking up the following resources in an auto complete manner: `user`, `contact`, `resource`, `team-calendar`. 

Sample payloads:

```
POST /api/people/search
{
 "q" : "naruto",
 "objectTypes" : [ "user", "resource", "contact" ],
  "limit" : 10
}
```

Will return:

```
              [
                  {
                      "id": "2f18b89b-f112-3c4c-9e9f-2cdbff80bd0e",
                      "objectType": "user",
                      "names": [
                          {
                              "displayName": "naruto hokage",
                              "type": "default"
                          }
                      ],
                      "emailAddresses": [
                          {
                              "value": "naruto@open-paas.ltd",
                              "type": "Work"
                          }
                      ],
                      "phoneNumbers": [],
                      "photos": [
                          {
                              "url": "https://twcalendar.linagora.com/api/avatars?email=naruto@open-paas.ltd",
                              "type": "default"
                          }
                      ]
                  },
                  {
                    id: "${json-unit.ignore}",
                    objectType: "contact",
                    names: [ { displayName: "sasuke uchiha", type: "default" } ],
                    emailAddresses: [ { value: "sasuke@domain.tld", type: "Work" } ],
                    phoneNumbers: [],
                    photos: [
                      {
                        url: "https://twcalendar.linagora.com/api/avatars?email=sasuke@domain.tld",
                        type: "default"
                      }
                    ]
                  },
                  {
                    "id": "%s",
                    "objectType": "resource",
                    "names": [ { "displayName": "meeting-room", "type": "default" } ],
                    "emailAddresses": [ { "value": "%s", "type": "default" } ],
                    "phoneNumbers": [],
                    "photos": [ { "url": "https://e-calendrier.avocat.fr/images/icon/laptop.svg", "type": "default" } ]
                  }
                ]
```

Used by SPAs for auto-complete.

### /api/themes/{domainId}/logo

Redirect to the SPA `/calendar/assets/images/white-logo.svg` own image.

Here to satisfy OpenPaaS SPAs.

### POST /api/jwt/generate

Used to generate a JWT token for the OpenPaaS SPAs. The JWT token is then used to interact with esn-sabre DAV server.

Example:

```
POST /api/jwt/generate
```

Returns:

`"JWT_TOKEN_GOES_HERE_IN_QUOTES"`

### GET /api/domains/{domainId}

Allows for a SPA to retrieve details of a given domain

```
GET /api/domains/{domainId}
```

Will return 

```
{
         "timestamps": {
           "creation": "1970-01-01T00:00:00.000Z"
         },
         "hostnames": ["linagora.com"],
         "schemaVersion": 1,
         "_id": "%s",
         "name": "linagora.com",
         "company_name": "linagora.com",
         "administrators": [ ],
         "injections": [],
         "__v": 0
}
```

Most fields are hard coded to please the SPAs.

### GET /api/entity/{id}

```
GET /api/entity/{id}
```

Aggregates `GET /api/resources/{id}`, `GET /api/users/{id}`, `GET /api/domains/{id}` and
`GET /api/team-calendars/{id}` behind a single endpoint. It resolves the type of the entity from its id and
returns the matching entity wrapped under a discriminating key: `user`, `resource`, `domain` or `teamCalendar`.
The wrapped payload is identical to the one served by the corresponding dedicated endpoint.

Cross-domain access is denied: a non-existent id, or an entity belonging to a domain the authenticated user may
not access, returns a `404`.

A user response:

```json
{
  "user": {
    "preferredEmail": "btellier@linagora.com",
    "_id": "abcdef",
    "objectType": "user",
    "...": "..."
  }
}
```

A resource response:

```json
{
  "resource": {
    "_id": "abc123",
    "name": "Meeting Room A",
    "...": "..."
  }
}
```

A domain response:

```json
{
  "domain": {
    "_id": "abc123",
    "name": "linagora.com",
    "...": "..."
  }
}
```

A team calendar response:

```json
{
  "teamCalendar": {
    "_id": "abc123",
    "name": "engineering",
    "displayName": "Engineering Team",
    "...": "..."
  }
}
```

### GET /api/technicalToken/introspect

Technical tokes are used by the side service to interact with Sabre (this is mandatory for resource management and
domain address book member management).

```
GET /api/technicalToken/introspect
```

With the following header:

```
X-TECHNICAL-TOKEN: xyz
```

Will return 200 if the token is valid and 404 otherwise (non-existent or expired) and token details:

```
{
   "__v": 0,
   "name": "Sabre Dav",
   "domainId": "xxx",
   "domain": "linagora.com",
   "_id": "xxx",
   "data": {
     "principal": "principals/technicalUser"
   },
   "user_type": "technical",
   "schemaVersion": 1,
   "type": "dav",
   "description": "Allows to authenticate on Sabre DAV"
}
```

### GET /calendar/api/calendars/event/participation

This allows excal SPA to pilot the action clicked by the user.

Don't trust the GET verb, this WILL trigger a side effect: update the remote user participation.

It uses the `jwt` and `action` query parameters of the emailed link (`<excal>/excal/?jwt=xxx&action=ACCEPTED`), which
excal forwards as is.

```
GET /calendar/api/calendars/event/participation?jwt=xxx&action=ACCEPTED
```

The same URL is also served on `POST`, without payload, with the exact same behaviour and response:

```
POST /calendar/api/calendars/event/participation?jwt=xxx&action=ACCEPTED
```

Clients should prefer `POST` upon an explicit user action: mail link scanners (Safe Links, antivirus sandboxes)
may load the excal page and thus trigger the `GET`, answering on behalf of the attendee.

`action` is one of `ACCEPTED`, `REJECTED`, `TENTATIVE`. The three links of a mail (as well as the `links` of the
response) share the same token: it grants the attendee any answer, the link carrying it. A missing or invalid `action`
results in a `400`.

A participation token need to have the following claims:
 - `attendeeEmail`
 - `organizerEmail`
 - `uid`
 - `calendarURI`
 - `recurrenceId` (optional): the answer is then for this occurrence only
 - `action` (optional): tokens of links emailed before the answer was carried by the link are bound to it. It then
   prevails over the `action` query parameter, which can be omitted.

### POST /api/files

```
POST /api/import?name=calendar.ics&size=567&mimetype=text/calendar
BEGIN:VCALENDAR
VERSION:2.0
END:VCALENDAR
```

Will return the id of the uploaded file.

```
{
  "_id": "xyz"
}
```

Supported mime types: `text/calendar` and `text/vcard`.

Size is purely declarative and ignored.

Body is the raw ICS or VCard data.

Needed as import is a two step process where the SPAs first uploads data to the side service before importing it in the DAV server.

We implemented the following limitations fo file uploads: 
 - A maximum size for user uploads, defaulting to 50MB. If exceeded then files are deleted in an oder first fashion to clear space until the operation can take place.
 - A maximum count of files per user, defaulting to 5 (`upload.user.max.files` in the [configuration](../configuration/configuration.md)). If exceeded then the oldest files are deleted as well.
 - An expiration, defaulting to 1 hour

A file being imported counts in both limits until its import is done, and is not deleted to clear space. An upload is answered `429`
when the files being imported leave no room for it, or when concurrent uploads of the user took it: retry later.

### POST /api/import

```
POST /api/import
```

Allow to import an uploaded file either in the address book or the calendar.

An uploaded file is imported once: importing it again requires to upload it again, and answers `400` otherwise. A refused request (wrong target, no write access) keeps the file.

For calendars:

```
POST /api/import
{
  "fileId": "xyz",
  "target": "/calendars/abc/def.json"
}
```

For address books:

```

POST /api/import
{
  "fileId": "zyz",
  "target": "/addressbooks/abc/def.json"
}
```

### POST /linagora.esn.dav.import/api/import (Deprecated)

Deprecated in favor of `POST /api/import`, kept for OpenPaaS backward compatibility.

### GET /api/domain/settings

Retrieve the effective (resolved) settings of the domain which the authenticated user belongs to. All fields always have a value — unset domain settings fall back to configuration file defaults, then system defaults.

```
GET /api/domain/settings
```

Will return:

```json
{
  "userSearchMode": "limited",
  "resourceSearchEnabled": false,
  "defaultCalendarPublicVisibility": "read",
  "calendarPublicVisibilitySettingEnabled": true
}
```

**Field values**:
- `userSearchMode`: `"enabled"` | `"limited"` | `"disabled"`
- `resourceSearchEnabled`: `true` | `false`
- `defaultCalendarPublicVisibility`: `"read"` | `"private"`
- `calendarPublicVisibilitySettingEnabled`: `true` | `false`

**Status codes**:
- `200`: settings returned
- `401`: unauthenticated
