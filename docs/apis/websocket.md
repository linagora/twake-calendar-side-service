# WebSocket API

The Side server exposes a WebSocket endpoint allowing clients to subscribe to
**Calendar and Address Book changes** in real time, as well as receive **display alarm notifications**.

This includes:

- Calendar and address book list changes
- Calendar event and address book contact sync token updates
- Calendar import events (ICS)
- Address Book import events (vCard)
- Display alarm notifications
- Booking link changes

## 1. Endpoint 

```http
GET /ws?ticket={ticketValue}
```

If the ticket is invalid or expired, the server rejects the WebSocket upgrade:

```http
HTTP/1.1 401 Unauthorized
```

- Protocol: WebSocket
- Authentication: required via ticket (see [Ticket Authentication](./ticketAuthentication.md))
- Ping support: server sends periodic PING frames for connection health checks

## 2. Message types

All messages exchanged over WebSocket use JSON text frames.

### Client → Server

#### Register
The client can register one or multiple **resources** to listen for updates.    
Supported resource types:
- Calendars
- Address Books

Format: 
```json
{
  "register": [
    "/calendars/userA/12345",
    "/calendars/userB/67890",
    "/addressbooks/userA/collected"
  ]
}
```

#### Unregister
The client can remove existing subscriptions.
Format:
```json
{
  "unregister": [
    "/calendars/userA/12345"
  ]
}
```

#### Mixed request
Client may send both in a single message:
Format:
```json
{
  "register": [
    "/calendars/userA/12345",
    "/addressbooks/userA/collected"
  ],
  "unregister": [
    "/calendars/userC/99999"
  ]
}
```

#### Limits
A message can hold at most 512 entries by default, `register` and `unregister` together, and a connection can be
registered to at most as many calendars and address books (`websocket.max.subscriptions` in the
[configuration](../configuration/configuration.md)). Beyond, nothing is registered nor unregistered and the server answers:
```json
{
  "error": "register and unregister cannot contain more than 512 entries"
}
```
or
```json
{
  "error": "A connection cannot be registered to more than 512 calendars and address books"
}
```

The messages of a connection are handled one after the other, in order.

A user can have 50 connections open at once on a node by default (`websocket.user.max.connections.per.node`). A new one is accepted,
then closed with the status `1008`. A connection whose client does not read its messages is closed once 1024 of them are waiting:
the client has to connect again, register again and synchronize.

#### Enable/Disable Display Notification
The client can enable or disable display alarm notifications. When enabled, the client will receive alarm notifications for events with `ACTION=DISPLAY` alarms.

Enable:
```json
{
  "enableDisplayNotification": true
}
```

Disable:
```json
{
  "enableDisplayNotification": false
}
```

---

### Server → Client

#### Calendar and address book list default subscription
When a WebSocket connection is established, the server automatically subscribes the user to `calendarList` and `addressBookList` notifications.

Ack message:
```json
{
  "calendarListRegistered": true
}
```

#### Register / Unregister response
```json
{
  "registered": [
    "/calendars/userA/12345"
  ],
  "notRegistered": {
    "/calendars/userB/67890" : "Forbidden"
  },
  "unregistered": [
    "/calendars/userA/12345"
  ],
  "notUnregistered": {
    "/calendars/userC/99999" : "NotFound"
  }
}
```

Possible error values:

| Value          | Meaning |
|---------------|--------|
| Forbidden     | The user has no access rights to the resource |
| NotFound      | The resource does not exist |
| InternalError | An unexpected server-side error |

#### Calendar list push
`calendarList` events notify clients about changes in the user-visible calendar list.

Payload shape:
```json
{
  "calendarList": {
    "updated": ["/calendars/userA/12345"]
  }
}
```

Supported change keys:
- `created`: a calendar is created by the owner
- `updated`: calendar metadata/rights changed
- `deleted`: calendar is deleted/removed from the list
- `delegated`: delegated calendar appears for the delegate user
- `subscribed`: subscribed calendar appears for the subscriber user

Delegation behavior:
- Owner grants delegation (`dav:read-write`, `dav:read`, `dav:administration`) → owner receives `updated`
- Owner revokes delegation → owner receives `updated`
- Owner changes delegation right (example: `dav:read-write` to `dav:read`) → owner receives `updated`
- Delegate receives `delegated` when delegated calendar is added
- Delegate receives `deleted` when delegation is revoked

Subscription behavior:
- Subscriber subscribes to a shared/public calendar → subscriber receives `subscribed`
- Subscriber renames subscribed calendar metadata (for example display name) → subscriber receives `updated`
- Subscriber deletes subscribed calendar from their list → subscriber receives `deleted`
- Owner hides/restricts source shared calendar so subscriber loses visibility → subscriber receives `deleted`

#### Address book list push

`addressBookList` reports changes in the connected user's address book list without a `register` request.

```json
{
  "addressBookList": {
    "updated": ["/addressbooks/userA/collected"]
  }
}
```

Supported change keys:

- `created`: a personal address book is created
- `updated`: address book metadata or delegation rights change
- `deleted`: an address book or delegated/subscribed copy is removed, including unsubscribe or revocation
- `delegated`: a delegated copy is added or the user resubscribes to an existing delegation
- `subscribed`: the user subscribes to a public address book

Notifications go to the user whose list contains the affected path. Granting, changing or revoking delegation
also sends `updated` to the source owner. Domain-owned books, including `domain-members`, are excluded.

Unsubscribing removes the sharee's copy while retaining delegation rights. Later rights changes or revocation
send no further notifications for that copy's old URI.

These messages contain paths only. Contact changes use the separate [sync token push](#address-book-contact-change-push),
which requires registering the address book URI.

#### Booking link push

Whenever one of the booking links owned by the connected user is created, updated, deleted, or has its public id
reset, the server pushes a payload-less notification:

```json
{
  "bookingLinkStateChanged": true
}
```

Upon reception, the client re-fetches `GET /api/booking-links`. No delta is carried, so a dropped message is
recovered by the next one, and no ordering has to be maintained. This subscription requires no `register` request:
it relies on the same default subscription as `calendarList`.

Notes:
- Notifications are also emitted when an administrator mutates the booking links of the user through webadmin.
- A burst of mutations produces one notification each: clients are expected to debounce before re-fetching.
- Notifications may be spurious, for instance when deleting an already deleted booking link.
- Booking an appointment through `POST /api/booking-links/{id}/book` does not change the booking link itself,
  hence emits no such notification. The resulting calendar change is notified through the calendar event push.

#### Calendar Event push

Whenever a change happens on a registered calendar (new event, update, deletion, sync-token update), the side-service
pushes an event message to the client.
```json
{
  "/calendars/userA/12345": {
    "syncToken": "http://sabre.io/ns/sync/5678"
  }
}
```

#### Calendar import event (ICS)

When a calendar import is triggered, the server notifies subscribed clients of the import result.
```json
{
  "/calendars/userA/12345": {
    "imports": {
      "import-123": {
        "status": "completed",
        "succeedCount": 10,
        "failedCount": 2
      }
    }
  }
}
```

#### Address Book import event (vCard)

When an address book import is triggered, the server notifies subscribed clients of the import result.

```json
{
  "/addressbooks/userA/collected": {
    "imports": {
      "import-456": {
        "status": "completed",
        "succeedCount": 5,
        "failedCount": 0
      }
    }
  }
}
```

#### Address Book contact change push

Whenever a contact is created, updated, or deleted in a registered address book,
the side-service pushes its current sync token.

```json
{
  "/addressbooks/userA/collected": {
    "syncToken": "2"
  }
}
```

#### Display Notification response
Response when enabling or disabling display notifications:
```json
{
  "displayNotificationEnabled": true
}
```
or
```json
{
  "displayNotificationEnabled": false
}
```

#### Display Alarm push
When an alarm with `ACTION=DISPLAY` triggers for an event, the server pushes an alarm notification to all WebSocket clients that have enabled display notifications for that user.

```json
{
  "alarms": [
    {
      "eventSummary": "Team Meeting",
      "eventURL": "/calendars/baseId/calendarId/event-uid.ics",
      "eventStartTime": "2025-01-15T10:00:00Z"
    }
  ]
}
```

| Field | Description |
|-------|-------------|
| eventSummary | The SUMMARY property of the calendar event |
| eventURL | The path to the event ICS file |
| eventStartTime | The start time of the event in ISO 8601 format |

## Notes

- A WebSocket client may subscribe to multiple calendars and address books simultaneously.
