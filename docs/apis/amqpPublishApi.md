# AMQP publish API

Lets internal services, Sabre first, publish their messages (`calendar:event:created`, `calendar:itip:localDelivery`, ...) through the pooled
RabbitMQ connection and channels of the side service, instead of opening an AMQP connection on every write
([esn-sabre#946](https://github.com/linagora/esn-sabre/issues/946)).

It runs on a dedicated port, like the [Common Contacts API](commonContactsApi.md), and is authenticated with shared
secrets. Keep the port private to the platform network: it is not meant to be exposed publicly. The API publishes
only to [the exchanges Sabre publishes to](#allowed-exchanges), with the RabbitMQ user of the side service.

## Configuration

In `configuration.properties`:

```properties
# Disabled if unset
amqp.publish.api.port=82
# Coma separated list of accepted Bearer tokens
amqp.publish.api.secrets=abcdef,ghijz
# Optional. Coma separated list of the allowed exchanges, replacing the default one
#amqp.publish.api.exchanges=calendar:event:created,calendar:event:updated
```

The messages are published with the RabbitMQ user of the side service (`uri` in `rabbitmq.properties`) rather than
the one of Sabre: it needs the write permission on the allowed exchanges. The Helm chart gives both the same user.

On the Sabre side, set `SIDE_SERVICE_PUBLISH_URL` (e.g. `http://tcalendar-side-service:82/publish`) and
`SIDE_SERVICE_PUBLISH_SECRET` to one of the secrets.

See [the configuration page](../configuration/configuration.md).

## Authentication

Every request must carry one of the configured secrets as a Bearer token:

```http
Authorization: Bearer abcdef
```

Requests with a missing or unknown token are rejected with `401 Unauthorized`, whatever the requested path.

## Publish messages

```http
POST /publish
Authorization: Bearer abcdef
Content-Type: application/x-ndjson

{"exchange":"calendar:event:created","body":{"eventPath":"/calendars/abc/def/event.ics", ...}}
{"exchange":"calendar:itip:localDelivery","body":{"sender":"mailto:...","method":"REQUEST", ...}}
{"exchange":"calendar:itip:localDelivery","routingKey":"","body":{...}}
```

The body is [newline delimited JSON](https://github.com/ndjson/ndjson-spec): one JSON object per line, one message per
object. Sabre sends the messages of a request in one call.

| Field | Required | Description |
|-------|----------|-------------|
| `exchange` | Yes | Exchange to publish to, one of the [allowed exchanges](#allowed-exchanges). |
| `routingKey` | No | Routing key. Defaults to an empty string, which is what Sabre uses. |
| `body` | Yes | The message, a JSON object. It is published as the very bytes it has in the line, without message properties, as Sabre's direct AMQP publish did. |

Other fields are ignored, as are blank lines. A line is limited to 10 MiB; the body as a whole is not limited.

Each line is published as soon as it is received, without waiting for the rest of the body, in the order of the body
and on one channel. The answer comes once the whole body is received, without waiting for the publish: `202 Accepted`.
The publish is best effort and not retried: a failure, such as an exchange that does not exist or a lost
connection to RabbitMQ, is logged by the side service, and the lines that follow it in the same call are not published.
The call answers `500 Internal Server Error` when the failure comes before the end of the body, `202` otherwise.

Errors:

- `400 Bad Request` when lines cannot be read (not a JSON object, missing `exchange` or `body`, `body` not an object)
  or name an exchange that is not allowed: the details name them, for instance `2 lines were not published, the others
  were: line 2: 'exchange' is required; line 5: exchange 'calendar:event:notificationEmail:send' is not allowed`. The other lines are published nevertheless. Also returned for a body without any message.
  The body follows the [error format](errorTypes.md).
- `401 Unauthorized` for a missing or invalid Bearer token.
- `404 Not Found` for any other route.
- `413 Payload Too Large` for a line above 10 MiB. The lines before it are published.
- `500 Internal Server Error` when publishing fails before the end of the body. The lines before the failure are
  published.

## Allowed exchanges

By default, the API publishes only to the exchanges Sabre publishes to:

- `calendar:calendar:created`, `calendar:calendar:updated`, `calendar:calendar:deleted`
- `calendar:event:created`, `calendar:event:updated`, `calendar:event:deleted`, `calendar:event:request`,
  `calendar:event:reply`, `calendar:event:cancel`
- `calendar:event:alarm:created`, `calendar:event:alarm:updated`, `calendar:event:alarm:deleted`,
  `calendar:event:alarm:request`, `calendar:event:alarm:cancel`
- `calendar:itip:localDelivery`
- `calendar:subscription:created`, `calendar:subscription:updated`, `calendar:subscription:deleted`
- `resource:calendar:event:created`, `resource:calendar:event:accepted`, `resource:calendar:event:declined`
- `sabre:addressbook:created`, `sabre:addressbook:updated`, `sabre:addressbook:deleted`
- `sabre:addressbook:subscription:created`, `sabre:addressbook:subscription:updated`,
  `sabre:addressbook:subscription:deleted`
- `sabre:contact:created`, `sabre:contact:updated`, `sabre:contact:deleted`

The exchanges of the side service itself, such as `calendar:event:notificationEmail:send` which sends emails, are not
allowed. `amqp.publish.api.exchanges` replaces this list, for instance when a Sabre version publishes to a new exchange
before the side service knows it.
