package dev.bookshelf.tv;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/** Persistent cumulative snapshots make retries idempotent, including ambiguous HTTP timeouts. */
final class PlaybackJournal {
    private static PlaybackJournal instance;
    private final SharedPreferences preferences;
    private final Map<String, JSONObject> entries = new LinkedHashMap<>();

    static synchronized PlaybackJournal get(Context context) {
        if (instance == null) instance = new PlaybackJournal(context.getApplicationContext());
        return instance;
    }

    private PlaybackJournal(Context context) {
        preferences = context.getSharedPreferences("playback_journal", Context.MODE_PRIVATE);
        try {
            JSONArray saved = new JSONArray(preferences.getString("sessions", "[]"));
            for (int i = 0; i < saved.length(); i++) {
                JSONObject entry = saved.getJSONObject(i);
                // No player survives process death. Close its server session after recovering progress.
                entry.put("closed", true);
                entry.put("dirty", true);
                entries.put(entry.getJSONObject("session").getString("id"), entry);
            }
        } catch (JSONException invalid) {
            // An invalid persisted record is surfaced to the playback UI, never silently discarded.
            throw new IllegalStateException("Saved playback progress is unreadable", invalid);
        }
    }

    static String account(ApiClient api) { return api.server() + "\n" + api.username(); }

    synchronized void save(String account, JSONObject session, boolean closed) {
        entries.put(session.optString("id"), ApiClient.json("account", account, "session", session,
                "closed", closed, "dirty", true));
        persist();
    }

    synchronized double pendingPosition(String account, String item) {
        double position = -1;
        long updated = -1;
        for (JSONObject entry : entries.values()) {
            JSONObject session = entry.optJSONObject("session");
            if (account.equals(entry.optString("account")) && session != null
                    && item.equals(session.optString("libraryItemId"))
                    && session.optLong("updatedAt") >= updated) {
                updated = session.optLong("updatedAt");
                position = session.optDouble("currentTime", -1);
                if (position >= session.optDouble("duration", Double.MAX_VALUE)) position = 0;
            }
        }
        return position;
    }

    private void persist() {
        JSONArray array = new JSONArray();
        for (JSONObject entry : entries.values()) array.put(entry);
        if (!preferences.edit().putString("sessions", array.toString()).commit()) {
            throw new IllegalStateException("Unable to save playback progress on this device");
        }
    }

    void flush(ApiClient api) throws IOException {
        ArrayList<String> ids;
        synchronized (this) { ids = new ArrayList<>(entries.keySet()); }
        IOException failure = null;
        for (String id : ids) {
            JSONObject entry;
            synchronized (this) { entry = entries.get(id); }
            if (entry == null || !api.isLoggedIn() || !account(api).equals(entry.optString("account"))) continue;
            try {
                // Unlike /sync's timeListened delta, local-all replaces the cumulative listening
                // total. A response lost after server commit can therefore safely be retried.
                if (entry.optBoolean("dirty")) {
                    JSONObject response = api.post("/api/session/local-all", ApiClient.json("sessions",
                            new JSONArray().put(entry.optJSONObject("session")), "deviceInfo",
                            ApiClient.json("deviceId", api.deviceId(), "clientName", "Bookshelf TV")));
                    JSONArray results = response.optJSONArray("results");
                    JSONObject result = results == null ? null : results.optJSONObject(0);
                    if (result == null || !id.equals(result.optString("id")) || !result.optBoolean("success")) {
                        throw new IOException("The server did not accept saved listening progress");
                    }
                }
                if (entry.optBoolean("closed")) {
                    try { api.post("/api/session/" + ApiClient.enc(id) + "/close", ApiClient.json()); }
                    catch (ApiClient.ApiException error) { if (error.status != 404) throw error; }
                }
                synchronized (this) {
                    // A checkpoint may have replaced this snapshot while the request was running.
                    if (entries.get(id) == entry) {
                        if (entry.optBoolean("closed")) entries.remove(id);
                        else entries.put(id, ApiClient.json("account", entry.optString("account"),
                                "session", entry.optJSONObject("session"), "closed", false, "dirty", false));
                        persist();
                    }
                }
            } catch (IOException error) { failure = error; }
        }
        if (failure != null) throw failure;
    }
}
