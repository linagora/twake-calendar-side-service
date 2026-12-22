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

package com.linagora.calendar.storage.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import com.linagora.calendar.storage.model.ResourceId;

class BookingLinkResourceUtilTest {
    private static List<String> resources(int count) {
        return IntStream.range(0, count).mapToObj("resource-%d"::formatted).toList();
    }

    @Test
    void parseShouldKeepTheFirstOfEachResourceInOrder() {
        assertThat(BookingLinkResourceUtil.parse(List.of("b", " a ", "b", "c", "a")))
            .containsExactly(new ResourceId("b"), new ResourceId("a"), new ResourceId("c"));
    }

    @Test
    void parseShouldOnlyCountDistinctResources() {
        List<String> resources = resources(BookingLinkResourceUtil.MAX_RESOURCES);

        assertThat(BookingLinkResourceUtil.parse(Stream.concat(resources.stream(), resources.stream()).toList()))
            .hasSize(BookingLinkResourceUtil.MAX_RESOURCES);
    }

    @Test
    void parseShouldThrowWhenTooManyResources() {
        assertThatThrownBy(() -> BookingLinkResourceUtil.parse(resources(BookingLinkResourceUtil.MAX_RESOURCES + 1)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("'resources' must not contain more than 20 entries");
    }

    @Test
    void parseShouldRejectABlankResourceAfterTheLimit() {
        assertThatThrownBy(() -> BookingLinkResourceUtil.parse(Stream.concat(resources(50).stream(), Stream.of(" ")).toList()))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("'resources' entries must not be blank");
    }
}
