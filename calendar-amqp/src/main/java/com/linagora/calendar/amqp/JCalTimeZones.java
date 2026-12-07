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

import java.time.DateTimeException;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.Streams;
import com.linagora.calendar.api.CalendarUtil;

import net.fortuna.ical4j.model.Calendar;
import net.fortuna.ical4j.model.Component;
import net.fortuna.ical4j.model.Property;
import net.fortuna.ical4j.model.TimeZone;
import net.fortuna.ical4j.model.TimeZoneRegistry;
import net.fortuna.ical4j.model.component.VEvent;
import net.fortuna.ical4j.model.property.DateProperty;

/**
 * Resolves the TZID of a jCal date to the zone the reindexing gives it, when ical4j parses the ICS of the same
 * calendar ({@link CalendarUtil#parseIcs}, then {@link com.linagora.calendar.storage.event.EventParseUtils#parseTime}):
 * <ul>
 *     <li>a TZID defined by a VTIMEZONE of the calendar, unless globally known, resolves to that definition;</li>
 *     <li>otherwise to the zone ical4j knows by that id, IANA or Windows name;</li>
 *     <li>otherwise to the {@link java.util.TimeZone} of that id, GMT for an unknown id.</li>
 * </ul>
 *
 * <p>ical4j only reads a VTIMEZONE from an ICS: when a date refers to a TZID that is not globally known, the
 * VTIMEZONEs of the jCal are written back as ICS, in their order, followed by one VEVENT per such TZID whose DTSTART
 * refers to it, and the zone is the one ical4j gives that DTSTART: duplicated or skipped definitions are handled as the
 * reindexing handles them. A VTIMEZONE that cannot be written faithfully is left out, its TZID then resolving as an
 * unknown one.
 *
 * <p>The zone of such a TZID is an id ical4j allocates, whose rules it serves only while the registry of the parsed ICS
 * is reachable: the instance keeps that calendar, so its zones stay usable as long as the instance is.
 */
public class JCalTimeZones {
    private static final Logger LOGGER = LoggerFactory.getLogger(JCalTimeZones.class);
    private static final String VTIMEZONE = "vtimezone";
    private static final List<String> OBSERVANCES = List.of("standard", "daylight");
    private static final Pattern DATE_TIME = Pattern.compile("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z?");
    private static final Pattern DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");
    private static final Pattern UTC_OFFSET = Pattern.compile("[+-]\\d{2}:\\d{2}(:\\d{2})?");
    private static final Pattern RECUR_PART_NAME = Pattern.compile("[a-zA-Z]+");
    private static final Pattern RECUR_PART_VALUE = Pattern.compile("[a-zA-Z0-9+-]+");
    private static final String CRLF = "\r\n";
    private static final String PROBED_DATE_TIME = "20000101T000000";

    /**
     * For dates read without their calendar: each TZID resolves as if no VTIMEZONE defined it.
     */
    public static JCalTimeZones none() {
        return new JCalTimeZones(List.of());
    }

    public static JCalTimeZones of(JsonNode vcalendar) {
        JsonNode components = vcalendar.path(2);
        if (!components.isArray()) {
            return none();
        }
        // In the order of the calendar, duplicates included: the reindexing registers them in that order, each one
        // spending the budget of CustomizedTimeZoneRegistry, and the first definition of a TZID winning over a later one
        List<Map.Entry<String, JsonNode>> vtimezones = Streams.stream(components)
            .filter(component -> VTIMEZONE.equalsIgnoreCase(component.path(0).asText()))
            .flatMap(component -> tzid(component).stream().map(tzid -> Map.entry(tzid, component)))
            .toList();
        return new JCalTimeZones(vtimezones);
    }

    private final List<Map.Entry<String, JsonNode>> vtimezones;
    private final Set<String> definedTzids;
    private final Map<String, ZoneId> resolved = new HashMap<>();
    private Map<String, ZoneId> definedZones;
    // Holds the registry serving the rules of the zones in definedZones: see the class javadoc
    private Calendar zoneDefinitions;

    private JCalTimeZones(List<Map.Entry<String, JsonNode>> vtimezones) {
        this.vtimezones = vtimezones;
        this.definedTzids = vtimezones.stream().map(Map.Entry::getKey).collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Not thread safe: an instance serves the reading of one calendar.
     */
    public ZoneId zoneOf(String tzid) {
        return resolved.computeIfAbsent(tzid, this::resolve);
    }

    private ZoneId resolve(String tzid) {
        Optional<ZoneId> globalZone = globalZone(tzid);
        if (globalZone.isPresent()) {
            return globalZone.get();
        }
        if (definedTzids.contains(tzid)) {
            Optional<ZoneId> definedZone = Optional.ofNullable(definedZones().get(tzid));
            if (definedZone.isPresent()) {
                return definedZone.get();
            }
        }
        // Unknown, or a VTIMEZONE the reindexing skips too: the date is then read as IcsDateParser reads it
        return TimeZone.getTimeZone(tzid).toZoneId();
    }

    private static Optional<ZoneId> globalZone(String tzid) {
        try {
            return Optional.of(TimeZoneRegistry.getGlobalZoneId(tzid));
        } catch (DateTimeException e) {
            return Optional.empty();
        }
    }

    private Map<String, ZoneId> definedZones() {
        if (definedZones == null) {
            definedZones = parseDefinedZones();
        }
        return definedZones;
    }

    /**
     * The zone ical4j gives a DTSTART of each TZID the VTIMEZONEs define and ical4j does not know globally.
     */
    private Map<String, ZoneId> parseDefinedZones() {
        StringBuilder ics = new StringBuilder("BEGIN:VCALENDAR" + CRLF + "VERSION:2.0" + CRLF + "PRODID:-//Linagora//jCal time zones//EN" + CRLF);
        Set<String> writtenTzids = new HashSet<>();
        vtimezones.forEach(vtimezone -> writeVTimeZone(vtimezone.getKey(), vtimezone.getValue())
            .ifPresent(written -> {
                ics.append(written);
                writtenTzids.add(vtimezone.getKey());
            }));
        // Only those written: the TZID of a VTIMEZONE left out may not be writable, and would fail the whole parse
        List<String> probedTzids = writtenTzids.stream()
            .filter(tzid -> globalZone(tzid).isEmpty())
            .toList();
        for (int i = 0; i < probedTzids.size(); i++) {
            ics.append("BEGIN:VEVENT").append(CRLF)
                .append("UID:").append(i).append(CRLF)
                .append("DTSTART;TZID=").append(quotedParameterValue(probedTzids.get(i))).append(':').append(PROBED_DATE_TIME).append(CRLF)
                .append("END:VEVENT").append(CRLF);
        }
        ics.append("END:VCALENDAR").append(CRLF);
        try {
            Map<String, ZoneId> zones = new HashMap<>();
            zoneDefinitions = CalendarUtil.parseIcs(ics.toString());
            for (VEvent probe : zoneDefinitions.<VEvent>getComponents(Component.VEVENT)) {
                String tzid = probedTzids.get(Integer.parseInt(probe.getUid().orElseThrow().getValue()));
                probe.getProperty(Property.DTSTART)
                    .map(dtStart -> ((DateProperty<?>) dtStart).getDate())
                    .filter(ZonedDateTime.class::isInstance)
                    .map(date -> ((ZonedDateTime) date).getZone())
                    .ifPresent(zone -> zones.put(tzid, zone));
            }
            return zones;
        } catch (RuntimeException e) {
            LOGGER.info("Ignoring the VTIMEZONEs of a jCal calendar: ical4j cannot read them", e);
            return Map.of();
        }
    }

    /**
     * Encoded as RFC 6868 asks, as Sabre writes it, and quoted.
     */
    private static String quotedParameterValue(String value) {
        return '"' + value.replace("^", "^^").replace("\n", "^n").replace("\"", "^'") + '"';
    }

    private static Optional<String> tzid(JsonNode vtimezone) {
        return Streams.stream(vtimezone.path(1))
            .filter(property -> "tzid".equalsIgnoreCase(property.path(0).asText()))
            .findFirst()
            .map(property -> property.path(3))
            .filter(JsonNode::isTextual)
            .map(JsonNode::asText)
            .map(EventFieldConverter.EventPropertyDeserializer::trimAsIcal4j);
    }

    private static Optional<String> writeVTimeZone(String tzid, JsonNode vtimezone) {
        Optional<String> escapedTzid = escapeText(tzid);
        if (escapedTzid.isEmpty()) {
            return Optional.empty();
        }
        StringBuilder ics = new StringBuilder("BEGIN:VTIMEZONE" + CRLF + "TZID:" + escapedTzid.get() + CRLF);
        for (JsonNode observance : vtimezone.path(2)) {
            String name = observance.path(0).asText().toLowerCase(Locale.US);
            if (!OBSERVANCES.contains(name)) {
                continue;
            }
            Optional<String> properties = writeObservanceProperties(observance.path(1));
            if (properties.isEmpty()) {
                return Optional.empty();
            }
            String component = name.toUpperCase(Locale.US);
            ics.append("BEGIN:").append(component).append(CRLF)
                .append(properties.get())
                .append("END:").append(component).append(CRLF);
        }
        return Optional.of(ics.append("END:VTIMEZONE").append(CRLF).toString());
    }

    private static Optional<String> writeObservanceProperties(JsonNode properties) {
        StringBuilder ics = new StringBuilder();
        for (JsonNode property : properties) {
            String name = property.path(0).asText().toLowerCase(Locale.US);
            Optional<String> value = switch (name) {
                case "dtstart" -> dateValue(property.path(3));
                case "tzoffsetfrom", "tzoffsetto" -> utcOffsetValue(property.path(3));
                case "rrule" -> recurValue(property.path(3));
                case "rdate" -> dateListValue(property);
                default -> null;
            };
            if (value == null) {
                continue;
            }
            if (value.isEmpty()) {
                return Optional.empty();
            }
            ics.append(name.toUpperCase(Locale.US)).append(':').append(value.get()).append(CRLF);
        }
        return Optional.of(ics.toString());
    }

    private static Optional<String> dateValue(JsonNode node) {
        String value = EventFieldConverter.EventPropertyDeserializer.trimAsIcal4j(node.asText());
        if (DATE_TIME.matcher(value).matches() || DATE.matcher(value).matches()) {
            return Optional.of(value.replace("-", "").replace(":", ""));
        }
        return Optional.empty();
    }

    private static Optional<String> dateListValue(JsonNode property) {
        ImmutableList.Builder<String> values = ImmutableList.builder();
        for (int i = 3; i < property.size(); i++) {
            Optional<String> value = dateValue(property.get(i));
            if (value.isEmpty()) {
                return Optional.empty();
            }
            values.add(value.get());
        }
        return Optional.of(String.join(",", values.build()));
    }

    private static Optional<String> utcOffsetValue(JsonNode node) {
        String value = EventFieldConverter.EventPropertyDeserializer.trimAsIcal4j(node.asText());
        if (UTC_OFFSET.matcher(value).matches()) {
            return Optional.of(value.replace(":", ""));
        }
        return Optional.empty();
    }

    private static Optional<String> recurValue(JsonNode node) {
        if (!node.isObject()) {
            return Optional.empty();
        }
        ImmutableList.Builder<String> parts = ImmutableList.builder();
        for (Map.Entry<String, JsonNode> part : node.properties()) {
            if (!RECUR_PART_NAME.matcher(part.getKey()).matches()) {
                return Optional.empty();
            }
            boolean until = "until".equalsIgnoreCase(part.getKey());
            List<JsonNode> values = part.getValue().isArray() ? ImmutableList.copyOf(part.getValue()) : List.of(part.getValue());
            ImmutableList.Builder<String> partValues = ImmutableList.builder();
            for (JsonNode value : values) {
                Optional<String> partValue = until ? dateValue(value) : Optional.of(value.asText())
                    .filter(text -> RECUR_PART_VALUE.matcher(text).matches());
                if (partValue.isEmpty()) {
                    return Optional.empty();
                }
                partValues.add(partValue.get());
            }
            parts.add(part.getKey().toUpperCase(Locale.US) + "=" + String.join(",", partValues.build()));
        }
        return Optional.of(String.join(";", parts.build()));
    }

    /**
     * The TZID as a TEXT value: Sabre escapes it so when it writes the ICS the reindexing reads.
     */
    private static Optional<String> escapeText(String text) {
        if (text.isEmpty() || text.chars().anyMatch(c -> (c < ' ' && c != '\t') || c == 0x7f)) {
            return Optional.empty();
        }
        return Optional.of(text.replace("\\", "\\\\")
            .replace(";", "\\;")
            .replace(",", "\\,"));
    }
}
