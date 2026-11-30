package dev.bookshelf.tv;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Blocking Audiobookshelf API. Call network methods off the main thread. */
public final class ApiClient {
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private static volatile ApiClient instance;
    private final SessionStorage storage;
    private final SharedPreferences preferences;
    private final String deviceId;
    private final Object stateLock = new Object();
    private final Object refreshLock = new Object();
    private final OkHttpClient rawHttp;
    private final OkHttpClient http;
    private volatile State state;
    private long revision;
    private OkHttpClient scopedHttp;
    private Object scopedIdentity;

    public static ApiClient get(Context context) {
        ApiClient result = instance;
        if (result == null) {
            synchronized (ApiClient.class) {
                result = instance;
                if (result == null) {
                    Context app = context.getApplicationContext();
                    SharedPreferences settings = app.getSharedPreferences("settings", Context.MODE_PRIVATE);
                    String id = settings.getString("deviceId", null);
                    if (id == null) {
                        id = UUID.randomUUID().toString();
                        settings.edit().putString("deviceId", id).apply();
                    }
                    result = new ApiClient(new SecureStore(app), settings, id);
                    instance = result;
                }
            }
        }
        return result;
    }

    // Storage injection keeps transport tests independent of Android and its keystore.
    ApiClient(SessionStorage storage, SharedPreferences preferences, String deviceId) {
        this.storage = storage;
        this.preferences = preferences;
        this.deviceId = deviceId;
        try {
            Session saved = storage.load();
            if (saved != null) {
                HttpUrl base = normalizeServer(saved.server);
                if (!validToken(saved.access) || (!saved.refresh.isEmpty() && !validToken(saved.refresh))) {
                    throw new IOException("Invalid saved session.");
                }
                state = new State(new Session(base.toString(), saved.username, saved.access, saved.refresh), new Object());
            }
        } catch (IOException | IllegalArgumentException e) {
            storage.clear();
        }
        rawHttp = new OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .build();
        http = rawHttp.newBuilder()
                .followRedirects(true)
                // Never allow a redirect to turn HTTPS into cleartext HTTP.
                .followSslRedirects(false)
                .addInterceptor(chain -> {
                    Request request = chain.request();
                    State original = request.tag(State.class);
                    State current = state;
                    if (original != null && (current == null || current.identity != original.identity)) {
                        throw new IOException("The signed-in account changed. Please try again.");
                    }
                    original = current;
                    if (original == null || !inScope(original.session, request.url())) {
                        return chain.proceed(withoutCredentials(request));
                    }
                    Request authorized = request.newBuilder()
                            .header("Authorization", "Bearer " + original.session.access)
                            .removeHeader("x-refresh-token").build();
                    Response response = chain.proceed(authorized);
                    if (response.code() != 401 || !inScope(original.session, response.request().url())
                            || (request.body() != null && (request.body().isOneShot() || request.body().isDuplex()))) {
                        return response;
                    }
                    State renewed;
                    try {
                        renewed = refresh(original);
                    } catch (IOException e) {
                        response.close();
                        throw e;
                    }
                    if (renewed == null) return response;
                    response.close();
                    // Exactly one replay, outside the refresh transport (which has no interceptors).
                    return chain.proceed(request.newBuilder()
                            .header("Authorization", "Bearer " + renewed.session.access)
                            .removeHeader("x-refresh-token").build());
                })
                .addNetworkInterceptor(chain -> {
                    Request request = chain.request();
                    State current = state;
                    State expected = request.tag(State.class);
                    if (expected != null && (current == null || current.identity != expected.identity)) {
                        throw new IOException("The signed-in account changed. Please try again.");
                    }
                    // Also runs on redirects: never leak credentials to a CDN, another origin,
                    // or a different application on the reverse proxy's host.
                    if (current == null || !inScope(current.session, request.url())) {
                        request = withoutCredentials(request);
                    }
                    return chain.proceed(request);
                }).build();
    }

    public boolean isLoggedIn() { return state != null; }
    public String server() {
        State current = state;
        if (current == null) return "";
        String server = current.session.server;
        return server.endsWith("/") ? server.substring(0, server.length() - 1) : server;
    }
    public String username() { State current = state; return current == null ? "" : current.session.username; }
    public String token() { State current = state; return current == null ? "" : current.session.access; }
    public String deviceId() { return deviceId; }
    public SharedPreferences preferences() { return preferences; }
    /** Capture this client when preparing playback; it cannot cross an account switch. */
    public OkHttpClient http() {
        synchronized (stateLock) {
            Object identity = state == null ? null : state.identity;
            if (scopedHttp == null || scopedIdentity != identity) {
                OkHttpClient.Builder builder = http.newBuilder();
                builder.interceptors().add(0, chain -> {
                    State current = state;
                    if ((current == null ? null : current.identity) != identity) {
                        throw new IOException("The signed-in account changed. Please try again.");
                    }
                    Request request = chain.request();
                    if (current != null) request = request.newBuilder().tag(State.class, current).build();
                    return chain.proceed(request);
                });
                scopedIdentity = identity;
                scopedHttp = builder.build();
            }
            return scopedHttp;
        }
    }

    public void login(String server, String username, String password) throws IOException {
        final HttpUrl base;
        try {
            base = normalizeServer(server);
        } catch (IllegalArgumentException e) {
            throw new IOException("Enter an HTTP or HTTPS server URL without credentials, query, or fragment.");
        }
        if (username == null || username.trim().isEmpty() || password == null) {
            throw new IOException("Enter a username and password.");
        }
        final long attempt;
        synchronized (stateLock) { attempt = ++revision; }
        JSONObject result = executeObject(rawHttp, new Request.Builder()
                .url(resolve(base, "/login"))
                .header("x-return-tokens", "true")
                .post(body(json("username", username, "password", password))).build());
        Session authenticated = readSession(base, username, result, false);
        synchronized (stateLock) {
            if (revision != attempt) throw new IOException("Sign-in was cancelled.");
            storage.save(authenticated);
            state = new State(authenticated, new Object());
        }
    }

    /** Clears locally before contacting the server, so signing out works offline. */
    public void logout() throws IOException {
        State previous;
        synchronized (stateLock) {
            previous = state;
            ++revision;
            state = null;
            storage.clear();
        }
        if (previous == null) return;
        Request.Builder request = new Request.Builder()
                .url(resolve(previous.session.base, "/logout"))
                .header("Authorization", "Bearer " + previous.session.access)
                .post(body(new JSONObject()));
        if (!previous.session.refresh.isEmpty()) request.header("x-refresh-token", previous.session.refresh);
        executeObject(rawHttp, request.build());
    }

    public void clearSession() {
        synchronized (stateLock) {
            ++revision;
            state = null;
            storage.clear();
        }
    }

    public String url(String path) {
        State current = state;
        if (current == null) throw new IllegalStateException("Sign in first.");
        return resolve(current.session.base, path).toString();
    }

    public JSONObject getObject(String path) throws IOException {
        return executeObject(http, request(path).get().build());
    }

    public JSONArray getArray(String path) throws IOException {
        String text = executeText(http, request(path).get().build());
        try { return new JSONArray(text); }
        catch (JSONException e) { throw new IOException("Server returned an invalid JSON array."); }
    }

    public JSONObject post(String path, JSONObject body) throws IOException {
        return executeObject(http, request(path).post(body(body)).build());
    }

    public JSONObject patch(String path, JSONObject body) throws IOException {
        return executeObject(http, request(path).patch(body(body)).build());
    }

    public JSONObject user() throws IOException { return getObject("/api/me"); }

    public byte[] cover(String itemId, int width) throws IOException {
        Request request = request("/api/items/" + enc(itemId) + "/cover?width=" + Math.max(1, width)).get().build();
        try (Response response = execute(http, request)) {
            requireSuccess(response);
            ResponseBody body = response.body();
            return body == null ? new byte[0] : body.bytes();
        }
    }

    public static String enc(String value) {
        if (value == null) throw new IllegalArgumentException("A URI component cannot be null.");
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        StringBuilder encoded = new StringBuilder(bytes.length);
        final String hex = "0123456789ABCDEF";
        for (byte b : bytes) {
            int c = b & 255;
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '-' || c == '_' || c == '.' || c == '~') encoded.append((char) c);
            else encoded.append('%').append(hex.charAt(c >>> 4)).append(hex.charAt(c & 15));
        }
        return encoded.toString();
    }

    public static JSONObject json(Object... pairs) {
        if ((pairs.length & 1) != 0) throw new IllegalArgumentException("Expected key/value pairs.");
        JSONObject result = new JSONObject();
        try {
            for (int i = 0; i < pairs.length; i += 2) {
                if (!(pairs[i] instanceof String)) throw new IllegalArgumentException("JSON keys must be strings.");
                result.put((String) pairs[i], pairs[i + 1] == null ? JSONObject.NULL : pairs[i + 1]);
            }
        } catch (JSONException e) { throw new IllegalArgumentException("Invalid JSON value."); }
        return result;
    }

    private State refresh(State original) throws IOException {
        synchronized (refreshLock) {
            State current = state;
            if (current == null || current.identity != original.identity) return null;
            if (!current.session.access.equals(original.session.access)) return current;
            if (current.session.refresh.isEmpty()) return null;
            JSONObject response;
            try {
                response = executeObject(rawHttp, new Request.Builder()
                        .url(resolve(current.session.base, "/auth/refresh"))
                        .header("x-refresh-token", current.session.refresh)
                        .post(body(new JSONObject())).build());
            } catch (ApiException e) {
                if (e.status == 401 || e.status == 403) {
                    synchronized (stateLock) {
                        if (state != null && state.identity == current.identity) {
                            state = null;
                            storage.clear();
                        }
                    }
                }
                throw e;
            }
            Session session = readSession(current.session.base, current.session.username, response, true);
            synchronized (stateLock) {
                if (state == null || state.identity != current.identity) return null;
                storage.save(session);
                State renewed = new State(session, current.identity);
                state = renewed;
                return renewed;
            }
        }
    }

    private static Session readSession(HttpUrl base, String username, JSONObject result, boolean refreshing) throws IOException {
        JSONObject user = result.optJSONObject("user");
        if (user == null) throw new IOException("Server did not return user credentials.");
        String access = user.optString("accessToken", "");
        boolean modern = !access.isEmpty();
        String refresh = user.optString("refreshToken", "");
        if (access.isEmpty() && !refreshing) access = user.optString("token", "");
        if (!validToken(access) || (!refresh.isEmpty() && !validToken(refresh))
                || ((refreshing || modern) && refresh.isEmpty())) {
            throw new IOException("Server did not return valid authentication tokens.");
        }
        return new Session(base.toString(), user.optString("username", username), access, refresh);
    }

    private static boolean validToken(String token) {
        if (token == null || token.isEmpty()) return false;
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (c <= 32 || c >= 127) return false;
        }
        return true;
    }

    static HttpUrl normalizeServer(String server) {
        if (server == null) throw new IllegalArgumentException("Missing server URL.");
        rejectUnsafeCharacters(server);
        String value = server.trim();
        if (!value.regionMatches(true, 0, "https://", 0, 8) && !value.regionMatches(true, 0, "http://", 0, 7)) {
            throw new IllegalArgumentException("An explicit HTTP or HTTPS URL is required.");
        }
        HttpUrl url = HttpUrl.get(value);
        if (!url.username().isEmpty() || !url.password().isEmpty() || url.query() != null || url.fragment() != null
                || value.substring(value.indexOf("://") + 3).split("/", 2)[0].contains("@")) {
            throw new IllegalArgumentException("Server URL cannot contain credentials, a query, or a fragment.");
        }
        String path = url.encodedPath();
        while (path.endsWith("/") && path.length() > 1) path = path.substring(0, path.length() - 1);
        return url.newBuilder().encodedPath(path.equals("/") ? "/" : path + "/").build();
    }

    static HttpUrl resolve(HttpUrl base, String path) {
        if (path == null) throw new IllegalArgumentException("Missing request path.");
        rejectUnsafeCharacters(path);
        if (path.startsWith("//")) throw new IllegalArgumentException("Network-relative URLs are not allowed.");
        String relative = path;
        if (path.matches("^[a-zA-Z][a-zA-Z0-9+.-]*:.*")) {
            HttpUrl absolute = HttpUrl.get(path);
            if (!sameOrigin(base, absolute) || !absolute.username().isEmpty() || !absolute.password().isEmpty()
                    || absolute.fragment() != null || path.substring(path.indexOf("://") + 3).split("/", 2)[0].contains("@")) {
                throw new IllegalArgumentException("Authenticated URLs must use the configured server origin.");
            }
            relative = absolute.encodedPath() + (absolute.encodedQuery() == null ? "" : "?" + absolute.encodedQuery());
        }
        if (relative.contains("#")) throw new IllegalArgumentException("Request URLs cannot contain fragments.");
        int query = relative.indexOf('?');
        String requestPath = query < 0 ? relative : relative.substring(0, query);
        String requestQuery = query < 0 ? null : relative.substring(query + 1);
        while (requestPath.startsWith("/")) requestPath = requestPath.substring(1);
        String prefix = base.encodedPath();
        prefix = prefix.equals("/") ? "" : prefix.substring(1, prefix.length() - 1);
        if (!prefix.isEmpty() && (requestPath.equals(prefix) || requestPath.startsWith(prefix + "/"))) {
            requestPath = requestPath.substring(prefix.length());
            if (requestPath.startsWith("/")) requestPath = requestPath.substring(1);
        }
        HttpUrl resolved = base.newBuilder().encodedPath(base.encodedPath() + requestPath).encodedQuery(requestQuery).build();
        if (!inScope(base, resolved)) {
            throw new IllegalArgumentException("Request path escapes the configured server prefix.");
        }
        return resolved;
    }

    private static void rejectUnsafeCharacters(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 32 || c == 127 || c == '\\') throw new IllegalArgumentException("Invalid URL character.");
        }
    }

    private static boolean sameOrigin(HttpUrl a, HttpUrl b) {
        return a.scheme().equals(b.scheme()) && a.host().equals(b.host()) && a.port() == b.port();
    }

    private static boolean inScope(Session session, HttpUrl url) {
        return inScope(session.base, url);
    }

    private static boolean inScope(HttpUrl base, HttpUrl url) {
        if (!sameOrigin(base, url) || !url.username().isEmpty() || !url.password().isEmpty()) return false;
        String prefix = base.encodedPath();
        String path = url.encodedPath();
        return prefix.equals("/") || path.startsWith(prefix) || path.equals(prefix.substring(0, prefix.length() - 1));
    }

    private Request.Builder request(String path) throws IOException {
        State current = state;
        if (current == null) throw new IOException("Sign in first.");
        return new Request.Builder().url(resolve(current.session.base, path)).tag(State.class, current);
    }

    private static Request withoutCredentials(Request request) {
        if (request.header("Authorization") == null && request.header("x-refresh-token") == null
                && request.header("Cookie") == null) return request;
        return request.newBuilder().removeHeader("Authorization").removeHeader("x-refresh-token")
                .removeHeader("Cookie").build();
    }

    private static RequestBody body(JSONObject json) { return RequestBody.create((json == null ? new JSONObject() : json).toString(), JSON); }

    private static Response execute(OkHttpClient client, Request request) throws IOException {
        Call call = client.newCall(request);
        call.timeout().timeout(45, TimeUnit.SECONDS);
        return call.execute();
    }

    private static String executeText(OkHttpClient client, Request request) throws IOException {
        try (Response response = execute(client, request)) {
            requireSuccess(response);
            ResponseBody body = response.body();
            return body == null ? "" : body.string();
        }
    }

    private static JSONObject executeObject(OkHttpClient client, Request request) throws IOException {
        String text = executeText(client, request);
        // Express sendStatus(200) returns plain "OK" for successful session close/logout.
        if (text.trim().isEmpty() || text.trim().equals("OK")) return new JSONObject();
        try { return new JSONObject(text); }
        catch (JSONException e) { throw new IOException("Server returned an invalid JSON object."); }
    }

    private static void requireSuccess(Response response) throws ApiException {
        if (!response.isSuccessful()) throw new ApiException(response.code());
    }

    public static final class ApiException extends IOException {
        public final int status;
        public ApiException(int status) {
            super(errorMessage(status));
            this.status = status;
        }
        private static String errorMessage(int status) {
            switch (status) {
                case 400: return "The server rejected the request (400).";
                case 401: return "Sign-in failed or your session expired (401).";
                case 403: return "You do not have permission to do that (403).";
                case 404: return "The requested resource was not found (404). Check the server URL and base path.";
                case 429: return "Too many requests. Please try again later (429).";
                default: return "The server could not complete the request (HTTP " + status + ").";
            }
        }
    }

    interface SessionStorage {
        Session load() throws IOException;
        void save(Session session) throws IOException;
        void clear();
    }

    static final class Session {
        final String server, username, access, refresh;
        final HttpUrl base;
        Session(String server, String username, String access, String refresh) {
            this.server = server;
            this.base = HttpUrl.get(server);
            this.username = username;
            this.access = access;
            this.refresh = refresh;
        }
    }

    private static final class State {
        final Session session;
        final Object identity;
        State(Session session, Object identity) { this.session = session; this.identity = identity; }
    }
}
