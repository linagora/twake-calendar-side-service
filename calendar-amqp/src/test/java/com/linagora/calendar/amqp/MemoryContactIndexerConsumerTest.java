/********************************************************************
 *  As a subpart of Twake Mail, this file is edited by Linagora.    *
 *                                                                  *
 *  This file is subject to the Affero Gnu Public License           *
 *  version 3.                                                      *
 ********************************************************************/

package com.linagora.calendar.amqp;

import java.io.IOException;

import org.junit.jupiter.api.BeforeEach;

import com.linagora.calendar.storage.contactautocomplete.MemoryContactAutocompleteService;

class MemoryContactIndexerConsumerTest extends ContactIndexerConsumerContract {
    @BeforeEach
    void setUp() throws IOException {
        startConsumer(new MemoryContactAutocompleteService());
    }
}
