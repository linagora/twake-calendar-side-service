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
package com.linagora.calendar.webadmin.task;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import com.google.common.base.Preconditions;

/**
 * The document an import task waits with: it is only parsed once the task runs, as the parsed events or contacts take many
 * times its size.
 */
public class ImportPayload<T> {
    private final AtomicReference<byte[]> document;
    private final Function<byte[], List<T>> parser;
    private final int count;

    /**
     * @param count of the items {@code parser} reads from the document
     */
    public ImportPayload(byte[] document, Function<byte[], List<T>> parser, int count) {
        this.document = new AtomicReference<>(document);
        this.parser = parser;
        this.count = count;
    }

    public int count() {
        return count;
    }

    /**
     * Forgets the document, hence can only be called once.
     */
    List<T> take() {
        byte[] taken = document.getAndSet(null);
        Preconditions.checkState(taken != null, "The document has already been imported");
        return parser.apply(taken);
    }
}
