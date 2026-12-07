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

package com.linagora.calendar.restapi;

import java.util.List;
import java.util.function.Function;

import org.apache.james.jmap.Endpoint;
import org.apache.james.jmap.JMAPRoute;
import org.apache.james.jmap.UriMatcher;

/**
 * Value of the {@code uri} tag of the reactor-netty server meters: the template of the route serving the path, so that
 * the number of meters does not grow with the distinct paths clients request.
 */
public class RouteTemplateUriTag implements Function<String, String> {
    public static final String DAV = "/dav/*";
    public static final String UNKNOWN = "UNKNOWN";

    private record Template(String path, UriMatcher matcher) {
    }

    private final List<Template> templates;

    public RouteTemplateUriTag(List<JMAPRoute> routes) {
        this.templates = routes.stream()
            .map(JMAPRoute::getEndpoint)
            .map(Endpoint::getPath)
            .distinct()
            .map(path -> new Template(path, UriMatcher.Impl.of(path)))
            .toList();
    }

    @Override
    public String apply(String path) {
        String absolutePath = path.startsWith("/") ? path : "/" + path;
        return templates.stream()
            .filter(template -> template.path().equals(absolutePath))
            .findFirst()
            .or(() -> templates.stream()
                .filter(template -> template.matcher().matches(absolutePath))
                .findFirst())
            .map(Template::path)
            .orElseGet(() -> fallback(absolutePath));
    }

    private static String fallback(String path) {
        if (path.equals("/dav") || path.startsWith("/dav/")) {
            return DAV;
        }
        return UNKNOWN;
    }
}
