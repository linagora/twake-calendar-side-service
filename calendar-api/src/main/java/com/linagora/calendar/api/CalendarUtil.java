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
 *                                                                  *
 *  This file was taken and adapted from the Apache James project.  *
 *                                                                  *
 *  https://james.apache.org                                        *
 *                                                                  *
 *  It was originally licensed under the Apache V2 license.         *
 *                                                                  *
 *  http://www.apache.org/licenses/LICENSE-2.0                      *
 ********************************************************************/

package com.linagora.calendar.api;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Year;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoField;
import java.time.temporal.Temporal;
import java.time.zone.ZoneRules;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.collect.Maps;

import net.fortuna.ical4j.data.CalendarParserFactory;
import net.fortuna.ical4j.data.ContentHandler;
import net.fortuna.ical4j.data.ContentHandlerContext;
import net.fortuna.ical4j.data.DefaultComponentFactorySupplier;
import net.fortuna.ical4j.data.DefaultContentHandler;
import net.fortuna.ical4j.data.DefaultParameterFactorySupplier;
import net.fortuna.ical4j.data.DefaultPropertyFactorySupplier;
import net.fortuna.ical4j.data.ParserException;
import net.fortuna.ical4j.data.UnfoldingReader;
import net.fortuna.ical4j.model.Calendar;
import net.fortuna.ical4j.model.Component;
import net.fortuna.ical4j.model.ComponentBuilder;
import net.fortuna.ical4j.model.ComponentContainer;
import net.fortuna.ical4j.model.ComponentFactory;
import net.fortuna.ical4j.model.ComponentList;
import net.fortuna.ical4j.model.ParameterFactory;
import net.fortuna.ical4j.model.Property;
import net.fortuna.ical4j.model.PropertyFactory;
import net.fortuna.ical4j.model.PropertyList;
import net.fortuna.ical4j.model.Recur;
import net.fortuna.ical4j.model.TimeZone;
import net.fortuna.ical4j.model.TimeZoneRegistry;
import net.fortuna.ical4j.model.TimeZoneRegistryImpl;
import net.fortuna.ical4j.model.component.CalendarComponent;
import net.fortuna.ical4j.model.component.Observance;
import net.fortuna.ical4j.model.component.VEvent;
import net.fortuna.ical4j.model.component.VTimeZone;
import net.fortuna.ical4j.model.component.XComponent;
import net.fortuna.ical4j.model.property.Attach;
import net.fortuna.ical4j.model.property.DtStart;
import net.fortuna.ical4j.model.property.Method;
import net.fortuna.ical4j.model.property.RRule;
import net.fortuna.ical4j.model.property.TzId;
import net.fortuna.ical4j.model.property.Version;
import net.fortuna.ical4j.model.property.XProperty;
import net.fortuna.ical4j.transform.recurrence.Frequency;
import net.fortuna.ical4j.util.CompatibilityHints;
import net.fortuna.ical4j.util.MapTimeZoneCache;

public class CalendarUtil {

    private static final List<ComponentFactory<? extends Component>> COMPONENT_FACTORIES = new DefaultComponentFactorySupplier().get();
    /**
     * The property factories holding no per-property state, in lookup order: VERSION parsed by {@link LenientVersion},
     * ATTACH by {@link InMemoryAttach}, then the ical4j ones.
     */
    private static final List<PropertyFactory<?>> STATELESS_PROPERTY_FACTORIES = Stream.concat(
            Stream.<PropertyFactory<?>>of(new LenientVersion.Factory(), new InMemoryAttach.Factory()),
            new DefaultPropertyFactorySupplier().get().stream())
        .toList();

    /**
     * The ical4j parameter factories, FMTTYPE being parsed by {@link LenientFmtType}: factories are looked up in order.
     */
    private static final List<ParameterFactory<?>> PARAMETER_FACTORIES = Stream.concat(
            Stream.<ParameterFactory<?>>of(new LenientFmtType.Factory()),
            new DefaultParameterFactorySupplier().get().stream())
        .toList();

    /**
     * ical4j allocates a global zone id to each registered VTIMEZONE, out of a JVM wide pool of 1500 ids
     * (`net.fortuna.ical4j.timezone.id.pool.size`) that are only given back once the registry is garbage collected.
     * Parsed calendars reference their registry, thus a burst of parsing between two garbage collections empties the
     * pool and any subsequent VTIMEZONE fails to parse.
     *
     * <p>To avoid this, VTIMEZONE whose TZID is known by the JVM, either directly or through the ical4j aliases (Windows
     * zone names...), are not registered: they resolve to the JVM zone. Only custom TZIDs are registered and resolved
     * from their own definition.
     *
     * <p>Registering a VTIMEZONE makes ical4j expand every observance RRULE from its DTSTART up to now, and building its
     * {@link TimeZone} does so up to ten years from now when it has several STANDARD (or DAYLIGHT) observances to choose
     * from. {@link #register(VTimeZone)} thus runs every check on the definition, before the zone is built. An instance serves
     * one parsed calendar, and {@link #MAX_EXPANSION_COST} bounds the expansion it accepts in total, whatever the number
     * of zones. Custom zones that would exceed what is left of it (sub-daily rules, decades of monthly ones...) are not
     * registered either: their TZID is then handled like any unknown TZID. So are the custom zones beyond the first
     * {@link #MAX_CUSTOM_TIMEZONES} of a calendar, as each takes an id from the JVM wide pool.
     *
     * <p>A TZID defined by several VTIMEZONEs resolves to the first one registered: ical4j would keep them all, and
     * resolve the TZID to one of them depending on the hash of its random internal ids.
     *
     * <p>The cost counts the candidates ical4j visits rather than the transitions it keeps: a yearly BYDAY rule without
     * BYMONTH goes through every month, even when it only keeps one date a year. A candidate takes around 40 microseconds,
     * so the default limit keeps the expansion of a calendar in the order of 100 milliseconds, while accepting a zone
     * since the Outlook epoch (1601) or a few dozen zones since 1970.
     */
    public static class CustomizedTimeZoneRegistry implements TimeZoneRegistry {
        private static final Logger LOGGER = LoggerFactory.getLogger(CustomizedTimeZoneRegistry.class);
        @VisibleForTesting
        static final long MAX_EXPANSION_COST = Long.getLong("tcalendar.tz.max.expansion.cost", 4_000);
        @VisibleForTesting
        static final int MAX_CUSTOM_TIMEZONES = Integer.getInteger("tcalendar.tz.max.custom.tz", 1000);
        // TZIDs are input: bounds the globally known zones kept for the calendar
        private static final int MAX_GLOBAL_TIMEZONES = 1000;
        private static final int MIN_EXPANDED_YEARS = 5;
        // Building a zone with several STANDARD observances expands each of them up to ten years from now
        private static final int FUTURE_EXPANDED_YEARS = 10;
        private static final long OBSERVANCE_COST = 6;
        private static final int MAX_WEEKDAYS_PER_MONTH = 5;
        private static final int MONTHS_PER_YEAR = 12;

        private final TimeZoneRegistryImpl delegate = new TimeZoneRegistryImpl();
        private final Map<String, ZoneId> globalZoneIds = new ConcurrentHashMap<>();
        private final Set<String> registeredTzIds = new HashSet<>();
        private int registeredCount = 0;
        private long remainingExpansionCost = MAX_EXPANSION_COST;

        /**
         * Registers the zone a VTIMEZONE defines, unless it is skipped. Unlike {@link #register(TimeZone)}, the
         * {@link TimeZone} is only built once the definition passed the checks, its construction expanding observances.
         */
        public void register(VTimeZone vTimeZone) {
            Optional<String> tzId = vTimeZone.<TzId>getProperty(Property.TZID).map(TzId::getValue);
            if (tzId.isEmpty()) {
                // Fails like ical4j does on a VTIMEZONE without TZID
                register(new TimeZone(vTimeZone));
                return;
            }
            if (shouldRegister(tzId.get(), vTimeZone)) {
                registerLeniently(tzId.get(), () -> delegate.register(new TimeZone(vTimeZone)));
            }
        }

        @Override
        public void register(TimeZone timezone) {
            if (shouldRegister(timezone.getID(), timezone.getVTimeZone())) {
                registerLeniently(timezone.getID(), () -> delegate.register(timezone));
            }
        }

        @Override
        public void register(TimeZone timezone, boolean update) {
            if (shouldRegister(timezone.getID(), timezone.getVTimeZone())) {
                registerLeniently(timezone.getID(), () -> delegate.register(timezone, update));
            }
        }

        /**
         * The VTIMEZONE a TZID resolves to, empty when none was registered for it.
         */
        public Optional<VTimeZone> registeredDefinition(String tzId) {
            if (!registeredTzIds.contains(tzId)) {
                return Optional.empty();
            }
            return Optional.of(delegate.getTimeZone(tzId).getVTimeZone());
        }

        /**
         * ical4j throws while building the zone rules of some observances (e.g. a negative BYMONTHDAY beyond -28), which
         * would fail the whole calendar: such a zone is handled like an unknown TZID instead.
         */
        private void registerLeniently(String tzId, Runnable registration) {
            try {
                registration.run();
                registeredTzIds.add(tzId);
            } catch (RuntimeException e) {
                LOGGER.info("Ignoring VTIMEZONE {}: ical4j cannot build its rules", tzId, e);
            }
        }

        private boolean shouldRegister(String tzId, VTimeZone vTimeZone) {
            if (isGloballyKnown(tzId)) {
                return false;
            }
            if (registeredTzIds.contains(tzId)) {
                // ical4j would keep both, and resolve the TZID to either of them at random
                LOGGER.info("Ignoring VTIMEZONE {}: the calendar already defines it", tzId);
                return false;
            }
            if (registeredCount >= MAX_CUSTOM_TIMEZONES) {
                LOGGER.info("Ignoring VTIMEZONE {}: more than {} custom timezones in the calendar", tzId, MAX_CUSTOM_TIMEZONES);
                return false;
            }
            OptionalLong expansionCost = estimatedExpansionCost(vTimeZone);
            if (expansionCost.isEmpty() || expansionCost.getAsLong() > remainingExpansionCost) {
                LOGGER.info("Ignoring VTIMEZONE {}: its observances recur too often to be expanded", tzId);
                return false;
            }
            remainingExpansionCost -= expansionCost.getAsLong();
            registeredCount++;
            return true;
        }

        @VisibleForTesting
        static boolean hasBoundedObservances(VTimeZone vTimeZone) {
            return estimatedExpansionCost(vTimeZone).isPresent();
        }

        /**
         * Estimates the candidates ical4j would visit, without expanding them. Only yearly and monthly rules without
         * sub-daily parts are accepted: every real world VTIMEZONE recurs yearly. Empty when the zone cannot be accepted,
         * even on its own.
         */
        private static OptionalLong estimatedExpansionCost(VTimeZone vTimeZone) {
            int currentYear = Year.now(ZoneOffset.UTC).getValue();
            long cost = 0;
            for (Observance observance : vTimeZone.getObservances()) {
                cost += OBSERVANCE_COST;
                for (RRule<?> rRule : observance.<RRule<?>>getProperties(Property.RRULE)) {
                    OptionalLong perYear = candidatesPerYear(rRule.getRecur());
                    if (perYear.isEmpty()) {
                        return OptionalLong.empty();
                    }
                    cost += perYear.getAsLong() * expandedYears(observance, currentYear);
                }
                if (cost > MAX_EXPANSION_COST) {
                    return OptionalLong.empty();
                }
            }
            return OptionalLong.of(cost);
        }

        private static OptionalLong candidatesPerYear(Recur<?> recur) {
            if (recur.getFrequency() != Frequency.YEARLY && recur.getFrequency() != Frequency.MONTHLY) {
                return OptionalLong.empty();
            }
            if (!recur.getHourList().isEmpty() || !recur.getMinuteList().isEmpty() || !recur.getSecondList().isEmpty()
                || !recur.getYearDayList().isEmpty() || !recur.getWeekNoList().isEmpty()) {
                return OptionalLong.empty();
            }
            long daysPerMonth = 1;
            if (!recur.getMonthDayList().isEmpty()) {
                daysPerMonth = recur.getMonthDayList().size();
            } else if (!recur.getDayList().isEmpty()) {
                // The cost of a weekday list grows faster than its size: real world rules only hold one weekday
                daysPerMonth = recur.getDayList().size() * recur.getDayList().stream()
                    .mapToLong(weekDay -> weekDay.getOffset() == 0 ? MAX_WEEKDAYS_PER_MONTH : 1)
                    .sum();
            }
            long months = recur.getMonthList().isEmpty() ? MONTHS_PER_YEAR : recur.getMonthList().size();
            return OptionalLong.of(months * daysPerMonth);
        }

        private static long expandedYears(Observance observance, int currentYear) {
            return observance.<DtStart<Temporal>>getProperty(Property.DTSTART)
                .map(DtStart::getDate)
                .filter(date -> date.isSupported(ChronoField.YEAR))
                .map(date -> (long) currentYear - date.get(ChronoField.YEAR) + 1)
                .map(years -> Math.max(years, MIN_EXPANDED_YEARS))
                .orElse((long) MIN_EXPANDED_YEARS) + FUTURE_EXPANDED_YEARS;
        }

        /**
         * Keeps the zone found, up to {@link #MAX_GLOBAL_TIMEZONES} of them: {@link #getZoneId(String)} answers from
         * it, sparing the scan of {@link TimeZoneRegistry#getGlobalZoneId(String)} at each date read.
         */
        private boolean isGloballyKnown(String tzId) {
            try {
                ZoneId zoneId = TimeZoneRegistry.getGlobalZoneId(tzId);
                if (globalZoneIds.size() < MAX_GLOBAL_TIMEZONES) {
                    globalZoneIds.put(tzId, zoneId);
                }
                return true;
            } catch (DateTimeException e) {
                return false;
            }
        }

        @Override
        public void clear() {
            delegate.clear();
        }

        @Override
        public TimeZone getTimeZone(String id) {
            return delegate.getTimeZone(id);
        }

        @Override
        /**
         * The rules of the registered zones or, without any, of the globally known zones of the VTIMEZONEs.
         * ical4j only asks {@link #getZoneId(String)} the zone of a TZID when this is not empty.
         */
        public Map<String, ZoneRules> getZoneRules() {
            Map<String, ZoneRules> registered = delegate.getZoneRules();
            if (registered.isEmpty()) {
                return Collections.unmodifiableMap(Maps.transformValues(globalZoneIds, ZoneId::getRules));
            }
            return registered;
        }

        @Override
        public ZoneId getZoneId(String tzId) {
            // A globally known TZID is never registered: it cannot have a definition of its own
            ZoneId globalZoneId = globalZoneIds.get(tzId);
            if (globalZoneId != null) {
                return globalZoneId;
            }
            try {
                // Attempt to get the zone ID from the registered timezones first
                return delegate.getZoneId(tzId);
            } catch (DateTimeException e) {
                // If it fails, we try to get the global zone ID
                if (e.getMessage().contains("Unknown timezone identifier")) {
                    return TimeZoneRegistry.getGlobalZoneId(tzId);
                }
                throw e;
            }
        }

        @Override
        public String getTzId(String zoneId) {
            return delegate.getTzId(zoneId);
        }
    }

    static {
        CompatibilityHints.setHintEnabled(CompatibilityHints.KEY_RELAXED_PARSING, true);
        CompatibilityHints.setHintEnabled(CompatibilityHints.KEY_RELAXED_UNFOLDING, true);
        CompatibilityHints.setHintEnabled(CompatibilityHints.KEY_RELAXED_VALIDATION, true);
        CompatibilityHints.setHintEnabled(CompatibilityHints.KEY_OUTLOOK_COMPATIBILITY, true);
        CompatibilityHints.setHintEnabled(CompatibilityHints.KEY_NOTES_COMPATIBILITY, true);
        CompatibilityHints.setHintEnabled(CompatibilityHints.KEY_VCARD_COMPATIBILITY, true);

        System.setProperty("net.fortuna.ical4j.timezone.cache.impl", MapTimeZoneCache.class.getName());
    }

    public static Calendar parseIcs(String icsContent) {
        return parseIcs(icsContent.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * The ical4j content handler, except for VTIMEZONEs: ical4j builds their {@link TimeZone} before handing it to the
     * registry, and that construction may expand observances without bound. They are handed over as definitions to
     * {@link CustomizedTimeZoneRegistry#register(VTimeZone)}, which checks them first.
     *
     * <p>Properties are built by a {@link TextDecodingPropertyBuilder}, which decodes TEXT values as RFC 5545 requires.
     */
    private static class TimeZoneCheckingContentHandler extends DefaultContentHandler {
        private final CustomizedTimeZoneRegistry tzRegistry;
        private final ContentHandlerContext context;

        TimeZoneCheckingContentHandler(Consumer<Calendar> consumer, CustomizedTimeZoneRegistry tzRegistry, ContentHandlerContext context) {
            super(consumer, tzRegistry, context);
            this.tzRegistry = tzRegistry;
            this.context = context;
        }

        /**
         * Same as {@link DefaultContentHandler#startProperty(String)}, with a {@link TextDecodingPropertyBuilder}: not
         * calling it spares the factories of a builder that would be replaced right away.
         */
        @Override
        public void startProperty(String name) {
            if (context.getIgnoredPropertyNames().contains(name.toUpperCase(Locale.ROOT))) {
                propertyBuilder = null;
                return;
            }
            propertyBuilder = new TextDecodingPropertyBuilder(propertyFactories())
                .name(name)
                .timeZoneRegistry(tzRegistry);
        }

        @Override
        public void endComponent(String name) {
            ComponentBuilder<Component> componentBuilder = getComponentBuilder();
            if (componentBuilder == null || components.size() != 1 || !componentBuilder.hasName(Component.VTIMEZONE)) {
                super.endComponent(name);
                return;
            }
            endComponent();
            CalendarComponent component = (CalendarComponent) componentBuilder.build();
            calendarComponents.add(component);
            if (component instanceof VTimeZone vTimeZone) {
                tzRegistry.register(vTimeZone);
            }
        }
    }

    public static Calendar parseIcs(byte[] icsContent) {
        return parseIcs(icsContent, new CustomizedTimeZoneRegistry());
    }

    /**
     * Same as {@link #parseIcs(byte[])}, the custom time zones of the calendar being registered in the given registry, which
     * must be a new one.
     */
    public static Calendar parseIcs(byte[] icsContent, CustomizedTimeZoneRegistry timeZoneRegistry) {
        AtomicReference<Calendar> calendar = new AtomicReference<>();
        ContentHandler contentHandler = new TimeZoneCheckingContentHandler(calendar::set, timeZoneRegistry,
            new ContentHandlerContext()
                .withSuppressInvalidProperties(true)
                .withPropertyFactorySupplier(CalendarUtil::propertyFactories)
                .withParameterFactorySupplier(() -> PARAMETER_FACTORIES));
        try {
            Reader reader = new UnfoldingReader(new InputStreamReader(new ByteArrayInputStream(withLiteralParameterBackslashes(icsContent)), StandardCharsets.UTF_8));
            CalendarParserFactory.getInstance().get().parse(reader, contentHandler);
            return calendar.get();
        } catch (IOException e) {
            throw new RuntimeException("Error while reading calendar input", e);
        } catch (ParserException e) {
            throw new RuntimeException("Error while parsing ICal object", e);
        }
    }

    private static byte[] withLiteralParameterBackslashes(byte[] icsContent) {
        if (!ParameterBackslashes.mayNeedRewrite(icsContent)) {
            return icsContent;
        }
        return ParameterBackslashes.rewrite(new String(icsContent, StandardCharsets.UTF_8))
            .getBytes(StandardCharsets.UTF_8);
    }

    /**
     * The ical4j property factories, VERSION being parsed by {@link LenientVersion} and the unknown properties by
     * {@link NonTextExtensionProperty.Factory}. Factories are looked up in order, the first one supporting a property
     * name wins.
     *
     * <p>Each property gets its own {@link NonTextExtensionProperty.Factory}, which keeps the name it supports. The
     * other factories hold no per-property state: they are shared.
     */
    private static List<PropertyFactory<?>> propertyFactories() {
        List<PropertyFactory<?>> factories = new ArrayList<>(STATELESS_PROPERTY_FACTORIES.size() + 1);
        factories.addAll(STATELESS_PROPERTY_FACTORIES);
        factories.add(new NonTextExtensionProperty.Factory());
        return factories;
    }

    /**
     * Returns a deep copy of the given calendar.
     *
     * <p>Unlike {@link Calendar#copy()}, this does not fail on properties kept by relaxed parsing (unknown properties,
     * malformed values): see {@link #copy(VEvent)}. Nor does it go through the serialized calendar, which ical4j does
     * not read back as written (eg backslashes of parameter values). Components other than VEVENT are copied by ical4j
     * when it can, shared otherwise.
     *
     * @throws IllegalArgumentException when the calendar cannot be copied
     */
    public static Calendar copyOf(Calendar calendar) {
        try {
            return new Calendar(copyProperties(calendar.getPropertyList()),
                new ComponentList<>(calendar.getComponents().stream()
                    .map(CalendarUtil::copy)
                    .toList()));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Could not copy calendar: " + e.getMessage(), e);
        }
    }

    private static CalendarComponent copy(CalendarComponent component) {
        if (component instanceof VEvent vEvent) {
            return copy(vEvent);
        }
        try {
            if (holdsAttach(component)) {
                // ical4j's copy would decode inline attachments into files: see InMemoryAttach
                return (CalendarComponent) copy((Component) component);
            }
            return (CalendarComponent) component.copy();
        } catch (RuntimeException e) {
            return component;
        }
    }

    private static boolean holdsAttach(Component component) {
        if (!component.getProperties(Property.ATTACH).isEmpty()) {
            return true;
        }
        return component instanceof ComponentContainer<?> container
            && container.getComponentList().getAll().stream().anyMatch(CalendarUtil::holdsAttach);
    }

    /**
     * Returns a copy of the given calendar carrying the supplied iTIP METHOD.
     *
     * <p>Calendar objects stored on the CalDAV server must not carry a METHOD property, thus it needs to be
     * added back when the very same calendar is turned into an iTIP message (eg a {@code text/calendar} MIME part).
     * Mail clients rely on it to display the event invitation widget.
     *
     * <p>The supplied calendar is left untouched: its property and component lists are immutable and shared.
     */
    public static Calendar withMethod(Calendar calendar, Method method) {
        Calendar copiedCalendar = new Calendar(calendar.getPropertyList(), calendar.getComponentList());
        copiedCalendar.removeAll(Property.METHOD);
        copiedCalendar.add(method);
        return copiedCalendar;
    }

    public static Calendar withSingleVEvent(Calendar template, VEvent vevent) {
        return withVEvents(template, List.of(vevent));
    }

    /**
     * Returns a copy of the given calendar whose VEVENTs are replaced by the supplied ones.
     *
     * <p>Calendar level properties and time zones of the template are kept, as VEVENTs reference them.
     *
     * <p>The template and the supplied VEVENTs are shared rather than deep copied: ical4j's {@code copy()}
     * re-creates each property through its factory, which fails on unknown properties and on some leniently
     * parsed values.
     */
    public static Calendar withVEvents(Calendar template, List<VEvent> vEvents) {
        Stream<CalendarComponent> nonVEventComponents = template.getComponents().stream()
            .filter(component -> !Component.VEVENT.equals(component.getName()));
        List<CalendarComponent> components = Stream.concat(nonVEventComponents, vEvents.stream())
            .toList();
        return new Calendar(template.getPropertyList(), new ComponentList<>(components));
    }

    /**
     * Deep copies the given VEVENT, sub-components (alarms, RFC 9073 VLOCATION, PARTICIPANT...) included, in order.
     *
     * <p>Unlike {@link VEvent#copy()}, this does not fail on properties unknown to ical4j (eg {@code FOOBAR:baz}):
     * relaxed parsing turns them into {@link XProperty} whose factory based copy throws an
     * {@link UnsupportedOperationException}. Nor does it fail on properties whose leniently parsed value their
     * factory cannot read back: those are shared with the original VEVENT, so that they keep their type.
     */
    public static VEvent copy(VEvent vEvent) {
        VEvent copy = new VEvent(copyProperties(vEvent.getPropertyList()));
        copySubComponents(vEvent, copy);
        return copy;
    }

    private static ComponentList<Component> copyComponents(ComponentList<? extends Component> components) {
        return new ComponentList<>(components.getAll().stream()
            .map(CalendarUtil::copy)
            .toList());
    }

    /**
     * Rebuilds the given component (eg a VALARM, a RFC 9073 VLOCATION or PARTICIPANT) through its factory, sub-components
     * included. Components unknown to ical4j are rebuilt as {@link XComponent}.
     */
    private static Component copy(Component component) {
        Component copy = createComponent(component.getName(), copyProperties(component.getPropertyList()));
        if (component instanceof ComponentContainer<?> container && copy instanceof ComponentContainer<?> copyContainer) {
            copySubComponents(container, copyContainer);
        }
        return copy;
    }

    private static Component createComponent(String name, PropertyList properties) {
        return COMPONENT_FACTORIES.stream()
            .filter(factory -> factory.supports(name))
            .findFirst()
            .<Component>map(factory -> factory.createComponent(properties))
            .orElseGet(() -> new XComponent(name, properties));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void copySubComponents(ComponentContainer source, ComponentContainer target) {
        target.setComponentList(copyComponents(source.getComponentList()));
    }

    private static PropertyList copyProperties(PropertyList properties) {
        return new PropertyList(properties.getAll().stream()
            .map(CalendarUtil::copy)
            .toList());
    }

    /**
     * ical4j's {@link Property#copy()} drops the group prefix (eg {@code X-APPLE} in {@code X-APPLE.FOO}) of every
     * property, and throws on {@link XProperty} whose name does not start with {@code X-}.
     */
    private static Property copy(Property property) {
        Property copy = copyIgnoringPrefix(property);
        copy.setPrefix(property.getPrefix());
        return copy;
    }

    private static Property copyIgnoringPrefix(Property property) {
        if (property instanceof XProperty) {
            return asXProperty(property);
        }
        if (property instanceof NonTextExtensionProperty) {
            return new NonTextExtensionProperty(property.getName(), property.getParameterList(), property.getValue());
        }
        if (property instanceof Version) {
            return new LenientVersion(property.getParameterList(), property.getValue());
        }
        if (property instanceof Attach attach) {
            return InMemoryAttach.copy(attach);
        }
        try {
            return property.copy();
        } catch (RuntimeException e) {
            // Leniently parsed values (eg an EXDATE with month 13, a DTSTART with a TZID and no value) can not be
            // re-parsed by the factory: share the original property instead
            return property;
        }
    }

    private static XProperty asXProperty(Property property) {
        return new XProperty(property.getName(), property.getParameterList(), property.getValue());
    }
}
