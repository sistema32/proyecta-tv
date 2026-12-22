package com.limelight.proyecta;

/**
 * The names of the apps a casting computer lets the TV open on it (POST /api/v1/apps). The
 * computer only sends names; what each one opens stays on the computer, in a list its IT keeps.
 */
final class AppNames {
    private AppNames() {}

    /** At most 30 names of up to 60 characters, without control characters. */
    static java.util.List<String> parse(org.json.JSONArray array) {
        java.util.List<String> names = new java.util.ArrayList<>();
        if (array == null) {
            return names;
        }
        if (array.length() > 30) {
            throw new IllegalArgumentException("At most 30 apps");
        }
        for (int i = 0; i < array.length(); i++) {
            String name = OverlayState.Change.clean(array.optString(i, "")).trim();
            if (name.isEmpty() || name.length() > 60) {
                throw new IllegalArgumentException("App names must have 1 to 60 characters");
            }
            if (!names.contains(name)) {
                names.add(name);
            }
        }
        return names;
    }
}
