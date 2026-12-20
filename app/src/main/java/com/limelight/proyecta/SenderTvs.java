package com.limelight.proyecta;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The TVs this phone knows: the ones it used (kept in settings, with the key each TV gave for
 * showing files without asking again) plus the ones found on the network right now.
 * Kept free of Android classes so it can be tested.
 */
final class SenderTvs {

    static final class Tv {
        String id = "";
        String name = "";
        String address = "";
        int port = ControlServer.DEFAULT_PORT;
        long lastUsed;
        String token = "";
        // Live state, not saved
        boolean online;
        String state = "";
        boolean showing;

        String key() {
            return id.isEmpty() ? address + ":" + port : id;
        }

        JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("name", name);
            o.put("address", address);
            o.put("port", port);
            o.put("lastUsed", lastUsed);
            o.put("token", token);
            return o;
        }

        static Tv fromJson(JSONObject o) {
            Tv tv = new Tv();
            tv.id = o.optString("id", "");
            tv.name = o.optString("name", "");
            tv.address = o.optString("address", "");
            tv.port = o.optInt("port", ControlServer.DEFAULT_PORT);
            tv.lastUsed = o.optLong("lastUsed", 0);
            tv.token = o.optString("token", "");
            return tv;
        }
    }

    private final List<Tv> tvs = new ArrayList<>();

    static SenderTvs parse(String json) {
        SenderTvs list = new SenderTvs();
        if (json == null || json.isEmpty()) {
            return list;
        }
        try {
            JSONArray a = new JSONArray(json);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && !o.optString("address", "").isEmpty()) {
                    list.tvs.add(Tv.fromJson(o));
                }
            }
        } catch (JSONException ignored) {
            // A damaged list starts empty
        }
        return list;
    }

    /** Only the TVs that were used are saved; ones merely seen on the network are not. */
    String toJson() {
        JSONArray a = new JSONArray();
        for (Tv tv : tvs) {
            if (tv.lastUsed > 0) {
                try {
                    a.put(tv.toJson());
                } catch (JSONException ignored) {}
            }
        }
        return a.toString();
    }

    synchronized Tv find(String id, String address, int port) {
        for (Tv tv : tvs) {
            if (!id.isEmpty() && id.equals(tv.id)) {
                return tv;
            }
        }
        for (Tv tv : tvs) {
            // An entry without an id (typed code) is the same TV as a found one at its address
            if (tv.address.equals(address) && tv.port == port && (tv.id.isEmpty() || id.isEmpty())) {
                return tv;
            }
        }
        return null;
    }

    /**
     * A TV answered (found on the network, by its code or by its QR): updates the entry with the
     * same id, which keeps its key and last use even when the TV's address changed, or adds it.
     */
    synchronized Tv seen(String id, String name, String address, int port, String state, boolean showing) {
        Tv tv = find(id, address, port);
        if (tv == null) {
            tv = new Tv();
            tvs.add(tv);
        }
        if (!id.isEmpty()) {
            tv.id = id;
        }
        if (!name.isEmpty()) {
            tv.name = name;
        }
        tv.address = address;
        tv.port = port;
        tv.online = true;
        tv.state = state;
        tv.showing = showing;
        return tv;
    }

    synchronized void used(Tv tv, long now) {
        tv.lastUsed = now;
    }

    synchronized void forget(Tv tv) {
        tvs.remove(tv);
    }

    synchronized void forgetAll() {
        tvs.clear();
    }

    /** Online first, then the most recently used, then by name. */
    synchronized List<Tv> ordered() {
        List<Tv> copy = new ArrayList<>(tvs);
        Collections.sort(copy, (a, b) -> {
            if (a.online != b.online) {
                return a.online ? -1 : 1;
            }
            if (a.lastUsed != b.lastUsed) {
                return Long.compare(b.lastUsed, a.lastUsed);
            }
            return a.name.compareToIgnoreCase(b.name);
        });
        return copy;
    }

    synchronized int size() {
        return tvs.size();
    }
}
