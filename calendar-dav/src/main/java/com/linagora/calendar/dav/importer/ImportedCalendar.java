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

package com.linagora.calendar.dav.importer;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.apache.commons.lang3.StringUtils;

import com.google.common.base.Preconditions;
import com.google.common.collect.ImmutableList;
import com.linagora.calendar.api.CalendarUtil.CustomizedTimeZoneRegistry;

import net.fortuna.ical4j.model.Calendar;
import net.fortuna.ical4j.model.Component;
import net.fortuna.ical4j.model.ComponentContainer;
import net.fortuna.ical4j.model.ComponentList;
import net.fortuna.ical4j.model.Parameter;
import net.fortuna.ical4j.model.Property;
import net.fortuna.ical4j.model.PropertyList;
import net.fortuna.ical4j.model.component.CalendarComponent;
import net.fortuna.ical4j.model.component.VEvent;
import net.fortuna.ical4j.model.component.VTimeZone;

/**
 * What the calendar objects split out of an imported file share: a few properties of the file and its time zones. Each calendar
 * object only gets the time zones it refers to, in the order of the file.
 *
 * <p>All of this is copied to each object: anything else the file holds is left out, and the total size of the copies is bounded,
 * so that a file cannot be turned into many times its size.
 */
public class ImportedCalendar {
    private static final String X_WR_TIMEZONE = "X-WR-TIMEZONE";
    private static final Set<String> COPIED_PROPERTIES = Set.of(Property.PRODID, Property.VERSION, Property.CALSCALE, X_WR_TIMEZONE);
    // 50,000 events, each with a VTIMEZONE of 5 KB
    static final long MAX_COPIED_CHARACTERS = 256L * 1024 * 1024;

    private record Positioned<T extends CalendarComponent>(int position, T component) {
    }

    /**
     * @param timeZoneRegistry the registry the calendar was parsed with
     */
    static ImportedCalendar of(Calendar calendar, CustomizedTimeZoneRegistry timeZoneRegistry) {
        List<CalendarComponent> components = calendar.getComponents();
        List<Positioned<CalendarComponent>> positioned = IntStream.range(0, components.size())
            .mapToObj(position -> new Positioned<>(position, components.get(position)))
            .filter(component -> component.component() instanceof VTimeZone)
            .toList();

        Map<String, Positioned<VTimeZone>> timeZones = new LinkedHashMap<>();
        positioned.forEach(component -> definedTzId(component.component())
            .filter(tzId -> !timeZones.containsKey(tzId) || isRegistered(timeZoneRegistry, tzId, component.component()))
            .ifPresent(tzId -> timeZones.put(tzId, new Positioned<>(component.position(), (VTimeZone) component.component()))));

        List<Property> properties = calendar.getProperties().stream()
            .filter(property -> COPIED_PROPERTIES.contains(property.getName().toUpperCase(Locale.ROOT)))
            .toList();
        Set<String> sharedTzIds = new HashSet<>();
        calendar.<Property>getProperty(X_WR_TIMEZONE).ifPresent(property -> addNonNull(property.getValue(), sharedTzIds));
        collectTzIds(properties, sharedTzIds);

        return new ImportedCalendar(new PropertyList(properties), sharedTzIds, timeZones);
    }

    private static Optional<String> definedTzId(CalendarComponent component) {
        if (component instanceof VTimeZone) {
            return component.<Property>getProperty(Property.TZID).map(Property::getValue);
        }
        return Optional.empty();
    }

    /**
     * RFC 5545 requires a single VTIMEZONE per TZID. Of several ones, the one the file was read with is used, or the first one
     * when none was registered.
     */
    private static boolean isRegistered(CustomizedTimeZoneRegistry timeZoneRegistry, String tzId, CalendarComponent timeZone) {
        return timeZoneRegistry.registeredDefinition(tzId)
            .filter(registered -> registered == timeZone)
            .isPresent();
    }

    /**
     * Readers may be more lenient than ical4j when looking for the VTIMEZONE of a TZID: spelled differently, it still finds it.
     */
    private static String lenientTzId(String tzId) {
        return StringUtils.remove(StringUtils.remove(tzId, '\\'), '"').trim().toLowerCase(Locale.ROOT);
    }

    /**
     * Collects the time zones a component refers to: by the TZID parameter of any property, or by a TZID property. Its
     * sub-components (alarms...) can refer to some too.
     */
    private static void collectTzIds(Component component, Set<String> tzIds) {
        collectTzIds(component.getProperties(), tzIds);
        if (component instanceof ComponentContainer<?> container) {
            for (Component subComponent : container.getComponentList().getAll()) {
                collectTzIds(subComponent, tzIds);
            }
        }
    }

    private static void collectTzIds(List<Property> properties, Set<String> tzIds) {
        for (Property property : properties) {
            if (Property.TZID.equals(property.getName())) {
                addNonNull(property.getValue(), tzIds);
            } else {
                firstTzIdParameter(property.getParameterList().getAll()).ifPresent(parameter -> addNonNull(parameter.getValue(), tzIds));
            }
        }
    }

    private static Optional<Parameter> firstTzIdParameter(List<Parameter> parameters) {
        for (Parameter parameter : parameters) {
            if (Parameter.TZID.equalsIgnoreCase(parameter.getName())) {
                return Optional.of(parameter);
            }
        }
        return Optional.empty();
    }

    private static void addNonNull(String tzId, Set<String> tzIds) {
        if (tzId != null) {
            tzIds.add(tzId);
        }
    }

    private final PropertyList properties;
    private final Set<String> sharedTzIds;
    private final Map<String, Positioned<VTimeZone>> timeZones;
    private final Map<String, Positioned<VTimeZone>> timeZonesByLenientTzId;

    private ImportedCalendar(PropertyList properties, Set<String> sharedTzIds, Map<String, Positioned<VTimeZone>> timeZones) {
        this.properties = properties;
        this.sharedTzIds = sharedTzIds;
        this.timeZones = timeZones;
        this.timeZonesByLenientTzId = timeZones.entrySet().stream()
            .collect(Collectors.toMap(entry -> lenientTzId(entry.getKey()), Map.Entry::getValue, (first, second) -> first));
    }

    Calendar withVEvents(List<VEvent> vEvents) {
        return new Calendar(properties, new ComponentList<>(ImmutableList.<CalendarComponent>builder()
            .addAll(timeZonesOf(vEvents).values())
            .addAll(vEvents)
            .build()));
    }

    /**
     * @param objects the VEVENTs of each calendar object of the file
     */
    void checkCopiedSize(Stream<List<VEvent>> objects) {
        long propertiesSize = properties.getAll().stream().mapToLong(ImportedCalendar::renderedSize).sum();
        Map<Integer, Long> timeZoneSizes = new HashMap<>();
        long copied = 0;
        for (List<VEvent> vEvents : (Iterable<List<VEvent>>) objects::iterator) {
            copied += propertiesSize;
            for (Map.Entry<Integer, VTimeZone> timeZone : timeZonesOf(vEvents).entrySet()) {
                copied += timeZoneSizes.computeIfAbsent(timeZone.getKey(), any -> renderedSize(timeZone.getValue()));
            }
            Preconditions.checkArgument(copied <= MAX_COPIED_CHARACTERS,
                "The time zones and properties of the calendar are too large to be copied to each of its events");
        }
    }

    private static long renderedSize(Object content) {
        try {
            return content.toString().length();
        } catch (RuntimeException e) {
            // What cannot be rendered fails the events that hold it, and is not copied
            return 0;
        }
    }

    private SortedMap<Integer, VTimeZone> timeZonesOf(List<VEvent> vEvents) {
        Set<String> tzIds = new HashSet<>(sharedTzIds);
        vEvents.forEach(vEvent -> collectTzIds(vEvent, tzIds));
        SortedMap<Integer, VTimeZone> result = new TreeMap<>();
        tzIds.forEach(tzId -> definition(tzId)
            .ifPresent(timeZone -> result.put(timeZone.position(), timeZone.component())));
        return result;
    }

    private Optional<Positioned<VTimeZone>> definition(String tzId) {
        return Optional.ofNullable(timeZones.get(tzId))
            .or(() -> Optional.ofNullable(timeZonesByLenientTzId.get(lenientTzId(tzId))));
    }
}
