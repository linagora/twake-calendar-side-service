/********************************************************************
 *  As a subpart of Twake Mail, this file is edited by Linagora.    *
 *                                                                  *
 *  https://twake-mail.com/                                         *
 *  https://linagora.com                                            *
 *                                                                  *
 *  This file is subject to The Affero Gnu Public License           *
 *  version 3.                                                      *
 *                                                                  *
 *  https://www.gnu.org/licenses/agpl-3.0.en.html                   *
 *                                                                  *
 *  This program is distributed in the hope that it will be         *
 *  useful, but WITHOUT ANY WARRANTY; without even the implied      *
 *  warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR         *
 *  PURPOSE. See the GNU Affero General Public License for          *
 *  more details.                                                   *
 ********************************************************************/

package com.linagora.calendar.amqp;

import java.io.IOException;
import java.lang.ref.Reference;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Splitter;
import com.google.common.collect.Streams;
import com.linagora.calendar.amqp.EventProperty.AttendeeProperty;
import com.linagora.calendar.amqp.EventProperty.DateProperty;
import com.linagora.calendar.amqp.EventProperty.DtStampProperty;
import com.linagora.calendar.amqp.EventProperty.EventUidProperty;
import com.linagora.calendar.amqp.EventProperty.OrganizerProperty;
import com.linagora.calendar.amqp.EventProperty.SequenceProperty;
import com.linagora.calendar.storage.CalendarURL;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.event.EventFields;
import com.linagora.calendar.storage.event.EventParseUtils;
import com.linagora.calendar.storage.eventsearch.CalendarEvents;

public class EventFieldConverter {
    private static final Logger LOGGER = LoggerFactory.getLogger(EventFieldConverter.class);
    private static final Set<String> MULTI_VALUED_PROPERTIES = Set.of(EventProperty.ATTENDEE_PROPERTY);
    private static final Set<String> SINGLE_VALUED_PROPERTIES = Set.of(EventProperty.UID_PROPERTY, EventProperty.DTSTART_PROPERTY,
        EventProperty.DTEND_PROPERTY, EventProperty.DTSTAMP_PROPERTY, EventProperty.CLASS_PROPERTY, EventProperty.SUMMARY_PROPERTY,
        EventProperty.DESCRIPTION_PROPERTY, EventProperty.LOCATION_PROPERTY, EventProperty.ORGANIZER_PROPERTY,
        EventProperty.SEQUENCE_PROPERTY, EventProperty.RECURRENCE_ID_PROPERTY);

    public static CalendarEvents from(CalendarEventMessage eventMessage) {
        List<String> paths = splitEventPath(eventMessage.eventPath);
        CalendarURL calendarURL = extractCalendarURL(paths, eventMessage.eventPath);
        String resourceName = paths.get(3);

        JCalTimeZones timeZones = JCalTimeZones.of(eventMessage.calendarEvent);
        return CalendarEvents.of(extractVEventProperties(eventMessage.calendarEvent).stream()
            .map(listEventProperties -> from(listEventProperties, timeZones)
                .calendarURL(calendarURL)
                .resourceName(resourceName)
                .build())
            .collect(Collectors.toSet()));
    }

    public static CalendarURL extractCalendarURL(String eventPath) {
        return extractCalendarURL(splitEventPath(eventPath), eventPath);
    }

    private static List<String> splitEventPath(String eventPath) {
        List<String> paths = Splitter.on('/')
            .omitEmptyStrings()
            .splitToList(eventPath);

        if (paths.size() != 4 || !"calendars".equals(paths.get(0))) {
            throw new CalendarEventDeserializeException("Invalid event path: " + eventPath);
        }
        return paths;
    }

    private static CalendarURL extractCalendarURL(List<String> paths, String eventPath) {
        return new CalendarURL(new OpenPaaSId(paths.get(1)), new OpenPaaSId(paths.get(2)));
    }

    /**
     * Reads the TZIDs of the dates as if no VTIMEZONE defined them: prefer {@link #from(List, JCalTimeZones)}.
     */
    public static EventFields.Builder from(List<EventProperty> eventProperties) {
        return from(eventProperties, JCalTimeZones.none());
    }

    /**
     * @param timeZones the zones of the calendar holding the event, which must stay reachable while their zones are in use
     */
    public static EventFields.Builder from(List<EventProperty> eventProperties, JCalTimeZones timeZones) {
        EventFields.Builder builder = EventFields.builder();
        Set<String> readProperties = new HashSet<>();

        for (EventProperty property : eventProperties) {
            if (!MULTI_VALUED_PROPERTIES.contains(property.name) && !readProperties.add(property.name)) {
                // The reindexing reads the first of a repeated property (VEvent#getProperty), as RFC 5545 allows one
                continue;
            }
            switch (property.name) {
                case EventProperty.UID_PROPERTY -> builder.uid(((EventUidProperty) property).getEventUid());
                case EventProperty.DTSTART_PROPERTY -> {
                    DateProperty dateProperty = (DateProperty) property;
                    if (Strings.CS.equals("date", dateProperty.valueType)) {
                        builder.allDay(true);
                    }
                    builder.start(dateProperty.getDate(timeZones).toInstant());
                }
                case EventProperty.DTEND_PROPERTY -> builder.end(((DateProperty) property).getDate(timeZones).toInstant());
                case EventProperty.DTSTAMP_PROPERTY -> builder.dtStamp(((DtStampProperty) property).getDtStamp());
                case EventProperty.CLASS_PROPERTY -> builder.clazz(property.value);
                case EventProperty.SUMMARY_PROPERTY -> builder.summary(property.value);
                case EventProperty.DESCRIPTION_PROPERTY -> builder.description(Optional.ofNullable(property.value)
                    .flatMap(EventParseUtils::descriptionWithoutFooter)
                    .orElse(null));
                case EventProperty.LOCATION_PROPERTY -> builder.location(property.value);
                case EventProperty.ORGANIZER_PROPERTY -> {
                    OrganizerProperty organizerProperty = (OrganizerProperty) property;
                    builder.organizer(new EventFields.Person(organizerProperty.getCn(), organizerProperty.getMailAddress()));
                }
                case EventProperty.ATTENDEE_PROPERTY -> {
                    AttendeeProperty attendeeProperty = (AttendeeProperty) property;
                    EventFields.Person person = new EventFields.Person(attendeeProperty.getCn(), attendeeProperty.getMailAddress());
                    if (Strings.CI.equals("RESOURCE", attendeeProperty.getCutype())) {
                        builder.addResource(person);
                    } else {
                        builder.addAttendee(person);
                    }
                }
                case EventProperty.RECURRENCE_ID_PROPERTY -> builder.recurrenceId(icsRecurrenceId(property, timeZones).orElse(null));
                case EventProperty.SEQUENCE_PROPERTY -> builder.sequence(((SequenceProperty) property).getSequence());
                default -> {
                }
            }
        }
        calculateEndTimeFromDuration(eventProperties, timeZones).ifPresent(builder::end);
        isRecurrentMaster(eventProperties).ifPresent(builder::isRecurrentMaster);
        firstNonBlankValue(eventProperties, EventProperty.VIDEOCONFERENCE).ifPresent(builder::videoconferenceUrl);
        firstNonBlankValue(eventProperties, EventProperty.BOOKING_LINK).ifPresent(builder::bookingLinkId);
        // The zones of timeZones lose their rules once it is collected: no ZoneId leaves this method, only instants
        Reference.reachabilityFence(timeZones);
        return builder;
    }

    /**
     * The RECURRENCE-ID as the reindexing reads it ({@link EventParseUtils#getRecurrenceId}): the value ical4j writes,
     * in the basic format of RFC 5545 ({@code 20250319}, {@code 20250319T100000Z}), not the extended one of jCal. A local
     * date-time is the one of its zone: one in a DST gap moves past it, as ical4j moves it. It is part of the document
     * id, so that both paths write the same document. Empty when unreadable, as for the reindexing.
     */
    private static Optional<String> icsRecurrenceId(EventProperty property, JCalTimeZones timeZones) {
        try {
            DateProperty recurrenceId = new DateProperty(property);
            return Optional.of(switch (recurrenceId.getTemporal()) {
                case LocalDate date -> date.format(EventParseUtils.DATE_FORMATTER);
                case LocalDateTime ignored -> recurrenceId.getDate(timeZones).toLocalDateTime().format(EventParseUtils.DATE_TIME_FORMATTER);
                default -> recurrenceId.getDate(timeZones).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime().format(EventParseUtils.DATE_TIME_FORMATTER) + "Z";
            });
        } catch (RuntimeException e) {
            LOGGER.info("Ignoring unparsable RECURRENCE-ID: {}", e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Same as {@link com.linagora.calendar.storage.event.EventParseUtils#isRecurrentMaster}, which the reindexing uses:
     * a RECURRENCE-ID makes an override whatever the order of the properties, even next to an RRULE.
     */
    private static Optional<Boolean> isRecurrentMaster(List<EventProperty> eventProperties) {
        if (findPropertyByName(eventProperties, EventProperty.RECURRENCE_ID_PROPERTY).isPresent()) {
            return Optional.of(false);
        }
        if (findPropertyByName(eventProperties, EventProperty.RRULE_PROPERTY).isPresent()) {
            return Optional.of(true);
        }
        return Optional.empty();
    }

    public static List<List<EventProperty>> extractVEventProperties(JsonNode calendarEvent) {
        return extractVEventProperties(calendarEvent, List.of());
    }

    public static List<List<EventProperty>> extractVEventProperties(JsonNode calendarEvent, String... propertyNames) {
        return extractVEventProperties(calendarEvent, List.of(propertyNames));
    }

    private static List<List<EventProperty>> extractVEventProperties(JsonNode calendarEvent, List<String> propertyNames) {
        if (!calendarEvent.isArray() || calendarEvent.size() < 3 || !"vcalendar".equalsIgnoreCase(calendarEvent.get(0).asText())) {
            throw new CalendarEventDeserializeException("Not a valid vcalendar array structure" + calendarEvent.toPrettyString());
        }

        ArrayNode components = (ArrayNode) calendarEvent.get(2);

        return Streams.stream(components)
            .filter(component -> component.isArray() && component.size() >= 2
                && "vevent".equalsIgnoreCase(component.get(0).asText()))
            .map(component -> {
                ArrayNode veventProps = (ArrayNode) component.get(1);
                Set<String> readSingleValuedProperties = new HashSet<>();
                return Streams.stream(veventProps)
                    .filter(node -> shouldExtractEventProperty(node, propertyNames))
                    .filter(node -> isFirstOccurrence(node, readSingleValuedProperties))
                    .map(EventFieldConverter::deserializeEventProperty)
                    .flatMap(Optional::stream)
                    .collect(Collectors.toList());
            })
            .collect(Collectors.toList());
    }

    /**
     * The reindexing reads the first of a repeated property ({@code VEvent#getProperty}): a later one is neither read
     * nor deserialized, so that being invalid does not fail the event. An ORGANIZER ical4j cannot read is not the first:
     * the reindexing parses the ICS leaving it out.
     */
    private static boolean isFirstOccurrence(JsonNode node, Set<String> readSingleValuedProperties) {
        if (!node.isArray() || node.isEmpty() || !node.get(0).isTextual()) {
            return true;
        }
        String name = node.get(0).asText();
        if (!SINGLE_VALUED_PROPERTIES.contains(name)) {
            return true;
        }
        if (EventProperty.ORGANIZER_PROPERTY.equals(name) && !EventProperty.isReadByIcal4j(node.path(3).asText())) {
            return true;
        }
        return readSingleValuedProperties.add(name);
    }

    private static boolean shouldExtractEventProperty(JsonNode node, List<String> propertyNames) {
        return propertyNames.isEmpty()
            || propertyNames.stream()
            .anyMatch(propertyName -> isEventProperty(node, propertyName));
    }

    private static Optional<EventProperty> deserializeEventProperty(JsonNode node) {
        try {
            return Optional.of(EventPropertyDeserializer.fromNode(node));
        } catch (RuntimeException e) {
            if (isEventProperty(node, EventProperty.ORGANIZER_PROPERTY)) {
                LOGGER.warn("Skipping invalid organizer event property: {}", node, e);
                return Optional.empty();
            }
            if (isEventProperty(node, EventProperty.ATTENDEE_PROPERTY)) {
                LOGGER.warn("Skipping invalid attendee event property: {}", node, e);
                return Optional.empty();
            }
            if (isEventProperty(node, EventProperty.DURATION_PROPERTY)) {
                LOGGER.warn("Skipping invalid duration event property: {}", node, e);
                return Optional.empty();
            }
            throw new CalendarEventDeserializeException("Cannot deserialize EventProperty" + node.toPrettyString(), e);
        }
    }

    private static boolean isEventProperty(JsonNode node, String propertyName) {
        return node.isArray()
            && !node.isEmpty()
            && node.get(0).isTextual()
            && propertyName.equalsIgnoreCase(node.get(0).asText());
    }

    public static class EventPropertyDeserializer extends JsonDeserializer<EventProperty> {

        private static final Map<String, Function<EventProperty, EventProperty>> PROPERTY_HANDLERS = Map.of(
            EventProperty.UID_PROPERTY, EventUidProperty::new,
            EventProperty.ATTENDEE_PROPERTY, AttendeeProperty::new,
            EventProperty.ORGANIZER_PROPERTY, OrganizerProperty::new,
            EventProperty.DTSTART_PROPERTY, DateProperty::new,
            EventProperty.DTEND_PROPERTY, DateProperty::new,
            EventProperty.DTSTAMP_PROPERTY, DtStampProperty::new,
            EventProperty.DURATION_PROPERTY, EventProperty.DurationProperty::new,
            EventProperty.SEQUENCE_PROPERTY, EventProperty.SequenceProperty::new);

        private static void validateNode(JsonNode node) {
            if (!node.isArray()) {
                throw new CalendarEventDeserializeException("Expected an array for EventProperty but got " + node.getNodeType() + ": " + node.toPrettyString());
            }
        }

        /**
         * ical4j trims the text of every property of an ICS (as {@link String#trim()}) before unescaping it, so the
         * reindexing reads {@code SUMMARY:Weekly } as {@code Weekly}. The jCal value is already unescaped: a line
         * break in it comes from an escaped {@code \n}, which ical4j keeps, and is thus kept too.
         */
        @VisibleForTesting
        static String trimAsIcal4j(String value) {
            int start = 0;
            int end = value.length();
            while (start < end && isTrimmedByIcal4j(value.charAt(start))) {
                start++;
            }
            while (end > start && isTrimmedByIcal4j(value.charAt(end - 1))) {
                end--;
            }
            return value.substring(start, end);
        }

        private static boolean isTrimmedByIcal4j(char c) {
            return c <= ' ' && c != '\n';
        }

        @Override
        public EventProperty deserialize(JsonParser p, DeserializationContext ctxt) throws IOException {
            return fromNode(p.getCodec().readTree(p));
        }

        /**
         * Reads the property from the jCal node itself: binding it through Jackson would copy the whole node first.
         * The attributes node is shared with the given tree, which {@link EventProperty} only reads.
         */
        public static EventProperty fromNode(JsonNode node) {
            validateNode(node);

            String name = node.get(0).asText();
            JsonNode param = node.get(1);
            String valueType = node.get(2).asText();
            String value = Optional.ofNullable(node.get(3)).map(JsonNode::asText).map(EventPropertyDeserializer::trimAsIcal4j).orElse(null);

            EventProperty eventProperty = new EventProperty(name, param, valueType, value);

            return PROPERTY_HANDLERS.getOrDefault(name, ep -> ep).apply(eventProperty);
        }
    }

    /**
     * As {@link EventParseUtils#getEndTime}, which the reindexing uses: DURATION only tells the end of an event without
     * DTEND. RFC 5545 forbids both in one VEVENT, but the CalDAV server stores such an event.
     */
    private static Optional<Instant> calculateEndTimeFromDuration(List<EventProperty> eventProperties, JCalTimeZones timeZones) {
        if (findPropertyByName(eventProperties, EventProperty.DTEND_PROPERTY).isPresent()) {
            return Optional.empty();
        }
        return findPropertyByName(eventProperties, EventProperty.DTSTART_PROPERTY)
            .flatMap(dtStartProperty -> findPropertyByName(eventProperties, EventProperty.DURATION_PROPERTY)
                .flatMap(durationProperty -> endTime((DateProperty) dtStartProperty, (EventProperty.DurationProperty) durationProperty, timeZones)));
    }

    /**
     * The duration is added in the zone of DTSTART, as the reindexing does: a day or a week is nominal (RFC 5545
     * section 3.3.6), and lasts 23 or 25 hours across a DST change.
     *
     * <p>An end out of the Instant range tells nothing useful: the event stays searchable without it.
     */
    private static Optional<Instant> endTime(DateProperty start, EventProperty.DurationProperty duration, JCalTimeZones timeZones) {
        try {
            return Optional.of(start.getDate(timeZones).plus(duration.getDuration()).toInstant());
        } catch (DateTimeException | ArithmeticException e) {
            LOGGER.warn("Ignoring the end of an event whose duration is out of range: {}", duration.value, e);
            return Optional.empty();
        }
    }

    /**
     * Same as {@link com.linagora.calendar.storage.event.EventParseUtils#getPropertyValueIgnoreCase}, which the
     * reindexing uses: a blank value is no value.
     */
    private static Optional<String> firstNonBlankValue(List<EventProperty> eventProperties, String name) {
        return eventProperties.stream()
            .filter(property -> name.equals(property.name))
            .map(property -> property.value)
            .filter(StringUtils::isNotBlank)
            .findFirst();
    }

    private static Optional<EventProperty> findPropertyByName(List<EventProperty> properties, String name) {
        return properties.stream()
            .filter(prop -> name.equals(prop.name))
            .findFirst();
    }
}
