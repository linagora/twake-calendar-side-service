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

package com.linagora.calendar.dav.dto;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.apache.commons.lang3.Strings;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.google.common.collect.Iterators;
import com.google.common.collect.Streams;

public record VCalendarDto(JsonNode value) {
    private static final String VEVENT = "vevent";
    private static final String VALARM = "valarm";
    private static final String STATUS = "status";
    private static final String CANCELLED = "CANCELLED";
    private static final String ATTENDEE = "attendee";
    private static final String ORGANIZER = "organizer";
    private static final String RECURRENCE_ID = "recurrence-id";
    private static final String EXDATE = "exdate";
    private static final String X_PUBLICLY_CREATOR = "x-publicly-creator";
    private static final String SCHEDULE_PARAMETER_PREFIX = "schedule-";
    private static final String MAILTO = "mailto:";

    // jCal (RFC 7265): a component is [name, properties, components], a property is [name, parameters, type, value...]
    private static final int COMPONENT_PROPERTIES = 1;
    private static final int COMPONENT_COMPONENTS = 2;
    private static final int PROPERTY_PARAMETERS = 1;
    private static final int PROPERTY_VALUE = 3;

    public static VCalendarDto from(CalendarReportJsonResponse reportResponse) {
        return from(reportResponse.firstDavItemNode());
    }

    public static VCalendarDto from(JsonNode davItem) {
        JsonNode data = davItem.path("data");
        if (data.isMissingNode() || !data.isArray()) {
            throw new IllegalStateException("Missing or invalid 'data' field in 'dav:item'");
        }

        return new VCalendarDto(data);
    }

    public boolean isCancelled() {
        return hasCancelledStatus(value(), false);
    }

    /**
     * What a participant would have received by mail: the calendar without the VEVENTs they are not part of, such as an occurrence
     * they are not invited to, nor the results of the deliveries to the other attendees, nor the alarms of the owner. The occurrences left out are
     * excluded from the series.
     *
     * @return empty when the participant is part of no VEVENT
     */
    public Optional<VCalendarDto> visibleTo(String mailAddress) {
        ArrayNode calendar = value.deepCopy();
        if (!(calendar.path(COMPONENT_COMPONENTS) instanceof ArrayNode components)) {
            return Optional.empty();
        }

        List<JsonNode> excludedOccurrences = children(components)
            .filter(component -> isNamed(component, VEVENT) && !isParticipant(component, mailAddress))
            .flatMap(vEvent -> properties(vEvent, RECURRENCE_ID))
            .toList();
        Iterators.removeIf(components.elements(), component -> isNamed(component, VEVENT) && !isParticipant(component, mailAddress));

        List<JsonNode> vEvents = children(components).filter(component -> isNamed(component, VEVENT)).toList();
        vEvents.forEach(VCalendarDto::removeOwnerData);
        vEvents.stream()
            .filter(vEvent -> properties(vEvent, RECURRENCE_ID).findAny().isEmpty())
            .forEach(series -> excludedOccurrences.forEach(recurrenceId ->
                ((ArrayNode) series.path(COMPONENT_PROPERTIES)).add(asExDate(recurrenceId))));

        return Optional.of(new VCalendarDto(calendar))
            .filter(any -> !vEvents.isEmpty());
    }

    /**
     * @return the mail address of who booked the event through a public booking link
     */
    public Optional<String> publicCreator() {
        return children(value.path(COMPONENT_COMPONENTS))
            .filter(component -> isNamed(component, VEVENT))
            .flatMap(vEvent -> properties(vEvent, X_PUBLICLY_CREATOR))
            .map(property -> property.path(PROPERTY_VALUE).asText())
            .findFirst();
    }

    /**
     * The calendar without the alarms of the owner, nor the results of the deliveries to the attendees.
     */
    public VCalendarDto withoutOwnerData() {
        ArrayNode calendar = value.deepCopy();
        children(calendar.path(COMPONENT_COMPONENTS))
            .filter(component -> isNamed(component, VEVENT))
            .forEach(VCalendarDto::removeOwnerData);
        return new VCalendarDto(calendar);
    }

    private static boolean isParticipant(JsonNode vEvent, String mailAddress) {
        return Stream.concat(properties(vEvent, ATTENDEE), properties(vEvent, ORGANIZER))
            .anyMatch(property -> Strings.CI.equals(property.path(PROPERTY_VALUE).asText(), MAILTO + mailAddress));
    }

    private static void removeScheduleParameters(JsonNode vEvent) {
        Stream.concat(properties(vEvent, ATTENDEE), properties(vEvent, ORGANIZER))
            .map(property -> property.path(PROPERTY_PARAMETERS))
            .forEach(parameters -> Iterators.removeIf(parameters.fieldNames(), name -> Strings.CI.startsWith(name, SCHEDULE_PARAMETER_PREFIX)));
    }

    private static void removeOwnerData(JsonNode vEvent) {
        removeScheduleParameters(vEvent);
        Iterators.removeIf(vEvent.path(COMPONENT_COMPONENTS).elements(), component -> isNamed(component, VALARM));
    }

    private static JsonNode asExDate(JsonNode recurrenceId) {
        ArrayNode exDate = recurrenceId.deepCopy();
        exDate.set(0, EXDATE);
        return exDate;
    }

    private static Stream<JsonNode> properties(JsonNode component, String name) {
        return children(component.path(COMPONENT_PROPERTIES))
            .filter(property -> isNamed(property, name));
    }

    private static boolean isNamed(JsonNode node, String name) {
        return Strings.CI.equals(node.path(0).asText(), name);
    }

    private static boolean hasCancelledStatus(JsonNode node, boolean inVEvent) {
        if (!node.isArray()) {
            return false;
        }

        Optional<String> name = children(node)
            .findFirst()
            .map(JsonNode::asText);
        boolean currentNodeIsVEvent = name.filter(value -> Strings.CI.equals(value, VEVENT)).isPresent();
        boolean currentNodeIsCancelledStatus = inVEvent
            && name.filter(value -> Strings.CI.equals(value, STATUS)).isPresent()
            && children(node).anyMatch(child -> child.isTextual() && Strings.CI.equals(child.asText(), CANCELLED));

        return currentNodeIsCancelledStatus
            || children(node).anyMatch(child -> hasCancelledStatus(child, inVEvent || currentNodeIsVEvent));
    }

    private static Stream<JsonNode> children(JsonNode node) {
        return Streams.stream(node);
    }
}
