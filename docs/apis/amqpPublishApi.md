# AMQP publish API

Lets internal services, Sabre first, publish their messages (`calendar:event:created`, `calendar:itip:localDelivery`, ...) through the pooled
RabbitMQ connection and channels of the side service, instead of opening an AMQP connection on every write
([esn-sabre#946](https://github.com/linagora/esn-sabre/issues/946)).

It runs on a dedicated port, like the [Common Contacts API](commonContactsApi.md), and is authenticated with shared
secrets. Keep the port private to the platform network: it is not meant to be exposed publicly. A secret allows
publishing to any exchange of the broker the side service is connected to, so treat it as a RabbitMQ credential.

## Configuration

In `configuration.properties`:

```properties
# Disabled if unset
amqp.publish.api.port=82
# Coma separated list of accepted Bearer tokens
amqp.publish.api.secrets=abcdef,ghijz
```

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
| `exchange` | Yes | Exchange to publish to. Any exchange is accepted: the secrets grant the same publishing rights as RabbitMQ credentials. |
| `routingKey` | No | Routing key. Defaults to an empty string, which is what Sabre uses. |
| `body` | Yes | The message, a JSON object. It is published as the very bytes it has in the line, without message properties, as Sabre's direct AMQP publish did. |

Other fields are ignored, as are blank lines. A line is limited to 10 MiB; the body as a whole is not limited.

Each line is published as soon as it is received, without waiting for the rest of the body, in the order of the body
and on one channel. The answer comes once the whole body is received, without waiting for the publish: `202 Accepted`.
The publish is best effort: a failure, such as an exchange that does not exist, is logged by the side service and not
reported to the caller, and the lines that follow it in the same call may be lost.

Errors:

- `400 Bad Request` when lines cannot be read (not a JSON object, missing `exchange` or `body`, `body` not an object):
  the details name them, for instance `2 lines were not published, the others were: line 2: 'exchange' is required;
  line 5: not a JSON object`. The other lines are published nevertheless. Also returned for a body without any message.
  The body follows the [error format](errorTypes.md).
- `401 Unauthorized` for a missing or invalid Bearer token.
- `404 Not Found` for any other route.
- `413 Payload Too Large` for a line above 10 MiB. The lines before it are published.
