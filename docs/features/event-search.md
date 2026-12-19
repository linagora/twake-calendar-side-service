# Event search

Search events across multiple calendars accessible to the authenticated user.

```http
POST /calendar/api/events/search?limit=30&offset=0
Content-Type: application/json

{
  "query": "meeting",
  "calendars": [
    { "userId": "owner-id", "calendarId": "owner-id" },
    { "userId": "owner-id", "calendarId": "other-calendar-id" }
  ]
}
```

`calendars` holds the calendars to search. Missing, null or empty values return an empty result. A repeated calendar
counts once. At most 256 distinct ones by default, beyond which the request is refused with a `400`
(`calendar.search.max.calendars` in the [configuration](../configuration/configuration.md)). Calendars the
authenticated user cannot read, or that do not exist, are ignored.
