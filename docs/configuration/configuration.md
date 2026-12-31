# configuration.properties

This is the main configuration file, with all values specific to the side service.

Here is the detail of the configuration entries:

| Configuration entry                       | Explanation                                                                                                                                                                                                                                                                                 | Example                                                                              |
|-------------------------------------------|---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|--------------------------------------------------------------------------------------|
| mongo.url                                 | Url for the MongoDB server(s). Hold authentication information. If unspecified memory datasructures are used instead.                                                                                                                                                                       | mongo.url=mongodb://esn_docker:zyz@mongo:27017/esn_docker?authSource=esn_docker      |
| mongo.database                            | MongoDB database to use.                                                                                                                                                                                                                                                                    | mongo.database=esn_docker                                                            |
| domains                                   | Coma separated list of domains to be pre provisions.                                                                                                                                                                                                                                        | domains=linagora.com                                                                 |
| user.search.disabled.domains | Comma-separated list of domains where user search is disabled. Users from these domains will not get `user` results, but can still search contacts. Optional, defaults to empty. | user.search.disabled.domains=twake.app,xyz.com |
| user.search.limited.domains | Comma-separated list of domains where user directory search is restricted to exact email address matches only. Autocomplete (prefix search) is disabled for these domains: a partial query returns no `user` results, but an exact email address still resolves the target user. Contact autocomplete (via the contact provider) is unaffected. Useful to prevent user enumeration while still allowing targeted interactions. Optional, defaults to empty. | user.search.limited.domains=saas.example.com |
| rest.api.port                             | Port the rest API (openpaas API partial implementation) should listen on. Optional, but when unset a random port is used: set it (usually 80)                                                                                                                                                                                            | rest.api.port=80                                                                     |
| spa.calendar.url                          | Mandatory: startup fails without it. The URL of the Calendar SPA, used to generate links in emails.                                                                                                                                                                                                                              | spa.calendar.url=https://calendar.linagora.com                                       |
| spa.contacts.url                          | Mandatory: startup fails without it. The URL of the Contacts SPA, used in address book delegation and contact import report emails.                                                                                                                                                                | spa.contacts.url=https://contacts.linagora.com                                       |
| self.url                                  | Mandatory: startup fails without it. The public URL of this side service, used to build secret calendar links, resource accept / decline links in emails, avatar and resource photo URLs.                                                                                                          | self.url=https://calendar-side-service.linagora.com                                  |
| visio.url                                 | Mandatory: startup fails without it. The URL of the Jitsi instance: base of the generated video conference links, and `jitsiInstanceUrl` / `openPaasVideoconferenceAppUrl` sent to the front ends.                                                                                               | visio.url=https://jitsi.linagora.com                                                 |
| spa.excal.url                             | The URL of the Excal SPA, used to generate links in emails.                                                                                                                                                                                                                                 | https://excal.linagora.com                                                           |
| jwt.key.private                           | A JWT key is used in order to authenticate some calls to the DAV server. this key needs to be common with the dav server, but also to sign participation tokens for excal. Must be a PEM private key                                                                                        | jwt.key.private=file:///root/conf/jwt_privatekey                                     |
| jwt.key.public                            | The corresponding public key. Must be a PEM public key.                                                                                                                                                                                                                                     | jwt.key.public=file:///root/conf/jwt_publickey                                       |
| jwt.key.validity                          | Validity of the JWT token (except excal tokens), as an ISO-8601 duration (e.g. `PT12H`, `P1D`: `12h` or `1d` fail at startup). Optional, defaults to 12 hours                                                                                                                                                                                                                 | jwt.key.validity=P1D                                                                  |
| jwt.technical.token.secret | Used to initialize a HMAC256 JWT. Homogeneous configuration is needed in a cluster. Any string value accepted. Default to a random value wich is ok for a single instance                                                                                                                   | jwt.technical.token.secret=fuweqfgyvkdgcfgqfwu |
| oidc.userInfo.url                         | OIDC userinfo endpoint to use in order to validate and get information on the tokens                                                                                                                                                                                                        | oidc.userInfo.url=https://sso.linagora.com/oauth2/userinfo                           |
| oidc.introspect.url                       | OIDC introspect endpoint to use in order to validate and get the sid of the token, used for back-channel logout.                                                                                                                                                                            | oidc.introspect.url=https://sso.linagora.com/oauth2/introspect                           |
| oidc.introspect.credentials               | Credential used to call the introspect service                                                                                                                                                                                                                                              | oidc.introspect.credentials=Basic xxxxxxxxxxxxxxxxxxxxxxxxx                          |
| oidc.claim                                | Claims to retrieve                                                                                                                                                                                                                                                                          | oidc.claim=email                                                                     |
| oidc.audience                             | Audience to be used upon token validation                                                                                                                                                                                                                                                   | oidc.audience=tcalendar                                                              |
| oidc.fallback.lemon.cookie.resolution.url | Calendar SPA might use lemon cookie. This URL allows resolving those.                                                                                                                                                                                                                       | oidc.fallback.lemon.cookie.resolution.url=https://sso.linagora.com/mysession/?whoami |
| oidc.fallback.lemon.cookie.resolution.domain | Domain to use for lemon cookie resolution.                                                                                                                                                                                                                                                  | oidc.fallback.lemon.cookie.resolution.domain=linagora.com                            |
| oidc.fallback.lemon.cookie.trusted.origins | Extra comma-separated origins allowed to send state-changing requests authenticated by the lemon cookie. `spa.calendar.url`, `spa.contacts.url`, `spa.excal.url` and `self.url` are always trusted; any other origin gets a 403 (CSRF protection). | oidc.fallback.lemon.cookie.trusted.origins=https://mail.linagora.com |
| calendar.sharing.enabled                  | Should the calendar sharing feature be enabled? Default to true                                                                                                                                                                                                                             | calendar.sharing.enabled=true                                                        |
| contacts.sharing.enabled                  | Should the address book sharing feature be enabled? Default to true                                                                                                                                                                                                                         | contacts.sharing.enabled=true                                                        |
| domain.contacts.enabled                   | Should we enable domain address books? Default to true                                                                                                                                                                                                                                      | domain.contacts.enabled=true                                                         |
| ldap.vcard.extra.properties | Optional. Defaults to empty. Only used with the LDAP user repository. Comma separated list of `ldapAttribute:X-VCARD-PROPERTY` entries: the LDAP attribute of a user, when present, is written as that extended vCard property on the user card of the `domain-members` address book. The vCard property must start with `X-`. Several LDAP attributes may be mapped to the same vCard property: each present value is written as one more occurrence of it. | ldap.vcard.extra.properties=twakeWorkspaceUrl:X-TWAKE-WORKPLACE-FQDN |
| ldap.vcard.telephone.attribute | Optional. Defaults to `telephoneNumber`. Only used with the LDAP user repository. LDAP attribute written as the work telephone number (`TEL;TYPE=WORK`) on the user card of the `domain-members` address book. A user without that attribute gets no telephone number, `telephoneNumber` is not used instead. | ldap.vcard.telephone.attribute=twakeWorkPhone |
| default.language                          | Default language to be used if the user has none. Defaults to en (english)                                                                                                                                                                                                                  | default.language=en                                                                  |
| default.timezone                          | Default timezone to be used if the user has none. Defaults to Europe/Paris                                                                                                                                                                                                                  | default.timezone=Europe/Paris                                                        |
| default.business.hours.start              | Default business hour start to be used if the user has none. Defaults to 8:0 (8am)                                                                                                                                                                                                          | default.business.hours.start=8:0                                                     |
| default.business.hours.end                | Default business hour end to be used if the user has none. Defaults to 19:0 (7pm)                                                                                                                                                                                                           | default.business.hours.end=19:0                                                      |
| default.business.hours.daysOfWeek         | Default business days in one week if the user has none. When unset no business day is defined (empty list): set it, e.g. 1,2,3,4,5 (monday to friday)                                                                                                                                                                                            | default.business.hours.daysOfWeek=1,2,3,4,5,6                                        |
| default.use.24h.format                    | Should we use a 24 hour format? Defaults to true                                                                                                                                                                                                                                            | default.use.24h.format=true                                                          |
| dav.url                                   | Mandatory: startup fails without it. URL of the esn-sabre dav server                                                                                                                                                                                                                                                        | dav.url=https://dav.linagora.com                                                     |
| dav.admin.user                            | username of the dav admin                                                                                                                                                                                                                                                                   | dav.admin.user=admin                                                                 |
| dav.admin.password                        | Password of the dav admin, to be used to impersonate DAV users                                                                                                                                                                                                                              | dav.admin.password=xxxx                                                              |
| dav.rest.client.response.timeout          | Response timeout for the DAV server HTTP connection pool in ms                                                                                                                                                                                                                              | dav.rest.client.response.timeout=120000                                              |
| dav.rest.client.imip.callback.response.timeout          | Response timeout for the DAV server HTTP IMIPCALLBACK in ms                                                                                                                                                                                                                                 | dav.rest.client.imip.callback.response.timeout=180000                                              |
| dav.rest.client.max.connections           | Optional. Maximum count of concurrent connections toward the DAV server, per DAV client (the DAV proxy has its own pool). When set, a dedicated bounded connection pool is used so that calls toward a stalled DAV server fail fast once the limit is reached (the DAV proxy then answers 503). Size it with the esn-sabre PHP-FPM worker pool in mind. Defaults to the shared reactor-netty pool. | dav.rest.client.max.connections=64 |
| dav.rest.client.pending.acquire.max.count | Optional, only used with `dav.rest.client.max.connections`. Maximum count of requests waiting for a connection, beyond which requests fail immediately with a 503. -1 for unbounded. Defaults to twice the max connections. | dav.rest.client.pending.acquire.max.count=64 |
| dav.rest.client.pending.acquire.timeout   | Optional, only used with `dav.rest.client.max.connections`. Maximum time a request waits for a connection before failing with a 503, in ms by default. Defaults to 45 seconds. | dav.rest.client.pending.acquire.timeout=1s |
| smtp.host                                 | SMTP host to be used to send emails                                                                                                                                                                                                                                                         | smtp.host=smtp.linagora.com                                                          |
| smtp.port                                 | SMTP port to be used to send emails                                                                                                                                                                                                                                                         | smtp.port=25                                                                         |
| smtp.helo                                 | Value to advertize in ehlo exchange                                                                                                                                                                                                                                                         | smtp.helo=tcalendar.linagora.com                                                     |
| smtp.username                             | Optional. SMTP authentication setup.                                                                                                                                                                                                                                                        | smtp.username=tcalendar                                                              |
| smtp.password                             | Optional. SMTP authentication setup.                                                                                                                                                                                                                                                        | smtp.password=xxxxxxx                                                                |
| smtp.ssl.enabled                          | Optional. SMTP SSL setup.                                                                                                                                                                                                                                                                   | smtp.ssl.enabled=true                                                                |
| smtp.starttls.enabled                     | Optional. SMTP startTLS setup. Prefer SSL.                                                                                                                                                                                                                                                  | smtp.starttls.enabled=true                                                           |
| smtp.ssl.trustAllCerts                    | Optional. Defaults to false (secure).                                                                                                                                                                                                                                                       | smtp.ssl.trustAllCerts=false                                                         |
| smtp.ssl.verifyHostname                   | Optional. Defaults to true. Set to false to accept a relay certificate that does not match smtp.host (IP, internal alias), certificate chain still checked.                                                                                                                                 | smtp.ssl.verifyHostname=true                                                         |
| mail.template.location                    | Allow for custom email template location if needed. Each template directory holds an `html.pug` template, an optional `text.pug` template rendering the `text/plain` alternative, and its `translations`.                                                                                  | mail.template.location=file://root/resources/templates                               |
| mail.sender                               | From value to position in emails, when needed. Accepts the `{domain}` placeholder, see below.                                                                                                                                                                                              | mail.sender=no-reply@twake.app                                                    |
| mail.imip.recipient.whitelist             | Controls who receives email generated b the calendar (coma separated list of email address). Default toeveryone if ommitted. Usefull if the side service is deployed along side an openpaas server it wishes to replace.                                                                    | mail.imip.recipient.whitelist=btellier@linagora.com,hphan@linagora.com               |
| admin.username                            | Optional. Used by Twake mail to access the OpenPaaS API for its DAV extension.                                                                                                                                                                                                              | admin.username=admin@linagora.com                                                    |
| admin.password                            | Mandatory: startup fails without it. Used by Twake mail to access the OpenPaaS API for its DAV extension.                                                                                                                                                                                                              | admin.password=xxxx                                                                  |
| alarm.event.scheduler.mode                | Optional, defaults to disabled: no alarm is sent. One of single, cluster, disabled. Controls the scheduling behaviour. In single this node runs all alarms and no inter-node leasing is attempted, in disabled the node processes no alarms, in cluster, the node runs alarms, using a lease algorithm in order to avoid data races. | alarm.event.scheduler.mode=cluster                                                   |
| upload.user.total.limit | Optional. Defaulting to 50MiB. Units are `bytes`, `KiB`, `MiB`, `GiB`, `TiB` (case sensitive, e.g. `50 Mib` fails at startup). If exceeded then files are deleted in an oder first fashion to clear space until the upload can take place.                                                                                                                                                  | upload.user.total.limit=50MiB                                                        |
| upload.user.max.files | Optional. Defaults to 5. Maximum count of [uploaded files](../apis/openpaasApi.md#post-apifiles) a user can have, across all nodes, those being imported included: it thus bounds the imports they run at once. If exceeded, the oldest files not being imported are deleted, and the upload is refused with a 429 when that is not enough. Positive, or -1 for no limit. | upload.user.max.files=5 |
| upload.expiration | Optional. Defaulting to 1 hour. After this amount of time uploads are removed.                                                                                                                                                                                                              | upload.expiration=1h                                                                 |
| webadmin.import.max.size | Optional. Defaults to 20MiB. Maximum size of the body of a [WebAdmin](../apis/webadmin.md) calendar or address book import, beyond which it is refused with a 413. Units are `bytes`, `KiB`, `MiB`, `GiB` (case sensitive), below 2GiB. | webadmin.import.max.size=20MiB |
| webadmin.import.max.items | Optional. Defaults to 50000. Maximum count of events or contacts of a WebAdmin import, beyond which it is refused with a 400. | webadmin.import.max.items=50000 |
| webadmin.import.max.pending | Optional. Defaults to 10. Maximum count of WebAdmin imports waiting or running at once on a node, beyond which a new one is refused with a 429. They run one at a time, and each holds its file in memory until then. | webadmin.import.max.pending=10 |
| secret.link.download.max.duration | Optional. Defaults to 5 minutes. Maximum duration of the download of a calendar by its secret link, however steadily its client reads it: beyond, the download is given up and its connection closed. Unit defaults to seconds; must be positive. | secret.link.download.max.duration=5m |
| event.token.max.added.attendees | Optional. Defaults to 16. Maximum count of attendees added through an event token; must be positive. | event.token.max.added.attendees=16 |
| user.settings.max.count | Optional. Defaults to 500. Maximum count of [settings](../apis/openpaasApi.md#post-apiconfigurations) a user can store or look up, beyond which the request is refused with a 400. A user already storing more can still save settings, as long as their count does not grow. Positive, or -1 for no limit. | user.settings.max.count=500 |
| websocket.max.subscriptions | Optional. Defaults to 512. Maximum count of calendars and address books a [websocket](../apis/websocket.md) message can register and unregister, and a connection can be registered to. Beyond, the message is answered with an error and changes nothing. Positive, or -1 for no limit. | websocket.max.subscriptions=512 |
| websocket.user.max.connections.per.node | Optional. Defaults to 50. Maximum count of [websocket](../apis/websocket.md) connections a user can have open at once on a node, beyond which a new one is closed. Positive, or -1 for no limit. | websocket.user.max.connections.per.node=50 |
| calendar.search.max.calendars | Optional. Defaults to 256. Maximum count of distinct calendars in an [event search](../features/event-search.md), beyond which it is refused with a 400. Positive, or -1 for no limit. | calendar.search.max.calendars=256 |
| contact.search.max.address.books | Optional. Defaults to 256. Maximum count of distinct address books in a [contact search](../features/contact-search.md), beyond which it is refused with a 400. Positive, or -1 for no limit. | contact.search.max.address.books=256 |
| contact.search.max.offset.plus.limit | Optional. Defaults to 1000. Maximum value of `offset + limit` in a [contact search](../features/contact-search.md), beyond which it is refused with a 400. Each address book searched is asked for as many contacts, held in memory. At least 30, or -1 for no limit. | contact.search.max.offset.plus.limit=1000 |
| basic.auth.enabled | Optional. Defaults to false (basic auth disabled). Alows regular user to use bsic auth mecanism. While implemented by OpenPaaS it shall not be needed by the SPAs.                                                                                                                          | basic.auth.enabled=true |
| default.calendar.public.visibility | Optional. Defaults to private. One of private, read. If it is set to read, default calendars will be set publicly visible upon creation.                                                                                                                                                                                     | default.calendar.public.visibility=read |
| twp.settings.enabled | Optional. Defaults to `false`. Enables synchronization of user settings from Twake Workplace. When enabled, some settings become read-only via REST APIs, members are added to the domain address book upon Twake Workplace user creation events, their cards are rebuilt upon Twake Workplace member update events, and user data is deleted upon Twake Workplace user deletion events. The related broker properties are described in [Twake Workplace RabbitMQ properties](#twake-workplace-rabbitmq-properties). | twp.settings.enabled=true |
| common.contacts.enabled | Optional. Defaults to `false`. Enables Common Contacts synchronization through the Twake Workplace RabbitMQ broker. Requires `twp.settings.enabled=true` for the shared Twake Workplace RabbitMQ infrastructure. | common.contacts.enabled=true |
| common.contact.api.port | Optional. Port the [Common Contacts backend autocomplete API](../apis/commonContactsApi.md) listens on. The API is disabled when unset. | common.contact.api.port=81 |
| common.contact.api.secrets | Required when `common.contact.api.port` is set (startup fails otherwise). Coma separated list of the Bearer tokens accepted by the Common Contacts API. Surrounding spaces and empty entries are ignored. | common.contact.api.secrets=abcdef,ghijz |
| amqp.publish.api.port | Optional. Port the [AMQP publish API](../apis/amqpPublishApi.md) listens on. The API is disabled when unset. | amqp.publish.api.port=82 |
| amqp.publish.api.secrets | Required when `amqp.publish.api.port` is set (startup fails otherwise). Coma separated list of the Bearer tokens accepted by the AMQP publish API. Surrounding spaces and empty entries are ignored. | amqp.publish.api.secrets=abcdef,ghijz |
| amqp.publish.api.exchanges | Optional. Coma separated list of the exchanges the AMQP publish API publishes to, replacing the default one: the exchanges Sabre publishes to, listed in the [API page](../apis/amqpPublishApi.md#allowed-exchanges). Set it when a Sabre version publishes to a new exchange before the side service knows it. Surrounding spaces and empty entries are ignored; an empty list means the default one. | amqp.publish.api.exchanges=calendar:event:created,calendar:event:updated |
| saas.subscription.enabled | Optional. Defaults to `false`. Enables the SaaS subscription consumers that listen to the Twake Workplace RabbitMQ broker for domain and user subscription messages, and automatically provision domains and register users with their calendar features. Requires `twp.settings.enabled=true` (startup fails otherwise). The related broker properties are described in [Twake Workplace RabbitMQ properties](#twake-workplace-rabbitmq-properties). | saas.subscription.enabled=true |
| twakespace.enabled | Optional. Defaults to `false`. Gives each Twake Workplace space a team calendar and publishes its activity for the TwakeSpace feed. Requires `twp.settings.enabled=true` and `meet.enabled=true` (startup fails otherwise). See [TwakeSpace](twake-space.md). | twakespace.enabled=true |
| twake.activity.enabled | Optional. Defaults to `false`. Publishes a CloudEvent on the Twake Workplace activity exchange each time a user creates an event or a contact. Requires `twp.settings.enabled=true` (startup fails otherwise). See [Twake activity](twake-activity.md). | twake.activity.enabled=true |

Please find hereby a [working example](../../app/src/main/conf/configuration.properties).

## Twake Workplace RabbitMQ properties

The TWP settings synchronization (`twp.settings.enabled`), Common Contacts synchronization (`common.contacts.enabled`), the SaaS subscription consumers (`saas.subscription.enabled`), TwakeSpace (`twakespace.enabled`) and Twake activity (`twake.activity.enabled`)
connect to the Twake Workplace RabbitMQ broker. These integrations read the following additional properties from
[rabbitmq.properties](https://james.staged.apache.org/james-project/3.9.0/servers/distributed/configure/rabbitmq.html),
in addition to the standard `uri`, `management.uri`, ... entries. All of them are optional and fall back to the defaults below.

### Connection to the Twake Workplace broker

These properties are shared by both the settings and the SaaS subscription integrations. By default the consumers reuse the
standard RabbitMQ connection (`uri`, ...); set `twp.rabbitmq.uri` only when Twake Workplace runs on a separate broker.

| Configuration entry | Explanation | Example |
|---------------------|-------------|---------|
| twp.rabbitmq.uri | Optional. Comma separated list of AMQP URIs of the Twake Workplace broker. If omitted, the standard `uri` connection is reused. | twp.rabbitmq.uri=amqp://twp:twp@twp-rabbitmq:5672 |
| twp.rabbitmq.management.uri | Optional. Management URI of the Twake Workplace broker. | twp.rabbitmq.management.uri=http://twp-rabbitmq:15672 |
| twp.queues.quorum.bypass | Optional. Defaults to `false`. When `true`, classic queues are used instead of quorum queues. | twp.queues.quorum.bypass=false |

### TWP settings synchronization (`twp.settings.enabled=true`)

| Configuration entry | Explanation | Example |
|---------------------|-------------|---------|
| twp.settings.exchange | Optional. Defaults to `settings`. Exchange the user settings updates are consumed from. | twp.settings.exchange=settings |
| twp.settings.routingKey | Optional. Defaults to `user.settings.updated`. Routing key bound for user settings updates. | twp.settings.routingKey=user.settings.updated |

### TWP user creation (`twp.settings.enabled=true`)

When TWP settings synchronization is enabled, the service also consumes Twake Workplace user creation events on the
`tcalendar-user-created` queue (dead letter queue: `tcalendar-user-created-dead-letter`). The user is identified by the
top-level `internalEmail` field (`{"internalEmail": "alice@twake.app"}`), additional fields are tolerated. Each event
adds the member card, built from LDAP, to the domain address book, without registering the user. A directory failure
sends the event to the dead letter queue.

| Configuration entry | Explanation | Example |
|---------------------|-------------|---------|
| twp.user.created.exchange | Optional. Defaults to `auth`. Exchange the user creation events are consumed from. | twp.user.created.exchange=auth |
| twp.user.created.routingKey | Optional. Defaults to `user.created`. Routing key bound for user creation events. | twp.user.created.routingKey=user.created |

### TWP member update (`twp.settings.enabled=true`)

When TWP settings synchronization is enabled, the service also consumes Twake Workplace member update events on the
`tcalendar-member-updated` queue (dead letter queue: `tcalendar-member-updated-dead-letter`). The member is identified by
the top-level `email` field (`{"email": "alice@twake.app"}`), additional fields are tolerated and ignored. Each event
rebuilds the member card from LDAP in the domain address book, without registering the user. An event without `email`
(a member with no mail address), a member LDAP does not know and a member without a card (as one excluded by the
`ldapFilter` of the domain members synchronization) are ignored. A directory failure sends the event to the dead letter
queue.

| Configuration entry | Explanation | Example |
|---------------------|-------------|---------|
| twp.member.updated.exchange | Optional. Defaults to `b2b`. Exchange the member update events are consumed from. | twp.member.updated.exchange=b2b |
| twp.member.updated.routingKey | Optional. Defaults to `b2b.member.updated`. Routing key bound for member update events. | twp.member.updated.routingKey=b2b.member.updated |

### TWP user deletion (`twp.settings.enabled=true`)

When TWP settings synchronization is enabled, the service also consumes Twake Workplace user deletion events on the
`tcalendar-user-deletion` queue (dead letter queue: `tcalendar-user-deletion-dead-letter`). The user is identified by the
top-level `internalEmail` field (`{"internalEmail": "alice@twake.app"}`), additional fields are tolerated. Each event
triggers the same user data deletion as the WebAdmin `POST /users/{username}?action=deleteData` endpoint: DAV calendars
and events, DAV contacts and address books, calendar search index, booking links, settings, secret links, unsent mails
then the OpenPaaS user record.

| Configuration entry | Explanation | Example |
|---------------------|-------------|---------|
| twp.user.deletion.b2c.exchange | Optional. Defaults to `auth`. Exchange the B2C user deletion events are consumed from. | twp.user.deletion.b2c.exchange=auth |
| twp.user.deletion.b2c.routingKey | Optional. Defaults to `user.deleted`. Routing key bound for B2C user deletion events. | twp.user.deletion.b2c.routingKey=user.deleted |
| twp.user.deletion.b2b.exchange | Optional. Defaults to `b2b`. Exchange the B2B user deletion events are consumed from. | twp.user.deletion.b2b.exchange=b2b |
| twp.user.deletion.b2b.routingKey | Optional. Defaults to `domain.user.deleted`. Routing key bound for B2B user deletion events. | twp.user.deletion.b2b.routingKey=domain.user.deleted |

### Common Contacts synchronization (`common.contacts.enabled=true`)

When enabled, the service publishes normalized Common Contacts events to Twake Workplace
and consumes collected contacts from it. See [Common Contacts](../features/common-contacts.md)
for the AMQP topology and message formats.

### Meet integration (`meet.enabled=true`)

When enabled, the service creates LaSuite Meet rooms for calendar events instead of letting a
meeting code be invented client-side. See [Meet integration](../features/meet-integration.md)
for what Meet's external API does and does not allow.

| Configuration entry | Explanation | Example |
|---------------------|-------------|---------|
| meet.enabled | Optional. Defaults to `false`. Installs the Meet integration. | meet.enabled=true |
| meet.application.client_id | Compulsory when enabled. Application credentials, as registered in Meet's `Application` model. | meet.application.client_id=twake-calendar |
| meet.application.client_secret | Compulsory when enabled. | meet.application.client_secret=secret |
| meet.external.api.base.url | Compulsory when enabled. Base URL of the Meet backend. | meet.external.api.base.url=https://meet.example.com |
| meet.rest.client.trust.all.ssl.certs | Optional. Defaults to `false`. Test deployments only. | meet.rest.client.trust.all.ssl.certs=true |
| meet.rest.client.response.timeout | Optional. Defaults to `10s`. | meet.rest.client.response.timeout=10s |
| meet.room.access_level | Optional. Defaults to Meet's own `EXTERNAL_API_DEFAULT_ACCESS_LEVEL`, which is `trusted`. One of `public`, `trusted`, `restricted`. | meet.room.access_level=public |

`meet.room.access_level` deserves a deliberate decision: a `trusted` room only admits authenticated
users of the Meet instance, so an external guest invited to a meeting cannot get in, and the organizer
being present changes nothing. Deployments that invite guests want `public`, which Meet gates behind
its own `EXTERNAL_API_ALLOW_PUBLIC_ACCESS`.

### SaaS subscription (`saas.subscription.enabled=true`)

Domains are provisioned upon any domain message, whatever `dnsOwnershipValidated` and
`mailDnsConfigurationValidated`: until its mail DNS is validated, mail sent from the domain may bounce. A
cancellation message (`"enabled": false`) provisions nothing.

| Configuration entry | Explanation | Example |
|---------------------|-------------|---------|
| twp.saas.subscription.exchange | Optional. Defaults to `saas.subscription`. Exchange the user subscription messages are consumed from. | twp.saas.subscription.exchange=saas.subscription |
| twp.saas.subscription.routingKey | Optional. Defaults to `saas.subscription.routingKey`. Routing key bound for user subscription messages. | twp.saas.subscription.routingKey=saas.subscription.routingKey |
| twp.saas.subscription.overrideRemoved.routingKey | Optional. Defaults to `subscription.override.removed`. Routing key bound for the messages removing the plan override of a user, which Calendar ignores. | twp.saas.subscription.overrideRemoved.routingKey=subscription.override.removed |
| twp.saas.domain.subscription.routingKey | Optional. Defaults to `domain.subscription.changed`. Routing key bound for domain subscription messages. | twp.saas.domain.subscription.routingKey=domain.subscription.changed |
| twp.saas.configuration.exchange | Optional. Defaults to `configuration`. Exchange the domain configuration messages are consumed from. | twp.saas.configuration.exchange=configuration |
| twp.saas.configuration.routingKey | Optional. Defaults to `domain.dns.configuration.status`. Routing key bound for domain DNS configuration status messages. | twp.saas.configuration.routingKey=domain.dns.configuration.status |

### Twake activity (`twake.activity.enabled=true`)

| Configuration entry | Explanation | Example |
|---------------------|-------------|---------|
| twake.activity.exchange | Optional. Defaults to `activity`. Durable topic exchange the user activity is published on. See [Twake activity](twake-activity.md). | twake.activity.exchange=activity |

## Per-domain sender

`mail.sender` may contain the `{domain}` placeholder, replaced by the mail domain of the user concerned: the organizer
for invitations and resource requests, the booking link owner for bookings, the owner of a delegated calendar or
address book, the user of an alarm or an import. This lets one instance serve several mail domains, each sending from
its own domain:

```
mail.sender=no-reply@{domain}
```

Without placeholder, the value is used as is for every domain.

## Contact search strategy

People search uses the legacy TMail-backed contact index by default. Set the following property to opt into the
address-book-backed contact index after it has been backfilled:

```text
contact.search.strategy=address-book
```

Valid values are `legacy` (the default) and `address-book`; any other value prevents startup. This setting applies to
both the app and Common Contacts people-search APIs, not the contact-listing search endpoint.
Changing this property requires a service restart. Set it back to `legacy` and restart to roll back.
The OpenSearch/Memory backend selection remains independent and is still determined by the OpenSearch configuration.

## Contact autocomplete indexer (JVM property)

Limit indexed identifiers per contact on CREATE/UPDATE and WebAdmin reindexing with this JVM property (default: 50; positive integer):

```text
-Dtcalendar.contact.autocomplete.max.indexed.identifiers=50
```

DELETE is unaffected. The contact indexer consumes Sabre contact events in both strategies so the address-book index can
be prepared before switching the reader. To backfill existing contacts, submit `POST /contacts/autocomplete?task=reindex`
(or use the user/domain-scoped variants) before setting `contact.search.strategy=address-book`.

## Notes on JWT key generation

`openssl` can be used to generate the aforementioned JWT keys:

```java
openssl genpkey -algorithm RSA -out jwt_privatekey -pkeyopt rsa_keygen_bits:2048
openssl rsa -pubout -in private.pem -out jwt_publickey
```
