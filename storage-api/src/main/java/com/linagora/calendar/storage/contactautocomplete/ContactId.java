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

package com.linagora.calendar.storage.contactautocomplete;

import java.net.URI;

import org.apache.commons.lang3.StringUtils;

import com.google.common.base.Preconditions;

public record ContactId(String value) {
    /** Uses the decoded resource filename, including its extension, rather than the vCard UID. */
    public static ContactId fromHref(URI href) {
        String filename = StringUtils.substringAfterLast(href.getPath(), "/");
        Preconditions.checkArgument(StringUtils.isNotBlank(filename), "Invalid contact href: %s", href);
        return new ContactId(filename);
    }

    public ContactId {
        Preconditions.checkArgument(StringUtils.isNotBlank(value), "contactId must not be blank");
    }
}
