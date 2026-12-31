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

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import reactor.core.publisher.Mono;

public class MemoryTombstoneRepository implements TombstoneRepository {
    private final Map<Key, Tombstone> tombstones = new ConcurrentHashMap<>();

    @Override
    public Mono<Void> save(Tombstone tombstone) {
        return Mono.fromRunnable(() -> tombstones.putIfAbsent(tombstone.key(), tombstone));
    }

    @Override
    public Mono<Tombstone> find(Key key) {
        return Mono.fromCallable(() -> tombstones.get(key));
    }

    @Override
    public Mono<Void> remove(Key key) {
        return Mono.fromRunnable(() -> tombstones.remove(key));
    }
}
