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

package com.linagora.calendar.storage;

import static org.assertj.core.api.Assertions.assertThat;

import org.apache.james.core.MailAddress;
import org.apache.james.core.Username;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class AddressComparatorsTest {
    @ParameterizedTest
    @CsvSource({
        "bob@example.com, bob@example.com",
        "bob@example.com, BOB@example.com",
        "bob@example.com, bob@EXAMPLE.com",
        "bob@example.com, alice@example.com",
        "bob@example.com, bob@example.org",
        "bob@example.com, bobb@example.com",
        "Élodie@example.com, élodie@example.com",
        "straſse@example.com, strasse@example.com",
        "İ@example.com, i@example.com",
        "a@b.example.com, a@c.example.com"
    })
    void mailAddressOrderShouldBeConsistentWithEquals(String first, String second) throws Exception {
        MailAddress firstAddress = new MailAddress(first);
        MailAddress secondAddress = new MailAddress(second);

        int comparison = AddressComparators.MAIL_ADDRESS.compare(firstAddress, secondAddress);

        assertThat(comparison == 0).isEqualTo(firstAddress.equals(secondAddress));
        assertThat(AddressComparators.MAIL_ADDRESS.compare(secondAddress, firstAddress)).isEqualTo(-comparison);
    }

    @ParameterizedTest
    @CsvSource({
        "bob@example.com, bob@example.com",
        "bob@example.com, BOB@EXAMPLE.com",
        "bob@example.com, bob",
        "bob@example.com, alice@example.com",
        "bob@example.com, bob@example.org"
    })
    void usernameOrderShouldBeConsistentWithEquals(String first, String second) {
        Username firstUsername = Username.of(first);
        Username secondUsername = Username.of(second);

        assertThat(AddressComparators.USERNAME.compare(firstUsername, secondUsername) == 0).isEqualTo(firstUsername.equals(secondUsername));
    }
}
