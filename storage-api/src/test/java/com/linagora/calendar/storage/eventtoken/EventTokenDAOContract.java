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

package com.linagora.calendar.storage.eventtoken;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.james.core.Username;
import org.apache.james.util.concurrency.ConcurrentTestRunner;
import org.apache.james.utils.UpdatableTickingClock;
import org.junit.jupiter.api.Test;

import com.linagora.calendar.storage.CalendarURL;
import com.linagora.calendar.storage.OpenPaaSId;

import reactor.core.publisher.Flux;

public interface EventTokenDAOContract {

    CalendarURL CALENDAR_URL = new CalendarURL(new OpenPaaSId("5f50a663bdaffe002629099c"), new OpenPaaSId("5f50a663bdaffe002629099c"));
    CalendarURL OTHER_CALENDAR_URL = new CalendarURL(new OpenPaaSId("5f50a663bdaffe002629099c"), new OpenPaaSId("6a1b2c3d4e5f600000000001"));
    String EVENT_ID = "sabredav-bbc9219b-e21b-4797-b1fb-7480bb1c80fc";
    String OTHER_EVENT_ID = "sabredav-0d6a7b7e-3a2f-4c4e-9d0e-2f1b9a5c6d7e";
    Username CREATOR = Username.of("alice@domain.tld");
    Username OTHER_CREATOR = Username.of("bob@domain.tld");

    EventTokenDAO testee();

    UpdatableTickingClock clock();

    default EventToken eventToken(CalendarURL calendarURL, String eventId, Duration validity) {
        return eventToken(calendarURL, eventId, CREATOR, validity);
    }

    default EventToken eventToken(CalendarURL calendarURL, String eventId, Username creator, Duration validity) {
        return EventToken.builder()
            .id(EventTokenId.generate())
            .calendarURL(calendarURL)
            .eventId(eventId)
            .right(EventTokenRight.VIEW)
            .creator(creator)
            .expiration(clock().instant().plus(validity))
            .build();
    }

    @Test
    default void findByIdShouldReturnInsertedToken() {
        // Given a token valid for one day was stored
        EventToken eventToken = eventToken(CALENDAR_URL, EVENT_ID, Duration.ofDays(1));
        testee().insert(eventToken).block();

        // When it is looked up by its id
        EventToken found = testee().findById(eventToken.id()).block();

        // Then every field of the stored token is returned
        assertThat(found).isEqualTo(eventToken);
    }

    @Test
    default void findByIdShouldReturnEmptyWhenTokenIsUnknown() {
        // Given no token was stored

        // When an arbitrary id is looked up
        // Then nothing is returned
        assertThat(testee().findById(EventTokenId.generate()).blockOptional()).isEmpty();
    }

    @Test
    default void findByIdShouldReturnEmptyOnceTokenIsExpired() {
        // Given a token valid for one day was stored
        EventToken eventToken = eventToken(CALENDAR_URL, EVENT_ID, Duration.ofDays(1));
        testee().insert(eventToken).block();

        // When the expiration instant is reached
        clock().setInstant(eventToken.expiration().orElseThrow());

        // Then the token can no longer be found
        assertThat(testee().findById(eventToken.id()).blockOptional()).isEmpty();
    }

    @Test
    default void tokenWithoutExpirationShouldRemainValid() {
        // Given a token without expiration was stored
        EventToken eventToken = EventToken.builder()
            .id(EventTokenId.generate())
            .calendarURL(CALENDAR_URL)
            .eventId(EVENT_ID)
            .right(EventTokenRight.VIEW)
            .creator(CREATOR)
            .build();
        testee().insert(eventToken).block();

        // When a hundred years went by
        clock().setInstant(clock().instant().plus(Duration.ofDays(36500)));

        // Then the token can still be found and listed, still without expiration
        assertThat(testee().findById(eventToken.id()).block()).isEqualTo(eventToken);
        assertThat(testee().listByEvent(CALENDAR_URL, EVENT_ID, CREATOR).collectList().block())
            .containsExactly(eventToken);
    }

    @Test
    default void listByEventShouldReturnOnlyValidTokensOfThatEventCreatedByTheCreator() {
        // Given two tokens the creator created for the event, one valid for an hour and one for a week,
        // a token another user created for the same event, and tokens of the creator for another event
        // of the same calendar and for the same event id in another calendar
        EventToken shortLived = eventToken(CALENDAR_URL, EVENT_ID, Duration.ofHours(1));
        EventToken longLived = eventToken(CALENDAR_URL, EVENT_ID, Duration.ofDays(7));
        testee().insert(shortLived).block();
        testee().insert(longLived).block();
        testee().insert(eventToken(CALENDAR_URL, EVENT_ID, OTHER_CREATOR, Duration.ofDays(7))).block();
        testee().insert(eventToken(CALENDAR_URL, OTHER_EVENT_ID, Duration.ofDays(7))).block();
        testee().insert(eventToken(OTHER_CALENDAR_URL, EVENT_ID, Duration.ofDays(7))).block();

        // When the short-lived one expires and the creator lists the tokens of the event
        clock().setInstant(clock().instant().plus(Duration.ofHours(2)));

        // Then only its still valid token of that event is returned
        assertThat(testee().listByEvent(CALENDAR_URL, EVENT_ID, CREATOR).collectList().block())
            .containsExactly(longLived);
    }

    @Test
    default void deleteShouldRevokeToken() {
        // Given a token was stored
        EventToken eventToken = eventToken(CALENDAR_URL, EVENT_ID, Duration.ofDays(1));
        testee().insert(eventToken).block();

        // When it is deleted
        testee().delete(eventToken.id()).block();

        // Then it can neither be found nor listed anymore
        assertThat(testee().findById(eventToken.id()).blockOptional()).isEmpty();
        assertThat(testee().listByEvent(CALENDAR_URL, EVENT_ID, CREATOR).collectList().block()).isEmpty();
    }

    @Test
    default void deleteShouldNotAffectOtherTokens() {
        // Given two tokens of the same event were stored
        EventToken deleted = eventToken(CALENDAR_URL, EVENT_ID, Duration.ofDays(1));
        EventToken kept = eventToken(CALENDAR_URL, EVENT_ID, Duration.ofDays(1));
        testee().insert(deleted).block();
        testee().insert(kept).block();

        // When one of them is deleted
        testee().delete(deleted.id()).block();

        // Then the other one is still listed
        assertThat(testee().listByEvent(CALENDAR_URL, EVENT_ID, CREATOR).collectList().block())
            .containsExactly(kept);
    }

    @Test
    default void deleteShouldSucceedWhenTokenIsUnknown() {
        // Given no token was stored

        // When an arbitrary id is deleted
        // Then no error is raised
        testee().delete(EventTokenId.generate()).block();
    }

    @Test
    default void incrementAddedAttendeeCountShouldIncrementUntilTheLimit() {
        // Given a stored token
        EventToken eventToken = eventToken(CALENDAR_URL, EVENT_ID, Duration.ofDays(1));
        testee().insert(eventToken).block();

        // When its count of added attendees is incremented four times against a limit of three
        List<Boolean> incremented = Flux.range(0, 4)
            .concatMap(any -> testee().incrementAddedAttendeeCount(eventToken.id(), 3))
            .collectList()
            .block();

        // Then the first three increments succeed and the fourth one is refused
        assertThat(incremented).containsExactly(true, true, true, false);
    }

    @Test
    default void decrementAddedAttendeeCountShouldAllowOneMoreIncrement() {
        // Given a token whose count of added attendees reached the limit
        EventToken eventToken = eventToken(CALENDAR_URL, EVENT_ID, Duration.ofDays(1));
        testee().insert(eventToken).block();
        testee().incrementAddedAttendeeCount(eventToken.id(), 1).block();

        // When its count is decremented
        testee().decrementAddedAttendeeCount(eventToken.id()).block();

        // Then it can be incremented once more, and only once
        assertThat(testee().incrementAddedAttendeeCount(eventToken.id(), 1).block()).isTrue();
        assertThat(testee().incrementAddedAttendeeCount(eventToken.id(), 1).block()).isFalse();
    }

    @Test
    default void decrementAddedAttendeeCountShouldNotGoBelowZero() {
        // Given a token through which no attendee was added
        EventToken eventToken = eventToken(CALENDAR_URL, EVENT_ID, Duration.ofDays(1));
        testee().insert(eventToken).block();

        // When its count is decremented
        testee().decrementAddedAttendeeCount(eventToken.id()).block();

        // Then the count stayed at zero: it reaches the limit after one increment
        assertThat(testee().incrementAddedAttendeeCount(eventToken.id(), 1).block()).isTrue();
        assertThat(testee().incrementAddedAttendeeCount(eventToken.id(), 1).block()).isFalse();
    }

    @Test
    default void incrementAddedAttendeeCountShouldReturnFalseWhenTokenIsUnknown() {
        // Given no token was stored

        // When the count of an arbitrary id is incremented
        // Then it is refused
        assertThat(testee().incrementAddedAttendeeCount(EventTokenId.generate(), 16).block()).isFalse();
    }

    @Test
    default void incrementAddedAttendeeCountShouldNotGoPastTheLimitUnderConcurrency() throws Exception {
        // Given a stored token
        EventToken eventToken = eventToken(CALENDAR_URL, EVENT_ID, Duration.ofDays(1));
        testee().insert(eventToken).block();
        AtomicInteger incremented = new AtomicInteger();

        // When its count is incremented by a hundred concurrent requests against a limit of sixteen
        ConcurrentTestRunner.builder()
            .reactorOperation((threadNumber, step) -> testee().incrementAddedAttendeeCount(eventToken.id(), 16)
                .filter(Boolean::booleanValue)
                .doOnNext(any -> incremented.incrementAndGet())
                .then())
            .threadCount(100)
            .operationCount(1)
            .runSuccessfullyWithin(Duration.ofMinutes(1));

        // Then exactly sixteen increments succeed
        assertThat(incremented.get()).isEqualTo(16);
    }
}
