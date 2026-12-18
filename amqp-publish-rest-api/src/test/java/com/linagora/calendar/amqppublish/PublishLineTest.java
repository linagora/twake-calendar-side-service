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



package com.linagora.calendar.amqppublish;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import reactor.rabbitmq.OutboundMessage;

class PublishLineTest {

    private static OutboundMessage parse(String line) {
        return PublishLine.parse(line.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void parseShouldReadTheExchangeAndTheBody() {
        OutboundMessage message = parse("""
            {"exchange":"calendar:event:created","body":{"eventPath":"/calendars/abc/def/event.ics"}}""");

        assertThat(message.getExchange()).isEqualTo("calendar:event:created");
        assertThat(message.getRoutingKey()).isEmpty();
        assertThat(new String(message.getBody(), StandardCharsets.UTF_8)).isEqualTo("""
            {"eventPath":"/calendars/abc/def/event.ics"}""");
    }

    @Test
    void parseShouldReadTheRoutingKey() {
        assertThat(parse("""
            {"exchange":"calendar:event:created","routingKey":"some-key","body":{}}""").getRoutingKey())
            .isEqualTo("some-key");
    }

    @Test
    void parseShouldTreatANullRoutingKeyAsEmpty() {
        assertThat(parse("""
            {"exchange":"calendar:event:created","routingKey":null,"body":{}}""").getRoutingKey())
            .isEmpty();
    }

    @Test
    void parseShouldKeepTheBytesOfTheBody() {
        OutboundMessage message = parse("""
            {"body":{ "summary" : "Réunion \\u00e9t\\u00e9" , "nested":{"a":[1, {"b":null}]} },"exchange":"calendar:event:created"}""");

        assertThat(new String(message.getBody(), StandardCharsets.UTF_8)).isEqualTo("""
            { "summary" : "Réunion \\u00e9t\\u00e9" , "nested":{"a":[1, {"b":null}]} }""");
    }

    @Test
    void parseShouldIgnoreUnknownFields() {
        assertThat(parse("""
            {"exchange":"calendar:event:created","other":{"x":[1]},"body":{"a":1}}""").getBody())
            .isEqualTo("{\"a\":1}".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void parseShouldRequireTheExchange() {
        assertThatThrownBy(() -> parse("""
            {"body":{}}"""))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("'exchange' is required");
    }

    @Test
    void parseShouldRejectABlankExchange() {
        assertThatThrownBy(() -> parse("""
            {"exchange":" ","body":{}}"""))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("'exchange' is required");
    }

    @Test
    void parseShouldRejectAnExchangeThatIsNotAString() {
        assertThatThrownBy(() -> parse("""
            {"exchange":1,"body":{}}"""))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("'exchange' must be a string");
    }

    @Test
    void parseShouldRequireTheBody() {
        assertThatThrownBy(() -> parse("""
            {"exchange":"calendar:event:created"}"""))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("'body' is required");
    }

    @Test
    void parseShouldRejectABodyThatIsNotAnObject() {
        assertThatThrownBy(() -> parse("""
            {"exchange":"calendar:event:created","body":"text"}"""))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("'body' must be a JSON object");
    }

    @Test
    void parseShouldRejectALineThatIsNotAnObject() {
        assertThatThrownBy(() -> parse("[1]"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("not a JSON object");
    }

    @Test
    void parseShouldRejectTrailingContent() {
        assertThatThrownBy(() -> parse("""
            {"exchange":"calendar:event:created","body":{}} {}"""))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("not a single JSON object");
    }

    @Test
    void parseShouldRejectInvalidJson() {
        assertThatThrownBy(() -> parse("""
            {"exchange":"calendar:event:created","body":{"""))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageStartingWith("not a JSON object: ");
    }

    @Test
    void isBlankShouldAcceptWhitespaceOnly() {
        assertThat(PublishLine.isBlank(" \t\r".getBytes(StandardCharsets.UTF_8))).isTrue();
        assertThat(PublishLine.isBlank(" {}".getBytes(StandardCharsets.UTF_8))).isFalse();
    }
}
