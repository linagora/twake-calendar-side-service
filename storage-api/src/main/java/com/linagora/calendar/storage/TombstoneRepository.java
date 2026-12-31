/********************************************************************
 *  As a subpart of Twake Mail, this file is edited by Linagora.    *
 *                                                                  *
 *  https://twake-mail.com/                                         *
 *  https://linagora.com                                            *
 *                                                                  *
 *  This file is subject to The Affero Gnu Public License           *
 *  version 3.                                                      *
 ********************************************************************/

package com.linagora.calendar.storage;

import java.util.Objects;

import reactor.core.publisher.Mono;

public interface TombstoneRepository {
    sealed interface Key {
        record AddressBook(AddressBookURL url) implements Key {
            public AddressBook {
                Objects.requireNonNull(url);
            }
        }
    }

    record Tombstone(Key key, OpenPaaSId domainId) {
        public static Tombstone addressBook(AddressBookURL url, OpenPaaSId domainId) {
            return new Tombstone(new Key.AddressBook(url), domainId);
        }
    }

    Mono<Void> save(Tombstone tombstone);

    Mono<Tombstone> find(Key key);

    default Mono<Boolean> exists(Key key) {
        return find(key).hasElement();
    }

    Mono<Void> remove(Key key);
}
