package dev.bookshelf.tv;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;

import static org.junit.Assert.*;

public final class ApiClientTest {
    private MockWebServer server;
    private MemoryStorage storage;
    private ApiClient api;

    @Before public void setUp() throws IOException {
        server = new MockWebServer();
        server.start();
        storage = new MemoryStorage();
        api = new ApiClient(storage, null, "test-device");
    }

    @After public void tearDown() throws IOException { server.shutdown(); }

    @Test public void normalizesBasePathsWithoutDroppingOrDuplicatingPrefix() {
        HttpUrl base = ApiClient.normalizeServer("https://BOOKS.example:443/abs/nested///");
        assertEquals("https://books.example/abs/nested/", base.toString());
        assertEquals("https://books.example/abs/nested/api/me", ApiClient.resolve(base, "/api/me").toString());
        assertEquals("https://books.example/abs/nested/api/me", ApiClient.resolve(base, "api/me").toString());
        assertEquals("https://books.example/abs/nested/api/me?expanded=1",
                ApiClient.resolve(base, "/abs/nested/api/me?expanded=1").toString());
        assertEquals("https://books.example/abs/nested/api/me",
                ApiClient.resolve(base, "https://books.example/abs/nested/api/me").toString());
        assertEquals("https://books.example/abs/nested/api/me",
                ApiClient.resolve(base, "https://books.example/api/me").toString());
        assertEquals("http://localhost:13378/api/me",
                ApiClient.resolve(ApiClient.normalizeServer("http://localhost:13378/"), "/api/me").toString());
    }

    @Test public void rejectsUnsafeServerAndAuthenticatedUrls() {
        for (String value : new String[] {"books.example", "ftp://books.example", "https://user:pass@books.example",
                "https://@books.example", "https://books.example?", "https://books.example/#fragment",
                "https://books.example/\nabs", "https://books.example\\abs"}) {
            assertThrows(value, IllegalArgumentException.class, () -> ApiClient.normalizeServer(value));
        }
        HttpUrl base = ApiClient.normalizeServer("https://books.example/abs");
        for (String path : new String[] {"https://evil.example/api/me", "http://books.example/api/me",
                "https://books.example:444/api/me", "//evil.example/api/me", "https://user:pass@books.example/abs/api",
                "/api/me#fragment", "../api/me", "/%2e%2e/api/me", "/api\\me"}) {
            assertThrows(path, IllegalArgumentException.class, () -> ApiClient.resolve(base, path));
        }
    }

    @Test public void percentEncodesComponentsWithoutFormEncoding() {
        assertEquals("A%20B%2F%3F%26%23%2B%C3%A9", ApiClient.enc("A B/?&#+é"));
        assertEquals("abc-_.~09", ApiClient.enc("abc-_.~09"));
    }

    @Test public void loginRequestsMobileTokensAndPersistsOnlySession() throws Exception {
        login("/abs/");
        RecordedRequest request = server.takeRequest(1, TimeUnit.SECONDS);
        assertNotNull(request);
        assertEquals("/abs/login", request.getPath());
        assertEquals("true", request.getHeader("x-return-tokens"));
        assertNull(request.getHeader("Authorization"));
        JSONObject posted = new JSONObject(request.getBody().readUtf8());
        assertEquals("reader", posted.getString("username"));
        assertEquals("secret-password", posted.getString("password"));
        assertEquals("access-old", api.token());
        assertEquals("refresh-old", storage.session.refresh);
        assertEquals(server.url("/abs").toString(), api.server());
        assertEquals("reader", api.username());
        assertTrue(api.isLoggedIn());
    }

    @Test public void loginNeverFollowsRedirectWithPassword() throws Exception {
        try (MockWebServer foreign = new MockWebServer()) {
            foreign.start();
            server.enqueue(new MockResponse().setResponseCode(307).addHeader("Location", foreign.url("/steal")));
            ApiClient.ApiException error = assertThrows(ApiClient.ApiException.class,
                    () -> api.login(server.url("/").toString(), "reader", "secret-password"));
            assertEquals(307, error.status);
            assertEquals(0, foreign.getRequestCount());
            assertFalse(api.isLoggedIn());
        }
    }

    @Test public void refreshRotatesTokensAndRetriesOnceUnderProxyPrefix() throws Exception {
        login("/abs");
        server.takeRequest();
        server.enqueue(new MockResponse().setResponseCode(401));
        server.enqueue(tokens("access-new", "refresh-new"));
        server.enqueue(new MockResponse().setBody("{\"id\":\"reader-id\"}"));
        assertEquals("reader-id", api.user().getString("id"));
        RecordedRequest failed = server.takeRequest();
        RecordedRequest refresh = server.takeRequest();
        RecordedRequest replay = server.takeRequest();
        assertEquals("/abs/api/me", failed.getPath());
        assertEquals("Bearer access-old", failed.getHeader("Authorization"));
        assertEquals("/abs/auth/refresh", refresh.getPath());
        assertEquals("refresh-old", refresh.getHeader("x-refresh-token"));
        assertNull(refresh.getHeader("Authorization"));
        assertEquals("/abs/api/me", replay.getPath());
        assertEquals("Bearer access-new", replay.getHeader("Authorization"));
        assertEquals("access-new", api.token());
        assertEquals("refresh-new", storage.session.refresh);
    }

    @Test public void concurrentExpiredRequestsShareOneRefresh() throws Exception {
        login("/");
        AtomicInteger refreshes = new AtomicInteger();
        CountDownLatch oldRequests = new CountDownLatch(2);
        server.setDispatcher(new Dispatcher() {
            @Override public MockResponse dispatch(RecordedRequest request) throws InterruptedException {
                if ("/auth/refresh".equals(request.getPath())) {
                    refreshes.incrementAndGet();
                    return tokens("access-new", "refresh-new");
                }
                if ("Bearer access-old".equals(request.getHeader("Authorization"))) {
                    oldRequests.countDown();
                    if (!oldRequests.await(3, TimeUnit.SECONDS)) return new MockResponse().setResponseCode(500);
                    return new MockResponse().setResponseCode(401);
                }
                return new MockResponse().setBody("{\"ok\":true}");
            }
        });
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<JSONObject> first = executor.submit(() -> api.getObject("/api/me"));
            Future<JSONObject> second = executor.submit(() -> api.getObject("/api/me"));
            assertTrue(first.get(5, TimeUnit.SECONDS).getBoolean("ok"));
            assertTrue(second.get(5, TimeUnit.SECONDS).getBoolean("ok"));
            assertEquals(1, refreshes.get());
        } finally { executor.shutdownNow(); }
    }

    @Test public void rejectsRefreshOnceAndClearsInvalidSession() throws Exception {
        login("/");
        server.enqueue(new MockResponse().setResponseCode(401));
        server.enqueue(new MockResponse().setResponseCode(401).setBody("secret-password refresh-old"));
        ApiClient.ApiException error = assertThrows(ApiClient.ApiException.class, () -> api.user());
        assertEquals(401, error.status);
        assertFalse(error.getMessage().contains("secret-password"));
        assertFalse(error.getMessage().contains("refresh-old"));
        assertFalse(api.isLoggedIn());
        assertNull(storage.session);
        assertEquals(3, server.getRequestCount());
    }

    @Test public void transientRefreshFailureRetainsSessionForRecovery() throws Exception {
        login("/");
        server.enqueue(new MockResponse().setResponseCode(401));
        server.enqueue(new MockResponse().setResponseCode(503));
        ApiClient.ApiException error = assertThrows(ApiClient.ApiException.class, () -> api.user());
        assertEquals(503, error.status);
        assertEquals("access-old", api.token());
        assertEquals("refresh-old", storage.session.refresh);
    }

    @Test public void refreshedAccessDeniedDoesNotLoop() throws Exception {
        login("/");
        server.enqueue(new MockResponse().setResponseCode(401));
        server.enqueue(tokens("access-new", "refresh-new"));
        server.enqueue(new MockResponse().setResponseCode(401));
        assertEquals(401, assertThrows(ApiClient.ApiException.class, () -> api.user()).status);
        assertEquals(4, server.getRequestCount());
    }

    @Test public void legacyTokenWorksWithoutAttemptingModernRefresh() throws Exception {
        server.enqueue(new MockResponse().setBody("{\"user\":{\"username\":\"reader\",\"token\":\"legacy\"}}"));
        api.login(server.url("/").toString(), "reader", "password");
        server.takeRequest();
        server.enqueue(new MockResponse().setResponseCode(401));
        assertThrows(ApiClient.ApiException.class, () -> api.user());
        assertEquals("Bearer legacy", server.takeRequest().getHeader("Authorization"));
        assertEquals(2, server.getRequestCount());
    }

    @Test public void emptyObjectResponsesAndInvalidJsonHaveUsefulErrors() throws Exception {
        login("/");
        server.enqueue(new MockResponse().setResponseCode(204));
        assertEquals(0, api.patch("/api/me", new JSONObject()).length());
        server.enqueue(new MockResponse().setResponseCode(200).setBody("OK"));
        assertEquals(0, api.post("/api/session/session-id/close", new JSONObject()).length());
        server.enqueue(new MockResponse().setBody("secret-password not-json"));
        IOException malformed = assertThrows(IOException.class, () -> api.getObject("/api/me"));
        assertFalse(malformed.getMessage().contains("secret-password"));
        server.enqueue(new MockResponse().setBody("{}"));
        assertThrows(IOException.class, () -> api.getArray("/api/libraries"));
        server.enqueue(new MockResponse().setResponseCode(403).setBody("access-old secret-password"));
        ApiClient.ApiException forbidden = assertThrows(ApiClient.ApiException.class, () -> api.user());
        assertEquals(403, forbidden.status);
        assertFalse(forbidden.getMessage().contains("access-old"));
    }

    @Test public void foreignRedirectsAndRequestsNeverReceiveCredentials() throws Exception {
        login("/abs");
        server.takeRequest();
        try (MockWebServer foreign = new MockWebServer()) {
            foreign.start();
            server.enqueue(new MockResponse().setResponseCode(302).addHeader("Location", foreign.url("/media")));
            foreign.enqueue(new MockResponse().setBody("audio"));
            try (Response response = api.http().newCall(new Request.Builder().url(api.url("/media"))
                    .header("Cookie", "private-cookie").build()).execute()) {
                assertEquals("audio", response.body().string());
            }
            assertEquals("Bearer access-old", server.takeRequest().getHeader("Authorization"));
            RecordedRequest redirected = foreign.takeRequest();
            assertNull(redirected.getHeader("Authorization"));
            assertNull(redirected.getHeader("Cookie"));
            foreign.enqueue(new MockResponse().setBody("public"));
            try (Response ignored = api.http().newCall(new Request.Builder().url(foreign.url("/public"))
                    .header("Authorization", "Bearer access-old").header("x-refresh-token", "refresh-old").build()).execute()) {
                RecordedRequest direct = foreign.takeRequest();
                assertNull(direct.getHeader("Authorization"));
                assertNull(direct.getHeader("x-refresh-token"));
            }
        }
    }

    @Test public void redirectsOutsideProxyPrefixAreUnauthenticated() throws Exception {
        login("/abs");
        server.takeRequest();
        server.enqueue(new MockResponse().setResponseCode(302).addHeader("Location", "/unrelated/media"));
        server.enqueue(new MockResponse().setBody("public"));
        try (Response ignored = api.http().newCall(new Request.Builder().url(api.url("/media")).build()).execute()) {
            assertEquals("Bearer access-old", server.takeRequest().getHeader("Authorization"));
            assertNull(server.takeRequest().getHeader("Authorization"));
        }
    }

    @Test public void capturedPlaybackClientCannotAttachAnotherAccountsCredentials() throws Exception {
        login("/");
        OkHttpClient captured = api.http();
        Request oldRequest = new Request.Builder().url(api.url("/media")).build();
        api.clearSession();
        server.enqueue(tokens("another-access", "another-refresh"));
        api.login(server.url("/").toString(), "another-user", "password");
        int requests = server.getRequestCount();
        assertThrows(IOException.class, () -> {
            try (Response ignored = captured.newCall(oldRequest).execute()) { fail("Stale playback executed"); }
        });
        assertEquals(requests, server.getRequestCount());
    }

    @Test public void logoutClearsLocallyEvenWhenServerIsOffline() throws Exception {
        login("/");
        server.shutdown();
        assertThrows(IOException.class, () -> api.logout());
        assertFalse(api.isLoggedIn());
        assertEquals("", api.token());
        assertNull(storage.session);
    }

    @Test public void logoutRevokesRefreshTokenWithoutRefreshingAccess() throws Exception {
        login("/abs");
        server.takeRequest();
        server.enqueue(new MockResponse().setBody("{}"));
        api.logout();
        RecordedRequest logout = server.takeRequest();
        assertEquals("/abs/logout", logout.getPath());
        assertEquals("refresh-old", logout.getHeader("x-refresh-token"));
        assertFalse(api.isLoggedIn());
    }

    @Test public void inFlightRefreshCannotRestoreSignedOutSession() throws Exception {
        login("/");
        CountDownLatch refreshing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        server.setDispatcher(new Dispatcher() {
            @Override public MockResponse dispatch(RecordedRequest request) throws InterruptedException {
                if ("/auth/refresh".equals(request.getPath())) {
                    refreshing.countDown();
                    if (!release.await(3, TimeUnit.SECONDS)) return new MockResponse().setResponseCode(500);
                    return tokens("access-new", "refresh-new");
                }
                return new MockResponse().setResponseCode(401);
            }
        });
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<JSONObject> request = executor.submit(() -> api.user());
            assertTrue(refreshing.await(3, TimeUnit.SECONDS));
            api.clearSession();
            release.countDown();
            ExecutionException error = assertThrows(ExecutionException.class, () -> request.get(5, TimeUnit.SECONDS));
            assertTrue(error.getCause() instanceof IOException);
            assertFalse(api.isLoggedIn());
            assertNull(storage.session);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    private void login(String path) throws IOException {
        server.enqueue(tokens("access-old", "refresh-old"));
        api.login(server.url(path).toString(), "reader", "secret-password");
    }

    @Test public void missingModernRefreshTokenCannotCreateAnUnrecoverableSession() throws Exception {
        server.enqueue(new MockResponse().setBody("{\"user\":{\"accessToken\":\"temporary\",\"token\":\"legacy\"}}"));
        assertThrows(IOException.class, () -> api.login(server.url("/").toString(), "reader", "password"));
        assertFalse(api.isLoggedIn());
        assertNull(storage.session);
    }

    @Test public void malformedRefreshResponseDoesNotDiscardRecoverableCredentials() throws Exception {
        login("/");
        server.enqueue(new MockResponse().setResponseCode(401));
        server.enqueue(new MockResponse().setBody("{\"user\":{\"accessToken\":\"new\"}}"));
        assertThrows(IOException.class, () -> api.user());
        assertEquals("access-old", api.token());
        assertEquals("refresh-old", storage.session.refresh);
    }

    private static MockResponse tokens(String access, String refresh) {
        return new MockResponse().setHeader("Content-Type", "application/json")
                .setBody(ApiClient.json("user", ApiClient.json("username", "reader", "accessToken", access,
                        "refreshToken", refresh, "token", "do-not-use-legacy")).toString());
    }

    private static final class MemoryStorage implements ApiClient.SessionStorage {
        volatile ApiClient.Session session;
        @Override public ApiClient.Session load() { return session; }
        @Override public void save(ApiClient.Session session) { this.session = session; }
        @Override public void clear() { session = null; }
    }
}
