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
import java.time.temporal.Temporal;
import java.util.EnumSet;
import java.util.Set;
import java.util.Spliterator;

import net.fortuna.ical4j.model.Period;
import net.fortuna.ical4j.model.Recur;
import net.fortuna.ical4j.model.TemporalComparator;
import net.fortuna.ical4j.transform.recurrence.Frequency;

/**
 * A rule expanded over several periods. With a COUNT, ical4j walks every period of the rule from its seed at each
 * expansion. Here a single walk, continued as needed, tells where the COUNT ends: the rule is then expanded without COUNT,
 * until that end, which lets ical4j skip to the expanded period.
 *
 * <p>The walk only goes up to the first occurrence past the expanded period: as for the expansion itself, the caller has
 * to check {@link RecurSkipGuard#canExpand} first. Not thread safe.
 */
final class SharedRecur {
    private static final Set<Frequency> FINER_THAN_DAILY = EnumSet.of(Frequency.SECONDLY, Frequency.MINUTELY, Frequency.HOURLY);
    private static final int NO_MAX_COUNT = -1;

    private final Recur<Temporal> recur;
    private final Temporal seed;
    private boolean countCanBeReplaced;
    private Spliterator<Temporal> walk;
    private Temporal lastWalked;
    private Recur<Temporal> recurWithoutCount;
    private Recur<Temporal> recurUntilLastOccurrence;

    SharedRecur(Recur<Temporal> recur, Temporal seed) {
        this.recur = recur;
        this.seed = seed;
        this.countCanBeReplaced = recur.getCount() > 0 && RecurSkipGuard.canWalkPastExpandedPeriod(recur);
    }

    /**
     * A rule having the same occurrences as the original one over the period.
     */
    Recur<Temporal> over(Period<Temporal> period) {
        if (!countCanBeReplaced || !canSkipTo(period)) {
            return recur;
        }
        try {
            Recur<Temporal> rewritten = withoutCount(period.getEnd());
            return canSkipToEndOf(period, rewritten) ? rewritten : recur;
        } catch (RuntimeException e) {
            // Let the expansion of the original rule report it
            countCanBeReplaced = false;
            return recur;
        }
    }

    /**
     * ical4j subtracts a period of the rule from the start of the expanded period to skip to it.
     */
    private boolean canSkipTo(Period<Temporal> period) {
        return !(period.getStart() instanceof LocalDate && FINER_THAN_DAILY.contains(recur.getFrequency()));
    }

    /**
     * {@link RecurSkipGuard} was only asked about the rule with its COUNT, for which ical4j does not skip. The end of the
     * period is checked rather than its start: ical4j never skips past it, whatever the span of the event.
     */
    private boolean canSkipToEndOf(Period<Temporal> period, Recur<Temporal> rewritten) {
        return RecurSkipGuard.canExpand(rewritten, seed, period.getEnd(), period.getEnd());
    }

    private Recur<Temporal> withoutCount(Temporal end) {
        if (walk == null) {
            recurWithoutCount = new Recur.Builder<>(recur).count(null).build();
            walk = recur.getDatesAsStream(seed, seed, Instant.MAX, NO_MAX_COUNT).spliterator();
        }
        while (countCanBeReplaced && recurUntilLastOccurrence == null && (lastWalked == null || compare(lastWalked, end) <= 0)) {
            // May advance without giving an occurrence: ical4j skips the candidates preceding the seed
            if (!walk.tryAdvance(this::walked)) {
                recurUntilLastOccurrence = lastWalked == null ? recur : new Recur.Builder<>(recur).count(null).until(lastWalked).build();
            }
        }
        if (!countCanBeReplaced) {
            return recur;
        }
        return recurUntilLastOccurrence == null ? recurWithoutCount : recurUntilLastOccurrence;
    }

    private void walked(Temporal occurrence) {
        if (lastWalked != null && compare(lastWalked, occurrence) >= 0) {
            // Which occurrences ical4j counts then depends on the expanded period
            countCanBeReplaced = false;
        }
        lastWalked = occurrence;
    }

    private static int compare(Temporal a, Temporal b) {
        return TemporalComparator.INSTANCE.compare(a, b);
    }
}
