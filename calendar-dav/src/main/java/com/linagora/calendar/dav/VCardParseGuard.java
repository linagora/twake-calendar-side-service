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

package com.linagora.calendar.dav;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;

import com.google.common.base.Preconditions;

/**
 * Bounds the cost of a plain-text vCard before ez-vcard parses it.
 *
 * <p>ez-vcard compares each LABEL with every ADR of a card, so that a card of a few hundred KB holding many of both keeps
 * a thread busy for minutes. It also parses the vCard embedded in an AGENT property recursively, so that the lines of
 * the outer card alone do not tell the cost of its parse.
 *
 * <p>{@link #checkCanBeParsed(String)} is meant for a single stored card: it refuses an AGENT property. A file holding many
 * cards is first stripped of its embedded vCards by {@link #withoutEmbeddedVCards(String)}, then checked card by card by
 * {@link #checkLabelAddressPairsPerCard(String)}.
 */
public final class VCardParseGuard {
    // Match tmail's card-length guard: UTF-16 code units (String.length()), not UTF-8 bytes.
    public static final int MAX_CARD_DATA_LENGTH = 1024 * 1024;
    public static final long MAX_LABEL_ADDRESS_PAIRS = 10_000;

    private static final Pattern NEWLINE = Pattern.compile("\\r\\n|\\r|\\n");
    private static final Pattern FOLDING = Pattern.compile("(\\r\\n|\\r|\\n)[ \\t]");
    private static final String LINE_SEPARATOR = "\r\n";
    private static final String VCARD_BEGIN = "BEGIN:VCARD";
    private static final String VCARD_END = "END:VCARD";
    private static final String LABEL_PROPERTY = "LABEL";
    private static final String ADDRESS_PROPERTY = "ADR";
    private static final String AGENT_PROPERTY = "AGENT";
    private static final String VALUE_PARAMETER = "VALUE=";

    private record LogicalLine(String raw, String unfolded) {
        static List<LogicalLine> split(String vcards) {
            List<String> physicalLines = List.of(NEWLINE.split(vcards, -1));
            List<List<String>> grouped = new ArrayList<>();
            physicalLines.forEach(line -> {
                if (isContinuation(line) && !grouped.isEmpty()) {
                    grouped.getLast().add(line);
                } else {
                    grouped.add(new ArrayList<>(List.of(line)));
                }
            });
            return grouped.stream()
                .map(lines -> String.join(LINE_SEPARATOR, lines))
                .map(raw -> new LogicalLine(raw, FOLDING.matcher(raw).replaceAll("")))
                .toList();
        }

        private static boolean isContinuation(String line) {
            return !line.isEmpty() && (line.charAt(0) == ' ' || line.charAt(0) == '\t');
        }

        boolean isCardBegin() {
            return unfolded.strip().equalsIgnoreCase(VCARD_BEGIN);
        }

        boolean isCardEnd() {
            return unfolded.strip().equalsIgnoreCase(VCARD_END);
        }

        String propertyName() {
            String name = StringUtils.substringBefore(nameAndParameters(), ";");
            return StringUtils.substringAfterLast("." + name, ".").toUpperCase(Locale.ROOT);
        }

        private String nameAndParameters() {
            int end = unfolded.indexOf(':');
            return end < 0 ? unfolded : unfolded.substring(0, end);
        }

        boolean isAgentHoldingAVCard() {
            // Without a VALUE parameter, ez-vcard reads the AGENT value, or the card that follows it, as an embedded vCard.
            return propertyName().equals(AGENT_PROPERTY)
                && !nameAndParameters().toUpperCase(Locale.ROOT).contains(";" + VALUE_PARAMETER);
        }
    }

    private static final class LabelAddressCounter {
        private long labels;
        private long addresses;

        void count(LogicalLine line) {
            switch (line.propertyName()) {
                case LABEL_PROPERTY -> labels++;
                case ADDRESS_PROPERTY -> addresses++;
                default -> { }
            }
        }

        void check() {
            Preconditions.checkArgument(labels * addresses <= MAX_LABEL_ADDRESS_PAIRS,
                "Contact vCard has %s LABEL and %s ADR properties: too costly to parse", labels, addresses);
        }

        void reset() {
            labels = 0;
            addresses = 0;
        }
    }

    /**
     * Strict guard for a single card: bounds its length and its LABEL x ADR pairs, and refuses an AGENT property.
     */
    public static void checkCanBeParsed(String cardData) {
        checkLength(cardData);
        LabelAddressCounter counter = new LabelAddressCounter();
        LogicalLine.split(cardData).forEach(line -> {
            Preconditions.checkArgument(!line.propertyName().equals(AGENT_PROPERTY), "Contact vCard with an AGENT property: not parsed");
            counter.count(line);
        });
        counter.check();
    }

    /**
     * Guard for a stored card that should still be read when it has an AGENT: bounds its length, removes its embedded
     * vCards and bounds its LABEL x ADR pairs.
     *
     * @return the card without its embedded vCards, to be parsed in place of the given one
     */
    public static String boundedWithoutEmbeddedVCards(String cardData) {
        checkLength(cardData);
        String withoutEmbeddedVCards = withoutEmbeddedVCards(cardData);
        checkLabelAddressPairsPerCard(withoutEmbeddedVCards);
        return withoutEmbeddedVCards;
    }

    /**
     * Bounds the LABEL x ADR pairs of each top-level card of a file. The properties of a nested card count for the
     * top-level card holding it. The length of the file is not bounded.
     */
    public static void checkLabelAddressPairsPerCard(String vcards) {
        LabelAddressCounter counter = new LabelAddressCounter();
        int depth = 0;
        for (LogicalLine line : LogicalLine.split(vcards)) {
            if (line.isCardBegin()) {
                depth++;
            } else if (line.isCardEnd() && depth > 0) {
                depth--;
                if (depth == 0) {
                    counter.check();
                    counter.reset();
                }
            } else {
                counter.count(line);
            }
        }
        counter.check();
    }

    /**
     * Removes the AGENT properties holding a vCard, whether escaped in their value (vCard 3.0) or written on the following
     * lines (vCard 2.1), and the cards nested in a top-level card, which ez-vcard would parse then drop. An AGENT given
     * by its URI (VALUE parameter) is kept. The other lines are kept as written.
     */
    public static String withoutEmbeddedVCards(String vcards) {
        List<String> kept = new ArrayList<>();
        int depth = 0;
        for (LogicalLine line : LogicalLine.split(vcards)) {
            if (line.isCardBegin()) {
                depth++;
                keepAtTopLevel(kept, line, depth);
            } else if (line.isCardEnd() && depth > 0) {
                keepAtTopLevel(kept, line, depth);
                depth--;
            } else if (depth <= 1 && !line.isAgentHoldingAVCard()) {
                kept.add(line.raw());
            }
        }
        return kept.stream().collect(Collectors.joining(LINE_SEPARATOR));
    }

    private static void checkLength(String cardData) {
        Preconditions.checkArgument(cardData.length() <= MAX_CARD_DATA_LENGTH,
            "Contact vCard of %s characters exceeds %s", cardData.length(), MAX_CARD_DATA_LENGTH);
    }

    private static void keepAtTopLevel(List<String> kept, LogicalLine line, int depth) {
        if (depth == 1) {
            kept.add(line.raw());
        }
    }

    private VCardParseGuard() {
    }
}
