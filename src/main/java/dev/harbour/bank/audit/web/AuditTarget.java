package dev.harbour.bank.audit.web;

import java.util.Map;

/**
 * Works out which record a request was about, from the matched route, its path variables, and (for
 * creations, where the id did not exist yet) the {@code Location} header of the response.
 *
 * <p>Pure functions, tested without a web server.
 */
record AuditTarget(String type, String id) {

    private static final String PREFIX = "/api/v1/";

    static AuditTarget resolve(String routePattern, Map<String, String> pathVariables, String location) {
        if (routePattern == null || !routePattern.startsWith(PREFIX)) {
            return new AuditTarget(null, null);
        }
        String rest = routePattern.substring(PREFIX.length());
        int slash = rest.indexOf('/');
        String type = slash < 0 ? rest : rest.substring(0, slash);
        String id = pathVariables == null ? null : pathVariables.get("id");
        if (id == null && location != null) {
            id = lastSegment(location);
        }
        return new AuditTarget(type.isEmpty() ? null : type, id);
    }

    private static String lastSegment(String location) {
        String path = location;
        int query = path.indexOf('?');
        if (query >= 0) {
            path = path.substring(0, query);
        }
        while (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        int slash = path.lastIndexOf('/');
        String segment = slash < 0 ? path : path.substring(slash + 1);
        return segment.isEmpty() ? null : segment;
    }
}
