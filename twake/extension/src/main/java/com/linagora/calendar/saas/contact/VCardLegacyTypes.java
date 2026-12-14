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

import java.util.Optional;
import java.util.function.Function;

import org.apache.commons.lang3.Strings;

import ezvcard.VCard;
import ezvcard.VCardVersion;
import ezvcard.parameter.AddressType;
import ezvcard.parameter.EmailType;
import ezvcard.parameter.TelephoneType;
import ezvcard.parameter.VCardParameter;
import ezvcard.property.Email;
import ezvcard.property.Telephone;
import ezvcard.property.VCardProperty;
import it.cnr.iit.jscontact.tools.vcard.extensions.property.ExtendedAddress;

/**
 * jscontact-tools validates every card against vCard 4.0, and refuses one holding a TYPE value that vCard 2.1 and 3.0
 * define but vCard 4.0 does not, for instance {@code EMAIL;TYPE=internet}, written by many vCard 3.0 clients. Those
 * values are removed from the EMAIL, TEL and ADR properties before converting: they carry no meaning JSContact keeps
 * ({@code internet} is the default kind of an email address), the other TYPE values and parameters are kept, and the
 * validation stays enabled. {@code pref}, that the converter turns into a preference, is kept.
 */
final class VCardLegacyTypes {
    private static final String PREF = "pref";

    static void remove(VCard vCard) {
        vCard.getProperties()
            .forEach(VCardLegacyTypes::removeFrom);
    }

    private static void removeFrom(VCardProperty property) {
        knownType(property)
            .ifPresent(knownType -> property.getParameters().getTypes()
                .removeIf(type -> isLegacy(knownType.apply(type))));
    }

    private static Optional<Function<String, VCardParameter>> knownType(VCardProperty property) {
        return switch (property) {
            case Email ignored -> Optional.of(EmailType::find);
            case Telephone ignored -> Optional.of(TelephoneType::find);
            case ExtendedAddress ignored -> Optional.of(AddressType::find);
            default -> Optional.empty();
        };
    }

    // An unknown value (null) is not validated, hence left as is
    private static boolean isLegacy(VCardParameter type) {
        return type != null
            && !Strings.CI.equals(type.getValue(), PREF)
            && !type.isSupportedBy(VCardVersion.V4_0);
    }

    private VCardLegacyTypes() {
    }
}
