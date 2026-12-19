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

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.function.Function;

import net.fortuna.ical4j.model.TemporalComparator;
import net.fortuna.ical4j.util.TimeZones;

/**
 * Values looked up by date as ical4j compares dates. {@link TemporalComparator} reads floating dates in the default zone
 * when it compares them to other ones: dates it finds equal are always at the same instant in that zone.
 */
final class TemporalIndex<T> {
    private static final ZoneId COMPARISON_ZONE = TimeZones.getDefault().toZoneId();

    static <T> TemporalIndex<T> of(Collection<T> values, Function<T, Temporal> date) {
        NavigableMap<Instant, List<T>> valuesByInstant = new TreeMap<>();
        values.forEach(value -> valuesByInstant.computeIfAbsent(toInstant(date.apply(value)), instant -> new ArrayList<>(1))
            .add(value));
        return new TemporalIndex<>(valuesByInstant, date);
    }

    static Instant toInstant(Temporal date) {
        return switch (date) {
            case Instant instant -> instant;
            case OffsetDateTime dateTime -> dateTime.toInstant();
            case ZonedDateTime dateTime -> dateTime.toInstant();
            case LocalDateTime dateTime -> dateTime.atZone(COMPARISON_ZONE).toInstant();
            case LocalDate day -> day.atStartOfDay().atZone(COMPARISON_ZONE).toInstant();
            default -> throw new IllegalArgumentException("Unsupported date type: " + date.getClass());
        };
    }

    private final NavigableMap<Instant, List<T>> valuesByInstant;
    private final Function<T, Temporal> date;

    private TemporalIndex(NavigableMap<Instant, List<T>> valuesByInstant, Function<T, Temporal> date) {
        this.valuesByInstant = valuesByInstant;
        this.date = date;
    }

    boolean isEmpty() {
        return valuesByInstant.isEmpty();
    }

    boolean contains(Temporal searched) {
        return !isEmpty()
            && valuesByInstant.getOrDefault(toInstant(searched), List.of()).stream()
                .anyMatch(value -> TemporalComparator.INSTANCE.compare(searched, date.apply(value)) == 0);
    }

    /**
     * The values of the same instant are kept in the order they were given.
     */
    List<T> between(Instant from, Instant to) {
        return valuesByInstant.subMap(from, true, to, true).values().stream()
            .flatMap(List::stream)
            .toList();
    }
}
