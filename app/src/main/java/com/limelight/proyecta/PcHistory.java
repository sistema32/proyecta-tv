package com.limelight.proyecta;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;

/**
 * What the TV remembers about each PC, by its Sunshine uuid: the name it cast with, when it last
 * showed its screen, and whether it was forgotten (then the next cast asks for the PIN again,
 * even though Sunshine still knows this TV). Stored as JSON in ReceiverPrefs.
 */
final class PcHistory {
    static final class Entry {
        final String sender;
        final long lastConnected;

        Entry(String sender, long lastConnected) {
            this.sender = sender;
            this.lastConnected = lastConnected;
        }
    }

    private final JSONObject pcs;
    private final Set<String> forgotten = new HashSet<>();

    PcHistory(String pcsJson, String forgottenJson) {
        pcs = parse(pcsJson);
        JSONObject f = parse(forgottenJson);
        for (Iterator<String> it = f.keys(); it.hasNext(); ) {
            forgotten.add(it.next());
        }
    }

    private static JSONObject parse(String json) {
        if (json == null || json.isEmpty()) {
            return new JSONObject();
        }
        try {
            return new JSONObject(json);
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    Entry get(String uuid) {
        JSONObject o = uuid == null ? null : pcs.optJSONObject(uuid);
        if (o == null) {
            return null;
        }
        return new Entry(o.optString("sender", ""), o.optLong("last", 0));
    }

    /** A PC started showing its screen. It is no longer forgotten. */
    void recordConnection(String uuid, String sender, long now) {
        if (uuid == null) {
            return;
        }
        try {
            JSONObject o = new JSONObject();
            o.put("sender", sender == null ? "" : sender);
            o.put("last", now);
            pcs.put(uuid, o);
        } catch (JSONException ignored) {
            // Only strings and numbers: cannot happen
        }
        forgotten.remove(uuid);
    }

    /** The PC was forgotten on the TV: drop its history and ask for the PIN next time. */
    void forget(String uuid) {
        if (uuid == null) {
            return;
        }
        pcs.remove(uuid);
        forgotten.add(uuid);
    }

    boolean isForgotten(String uuid) {
        return uuid != null && forgotten.contains(uuid);
    }

    String pcsJson() {
        return pcs.toString();
    }

    String forgottenJson() {
        JSONObject o = new JSONObject();
        for (String uuid : forgotten) {
            try {
                o.put(uuid, true);
            } catch (JSONException ignored) {
                // cannot happen
            }
        }
        return o.toString();
    }
}
