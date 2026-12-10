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

package com.linagora.calendar.webadmin.service;

import jakarta.inject.Inject;

import org.apache.james.core.Username;

import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.OpenPaaSUser;
import com.linagora.calendar.storage.OpenPaaSUserDAO;
import com.linagora.calendar.storage.UploadedFileDAO;
import com.linagora.calendar.storage.booking.BookingLinkDAO;
import com.linagora.calendar.storage.exception.UserNotFoundException;

import reactor.core.publisher.Mono;

/**
 * Updates a registered user. Upon a change of their address, the records of the side service naming the user by
 * address follow: booking links and domain member card. Uploaded files, short lived pending an import, are dropped.
 * See issue #1732.
 */
public class RegisteredUserUpdateService {
    private final OpenPaaSUserDAO userDAO;
    private final BookingLinkDAO bookingLinkDAO;
    private final UploadedFileDAO uploadedFileDAO;
    private final DomainMemberCardRenaming domainMemberCardRenaming;

    @Inject
    public RegisteredUserUpdateService(OpenPaaSUserDAO userDAO, BookingLinkDAO bookingLinkDAO,
                                       UploadedFileDAO uploadedFileDAO, DomainMemberCardRenaming domainMemberCardRenaming) {
        this.userDAO = userDAO;
        this.bookingLinkDAO = bookingLinkDAO;
        this.uploadedFileDAO = uploadedFileDAO;
        this.domainMemberCardRenaming = domainMemberCardRenaming;
    }

    public Mono<Void> update(OpenPaaSId id, Username username, String firstname, String lastname) {
        OpenPaaSUser updated = new OpenPaaSUser(username, id, firstname, lastname);
        return userDAO.retrieve(id)
            .switchIfEmpty(Mono.error(() -> new UserNotFoundException(id)))
            .flatMap(previous -> userDAO.update(id, username, firstname, lastname)
                .then(Mono.defer(() -> carryAddressChange(previous.username(), updated))));
    }

    private Mono<Void> carryAddressChange(Username previous, OpenPaaSUser updated) {
        if (previous.equals(updated.username())) {
            return Mono.empty();
        }
        return bookingLinkDAO.reassign(previous, updated.username())
            .then(uploadedFileDAO.deleteFiles(previous))
            .then(domainMemberCardRenaming.rename(previous, updated));
    }
}
