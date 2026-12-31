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

package com.linagora.calendar.dav.importer;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import com.linagora.calendar.dav.VCardParseGuard;

import ezvcard.Ezvcard;
import ezvcard.VCard;
import ezvcard.property.Agent;
import ezvcard.property.Uid;
import ezvcard.property.VCardProperty;

/**
 * A single contact, as stored on the DAV server. Its UID is rewritten to the resource name it is stored
 * under, so that re-importing an exported address book updates the contacts rather than duplicating them.
 *
 * <p>The ez-vcard reader accepts properties its writer refuses (empty or invalid names, invalid parameter
 * values...). Such properties are dropped so that one malformed line does not reject the whole import.
 *
 * <p>So are the vCards embedded in AGENT properties, which vCard 4.0 no longer has: an embedded vCard is escaped again
 * at each level of nesting, so that writing a few dozen levels, a file of 1 KB, would take gigabytes. They are removed
 * from the text before the parse, which would otherwise read them recursively, and the LABEL x ADR pairs of each card,
 * which ez-vcard matches in quadratic time, are bounded: see {@link VCardParseGuard}.
 */
public record ContactToImport(String resourceName, VCard vcard, byte[] payload) {

    public static List<ContactToImport> parse(byte[] vcardPayload) {
        String vcards = VCardParseGuard.withoutEmbeddedVCards(new String(vcardPayload, StandardCharsets.UTF_8));
        VCardParseGuard.checkLabelAddressPairsPerCard(vcards);
        return Ezvcard.parse(vcards)
            .all()
            .stream()
            .map(ContactToImport::of)
            .toList();
    }

    private static ContactToImport of(VCard vcard) {
        String resourceName = DavResourceName.fromUid(Optional.ofNullable(vcard.getUid())
            .map(Uid::getValue)
            .orElse(null));
        vcard.setUid(new Uid(resourceName));
        removeEmbeddedVCards(vcard);

        return new ContactToImport(resourceName, vcard, write(vcard));
    }

    private static void removeEmbeddedVCards(VCard vcard) {
        List<Agent> embedded = vcard.getProperties(Agent.class)
            .stream()
            .filter(agent -> agent.getVCard() != null)
            .toList();

        embedded.forEach(vcard::removeProperty);
    }

    private static byte[] write(VCard vcard) {
        try {
            return serialize(vcard);
        } catch (IllegalArgumentException e) {
            removeUnwritableProperties(vcard);
            return serialize(vcard);
        }
    }

    private static void removeUnwritableProperties(VCard vcard) {
        List<VCardProperty> unwritableProperties = vcard.getProperties()
            .stream()
            .filter(property -> !isWritable(vcard, property))
            .toList();

        unwritableProperties.forEach(vcard::removeProperty);
    }

    private static boolean isWritable(VCard vcard, VCardProperty property) {
        VCard singlePropertyVCard = new VCard(vcard.getVersion());
        singlePropertyVCard.addProperty(property);
        try {
            serialize(singlePropertyVCard);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static byte[] serialize(VCard vcard) {
        return Ezvcard.write(vcard)
            .prodId(false)
            .go()
            .getBytes(StandardCharsets.UTF_8);
    }
}
