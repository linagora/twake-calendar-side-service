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

package com.linagora.calendar.saas.contact;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.apache.commons.lang3.StringUtils;

import ezvcard.VCard;
import it.cnr.iit.jscontact.tools.dto.Card;
import it.cnr.iit.jscontact.tools.exceptions.CardException;
import it.cnr.iit.jscontact.tools.vcard.converters.config.VCard2JSContactConfig;
import it.cnr.iit.jscontact.tools.vcard.converters.vcard2jscontact.VCard2JSContact;
import it.cnr.iit.jscontact.tools.vcard.extensions.property.ExtendedStructuredName;

/**
 * jscontact-tools 2.1.0 {@link VCard2JSContact} holds the state of the card being converted (default language of its
 * names, custom time zones that also pile up from one card to the next): an instance can neither be shared between
 * threads nor reused. A new one, with its own configuration, is hence built for every conversion.
 *
 * <p>Its conversion is quadratic in the number of name components (each one copies the array of the previous ones) and
 * of properties (grouped and extension properties scan or copy the others): cards over {@link #MAX_PROPERTIES}
 * properties or {@link #MAX_NAME_COMPONENTS} name components are refused, as any user can store one over CardDAV.
 */
final class VCardToJSContact {
    static final int MAX_PROPERTIES = 1000;
    static final int MAX_NAME_COMPONENTS = 100;
    private static final String INTERNET_EMAIL_TYPE = "internet";

    static List<Card> convert(VCard... vCards) throws CardException {
        for (VCard vCard : vCards) {
            checkBounds(vCard);
            removeLegacyInternetEmailType(vCard);
        }
        return VCard2JSContact.builder()
            .config(VCard2JSContactConfig.builder().build())
            .build()
            .convert(vCards);
    }

    private static void checkBounds(VCard vCard) throws CardException {
        int properties = vCard.getProperties().size();
        if (properties > MAX_PROPERTIES) {
            throw new CardException("vCard has " + properties + " properties, more than " + MAX_PROPERTIES);
        }
        int nameComponents = vCard.getProperties(ExtendedStructuredName.class).stream()
            .mapToInt(VCardToJSContact::nameComponents)
            .sum();
        if (nameComponents > MAX_NAME_COMPONENTS) {
            throw new CardException("vCard has " + nameComponents + " name components, more than " + MAX_NAME_COMPONENTS);
        }
    }

    // vCard 2.1 and 3.0 clients (Thunderbird, Apple...) write EMAIL;TYPE=internet, a type vCard 4.0 dropped: the converter
    // validates the card against vCard 4.0 and refuses it (W09). Every email being an internet one, the type carries nothing.
    private static void removeLegacyInternetEmailType(VCard vCard) {
        vCard.getEmails()
            .forEach(email -> email.getParameters().getTypes().removeIf(INTERNET_EMAIL_TYPE::equalsIgnoreCase));
    }

    // The given name is a single value, but the converter splits it on commas
    private static int nameComponents(ExtendedStructuredName name) {
        int given = Optional.ofNullable(name.getGiven())
            .map(value -> StringUtils.countMatches(value, ',') + 1)
            .orElse(0);
        return given + Stream.of(name.getFamilyNames(), name.getAdditionalNames(), name.getPrefixes(), name.getSuffixes(),
                name.getSurname2(), name.getGeneration())
            .mapToInt(List::size)
            .sum();
    }

    private VCardToJSContact() {
    }
}
