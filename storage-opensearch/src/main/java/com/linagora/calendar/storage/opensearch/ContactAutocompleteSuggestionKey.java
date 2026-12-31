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
 ********************************************************************/

package com.linagora.calendar.storage.opensearch;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.Optional;

import com.google.common.hash.Hashing;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteText;

final class ContactAutocompleteSuggestionKey {
    static String of(String email, Optional<String> displayName) {
        var digest = Hashing.sha256().newHasher();
        byte[] normalizedEmail = ContactAutocompleteText.normalize(email).getBytes(StandardCharsets.UTF_8);
        digest.putBytes(ByteBuffer.allocate(Integer.BYTES).putInt(normalizedEmail.length).array());
        digest.putBytes(normalizedEmail);
        digest.putByte((byte) (displayName.isPresent() ? 1 : 0));
        displayName.ifPresent(name -> {
            byte[] normalizedName = ContactAutocompleteText.normalize(name).getBytes(StandardCharsets.UTF_8);
            digest.putBytes(ByteBuffer.allocate(Integer.BYTES).putInt(normalizedName.length).array());
            digest.putBytes(normalizedName);
        });
        return HexFormat.of().formatHex(digest.hash().asBytes());
    }

    private ContactAutocompleteSuggestionKey() {
    }
}
