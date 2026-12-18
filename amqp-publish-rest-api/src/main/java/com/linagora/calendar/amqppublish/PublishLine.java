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

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Arrays;

import org.apache.commons.lang3.StringUtils;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.JsonToken;

import reactor.rabbitmq.OutboundMessage;

/**
 * One line of a publish request: {@code {"exchange": "...", "routingKey": "...", "body": {...}}}. The body is
 * published as the very bytes it has in the line, not as a re-serialization of it.
 */
final class PublishLine {
    private static final JsonFactory JSON = new JsonFactory();

    private PublishLine() {
    }

    static boolean isBlank(byte[] line) {
        for (byte b : line) {
            switch (b) {
                case ' ', '\t', '\r' -> {
                }
                default -> {
                    return false;
                }
            }
        }
        return true;
    }

    static OutboundMessage parse(byte[] line) {
        try (JsonParser parser = JSON.createParser(line)) {
            return readObject(parser, line);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("not a JSON object: " + e.getOriginalMessage());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static OutboundMessage readObject(JsonParser parser, byte[] line) throws IOException {
        if (parser.nextToken() != JsonToken.START_OBJECT) {
            throw new IllegalArgumentException("not a JSON object");
        }
        Fields fields = new Fields();
        while (parser.nextToken() == JsonToken.FIELD_NAME) {
            fields.read(parser, line);
        }
        if (parser.nextToken() != null) {
            throw new IllegalArgumentException("not a single JSON object");
        }
        return fields.toMessage();
    }

    private static final class Fields {
        private String exchange;
        private String routingKey = "";
        private byte[] body;

        void read(JsonParser parser, byte[] line) throws IOException {
            String field = parser.currentName();
            JsonToken value = parser.nextToken();
            switch (field) {
                case "exchange" -> exchange = string(parser, value, "exchange");
                case "routingKey" -> routingKey = StringUtils.defaultString(string(parser, value, "routingKey"));
                case "body" -> body = rawObject(parser, value, line);
                default -> parser.skipChildren();
            }
        }

        OutboundMessage toMessage() {
            if (StringUtils.isBlank(exchange)) {
                throw new IllegalArgumentException("'exchange' is required");
            }
            if (body == null) {
                throw new IllegalArgumentException("'body' is required");
            }
            return new OutboundMessage(exchange, routingKey, body);
        }
    }

    private static String string(JsonParser parser, JsonToken value, String field) throws IOException {
        if (value == JsonToken.VALUE_NULL) {
            return null;
        }
        if (value != JsonToken.VALUE_STRING) {
            throw new IllegalArgumentException("'" + field + "' must be a string");
        }
        return parser.getText();
    }

    private static byte[] rawObject(JsonParser parser, JsonToken value, byte[] line) throws IOException {
        if (value != JsonToken.START_OBJECT) {
            throw new IllegalArgumentException("'body' must be a JSON object");
        }
        int start = (int) parser.currentTokenLocation().getByteOffset();
        parser.skipChildren();
        int end = (int) parser.currentLocation().getByteOffset();
        return Arrays.copyOfRange(line, start, end);
    }
}
