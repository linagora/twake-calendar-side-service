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

package com.linagora.calendar.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import net.fortuna.ical4j.model.Calendar;
import net.fortuna.ical4j.model.Component;
import net.fortuna.ical4j.model.Parameter;
import net.fortuna.ical4j.model.Property;
import net.fortuna.ical4j.model.TimeZone;
import net.fortuna.ical4j.model.TimeZoneRegistry;
import net.fortuna.ical4j.model.component.VEvent;
import net.fortuna.ical4j.model.component.VTimeZone;
import net.fortuna.ical4j.model.parameter.FmtType;
import net.fortuna.ical4j.model.parameter.PartStat;
import net.fortuna.ical4j.model.parameter.XParameter;
import net.fortuna.ical4j.model.property.Attach;
import net.fortuna.ical4j.model.property.XProperty;
import net.fortuna.ical4j.model.property.immutable.ImmutableMethod;


class CalendarUtilTest {
    @ParameterizedTest
    @ValueSource(strings = {"BEFORE", "IN_VEVENT", "IN_VALARM"})
    void renderingShouldKeepABackslashNOfANonTextExtensionOnItsLine(String place) {
        String property = "X-FOO;VALUE=URI:file:///share/new\\notes";
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            %s
            BEGIN:VEVENT
            UID:a
            DTSTART:20260401T100000Z
            %s
            BEGIN:VALARM
            TRIGGER:-PT15M
            ACTION:DISPLAY
            %s
            END:VALARM
            END:VEVENT
            END:VCALENDAR
            """.formatted(place.equals("BEFORE") ? property : "PRODID:x", place.equals("IN_VEVENT") ? property : "SUMMARY:x", place.equals("IN_VALARM") ? property : "DESCRIPTION:x");

        String rendered = CalendarUtil.parseIcs(ics).toString();

        assertThat(rendered).contains(property);
        assertThat(CalendarUtil.parseIcs(rendered).toString()).isEqualTo(rendered);
    }

    @Test
    void renderingShouldKeepABackslashNOfANonTextUnknownPropertyWithoutXPrefixOnItsLine() {
        // Given an event carrying an unknown property, without the X- prefix, whose DATE value holds a backslash-n
        String property = "UEXDATE;VALUE=DATE:ID:recurri\\nng-ui.comb@example.com";
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:a
            DTSTART:20260401T100000Z
            %s
            END:VEVENT
            END:VCALENDAR
            """.formatted(property);

        // When the parsed calendar is rendered
        String rendered = CalendarUtil.parseIcs(ics).toString();

        // Then the property is written back as received, and the rendering parses back to itself
        assertThat(rendered).contains(property);
        assertThat(CalendarUtil.parseIcs(rendered).toString()).isEqualTo(rendered);
    }

    @Test
    void textExtensionsShouldStillBeDecoded() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:a
            X-FOO:first\\nsecond
            X-BAR;VALUE=TEXT:first\\nsecond
            END:VEVENT
            END:VCALENDAR
            """;

        Component event = CalendarUtil.parseIcs(ics).getComponents().getFirst();

        assertThat(event.getProperty("X-FOO").orElseThrow().getValue()).isEqualTo("first\nsecond");
        assertThat(event.getProperty("X-BAR").orElseThrow().getValue()).isEqualTo("first\nsecond");
    }


    private static final String ICS_WITHOUT_METHOD = """
        BEGIN:VCALENDAR
        VERSION:2.0
        PRODID:-//Twake Calendar//Public Booking//EN
        BEGIN:VEVENT
        UID:8e4d5652-3525-4511-b660-1873ba3df559
        DTSTAMP:20260707T094407Z
        DTSTART:20260710T150000Z
        SUMMARY:Test
        END:VEVENT
        END:VCALENDAR
        """;

    private static final String ICS_WITH_TIMEZONE_TEMPLATE = """
        BEGIN:VCALENDAR
        VERSION:2.0
        PRODID:-//Sabre//Sabre VObject 5.0.0//EN
        CALSCALE:GREGORIAN
        BEGIN:VTIMEZONE
        TZID:%s
        BEGIN:DAYLIGHT
        TZOFFSETFROM:+0100
        TZOFFSETTO:+0200
        TZNAME:CEST
        DTSTART:19700329T020000
        RRULE:FREQ=YEARLY;BYMONTH=3;BYDAY=-1SU
        END:DAYLIGHT
        BEGIN:STANDARD
        TZOFFSETFROM:+0200
        TZOFFSETTO:+0100
        TZNAME:CET
        DTSTART:19701025T030000
        RRULE:FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU
        END:STANDARD
        END:VTIMEZONE
        BEGIN:VEVENT
        UID:00000000-0000-0000-0000-000000000001
        DTSTAMP:20261023T113502Z
        DTSTART;TZID=%s:20261026T114500
        DTEND;TZID=%s:20261026T123000
        SUMMARY:Test
        END:VEVENT
        END:VCALENDAR
        """;

    private static final String ICS_WITH_UNKNOWN_PROPERTY = """
        BEGIN:VCALENDAR
        VERSION:2.0
        BEGIN:VEVENT
        UID:event-1
        DTSTART:20251020T100000Z
        MSUMARY:All day
        END:VEVENT
        BEGIN:VEVENT
        UID:event-2
        DTSTART:20251021T100000Z
        SUMMARY:Other
        END:VEVENT
        END:VCALENDAR
        """;

    private static final String ICS_WITH_MIN_MAX_VERSION = """
        BEGIN:VCALENDAR
        VERSION:1.0;2.0
        PRODID:-//Test//EN
        BEGIN:VEVENT
        UID:a
        DTSTART:20251020T100000Z
        END:VEVENT
        END:VCALENDAR
        """;

    private static String icsWithTimezone(String tzId) {
        return ICS_WITH_TIMEZONE_TEMPLATE.formatted(tzId, tzId, tzId);
    }

    private static Instant start(Calendar calendar) {
        VEvent vEvent = (VEvent) calendar.getComponent(Component.VEVENT).orElseThrow();
        return ((ZonedDateTime) vEvent.getDateTimeStart().getDate()).toInstant();
    }

    @Test
    void parseIcsShouldNotExhaustTimezoneIdPool() {
        // ical4j allocates one id per registered VTIMEZONE out of a pool of 1500, released only once
        // the registry is garbage collected. Parsed calendars reference their registry, so retaining them pins those ids.
        List<Calendar> retainedCalendars = new ArrayList<>();

        assertThatCode(() -> {
            for (int i = 0; i < 2000; i++) {
                retainedCalendars.add(CalendarUtil.parseIcs(icsWithTimezone("Europe/Paris")));
            }
        }).doesNotThrowAnyException();
        assertThat(retainedCalendars).hasSize(2000);
    }

    @Test
    void parseIcsShouldResolveKnownTimezone() {
        Calendar calendar = CalendarUtil.parseIcs(icsWithTimezone("Europe/Paris"));

        assertThat(start(calendar)).isEqualTo(Instant.parse("2026-10-26T10:45:00Z"));
    }

    @Test
    void parseIcsShouldResolveWindowsTimezoneAlias() {
        Calendar calendar = CalendarUtil.parseIcs(icsWithTimezone("Romance Standard Time"));

        assertThat(start(calendar)).isEqualTo(Instant.parse("2026-10-26T10:45:00Z"));
    }

    @Test
    void parseIcsShouldResolveCustomTimezoneFromItsDefinition() {
        Calendar calendar = CalendarUtil.parseIcs(icsWithTimezone("Custom Linagora Time"));

        assertThat(start(calendar)).isEqualTo(Instant.parse("2026-10-26T10:45:00Z"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Europe/Paris", "Romance Standard Time"})
    void parseIcsShouldResolveAGloballyKnownTimezoneToItsGlobalZone(String tzId) {
        Calendar calendar = CalendarUtil.parseIcs(icsWithTimezone(tzId));
        VEvent vEvent = (VEvent) calendar.getComponent(Component.VEVENT).orElseThrow();

        assertSoftly(softly -> {
            softly.assertThat(((ZonedDateTime) vEvent.getDateTimeStart().getDate()).getZone())
                .isEqualTo(TimeZoneRegistry.getGlobalZoneId(tzId));
            softly.assertThat(vEvent.getDateTimeStart().getValue()).isEqualTo("20261026T114500");
            softly.assertThat(vEvent.getDateTimeEnd().getValue()).isEqualTo("20261026T123000");
        });
    }

    @Test
    void parseIcsShouldResolveATimezoneWithoutVTimezoneNextToAKnownOne() {
        Calendar calendar = CalendarUtil.parseIcs(icsWithTimezone("Europe/Paris")
            .replace("DTEND;TZID=Europe/Paris:20261026T123000", "DTEND;TZID=Asia/Tokyo:20261026T193000"));
        VEvent vEvent = (VEvent) calendar.getComponent(Component.VEVENT).orElseThrow();

        assertThat(((ZonedDateTime) vEvent.getDateTimeEnd().getDate()).toInstant())
            .isEqualTo(Instant.parse("2026-10-26T10:30:00Z"));
    }

    @Test
    void parseIcsShouldResolveKnownAndCustomTimezonesOfTheSameCalendar() {
        String customZone = icsWithTimezone("Custom Linagora Time");
        String vTimezone = customZone.substring(customZone.indexOf("BEGIN:VTIMEZONE"), customZone.indexOf("BEGIN:VEVENT"));
        Calendar calendar = CalendarUtil.parseIcs(icsWithTimezone("Europe/Paris")
            .replace("BEGIN:VEVENT", vTimezone + "BEGIN:VEVENT")
            .replace("DTEND;TZID=Europe/Paris", "DTEND;TZID=Custom Linagora Time"));
        VEvent vEvent = (VEvent) calendar.getComponent(Component.VEVENT).orElseThrow();

        assertSoftly(softly -> {
            softly.assertThat(((ZonedDateTime) vEvent.getDateTimeStart().getDate()).getZone())
                .isEqualTo(TimeZoneRegistry.getGlobalZoneId("Europe/Paris"));
            softly.assertThat(((ZonedDateTime) vEvent.getDateTimeEnd().getDate()).toInstant())
                .isEqualTo(Instant.parse("2026-10-26T11:30:00Z"));
        });
    }

    private static String icsWithObservanceRule(String dtStart, String rRule) {
        return """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VTIMEZONE
            TZID:Custom/Zone
            BEGIN:STANDARD
            TZOFFSETFROM:+0200
            TZOFFSETTO:+0100
            DTSTART:%s
            RRULE:%s
            END:STANDARD
            BEGIN:DAYLIGHT
            TZOFFSETFROM:+0100
            TZOFFSETTO:+0200
            DTSTART:%s
            RRULE:FREQ=YEARLY;BYMONTH=3;BYDAY=-1SU
            END:DAYLIGHT
            END:VTIMEZONE
            BEGIN:VEVENT
            UID:00000000-0000-0000-0000-000000000001
            DTSTART:20261026T114500Z
            SUMMARY:Test
            END:VEVENT
            END:VCALENDAR
            """.formatted(dtStart, rRule, dtStart);
    }

    @Test
    @Timeout(value = 2, unit = TimeUnit.SECONDS)
    void parseIcsShouldNotExpandSubDailyVTimezoneObservances() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VTIMEZONE
            TZID:Custom/Zone
            BEGIN:STANDARD
            TZOFFSETFROM:+0200
            TZOFFSETTO:+0100
            DTSTART:19701025T030000
            RRULE:FREQ=MINUTELY
            END:STANDARD
            END:VTIMEZONE
            END:VCALENDAR
            """;

        assertThatCode(() -> CalendarUtil.parseIcs(ics)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Europe/Paris", "Custom/Zone"})
    @Timeout(value = 2, unit = TimeUnit.SECONDS)
    void parseIcsShouldNotExpandSubDailyObservancesOfAZoneWithSeveralStandardTimes(String tzId) {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VTIMEZONE
            TZID:%s
            BEGIN:STANDARD
            TZOFFSETFROM:+0200
            TZOFFSETTO:+0100
            DTSTART:19701025T030000
            RRULE:FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU
            END:STANDARD
            BEGIN:STANDARD
            TZOFFSETFROM:+0200
            TZOFFSETTO:+0100
            DTSTART:20250101T000000
            RRULE:FREQ=MINUTELY
            END:STANDARD
            END:VTIMEZONE
            END:VCALENDAR
            """.formatted(tzId);

        assertThatCode(() -> CalendarUtil.parseIcs(ics)).doesNotThrowAnyException();
    }

    @Test
    void parseIcsShouldStillResolveACustomZoneWithSeveralStandardTimes() {
        Calendar calendar = CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VTIMEZONE
            TZID:Custom/Zone
            BEGIN:STANDARD
            TZOFFSETFROM:+0200
            TZOFFSETTO:+0100
            DTSTART:19701025T030000
            RRULE:FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU
            END:STANDARD
            BEGIN:STANDARD
            TZOFFSETFROM:+0300
            TZOFFSETTO:+0300
            DTSTART:20000101T000000
            END:STANDARD
            END:VTIMEZONE
            BEGIN:VEVENT
            UID:tz-1
            DTSTAMP:20250101T000000Z
            DTSTART;TZID=Custom/Zone:20250320T100000
            DURATION:PT1H
            END:VEVENT
            END:VCALENDAR
            """);

        VEvent vEvent = calendar.<VEvent>getComponent(Component.VEVENT).orElseThrow();
        assertThat(((ZonedDateTime) vEvent.getDateTimeStart().getDate()).toInstant())
            .isEqualTo(Instant.parse("2025-03-20T09:00:00Z"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "FREQ=SECONDLY",
        "FREQ=MINUTELY",
        "FREQ=HOURLY;BYMINUTE=0,30",
        "FREQ=DAILY",
        "FREQ=WEEKLY",
        "FREQ=YEARLY;BYHOUR=0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23",
        "FREQ=YEARLY;BYYEARDAY=1,2,3,4,5,6,7,8,9,10",
        "FREQ=MONTHLY;BYMONTHDAY=1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,26,27,28"})
    @Timeout(value = 2, unit = TimeUnit.SECONDS)
    void parseIcsShouldNotRegisterTimezoneWithTooManyTransitions(String rRule) {
        Calendar calendar = CalendarUtil.parseIcs(icsWithObservanceRule("16010101T030000", rRule));

        assertThat(CalendarUtil.CustomizedTimeZoneRegistry.hasBoundedObservances(
            (VTimeZone) calendar.getComponent(Component.VTIMEZONE).orElseThrow())).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU",
        "FREQ=YEARLY;BYMONTH=10;BYMONTHDAY=8,9,10,11,12,13,14;BYDAY=SU"})
    void parseIcsShouldRegisterRealWorldTimezonesSinceOutlookEpoch(String rRule) {
        Calendar calendar = CalendarUtil.parseIcs(icsWithObservanceRule("16010101T030000", rRule));

        assertThat(CalendarUtil.CustomizedTimeZoneRegistry.hasBoundedObservances(
            (VTimeZone) calendar.getComponent(Component.VTIMEZONE).orElseThrow())).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "FREQ=YEARLY;BYMONTH=10;BYDAY=SU;BYSETPOS=-1",
        "FREQ=YEARLY;BYMONTH=10",
        "FREQ=YEARLY;BYMONTH=10;BYMONTHDAY=-30;BYDAY=SU"})
    void parseIcsShouldNotFailOnObservancesIcal4jCannotTurnIntoRules(String rRule) {
        Calendar calendar = CalendarUtil.parseIcs(icsWithObservanceRule("19701025T030000", rRule));

        assertThat(calendar.getComponent(Component.VEVENT)).isPresent();
    }

    @Test
    void parseIcsShouldResolveCustomTimezoneSinceOutlookEpoch() {
        Calendar calendar = CalendarUtil.parseIcs(icsWithTimezone("Custom Linagora Time")
            .replace("DTSTART:19700329T020000", "DTSTART:16010325T020000")
            .replace("DTSTART:19701025T030000", "DTSTART:16011028T030000"));

        assertThat(start(calendar)).isEqualTo(Instant.parse("2026-10-26T10:45:00Z"));
    }

    @Test
    @Timeout(value = 10, unit = TimeUnit.SECONDS)
    void parseIcsShouldRegisterABoundedNumberOfCustomTimezones() {
        String vTimeZones = IntStream.range(0, 2000)
            .mapToObj(i -> """
                BEGIN:VTIMEZONE
                TZID:Custom/Zone-%d
                BEGIN:STANDARD
                TZOFFSETFROM:+0200
                TZOFFSETTO:+0100
                DTSTART:19701025T030000
                RRULE:FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU
                END:STANDARD
                END:VTIMEZONE
                """.formatted(i))
            .collect(Collectors.joining());
        String ics = "BEGIN:VCALENDAR\nVERSION:2.0\n" + vTimeZones + "END:VCALENDAR\n";

        // Each registered custom zone takes an id from a JVM wide pool of 1500: the next parse must still succeed
        assertThatCode(() -> CalendarUtil.parseIcs(ics)).doesNotThrowAnyException();
        assertThat(start(CalendarUtil.parseIcs(icsWithTimezone("Custom Linagora Time"))))
            .isEqualTo(Instant.parse("2026-10-26T10:45:00Z"));
    }

    private static String customVTimeZone(String tzId, String dtStart, String rRule) {
        return """
            BEGIN:VTIMEZONE
            TZID:%s
            BEGIN:STANDARD
            TZOFFSETFROM:+0200
            TZOFFSETTO:+0100
            DTSTART:%s
            RRULE:%s
            END:STANDARD
            END:VTIMEZONE
            """.formatted(tzId, dtStart, rRule);
    }

    private static CalendarUtil.CustomizedTimeZoneRegistry registryOf(String vTimeZones) {
        CalendarUtil.CustomizedTimeZoneRegistry registry = new CalendarUtil.CustomizedTimeZoneRegistry();
        CalendarUtil.parseIcs("BEGIN:VCALENDAR\nVERSION:2.0\n" + vTimeZones + "END:VCALENDAR\n")
            .<VTimeZone>getComponents(Component.VTIMEZONE)
            .forEach(vTimeZone -> registry.register(new TimeZone(vTimeZone)));
        return registry;
    }

    @Test
    @Timeout(value = 10, unit = TimeUnit.SECONDS)
    void parseIcsShouldBoundTheExpansionOfCustomTimezonesAcrossTheCalendar() {
        String vTimeZones = IntStream.range(0, 1000)
            .mapToObj(i -> customVTimeZone("Custom/Zone-" + i, "09850512T030000", "FREQ=YEARLY;BYDAY=-1SU"))
            .collect(Collectors.joining());
        String ics = "BEGIN:VCALENDAR\nVERSION:2.0\n" + vTimeZones + "END:VCALENDAR\n";

        assertThatCode(() -> CalendarUtil.parseIcs(ics)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "09850512T030000|FREQ=YEARLY;BYDAY=-1SU",
        "19730101T030000|FREQ=YEARLY;BYDAY=SU,MO,TU,WE,TH,FR,SA",
        "19730101T030000|FREQ=MONTHLY;BYDAY=SU,MO,TU,WE,TH,FR,SA",
        "19730101T030000|FREQ=YEARLY;BYDAY=SU,MO,TU,WE,TH,FR,SA;BYSETPOS=-1",
        "16010101T030000|FREQ=YEARLY"})
    void parseIcsShouldNotRegisterTimezoneWhoseExpansionVisitsTooManyCandidates(String dtStartAndRule) {
        String[] parts = dtStartAndRule.split("\\|");
        Calendar calendar = CalendarUtil.parseIcs("BEGIN:VCALENDAR\nVERSION:2.0\n"
            + customVTimeZone("Custom/Zone", parts[0], parts[1]) + "END:VCALENDAR\n");

        assertThat(CalendarUtil.CustomizedTimeZoneRegistry.hasBoundedObservances(
            (VTimeZone) calendar.getComponent(Component.VTIMEZONE).orElseThrow())).isFalse();
    }

    @Test
    void customTimezonesBeyondTheCalendarWideExpansionLimitShouldNotBeRegistered() {
        String rRule = "FREQ=YEARLY;BYDAY=-1SU";

        CalendarUtil.CustomizedTimeZoneRegistry registry = registryOf(
            customVTimeZone("Custom/First", "18000512T030000", rRule) + customVTimeZone("Custom/Second", "18000512T030000", rRule));

        assertThat(registry.getTimeZone("Custom/First")).isNotNull();
        assertThat(registry.getTimeZone("Custom/Second")).isNull();
    }

    @Test
    void expansionLimitShouldApplyToEachRegistryIndependently() {
        String vTimeZone = customVTimeZone("Custom/Zone", "18000512T030000", "FREQ=YEARLY;BYDAY=-1SU");

        assertThat(registryOf(vTimeZone).getTimeZone("Custom/Zone")).isNotNull();
        assertThat(registryOf(vTimeZone).getTimeZone("Custom/Zone")).isNotNull();
    }

    @Test
    void parseIcsShouldResolveARealisticNumberOfCustomTimezones() {
        String otherZones = IntStream.range(0, 20)
            .mapToObj(i -> """
                BEGIN:VTIMEZONE
                TZID:Custom/Other-%d
                BEGIN:DAYLIGHT
                TZOFFSETFROM:+0100
                TZOFFSETTO:+0200
                DTSTART:19700329T020000
                RRULE:FREQ=YEARLY;BYMONTH=3;BYDAY=-1SU
                END:DAYLIGHT
                BEGIN:STANDARD
                TZOFFSETFROM:+0200
                TZOFFSETTO:+0100
                DTSTART:19701025T030000
                RRULE:FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU
                END:STANDARD
                END:VTIMEZONE
                """.formatted(i))
            .collect(Collectors.joining());

        Calendar calendar = CalendarUtil.parseIcs(icsWithTimezone("Custom Linagora Time")
            .replace("DTSTART:19700329T020000", "DTSTART:16010325T020000")
            .replace("DTSTART:19701025T030000", "DTSTART:16011028T030000")
            .replace("BEGIN:VTIMEZONE", otherZones + "BEGIN:VTIMEZONE"));

        assertThat(start(calendar)).isEqualTo(Instant.parse("2026-10-26T10:45:00Z"));
    }

    @Test
    void withMethodShouldAddMethodWhenMissing() {
        Calendar calendar = CalendarUtil.parseIcs(ICS_WITHOUT_METHOD);

        assertThat(CalendarUtil.withMethod(calendar, ImmutableMethod.REQUEST).toString())
            .contains("METHOD:REQUEST");
    }

    @Test
    void withMethodShouldOverrideExistingMethod() {
        Calendar calendar = CalendarUtil.withMethod(CalendarUtil.parseIcs(ICS_WITHOUT_METHOD), ImmutableMethod.REQUEST);

        assertThat(CalendarUtil.withMethod(calendar, ImmutableMethod.CANCEL).toString())
            .contains("METHOD:CANCEL")
            .doesNotContain("METHOD:REQUEST");
    }

    @Test
    void withMethodShouldNotMutateSuppliedCalendar() {
        Calendar calendar = CalendarUtil.parseIcs(ICS_WITHOUT_METHOD);

        CalendarUtil.withMethod(calendar, ImmutableMethod.REQUEST);

        assertThat(calendar.toString())
            .doesNotContain("METHOD:");
    }

    @Test
    void withMethodShouldSupportUnknownProperties() {
        Calendar calendar = CalendarUtil.parseIcs(ICS_WITH_UNKNOWN_PROPERTY);

        assertThat(CalendarUtil.withMethod(calendar, ImmutableMethod.REQUEST).toString())
            .contains("METHOD:REQUEST")
            .contains("MSUMARY:All day");
    }

    @Test
    void withVEventsShouldSupportUnknownProperties() {
        Calendar calendar = CalendarUtil.parseIcs(ICS_WITH_UNKNOWN_PROPERTY);
        VEvent vEvent = (VEvent) calendar.getComponent(Component.VEVENT).orElseThrow();

        assertThat(CalendarUtil.withSingleVEvent(calendar, vEvent).toString())
            .contains("UID:event-1")
            .contains("MSUMARY:All day")
            .doesNotContain("UID:event-2");
    }

    @Test
    void withVEventsShouldKeepTimezones() {
        Calendar calendar = CalendarUtil.parseIcs(icsWithTimezone("Custom Linagora Time"));
        VEvent vEvent = (VEvent) calendar.getComponent(Component.VEVENT).orElseThrow();

        assertThat(CalendarUtil.withSingleVEvent(calendar, vEvent).toString())
            .contains("BEGIN:VTIMEZONE")
            .contains("TZID:Custom Linagora Time");
    }

    @Test
    void withVEventsShouldNotMutateTemplate() {
        Calendar calendar = CalendarUtil.parseIcs(ICS_WITH_UNKNOWN_PROPERTY);
        VEvent vEvent = (VEvent) calendar.getComponent(Component.VEVENT).orElseThrow();

        Calendar result = CalendarUtil.withSingleVEvent(calendar, vEvent);
        result.add(ImmutableMethod.CANCEL);

        assertThat(calendar.toString())
            .contains("UID:event-2")
            .doesNotContain("METHOD:");
    }

    @Test
    void copyShouldKeepUnreadableDateListValues() {
        VEvent vEvent = firstVEventWithTimezone("EXDATE;TZID=Europe/Paris:20351341T140000");

        assertThat(CalendarUtil.copy(vEvent).getProperty(Property.EXDATE)).get()
            .isSameAs(vEvent.getProperty(Property.EXDATE).orElseThrow());
    }

    @Test
    void copyShouldKeepDatePropertiesWithAnEmptyValue() {
        VEvent vEvent = firstVEventWithTimezone("DTSTART;TZID=Europe/Paris:");

        assertThat(CalendarUtil.copy(vEvent).getProperty(Property.DTSTART)).get()
            .isSameAs(vEvent.getProperty(Property.DTSTART).orElseThrow());
    }

    private static VEvent firstVEventWithTimezone(String extraProperty) {
        Calendar calendar = CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//Test//Calendar//EN
            BEGIN:VTIMEZONE
            TZID:Europe/Paris
            BEGIN:STANDARD
            TZOFFSETFROM:+0200
            TZOFFSETTO:+0100
            DTSTART:19701025T030000
            RRULE:FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU
            END:STANDARD
            END:VTIMEZONE
            BEGIN:VEVENT
            UID:event-uid@test
            %s
            SUMMARY:Weekly meeting
            END:VEVENT
            END:VCALENDAR
            """.formatted(extraProperty));
        return (VEvent) calendar.getComponent(Component.VEVENT).orElseThrow();
    }

    @Test
    void withSingleVEventShouldIgnoreUnparsableTemplateVEvents() {
        Calendar template = CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//Test//Calendar//EN
            METHOD:REQUEST
            BEGIN:VEVENT
            UID:event-uid@test
            DTSTART;TZID=Europe/Paris:20261013T140000
            RRULE:FREQ=WEEKLY;BYDAY=TU
            SUMMARY:Weekly meeting
            END:VEVENT
            BEGIN:VEVENT
            UID:event-uid@test
            RECURRENCE-ID;TZID=Europe/Paris:20261340T140000
            DTSTART;TZID=Europe/Paris:20261020T160000
            SUMMARY:Weekly meeting moved
            END:VEVENT
            END:VCALENDAR
            """);
        VEvent master = (VEvent) template.getComponents(Component.VEVENT).getFirst();

        Calendar calendar = CalendarUtil.withSingleVEvent(template, master);

        assertThat(calendar.toString())
            .contains("METHOD:REQUEST", "SUMMARY:Weekly meeting")
            .doesNotContain("RECURRENCE-ID", "Weekly meeting moved");
    }

    @Test
    void copyShouldKeepThePropertyGroupPrefix() {
        Calendar calendar = CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:a
            DTSTART:20251020T100000Z
            X-APPLE.FOO:bar
            END:VEVENT
            END:VCALENDAR
            """);
        VEvent vEvent = (VEvent) calendar.getComponent(Component.VEVENT).orElseThrow();

        VEvent copy = CalendarUtil.copy(vEvent);

        assertThat(copy.toString()).isEqualTo(vEvent.toString());
    }

    @Test
    void copyShouldKeepTheGroupPrefixOfKnownProperties() {
        Calendar calendar = CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:a
            DTSTART:20251020T100000Z
            SUMMARY:Weekly meeting
            A.SUMMARY:Grouped summary
            END:VEVENT
            END:VCALENDAR
            """);
        VEvent vEvent = (VEvent) calendar.getComponent(Component.VEVENT).orElseThrow();

        VEvent copy = CalendarUtil.copy(vEvent);

        assertThat(copy.toString()).isEqualTo(vEvent.toString());
    }

    @Test
    void copyShouldKeepGroupedPropertiesNamedAsComponentDelimiters() {
        Calendar calendar = CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:a
            DTSTART:20251020T100000Z
            D.END:Weekly meeting moved
            END:VEVENT
            END:VCALENDAR
            """);
        VEvent vEvent = (VEvent) calendar.getComponent(Component.VEVENT).orElseThrow();

        Calendar result = CalendarUtil.withSingleVEvent(calendar, CalendarUtil.copy(vEvent));

        assertThat(CalendarUtil.parseIcs(result.toString()).toString())
            .contains("D.END:Weekly meeting moved");
    }

    @Test
    void copyShouldKeepNonAlarmSubComponents() {
        VEvent vEvent = firstVEvent("""
            BEGIN:VLOCATION
            UID:room-1@example.com
            NAME:Room 1
            END:VLOCATION
            """);

        VEvent copy = CalendarUtil.copy(vEvent);

        assertThat(copy.toString()).isEqualTo(vEvent.toString());
    }

    @Test
    void copyShouldKeepNestedSubComponents() {
        VEvent vEvent = firstVEvent("""
            BEGIN:PARTICIPANT
            UID:participant-1@example.com
            PARTICIPANT-TYPE:ACTIVE
            BEGIN:VLOCATION
            UID:room-1@example.com
            NAME:Room 1
            END:VLOCATION
            END:PARTICIPANT
            """);

        VEvent copy = CalendarUtil.copy(vEvent);

        assertThat(copy.toString()).isEqualTo(vEvent.toString());
    }

    @Test
    void copyShouldKeepUnknownSubComponents() {
        VEvent vEvent = firstVEvent("""
            BEGIN:X-FOO
            X-BAR:baz
            END:X-FOO
            """);

        VEvent copy = CalendarUtil.copy(vEvent);

        assertThat(copy.toString()).isEqualTo(vEvent.toString());
    }

    @Test
    void copyShouldKeepSubComponentsOrder() {
        VEvent vEvent = firstVEvent("""
            BEGIN:VLOCATION
            UID:room-1@example.com
            NAME:Room 1
            END:VLOCATION
            BEGIN:VALARM
            ACTION:DISPLAY
            TRIGGER:-PT15M
            DESCRIPTION:Reminder
            END:VALARM
            """);

        VEvent copy = CalendarUtil.copy(vEvent);

        assertThat(copy.toString()).isEqualTo(vEvent.toString());
    }

    @Test
    void copyShouldNotShareSubComponents() {
        VEvent vEvent = firstVEvent("""
            BEGIN:VLOCATION
            UID:room-1@example.com
            NAME:Room 1
            END:VLOCATION
            """);

        VEvent copy = CalendarUtil.copy(vEvent);
        copy.getComponentList().getAll().getFirst().add(new XProperty("X-ADDED", "value"));

        assertThat(vEvent.toString()).doesNotContain("X-ADDED");
    }

    private static VEvent firstVEvent(String subComponents) {
        Calendar calendar = CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//Test//Calendar//EN
            BEGIN:VEVENT
            UID:vlocation@example.com
            DTSTAMP:20251001T080000Z
            DTSTART:20251020T100000Z
            DURATION:PT1H
            RRULE:FREQ=WEEKLY;COUNT=3
            SUMMARY:Weekly
            %sEND:VEVENT
            END:VCALENDAR
            """.formatted(subComponents));
        return (VEvent) calendar.getComponent(Component.VEVENT).orElseThrow();
    }

    @Test
    void copyShouldNotFailOnVersionWithSemicolon() {
        Calendar calendar = CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:a
            DTSTART:20251020T100000Z
            VERSION:A;B
            END:VEVENT
            END:VCALENDAR
            """);
        VEvent vEvent = (VEvent) calendar.getComponent(Component.VEVENT).get();

        assertThatCode(() -> CalendarUtil.copy(vEvent)).doesNotThrowAnyException();
    }

    @Test
    void copyShouldKeepVEventVersionWithSemicolon() {
        Calendar calendar = CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:a
            DTSTART:20251020T100000Z
            VERSION:1.0;2.0
            END:VEVENT
            END:VCALENDAR
            """);
        VEvent vEvent = (VEvent) calendar.getComponent(Component.VEVENT).get();

        assertThat(CalendarUtil.copy(vEvent).getProperty(Property.VERSION).get().getValue())
            .isEqualTo("1.0;2.0");
    }

    @Test
    void parseIcsShouldKeepAMinMaxVersion() {
        Calendar calendar = CalendarUtil.parseIcs(ICS_WITH_MIN_MAX_VERSION);

        assertThat(calendar.getProperty(Property.VERSION).get().getValue())
            .isEqualTo("1.0;2.0");
    }

    @Test
    void copyOfShouldKeepAMinMaxVersion() {
        Calendar calendar = CalendarUtil.parseIcs(ICS_WITH_MIN_MAX_VERSION);

        assertThat(CalendarUtil.copyOf(CalendarUtil.copyOf(calendar)).getProperty(Property.VERSION).get().getValue())
            .isEqualTo("1.0;2.0");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "ATTENDEE;CN=CORP\\Zoé Martin:mailto:zoe@example.com",
        "ATTENDEE;CN=\"CORP\\Zoé Martin\":mailto:zoe@example.com",
        "ATTENDEE;CN=\"CORP\\Zoé Martin\";PARTSTAT=ACCEPTED:mailto:zoe@example.com",
        "ATTENDEE;PARTSTAT=ACCEPTED;CN=CORP\\Zoé Martin:mailto:zoe@example.com",
        "ATTENDEE;PARTSTAT=ACCEPTED;CN=\"CORP\\Zoé \n Martin\":mailto:zoe@example.com"
    })
    void parseIcsShouldKeepBackslashesOfParameterValues(String attendee) {
        Calendar calendar = CalendarUtil.parseIcs(icsWithEventProperty(attendee));

        assertThat(firstEventProperty(calendar, Property.ATTENDEE).getParameter("CN").get().getValue())
            .isEqualTo("CORP\\Zoé Martin");
    }

    @Test
    void parseIcsShouldEndAnUnquotedParameterValueOnASemicolonPrecededByABackslash() {
        Calendar calendar = CalendarUtil.parseIcs(icsWithEventProperty("ATTENDEE;ROLE=X-CHAIR\\;PARTSTAT=ACCEPTED:mailto:bob@example.com"));
        Property attendee = firstEventProperty(calendar, Property.ATTENDEE);

        assertThat(attendee.getParameter("ROLE").get().getValue()).isEqualTo("X-CHAIR\\");
        assertThat(attendee.getParameter("PARTSTAT").get().getValue()).isEqualTo("ACCEPTED");
    }

    @Test
    void parseIcsShouldNotUnescapeTextValues() {
        Calendar calendar = CalendarUtil.parseIcs(icsWithEventProperty("SUMMARY;X-TYPE=\"a\\b\":a\\,b\\\\c"));
        Property summary = firstEventProperty(calendar, Property.SUMMARY);

        assertThat(summary.getParameter("X-TYPE").get().getValue()).isEqualTo("a\\b");
        assertThat(summary.getValue()).isEqualTo("a,b\\c");
    }

    @ParameterizedTest
    @ValueSource(strings = {"DESCRIPTION", "SUMMARY", "LOCATION", "X-ALT-DESC"})
    void parseIcsShouldReadALineBreakFollowingAnEscapedBackslash(String propertyName) {
        Calendar calendar = CalendarUtil.parseIcs(icsWithEventProperty(propertyName + ":C:\\\\temp\\\\\\nnext\\, done"));

        assertThat(firstEventProperty(calendar, propertyName).getValue()).isEqualTo("C:\\temp\\\nnext, done");
    }

    @Test
    void parseIcsShouldReadAnEscapedBackslashFollowedByTheLetterN() {
        Calendar calendar = CalendarUtil.parseIcs(icsWithEventProperty("DESCRIPTION:C:\\\\temp\\\\\\\\nnext\\nend"));

        assertThat(firstEventProperty(calendar, Property.DESCRIPTION).getValue()).isEqualTo("C:\\temp\\\\nnext\nend");
    }

    @Test
    void parseIcsShouldReadUpperCaseLineBreakEscapes() {
        Calendar calendar = CalendarUtil.parseIcs(icsWithEventProperty("DESCRIPTION:first\\Nsecond\\nthird"));

        assertThat(firstEventProperty(calendar, Property.DESCRIPTION).getValue()).isEqualTo("first\nsecond\nthird");
    }

    @Test
    void parseIcsShouldNotDecodeLineBreakEscapesOfNonTextValues() {
        Calendar calendar = CalendarUtil.parseIcs(icsWithEventProperty("X-FOO;VALUE=URI:http://example.com/a\\\\\\nb\\N"));

        assertThat(firstEventProperty(calendar, "X-FOO").getValue()).isEqualTo("http://example.com/a\\\\\\nb\\N");
    }

    @Test
    void parseIcsShouldReadBackTheWrittenLineBreakFollowingABackslash() {
        Calendar written = CalendarUtil.parseIcs(icsWithEventProperty("DESCRIPTION:placeholder"));
        firstEventProperty(written, Property.DESCRIPTION).setValue("C:\\temp\\\nnext");

        Calendar readBack = CalendarUtil.parseIcs(written.toString());

        assertThat(firstEventProperty(readBack, Property.DESCRIPTION).getValue()).isEqualTo("C:\\temp\\\nnext");
    }

    @Test
    void parseIcsShouldDecodeTextEscapesInASinglePass() {
        Calendar calendar = CalendarUtil.parseIcs(icsWithEventProperty("DESCRIPTION:a\\\\\\,b\\;c\\\\;d\\\"e\\xf\\\\\\\\g\\nh"));

        assertThat(firstEventProperty(calendar, Property.DESCRIPTION).getValue()).isEqualTo("a\\,b;c\\;d\"e\\xf\\\\g\nh");
    }

    @Test
    void parseIcsShouldKeepATrailingBackslashOfATextValue() {
        Calendar calendar = CalendarUtil.parseIcs(icsWithEventProperty("DESCRIPTION:a\\nb\\"));

        assertThat(firstEventProperty(calendar, Property.DESCRIPTION).getValue()).isEqualTo("a\nb\\");
    }

    @Test
    void copyOfShouldKeepBackslashesOfParameterValues() {
        Calendar calendar = CalendarUtil.parseIcs(icsWithEventProperty("X-FOO;TYPE=\"€uro\\\\N\";CN=\"a\\^nb\":bar"));

        Calendar copied = CalendarUtil.copyOf(CalendarUtil.copyOf(calendar));
        Property property = firstEventProperty(copied, "X-FOO");

        assertThat(property.getParameter("TYPE").get().getValue()).isEqualTo("€uro\\\\N");
        assertThat(property.getParameter("CN").get().getValue()).isEqualTo("a\\\nb");
    }

    @Test
    void copyOfShouldNotModifyTheOriginalCalendar() {
        Calendar calendar = CalendarUtil.parseIcs(icsWithEventProperty("ATTENDEE;PARTSTAT=NEEDS-ACTION:mailto:bob@example.com"));

        Calendar copied = CalendarUtil.copyOf(calendar);
        firstEventProperty(copied, Property.ATTENDEE).replace(new PartStat("ACCEPTED"));

        assertThat(firstEventProperty(calendar, Property.ATTENDEE).getParameter("PARTSTAT").get().getValue())
            .isEqualTo("NEEDS-ACTION");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
        "X-EXTRA=^'  | \"",
        "X-EXTRA=\"^'\" | \"",
        "X-EXTRA=^'b^' | \"b\"",
        "X-EXTRA=\"^'b^'\" | \"b\"",
        "X-EXTRA=a^'b | a\"b",
        "VALUE=URI;X-EXTRA=^';FMTTYPE=text/plain | \""})
    void parseIcsShouldReadAnRfc6868EncodedQuoteOfAParameterValue(String parameters, String expected) {
        Calendar calendar = CalendarUtil.parseIcs(icsWithEventProperty("ATTACH;" + parameters.strip() + ":CID:part1@example.org"));

        assertThat(firstEventProperty(calendar, Property.ATTACH).getParameter("X-EXTRA").get().getValue())
            .isEqualTo(expected.strip());
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"", "\"\"", "\"b\"", "a\"b", "a\"b;c"})
    void parseIcsShouldReadBackAParameterValueHoldingAQuote(String value) {
        Calendar written = CalendarUtil.parseIcs(icsWithEventProperty("ATTACH;VALUE=URI:CID:part1@example.org"));
        firstEventProperty(written, Property.ATTACH).add(new XParameter("X-EXTRA", "\"" + value + "\""));

        Calendar readBack = CalendarUtil.parseIcs(written.toString());

        assertThat(firstEventProperty(readBack, Property.ATTACH).getParameter("X-EXTRA").get().getValue())
            .isEqualTo(value);
    }

    @Test
    void parseIcsShouldReadAnRfc6868EncodedQuoteSplitByALineFolding() {
        Calendar calendar = CalendarUtil.parseIcs(icsWithEventProperty("ATTACH;VALUE=URI;X-EXTRA=^\n ':CID:part1@example.org"));

        assertThat(firstEventProperty(calendar, Property.ATTACH).getParameter("X-EXTRA").get().getValue())
            .isEqualTo("\"");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
        "X-FILENAME== | =",
        "X-FILENAME==b | =b",
        "X-FILENAME=== | ==",
        "X-FILENAME=\"=\" | =",
        "X-FILENAME=a= | a=",
        "X-FILENAME==;FMTTYPE=text/plain | =",
        "FMTTYPE=text/plain;X-FILENAME== | ="})
    void parseIcsShouldReadAParameterValueStartingWithAnEqualsSign(String parameters, String expected) {
        Calendar calendar = CalendarUtil.parseIcs(icsWithEventProperty("ATTACH;" + parameters.strip() + ":https://example.org/f"));

        Property attach = firstEventProperty(calendar, Property.ATTACH);
        assertSoftly(softly -> {
            softly.assertThat(attach.getValue()).isEqualTo("https://example.org/f");
            softly.assertThat(attach.getParameter("X-FILENAME").get().getValue()).isEqualTo(expected.strip());
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"=", "==", "=b", "a="})
    void parseIcsShouldReadBackAParameterValueStartingWithAnEqualsSign(String value) {
        Calendar written = CalendarUtil.parseIcs(icsWithEventProperty("ATTACH;VALUE=URI:https://example.org/f"));
        firstEventProperty(written, Property.ATTACH).add(new XParameter("X-FILENAME", value));

        Calendar readBack = CalendarUtil.parseIcs(written.toString());

        Property attach = firstEventProperty(readBack, Property.ATTACH);
        assertSoftly(softly -> {
            softly.assertThat(attach.getValue()).isEqualTo("https://example.org/f");
            softly.assertThat(attach.getParameter("X-FILENAME").get().getValue()).isEqualTo(value);
        });
    }

    @Test
    void parseIcsShouldReadAParameterValueStartingWithAnEqualsSignSplitByALineFolding() {
        Calendar calendar = CalendarUtil.parseIcs(icsWithEventProperty("ATTACH;X-FILENAME=\n =:https://example.org/f"));

        Property attach = firstEventProperty(calendar, Property.ATTACH);
        assertSoftly(softly -> {
            softly.assertThat(attach.getValue()).isEqualTo("https://example.org/f");
            softly.assertThat(attach.getParameter("X-FILENAME").get().getValue()).isEqualTo("=");
        });
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
        "FMTTYPE=text/plain | text/plain",
        "FMTTYPE=\"text/plain\" | text/plain",
        "FMTTYPE=a/b/c | a/b/c",
        "FMTTYPE=//x | //x",
        "FMTTYPE=/ | /",
        "FMTTYPE=E/ | E/",
        "FMTTYPE=a/b/ | a/b/",
        "FMTTYPE=x | x",
        "FMTTYPE=\"a;b\" | a;b",
        "FMTTYPE=\"e^'x\" | e\"x",
        "FMTTYPE=\"^'a^'\" | \"a\"",
        "FMTTYPE=^' | \"",
        "FMTTYPE=\"a/b/c\" | a/b/c"})
    void parseIcsShouldKeepAnFmtTypeAsWritten(String parameters, String expected) {
        Calendar calendar = CalendarUtil.parseIcs(icsWithEventProperty("ATTACH;" + parameters.strip() + ":https://example.org/f"));

        Calendar readBack = CalendarUtil.parseIcs(calendar.toString());

        assertSoftly(softly -> {
            softly.assertThat(firstEventProperty(calendar, Property.ATTACH).getParameter(Parameter.FMTTYPE).get().getValue())
                .isEqualTo(expected.strip());
            softly.assertThat(firstEventProperty(readBack, Property.ATTACH).getParameter(Parameter.FMTTYPE).get().getValue())
                .isEqualTo(expected.strip());
            softly.assertThat(firstEventProperty(CalendarUtil.copyOf(calendar), Property.ATTACH).getParameter(Parameter.FMTTYPE).get().getValue())
                .isEqualTo(expected.strip());
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "FMTTYPE=\";\"",
        "FMTTYPE=\"2;5\"",
        "FMTTYPE=\"a:b\"",
        "FMTTYPE=\"a,b\"",
        "FMTTYPE=\"e^'x\"",
        "FMTTYPE=\"^'\"",
        "FMTTYPE=^'",
        "FMTTYPE=\"^'a^'\"",
        "FMTTYPE=\"^'a/b^'\"",
        "FMTTYPE=\"x;X-FILENAME=other.exe\"",
        "FMTTYPE=\"x;ENCODING=BASE64\""})
    void parseIcsShouldReadBackANonMediaTypeFmtTypeItWrites(String parameter) {
        Calendar calendar = CalendarUtil.parseIcs(icsWithEventProperty("ATTACH;VALUE=URI;" + parameter + ":https://example.org/f"));
        Property attach = firstEventProperty(calendar, Property.ATTACH);

        Calendar readBack = CalendarUtil.parseIcs(calendar.toString());
        Property readBackAttach = firstEventProperty(readBack, Property.ATTACH);

        assertSoftly(softly -> {
            softly.assertThat(readBackAttach.getValue()).isEqualTo("https://example.org/f");
            softly.assertThat(readBackAttach.getParameter(Parameter.FMTTYPE).map(Parameter::getValue))
                .isEqualTo(attach.getParameter(Parameter.FMTTYPE).map(Parameter::getValue));
            softly.assertThat(readBackAttach.getParameterList().getAll()).hasSize(attach.getParameterList().getAll().size());
        });
    }

    @Test
    void parseIcsShouldReadAMediaTypeFmtTypeAsAnFmtType() {
        Calendar calendar = CalendarUtil.parseIcs(icsWithEventProperty("ATTACH;FMTTYPE=text/plain:https://example.org/f"));

        assertThat(firstEventProperty(calendar, Property.ATTACH).getParameter(Parameter.FMTTYPE).get())
            .isInstanceOf(FmtType.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ATTACH;VALUE=BINARY;ENCODING=BASE64:aGVsbG8gd29ybGQ=\nX-A:a==b^c",
        "DESCRIPTION:a\\nb\\, c\nSUMMARY;LANGUAGE=fr:x^y==",
        "ATTACH;X-A=\"a:b\":c\\d"})
    void mayNeedRewriteShouldIgnoreValues(String properties) {
        assertThat(ParameterBackslashes.mayNeedRewrite(icsWithEventProperty(properties).getBytes(StandardCharsets.UTF_8))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ATTACH;X-A==:v", "ATTACH;X-A=\n =:v", "ATTACH;X-A=\"a:b\";X-B=c\\d:v", "ATTACH;X-A=^n:v",
        "ATTACH;X-A=a:v\nATTACH;X-B=\\:v", "ATTACH;X-A=\"a\\b\":v"})
    void mayNeedRewriteShouldDetectParameters(String properties) {
        assertThat(ParameterBackslashes.mayNeedRewrite(icsWithEventProperty(properties).getBytes(StandardCharsets.UTF_8))).isTrue();
    }

    @RepeatedTest(20)
    void parseIcsShouldResolveATzidDefinedTwiceToItsFirstDefinition() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VTIMEZONE
            TZID:Custom/Zone
            BEGIN:STANDARD
            DTSTART:19700101T000000
            TZOFFSETFROM:+0200
            TZOFFSETTO:+0200
            END:STANDARD
            END:VTIMEZONE
            BEGIN:VTIMEZONE
            TZID:Custom/Zone
            BEGIN:STANDARD
            DTSTART:19700101T000000
            TZOFFSETFROM:+0500
            TZOFFSETTO:+0500
            END:STANDARD
            END:VTIMEZONE
            BEGIN:VEVENT
            UID:event-1
            DTSTART;TZID=Custom/Zone:20250701T100000
            END:VEVENT
            END:VCALENDAR
            """.replace("\n", "\r\n");

        VEvent vEvent = (VEvent) CalendarUtil.parseIcs(ics).getComponent(Component.VEVENT).get();

        assertThat(((ZonedDateTime) vEvent.getDateTimeStart().getDate()).toInstant())
            .isEqualTo(Instant.parse("2025-07-01T08:00:00Z"));
    }

    private static String icsWithEventProperty(String property) {
        return """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//Sabre//Sabre VObject 4.2.2//EN
            BEGIN:VEVENT
            UID:backslash@example.com
            DTSTART:20251020T100000Z
            %s
            END:VEVENT
            END:VCALENDAR
            """.formatted(property).replace("\n", "\r\n");
    }

    private static Property firstEventProperty(Calendar calendar, String name) {
        VEvent vEvent = (VEvent) calendar.getComponent(Component.VEVENT).get();
        return vEvent.getProperty(name).get();
    }

    @Test
    void calendarCopyShouldKeepAMinMaxVersion() {
        Calendar calendar = CalendarUtil.parseIcs(ICS_WITH_MIN_MAX_VERSION);

        assertThat(calendar.copy().getProperty(Property.VERSION).get().getValue())
            .isEqualTo("1.0;2.0");
    }

    @Test
    void parseIcsShouldKeepVersionWithoutMinimum() {
        Calendar calendar = CalendarUtil.parseIcs("""
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//Test//EN
            BEGIN:VEVENT
            UID:a
            DTSTART:20251020T100000Z
            END:VEVENT
            END:VCALENDAR
            """);

        assertThat(calendar.getProperty(Property.VERSION).get().getValue())
            .isEqualTo("2.0");
    }

    @Test
    void parsingAndCopyingAnInlineAttachmentShouldLeaveNoTemporaryFile() throws Exception {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:x
            BEGIN:VEVENT
            UID:a
            DTSTART:20260401T100000Z
            ATTACH;ENCODING=BASE64;VALUE=BINARY;FMTTYPE=text/plain:aGVsbG8=
            BEGIN:VALARM
            TRIGGER:-PT15M
            ACTION:AUDIO
            ATTACH;ENCODING=BASE64;VALUE=BINARY:aGVsbG8=
            END:VALARM
            END:VEVENT
            BEGIN:VTODO
            UID:b
            ATTACH;ENCODING=BASE64;VALUE=BINARY:aGVsbG8=
            END:VTODO
            END:VCALENDAR
            """;
        List<Path> before = ical4jAttachFiles();

        Calendar calendar = CalendarUtil.parseIcs(ics);
        Calendar copy = CalendarUtil.copyOf(calendar);

        assertThat(ical4jAttachFiles()).isEqualTo(before);
        Attach attach = (Attach) copy.getComponent(Component.VEVENT).orElseThrow().getProperty(Property.ATTACH).orElseThrow();
        assertThat(new String(attach.getBinaryData(), StandardCharsets.US_ASCII)).isEqualTo("hello");
        assertThat(copy.toString()).isEqualTo(calendar.toString())
            .contains("ATTACH;ENCODING=BASE64;VALUE=BINARY;FMTTYPE=text/plain:aGVsbG8=");
    }

    @Test
    void copyingAComponentWhoseAlarmHoldsAnInlineAttachmentShouldLeaveNoTemporaryFile() throws Exception {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:x
            BEGIN:VTODO
            UID:b
            BEGIN:VALARM
            ACTION:AUDIO
            TRIGGER:-PT5M
            ATTACH;ENCODING=BASE64;VALUE=BINARY:aGVsbG8=
            END:VALARM
            END:VTODO
            END:VCALENDAR
            """;
        Calendar calendar = CalendarUtil.parseIcs(ics);
        List<Path> before = ical4jAttachFiles();

        Calendar copy = CalendarUtil.copyOf(calendar);

        assertThat(ical4jAttachFiles()).isEqualTo(before);
        assertThat(copy.toString()).isEqualTo(calendar.toString());
    }

    @Test
    void copyOfShouldKeepAnAttachmentItCannotDecode() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:x
            BEGIN:VEVENT
            UID:a
            DTSTART:20260401T100000Z
            ATTACH;ENCODING=8BIT:not decodable
            END:VEVENT
            END:VCALENDAR
            """;

        Calendar copy = CalendarUtil.copyOf(CalendarUtil.parseIcs(ics));

        assertThat(copy.getComponent(Component.VEVENT).orElseThrow().getProperties(Property.ATTACH)).hasSize(1);
    }

    @Test
    void parsingAnAttachmentUriShouldKeepIt() {
        String ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:x
            BEGIN:VEVENT
            UID:a
            DTSTART:20260401T100000Z
            ATTACH;FMTTYPE=application/pdf:https://example.com/a.pdf
            END:VEVENT
            END:VCALENDAR
            """;

        Attach attach = (Attach) CalendarUtil.copyOf(CalendarUtil.parseIcs(ics)).getComponent(Component.VEVENT).orElseThrow()
            .getProperty(Property.ATTACH).orElseThrow();

        assertThat(attach.getUri()).hasToString("https://example.com/a.pdf");
    }

    private static List<Path> ical4jAttachFiles() throws IOException {
        try (Stream<Path> files = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
            return files.filter(file -> file.getFileName().toString().startsWith("ical4j-attach")).sorted().toList();
        }
    }
}
