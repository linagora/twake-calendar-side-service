# Features

Exposes [a subset of the OpenPaaS API](apis/openpaasApi.md), allowing OpenPaaS SPA to run smoothly atop this side service.

[Proxies dav calls](apis/davProxy.md) in order to enable direct OIDC authentication for the SPA in order not to rely on secondary authentication
mechanisms.

Exposes a [webadmin interface](apis/webadmin.md) for management.

Exposes, on a dedicated port, a [backend autocomplete API](apis/commonContactsApi.md) allowing other Twake Workplace
backends to search the contacts of a user.

Exposes, on a dedicated port, a [publish API](apis/amqpPublishApi.md) allowing Sabre to publish its messages over the
pooled RabbitMQ connection of the side service.

Additionally, the side service handles sending emails for the calendar stack. Mails are internationalized based on user
settings. This includes:

- Even email notification:
    - Upon new event send calendar invites to attendees
    - Upon event updates notifies attendees
    - Upon event cancellation, notifies attendees
    - Upon attendee attendance status update, notifies the organizer
    - Upon counter proposal, sends a email to the organizer to moderate the counter proposal
- Event alarms: send email reminder to the user as set up in the event on fix date, which involves scheduling.
- Resource moderation request, allowing resource administrator to accept/deny events in the name of resources
- Resource moderation notifications, letting event organizer know about resource moderation decisions
- Calendar / address book import notifications

See [the mail page](mail.md) for the exhaustive list of emails the calendar sends and their recipients.

The side service also enables synchronizing domain members into ESN-Sabre DAV server.

## Calendar attachments on Twake Drive

When Drive attachment storage is enabled, the side service can upload calendar attachments to the authenticated user's Drive and return a public, read-only URI.

See [Twake Drive configuration](../twake/drive/README.md) for settings and instance resolution. If ESN-Sabre filters attachment URLs, configure it to trust the generated Drive URLs.

## Automatic user provisioning

If enabled, users are automatically registered upon their first OpenID connect interaction.

The following claims are used:
 - `email` to determine the email
 - `given_name` (may be omitted) to determine the firstname
 - `family_name` (may be omitted) to determine the lastname

Provisioning never creates the domain of the user. When it is not provisioned in Calendar, the request is rejected with
`403 Forbidden` and the [error type](apis/errorTypes.md) `DomainNotProvisioned`:

```json
{
  "error": {
    "code": 403,
    "type": "DomainNotProvisioned",
    "message": "Calendar is not enabled for your domain.",
    "details": "Domain example.com is not provisioned in Calendar"
  }
}
```

Otherwise, the project exposes a [webadmin endpoint for user registration](apis/webadmin.md#registration-of-a-new-user).