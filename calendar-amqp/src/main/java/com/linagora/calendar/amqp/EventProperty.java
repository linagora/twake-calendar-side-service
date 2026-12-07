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

import static java.time.ZoneOffset.UTC;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.chrono.IsoChronology;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.time.temporal.Temporal;
import java.time.temporal.TemporalAmount;
import java.util.Optional;
import java.util.function.Function;

import org.apache.commons.lang3.Strings;
import org.apache.james.core.MailAddress;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.google.common.base.Preconditions;
import com.linagora.calendar.storage.event.EventParseUtils;
import com.linagora.calendar.storage.eventsearch.EventUid;

import net.fortuna.ical4j.model.property.Duration;
import net.fortuna.ical4j.model.property.Organizer;

public class EventProperty {
    private static final Logger LOGGER = LoggerFactory.getLogger(EventProperty.class);

    public static final String UID_PROPERTY = "uid";
    public static final String DTSTART_PROPERTY = "dtstart";
    public static final String DTEND_PROPERTY = "dtend";
    public static final String DTSTAMP_PROPERTY = "dtstamp";
    public static final String CLASS_PROPERTY = "class";
    public static final String SUMMARY_PROPERTY = "summary";
    public static final String DESCRIPTION_PROPERTY = "description";
    public static final String LOCATION_PROPERTY = "location";
    public static final String ORGANIZER_PROPERTY = "organizer";
    public static final String SEQUENCE_PROPERTY = "sequence";
    public static final String ATTENDEE_PROPERTY = "attendee";
    public static final String RECURRENCE_ID_PROPERTY = "recurrence-id";
    public static final String RRULE_PROPERTY = "rrule";
    public static final String DURATION_PROPERTY = "duration";
    public static final String VIDEOCONFERENCE = "x-openpaas-videoconference";
    public static final String BOOKING_LINK = "x-openpaas-booking-link";

    protected final String name;
    protected final JsonNode attributes;
    protected final String valueType;
    protected final String value;

    public EventProperty(String name, JsonNode attributes, String valueType, String value) {
        this.name = name;
        this.attributes = attributes;
        this.valueType = valueType;
        this.value = value;
    }

    public static class AttendeeProperty extends EventProperty {
        private final String cn;
        private final MailAddress mailAddress;
        private final String cutype;

        public AttendeeProperty(EventProperty base) {
            super(base.name, base.attributes, base.valueType, base.value);
            assertCalAddress(base.valueType);
            this.mailAddress = calAddressToMailAddress.apply(base.value);
            this.cn = extractCN.apply(base.attributes);
            this.cutype = Optional.ofNullable(base.attributes.get("cutype"))
                .map(JsonNode::asText).orElse(null);
        }

        public String getCn() {
            return cn;
        }

        public MailAddress getMailAddress() {
            return mailAddress;
        }

        public String getCutype() {
            return cutype;
        }
    }

    public static class OrganizerProperty extends EventProperty {
        private final String cn;
        private final MailAddress mailAddress;

        public OrganizerProperty(EventProperty base) {
            super(base.name, base.attributes, base.valueType, base.value);
            assertCalAddress(base.valueType);
            this.mailAddress = calAddressToMailAddress.apply(base.value);
            this.cn = extractCN.apply(base.attributes);
        }

        public String getCn() {
            return cn;
        }

        public MailAddress getMailAddress() {
            return mailAddress;
        }
    }

    public static class DtStampProperty extends EventProperty {
        private static final DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyy'-'MM'-'dd'T'HH':'mm[':'ss[X]]")
            .withZone(UTC);

        private final Instant dtStamp;

        public DtStampProperty(EventProperty base) {
            super(base.name, base.attributes, base.valueType, base.value);
            if (!Strings.CS.equals(base.valueType, "date-time")) {
                throw new CalendarEventDeserializeException("Invalid value type for date property, expected 'date-time' but got " + base.valueType);
            }
            this.dtStamp = formatter.parse(base.value, Instant::from);
        }

        public Instant getDtStamp() {
            return dtStamp;
        }
    }

    public static class DateProperty extends EventProperty {
        /**
         * A jCal date-time with or without an offset: parsing it once avoids throwing, for every zoned date-time,
         * the exception of an offset parse before falling back to a local one. An offset wins over the tzid.
         */
        private static final DateTimeFormatter DATE_TIME_OPTIONAL_OFFSET = new DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .append(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
            .optionalStart()
            .appendOffsetId()
            .optionalEnd()
            .toFormatter()
            .withResolverStyle(ResolverStyle.STRICT)
            .withChronology(IsoChronology.INSTANCE);

        /**
         * A {@link LocalDate}, an {@link OffsetDateTime}, or a {@link LocalDateTime} read in the zone of the tzid.
         */
        private final Temporal date;

        public DateProperty(EventProperty base) {
            super(base.name, base.attributes, base.valueType, base.value);
            date = parseDate();
        }

        private Temporal parseDate() {
            return switch (valueType) {
                case "date" -> LocalDate.from(DateTimeFormatter.ISO_LOCAL_DATE.parse(value));
                case "date-time" -> switch (DATE_TIME_OPTIONAL_OFFSET.parseBest(value, OffsetDateTime::from, LocalDateTime::from)) {
                    case OffsetDateTime offsetDateTime -> offsetDateTime;
                    case LocalDateTime localDateTime -> localDateTime;
                    default -> throw new CalendarEventDeserializeException("Invalid date-time: " + value);
                };
                default -> throw new CalendarEventDeserializeException("Invalid date format: " + valueType);
            };
        }

        /**
         * The {@link LocalDate}, {@link OffsetDateTime} or {@link LocalDateTime} written.
         */
        public Temporal getTemporal() {
            return date;
        }

        public Optional<String> getTzid() {
            return Optional.ofNullable(attributes.get("tzid"))
                .map(JsonNode::asText);
        }

        /**
         * The date as the reindexing reads it from the ICS: a date at the start of its day in UTC, a date-time with an
         * offset at that offset, a local date-time in the zone of its tzid, UTC without tzid.
         */
        public ZonedDateTime getDate(JCalTimeZones timeZones) {
            return switch (date) {
                case LocalDate localDate -> localDate.atStartOfDay(UTC);
                case OffsetDateTime offsetDateTime -> offsetDateTime.toZonedDateTime();
                case LocalDateTime localDateTime -> ZonedDateTime.of(localDateTime, getTzid().map(timeZones::zoneOf).orElse(UTC));
                default -> throw new IllegalStateException("Unexpected date " + date);
            };
        }
    }

    public static class DurationProperty extends EventProperty {
        private final TemporalAmount duration;

        public DurationProperty(EventProperty base) {
            super(base.name, base.attributes, base.valueType, base.value);
            duration = parseDuration();
        }

        private TemporalAmount parseDuration() {
            return new Duration(value).getDuration();
        }

        public TemporalAmount getDuration() {
            return duration;
        }
    }

    public static class EventUidProperty extends EventProperty {
        private final EventUid eventUid;

        public EventUidProperty(EventProperty base) {
            super(base.name, base.attributes, base.valueType, base.value);
            Preconditions.checkArgument(Strings.CS.equals(EventProperty.UID_PROPERTY, base.name));
            this.eventUid = new EventUid(base.value);
        }

        public EventUid getEventUid() {
            return eventUid;
        }
    }

    public static class SequenceProperty extends EventProperty {
        private static final String INTEGER = "integer";

        private final Integer sequence;

        public SequenceProperty(EventProperty base) {
            super(base.name, base.attributes, base.valueType, base.value);
            if (!INTEGER.equalsIgnoreCase(base.valueType)) {
                throw new CalendarEventDeserializeException("Invalid value type for sequence property, expected 'integer' but got " + base.valueType);
            }

            this.sequence = Optional.ofNullable(base.value)
                .map(rawValue -> {
                    try {
                        return Integer.valueOf(rawValue);
                    } catch (NumberFormatException e) {
                        LOGGER.warn("Invalid SEQUENCE value '{}', treating as null", rawValue);
                        return null;
                    }
                })
                .orElse(null);
        }

        public Integer getSequence() {
            return sequence;
        }
    }

    static void assertCalAddress(String valueType) {
        Preconditions.checkArgument("cal-address".equals(valueType),
            "Invalid value type for cal-address property, expected 'cal-address' but got '%s'", valueType);
    }

    /**
     * The address the indexing reads from the jCal value of an ORGANIZER or ATTENDEE, if any.
     */
    public static Optional<MailAddress> mailAddressOf(String calAddress) {
        try {
            return Optional.of(calAddressToMailAddress.apply(EventFieldConverter.EventPropertyDeserializer.trimAsIcal4j(calAddress)));
        } catch (CalendarEventDeserializeException e) {
            return Optional.empty();
        }
    }

    /**
     * Whether ical4j reads the cal-address, rather than leaving the property out of the parsed ICS.
     */
    static boolean isReadByIcal4j(String calAddress) {
        try {
            new Organizer(calAddress);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    static final Function<String, MailAddress> calAddressToMailAddress = (String calAddress) -> {
        try {
            // As the reindexing reads it: ical4j makes the text a URI, encoding what a URI cannot hold
            return EventParseUtils.getEmail(new Organizer(calAddress).getValue());
        } catch (Exception e) {
            throw new CalendarEventDeserializeException("Unable to parse mail address from calendar address: " + calAddress, e);
        }
    };

    static final Function<JsonNode, String> extractCN = (JsonNode attributes) -> {
        if (attributes.has("cn")) {
            return attributes.get("cn").asText();
        }
        return null;
    };

}
