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

package com.linagora.calendar.storage.event;

import static com.linagora.calendar.storage.event.EventParseUtils.LOGGER;
import static com.linagora.calendar.storage.event.EventParseUtils.temporalToZonedDateTime;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.Temporal;
import java.time.temporal.TemporalAmount;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;

import com.google.common.collect.ImmutableList;
import com.linagora.calendar.api.CalendarUtil;

import net.fortuna.ical4j.model.Parameter;
import net.fortuna.ical4j.model.Period;
import net.fortuna.ical4j.model.Property;
import net.fortuna.ical4j.model.PropertyList;
import net.fortuna.ical4j.model.RecurrenceSet;
import net.fortuna.ical4j.model.TemporalAmountAdapter;
import net.fortuna.ical4j.model.component.VEvent;
import net.fortuna.ical4j.model.parameter.Value;
import net.fortuna.ical4j.model.property.DateListProperty;
import net.fortuna.ical4j.model.property.DateProperty;
import net.fortuna.ical4j.model.property.DtEnd;
import net.fortuna.ical4j.model.property.DtStart;
import net.fortuna.ical4j.model.property.ExRule;
import net.fortuna.ical4j.model.property.RDate;
import net.fortuna.ical4j.model.property.RRule;

/**
 * The occurrences of a recurring master event. What does not depend on the looked up date (EXDATE, RDATE, COUNT) is read
 * once and shared by all the lookups: the master must not be modified meanwhile. Not thread safe.
 */
@SuppressWarnings({"rawtypes", "unchecked"})
public class RecurringSeries {
    /**
     * What ical4j computes the occurrences from, once read.
     */
    private record Definition(Temporal start, Temporal end, TemporalAmount duration,
                              List<Temporal> recurrenceDates, TemporalIndex<Temporal> recurrenceDatesIndex,
                              TemporalIndex<Period<Temporal>> recurrencePeriods, TemporalIndex<Temporal> exceptionDates,
                              List<SharedRecur> recurrenceRules, List<SharedRecur> exceptionRules) {

        /**
         * The occurrences overlapping the period. The RDATEs starting far from it are left out, even those lasting until it.
         */
        Stream<Period<Temporal>> occurrences(Period<Temporal> period) {
            Instant from = TemporalIndex.toInstant(period.getStart()).minus(ZONES_MARGIN);
            Instant to = TemporalIndex.toInstant(period.getEnd()).plus(ZONES_MARGIN);
            return builder()
                .recurrenceDates(recurrenceDatesIndex.between(from, to))
                .recurrencePeriods(new LinkedHashSet<>(recurrencePeriods.between(from, to)))
                .recurrenceRules(recurrenceRules.stream().map(rule -> rule.over(period)).toList())
                .period(period)
                .build()
                .stream()
                .filter(occurrence -> !exceptionDates.contains(occurrence.getStart()))
                .filter(Predicate.not(exceptionRuleOccurrences(period)::contains));
        }

        private Set<Period<Temporal>> exceptionRuleOccurrences(Period<Temporal> period) {
            if (exceptionRules.isEmpty()) {
                return Set.of();
            }
            return new HashSet<>(builder()
                .recurrenceRules(exceptionRules.stream().map(rule -> rule.over(period)).toList())
                .period(period)
                .build());
        }

        /**
         * ical4j fails on the whole series when a single RDATE cannot be given the duration of the event (eg a date in a
         * series of date-times), however far it is from the period.
         */
        void checkRecurrenceDates() {
            if (!recurrenceDates.isEmpty()) {
                TemporalAmount span = occurrenceSpan();
                recurrenceDates.forEach(date -> new Period<>(date, span));
            }
        }

        private TemporalAmount occurrenceSpan() {
            if (duration != null) {
                return duration;
            }
            if (end != null) {
                return TemporalAmountAdapter.between(start, end).getDuration();
            }
            return start instanceof LocalDate ? ONE_DAY : Duration.ZERO;
        }

        private RecurrenceSet.Builder<Temporal> builder() {
            return new RecurrenceSet.Builder<Temporal>()
                .start(start)
                .end(end)
                .duration(duration);
        }
    }

    /**
     * The first occurrence of a lookup period for each start: a date or an instant. Neighbour dates share their period.
     */
    private record Lookup(Period<Temporal> period, Map<Comparable<?>, Period<Temporal>> occurrencesByStart) {
    }

    private static final java.time.Period ONE_DAY = java.time.Period.ofDays(1);
    /**
     * Covers the different zones a floating date is read in.
     */
    private static final Duration ZONES_MARGIN = Duration.ofDays(2);

    /**
     * Reads nothing from the dates of the master: those that cannot be read are reported by each lookup.
     */
    public static RecurringSeries of(VEvent master) {
        return new RecurringSeries(master);
    }

    // Shares the properties of the master: those an instance does not have are left out before copying the others
    private final VEvent instanceTemplate;
    private final List<DateListProperty<Temporal>> dateLists;
    private final VEvent master;
    private Definition definition;
    private RuntimeException definitionFailure;
    private Lookup lastLookup;

    private RecurringSeries(VEvent event) {
        instanceTemplate = new VEvent(event.getPropertyList());
        instanceTemplate.setComponentList(event.getComponentList());
        EventParseUtils.removeProperties(instanceTemplate, Property.RRULE, Property.RDATE, Property.EXRULE, Property.EXDATE,
            Property.DTSTART, Property.DTEND, Property.DURATION);
        dateLists = event.getProperties().stream()
            .filter(DateListProperty.class::isInstance)
            .map(property -> (DateListProperty<Temporal>) property)
            .toList();
        master = new VEvent(new PropertyList(event.getProperties().stream()
            .filter(Predicate.not(DateListProperty.class::isInstance))
            .toList()));
    }

    /**
     * @throws IllegalArgumentException when no occurrence of the series starts at the recurrence date
     */
    public VEvent createInstance(Temporal recurrenceDate) {
        VEvent instance = CalendarUtil.copy(instanceTemplate);
        Period actualPeriod = occurrenceAt(recurrenceDate);

        Optional<ZoneId> masterZoneId = EventParseUtils.getZoneIdFromStartDate(master);
        EventParseUtils.addProperties(instance,
            EventParseUtils.createInstanceRecurrenceId(master, recurrenceDate),
            new DtStart<>(EventParseUtils.normalizeTemporal(actualPeriod.getStart(), masterZoneId)),
            new DtEnd<>(EventParseUtils.normalizeTemporal(actualPeriod.getEnd(), masterZoneId)));

        return instance;
    }

    Period occurrenceAt(Temporal recurrenceDate) {
        try {
            ZoneId floatingZone = EventParseUtils.floatingZone(master);
            Period period = switch (recurrenceDate) {
                // Contains the recurrence date itself so that zero-length occurrences (DTEND = DTSTART) are found
                case LocalDate localDate -> new Period(localDate, localDate.plusDays(1));
                default -> datetimePeriod(toInstant(recurrenceDate, floatingZone));
            };

            checkRulesCanBeExpanded(recurrenceDate, floatingZone);
            // The lookup period spans several days: pick the occurrence starting at the recurrence date (e.g. hourly series).
            // A recurrence date that is not an occurrence is rejected rather than substituted by another nearby occurrence.
            Map<Comparable<?>, Period<Temporal>> occurrencesByStart = occurrencesByStart(withSpanLookBack(period), floatingZone);
            return startKey(recurrenceDate, floatingZone)
                .map(occurrencesByStart::get)
                .orElseThrow();
        } catch (Exception exception) {
            // Serializing the master would parse its leniently parsed values again
            throw new IllegalArgumentException("Cannot calculateRecurrenceSet for recurrenceDate: " + recurrenceDate
                + " of event with UID " + EventParseUtils.describeUid(master), exception);
        }
    }

    private Map<Comparable<?>, Period<Temporal>> occurrencesByStart(Period<Temporal> period, ZoneId floatingZone) {
        if (lastLookup == null || !lastLookup.period().equals(period)) {
            Map<Comparable<?>, Period<Temporal>> occurrences = new HashMap<>();
            definition().occurrences(period)
                .forEach(occurrence -> startKey(occurrence.getStart(), floatingZone)
                    .ifPresent(start -> occurrences.putIfAbsent(start, occurrence)));
            lastLookup = new Lookup(period, occurrences);
        }
        return lastLookup.occurrencesByStart();
    }

    private static Optional<Comparable<?>> startKey(Temporal start, ZoneId floatingZone) {
        if (start instanceof LocalDate date) {
            return Optional.of(date);
        }
        return temporalToZonedDateTime(start, floatingZone)
            .map(ZonedDateTime::toInstant);
    }

    private Definition definition() {
        if (definitionFailure != null) {
            throw definitionFailure;
        }
        if (definition == null) {
            try {
                Definition read = readDefinition();
                read.checkRecurrenceDates();
                definition = read;
            } catch (RuntimeException exception) {
                definitionFailure = exception;
                throw exception;
            }
        }
        return definition;
    }

    /**
     * Reads the same properties as ical4j when it calculates the recurrence set of a component.
     */
    private Definition readDefinition() {
        ImmutableList.Builder<Temporal> recurrenceDates = ImmutableList.builder();
        Set<Period<Temporal>> recurrencePeriods = new HashSet<>();
        ImmutableList.Builder<Temporal> exceptionDates = ImmutableList.builder();
        dateLists.forEach(dateList -> readDates(dateList).ifPresent(values -> {
            if (Property.EXDATE.equalsIgnoreCase(dateList.getName())) {
                exceptionDates.addAll(values);
            } else if (dateList.getParameter(Parameter.VALUE).equals(Optional.of(Value.PERIOD))) {
                recurrencePeriods.addAll(((RDate<Temporal>) dateList).getPeriods().orElse(Set.of()));
            } else {
                recurrenceDates.addAll(values);
            }
        }));

        Temporal start = master.<DtStart<Temporal>>getProperty(Property.DTSTART).orElseThrow().getDate();
        Optional<DateProperty<Temporal>> end = master.<DateProperty<Temporal>>getProperty(Property.DTEND)
            .or(() -> master.getProperty(Property.DUE));
        Optional<net.fortuna.ical4j.model.property.Duration> duration = master.getProperty(Property.DURATION);
        List<Temporal> dates = recurrenceDates.build();
        return new Definition(start,
            end.map(DateProperty::getDate).orElse(null),
            duration.map(net.fortuna.ical4j.model.property.Duration::getDuration).orElse(null),
            dates,
            TemporalIndex.of(dates, Function.identity()),
            TemporalIndex.of(recurrencePeriods, Period::getStart),
            TemporalIndex.of(exceptionDates.build(), Function.identity()),
            master.getProperties(Property.RRULE).stream().map(rule -> new SharedRecur(((RRule<Temporal>) rule).getRecur(), start)).toList(),
            master.getProperties(Property.EXRULE).stream().map(rule -> new SharedRecur(((ExRule<Temporal>) rule).getRecur(), start)).toList());
    }

    /**
     * ical4j parses date lists lazily: an unreadable EXDATE or RDATE value fails the whole recurrence set computation.
     * Such properties are ignored, as done when indexing EXDATEs.
     */
    private static Optional<List<Temporal>> readDates(DateListProperty<Temporal> dateList) {
        try {
            return Optional.of(dateList.getDates());
        } catch (DateTimeException e) {
            LOGGER.info("Ignoring unreadable {} property when computing occurrences: {}", dateList.getName(), e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * ical4j walks the lookup period, which spans at most a day before and two days after the recurrence date, widened by
     * the span of the event (DURATION, or DTEND minus DTSTART): it starts at the start of the period minus the span, to
     * find the occurrences overlapping the period. See {@link RecurSkipGuard} for the bounds of that walk.
     */
    private void checkRulesCanBeExpanded(Temporal recurrenceDate, ZoneId floatingZone) {
        Instant target = RecurSkipGuard.instant(recurrenceDate instanceof LocalDate ? recurrenceDate : toInstant(recurrenceDate, floatingZone));
        Instant walkStart = minusAbsolute(target.atZone(ZoneOffset.UTC).minusDays(1), span());
        Instant walkEnd = target.plus(Duration.ofDays(2));
        master.getProperty(Property.DTSTART)
            .flatMap(EventParseUtils::parseTime)
            .ifPresent(start -> Stream.concat(
                    master.getProperties(Property.RRULE).stream().filter(RRule.class::isInstance).map(rule -> ((RRule<?>) rule).getRecur()),
                    master.getProperties(Property.EXRULE).stream().filter(ExRule.class::isInstance).map(rule -> ((ExRule<?>) rule).getRecur()))
                .filter(recur -> !RecurSkipGuard.canExpand(recur, start, walkStart, walkEnd))
                .findAny()
                .ifPresent(recur -> {
                    throw new IllegalArgumentException("Cannot expand " + recur + " from " + start + " over " + walkStart + " - " + walkEnd);
                }));
    }

    /**
     * A span too large to be subtracted throws a {@link DateTimeException}: the occurrence is not looked up.
     */
    private static Instant minusAbsolute(ZonedDateTime dateTime, TemporalAmount span) {
        return switch (span) {
            case Duration duration -> dateTime.minus(duration.abs()).toInstant();
            case java.time.Period datePeriod -> dateTime.minus(datePeriod.isNegative() ? datePeriod.negated() : datePeriod).toInstant();
            default -> dateTime.toInstant();
        };
    }

    /**
     * ical4j starts its expansion at the start of the period minus the span of the event, to find the occurrences
     * overlapping the period. The span of an event ending before it starts moves that start past the occurrence.
     * ical4j keeps an occurrence ending strictly after the start of the period: an extra day keeps the occurrence starting
     * on the first day of the period, whose end is the start of the period moved back by the span.
     */
    private Period withSpanLookBack(Period period) {
        TemporalAmount span = span();
        boolean negative = switch (span) {
            case Duration duration -> duration.isNegative();
            case java.time.Period datePeriod -> datePeriod.isNegative();
            default -> false;
        };
        if (!negative) {
            return period;
        }
        return new Period(period.getStart().plus(span).minus(ONE_DAY), period.getEnd());
    }

    private TemporalAmount span() {
        Optional<net.fortuna.ical4j.model.property.Duration> duration = master.getProperty(Property.DURATION);
        if (duration.isPresent()) {
            return duration.get().getDuration();
        }
        Optional<DtEnd<Temporal>> end = master.getProperty(Property.DTEND);
        return end.flatMap(dtEnd -> spanUntil(dtEnd))
            .orElse(Duration.ZERO);
    }

    /**
     * Empty for an end that cannot be read or compared to the start: it tells nothing of a negative span.
     */
    private Optional<TemporalAmount> spanUntil(DtEnd<Temporal> dtEnd) {
        try {
            return Optional.ofNullable(dtEnd.getDate())
                .map(end -> TemporalAmountAdapter.between(master.getDateTimeStart().getDate(), end).getDuration());
        } catch (DateTimeException exception) {
            return Optional.empty();
        }
    }

    private static Instant toInstant(Temporal recurrenceDate, ZoneId floatingZone) {
        return temporalToZonedDateTime(recurrenceDate, floatingZone)
            .map(ZonedDateTime::toInstant)
            .orElseThrow(() -> new IllegalArgumentException("Unsupported recurrence date type: " + recurrenceDate));
    }

    private Period datetimePeriod(Instant recurrenceDate) {
        // When DTSTART is a floating LocalDateTime (e.g. TZID=UTC stripped by relaxed parsing),
        // ical4j's TemporalComparator cannot compare LocalDateTime with ZonedDateTime.
        // Use a LocalDateTime period so all temporals stay the same type.
        if (master.getDateTimeStart().getDate() instanceof LocalDateTime) {
            LocalDateTime ldt = recurrenceDate.atZone(ZoneOffset.UTC)
                .toLocalDate()
                .atStartOfDay();
            return new Period(ldt, ldt.plusDays(1));
        }
        // Widened by a day on each side: floating occurrences, read in the master's zone, may lie on another UTC day
        ZonedDateTime startOfDay = recurrenceDate.atZone(ZoneOffset.UTC)
            .toLocalDate()
            .atStartOfDay(ZoneOffset.UTC);
        return new Period(startOfDay.minusDays(1), startOfDay.plusDays(2));
    }
}
