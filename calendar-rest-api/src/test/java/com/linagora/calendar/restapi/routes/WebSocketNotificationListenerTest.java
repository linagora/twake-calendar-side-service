/********************************************************************
 *  As a subpart of Twake Mail, this file is edited by Linagora.    *
 *                                                                  *
 *  This file is subject to the Affero Gnu Public License           *
 *  version 3.                                                      *
 ********************************************************************/

package com.linagora.calendar.restapi.routes;

import static net.javacrumbs.jsonunit.assertj.JsonAssertions.assertThatJson;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.james.core.Username;
import org.apache.james.events.Event;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.linagora.calendar.dav.CalDavClient;
import com.linagora.calendar.dav.CalendarNotFoundException;
import com.linagora.calendar.dav.CardDavClient;
import com.linagora.calendar.dav.DavClientException;
import com.linagora.calendar.dav.SyncToken;
import com.linagora.calendar.storage.AddressBookChangeEvent;
import com.linagora.calendar.storage.AddressBookListChangedEvent.ChangeType;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.CalendarChangeEvent;
import com.linagora.calendar.storage.CalendarURL;
import com.linagora.calendar.storage.OpenPaaSId;

import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

class WebSocketNotificationListenerTest {

    @ParameterizedTest
    @EnumSource(ChangeType.class)
    void addressBookListChangeMessageShouldSerializeWithoutSyncToken(ChangeType changeType) throws Exception {
        AddressBookURL addressBookURL = new AddressBookURL(new OpenPaaSId("base-id"), "contacts");

        String serialized = new DefaultWebSocketNotificationListener.AddressBookListChangeMessage(addressBookURL, changeType)
            .serialize();

        assertThatJson(serialized).isEqualTo("""
            {
                "addressBookList": {
                    "{change}": ["/addressbooks/base-id/contacts"]
                }
            }
            """.replace("{change}", changeType.name().toLowerCase(Locale.ROOT)));
    }

    @Test
    void addressBookChangeMessageShouldSerializeSyncToken() throws Exception {
        AddressBookURL addressBookURL = new AddressBookURL(new OpenPaaSId("base-id"), "contacts");

        String serialized = new WebSocketNotificationListener.AddressBookChangeMessage(addressBookURL, new SyncToken("2"))
            .serialize();

        assertThatJson(serialized).isEqualTo("""
            {
              "/addressbooks/base-id/contacts": {
                "syncToken": "2"
              }
            }
            """);
    }

    @Nested
    class SyncTokenRetrievalTest {
        private static final Username USER = Username.of("bob@open-paas.org");
        private static final CalendarURL CALENDAR = CalendarURL.from(new OpenPaaSId("base-id"));
        private static final AddressBookURL ADDRESS_BOOK = new AddressBookURL(new OpenPaaSId("base-id"), "contacts");

        private final CalDavClient calDavClient = mock(CalDavClient.class);
        private final CardDavClient cardDavClient = mock(CardDavClient.class);
        private final Sinks.Many<WebsocketRoute.WebsocketMessage> outbound = WebsocketRoute.boundedSink();
        private final WebSocketNotificationListener testee = new WebSocketNotificationListener(outbound, calDavClient, cardDavClient, USER);

        @Test
        void calendarChangeShouldBeNotifiedWhenTheDavServerFailsOnce() {
            when(calDavClient.retrieveSyncToken(USER, CALENDAR))
                .thenReturn(failingFirst(1, new DavClientException("Status: 503"), new SyncToken("token")));

            Mono.from(testee.reactiveEvent(new CalendarChangeEvent(Event.EventId.random(), CALENDAR))).block();

            assertThat(sentMessages())
                .containsExactly(new WebSocketNotificationListener.CalendarChangeMessage(CALENDAR, new SyncToken("token")));
        }

        @Test
        void addressBookChangeShouldBeNotifiedWhenTheDavServerFailsOnce() {
            when(cardDavClient.retrieveSyncToken(USER, ADDRESS_BOOK))
                .thenReturn(failingFirst(1, new DavClientException("Status: 503"), new SyncToken("token")));

            Mono.from(testee.reactiveEvent(new AddressBookChangeEvent(Event.EventId.random(), ADDRESS_BOOK))).block();

            assertThat(sentMessages())
                .containsExactly(new WebSocketNotificationListener.AddressBookChangeMessage(ADDRESS_BOOK, new SyncToken("token")));
        }

        @Test
        void calendarChangeShouldNotFailTheEventBusWhenTheDavServerKeepsFailing() {
            when(calDavClient.retrieveSyncToken(USER, CALENDAR))
                .thenReturn(Mono.error(new DavClientException("Status: 503")));

            assertThatCode(() -> Mono.from(testee.reactiveEvent(new CalendarChangeEvent(Event.EventId.random(), CALENDAR))).block())
                .doesNotThrowAnyException();
            assertThat(sentMessages()).isEmpty();
        }

        @Test
        void calendarChangeShouldNotRetryWhenTheCalendarIsNotFound() {
            AtomicInteger calls = new AtomicInteger();
            when(calDavClient.retrieveSyncToken(USER, CALENDAR))
                .thenReturn(Mono.defer(() -> {
                    calls.incrementAndGet();
                    return Mono.error(new CalendarNotFoundException(CALENDAR));
                }));

            Mono.from(testee.reactiveEvent(new CalendarChangeEvent(Event.EventId.random(), CALENDAR))).block();

            assertThat(calls).hasValue(1);
        }

        private Mono<SyncToken> failingFirst(int failures, RuntimeException failure, SyncToken token) {
            AtomicInteger calls = new AtomicInteger();
            return Mono.defer(() -> calls.incrementAndGet() <= failures ? Mono.error(failure) : Mono.just(token));
        }

        private List<WebsocketRoute.WebsocketMessage> sentMessages() {
            outbound.tryEmitComplete();
            return outbound.asFlux().collectList().block();
        }
    }
}
