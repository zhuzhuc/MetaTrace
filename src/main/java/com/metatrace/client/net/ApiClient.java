package com.metatrace.client.net;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.metatrace.client.model.ClientModels.*;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

/**
 * REST client for Spring Boot MetaTrace Server (/api/v1).
 * Handles JWT Access + Refresh token lifecycle, single-flight refresh on 401, active rule sync, and desensitized task reporting.
 */
public final class ApiClient {
    public static final class ApiClientException extends IOException {
        private final int status;
        private final String code;

        public ApiClientException(int status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }
        public int status() { return status; }
        public String code() { return code; }
    }

    private static final ObjectMapper OM = new ObjectMapper()
        .registerModule(new JavaTimeModule())
        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private final HttpClient http = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(6))
        .build();

    private volatile String serverUrl;
    private volatile String accessToken;
    private volatile String refreshToken;
    private volatile UserInfo currentUser;

    public ApiClient(String initialServerUrl) {
        setServerUrl(initialServerUrl);
    }

    public String getServerUrl() { return serverUrl; }

    public void setServerUrl(String url) {
        this.serverUrl = (url == null || url.isBlank()) ? "http://127.0.0.1:8080" : url.trim().replaceAll("/+$", "");
    }

    public UserInfo getCurrentUser() { return currentUser; }
    public boolean isLoggedIn() { return accessToken != null && currentUser != null; }

    public boolean pingHealth() {
        try {
            HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(serverUrl + "/api/v1/health"))
                .timeout(Duration.ofSeconds(3))
                .GET()
                .build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            return res.statusCode() == 200;
        } catch (Exception e) {
            return false;
        }
    }

    public UserInfo login(String username, String password) throws IOException {
        String body = OM.writeValueAsString(Map.of(
            "username", username.trim(),
            "password", password,
            "clientType", "DESKTOP"
        ));
        HttpResponse<String> res = sendRaw("POST", "/api/v1/auth/login", body, false);
        if (res.statusCode() != 200) {
            throw parseError(res);
        }
        LoginResponse lr = OM.readValue(res.body(), LoginResponse.class);
        this.accessToken = lr.accessToken();
        this.refreshToken = lr.refreshToken();
        this.currentUser = lr.user();
        return lr.user();
    }

    public void changePassword(String currentPassword, String newPassword) throws IOException {
        String body = OM.writeValueAsString(Map.of(
            "currentPassword", currentPassword,
            "newPassword", newPassword
        ));
        HttpResponse<String> res = sendAuthed("POST", "/api/v1/auth/password", body);
        if (res.statusCode() != 200) {
            throw parseError(res);
        }
        clearSession();
    }

    public boolean logout() {
        try {
            if (accessToken != null) {
                return sendRaw("POST", "/api/v1/auth/logout", "{}", true).statusCode() == 200;
            }
            return false;
        } catch (Exception ignored) {
            return false;
        } finally {
            clearSession();
        }
    }

    public void clearSession() {
        this.accessToken = null;
        this.refreshToken = null;
        this.currentUser = null;
    }

    public RuleSet fetchActiveRules() throws IOException {
        HttpResponse<String> res = sendAuthed("GET", "/api/v1/rules/active", null);
        if (res.statusCode() != 200) {
            throw parseError(res);
        }
        return OM.readValue(res.body(), RuleSet.class);
    }

    public String submitTaskSummary(TaskReportPayload payload) throws IOException {
        String body = OM.writeValueAsString(payload);
        HttpResponse<String> res = sendAuthed("POST", "/api/v1/tasks", body);
        if (res.statusCode() != 201 && res.statusCode() != 200) {
            throw parseError(res);
        }
        JsonNode root = OM.readTree(res.body());
        return root.path("summary").path("displayId").asText(payload.taskUuid());
    }

    private synchronized boolean tryRefresh() {
        if (refreshToken == null || refreshToken.isBlank()) return false;
        try {
            String body = OM.writeValueAsString(Map.of("refreshToken", refreshToken));
            HttpResponse<String> res = sendRaw("POST", "/api/v1/auth/refresh", body, false);
            if (res.statusCode() != 200) {
                clearSession();
                return false;
            }
            LoginResponse lr = OM.readValue(res.body(), LoginResponse.class);
            this.accessToken = lr.accessToken();
            if (lr.refreshToken() != null) this.refreshToken = lr.refreshToken();
            this.currentUser = lr.user();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private HttpResponse<String> sendAuthed(String method, String path, String body) throws IOException {
        HttpResponse<String> res = sendRaw(method, path, body, true);
        if (res.statusCode() == 401 && tryRefresh()) {
            return sendRaw(method, path, body, true);
        }
        return res;
    }

    private HttpResponse<String> sendRaw(String method, String path, String body, boolean withAuth) throws IOException {
        try {
            HttpRequest.Builder b = HttpRequest.newBuilder()
                .uri(URI.create(serverUrl + path))
                .timeout(Duration.ofSeconds(10))
                .header("X-MetaTrace-Client", "DESKTOP");
            if (body != null) {
                b.header("Content-Type", "application/json");
            }
            if (withAuth && accessToken != null) {
                b.header("Authorization", "Bearer " + accessToken);
            }
            switch (method) {
                case "POST" -> b.POST(HttpRequest.BodyPublishers.ofString(body == null ? "" : body));
                case "PUT" -> b.PUT(HttpRequest.BodyPublishers.ofString(body == null ? "" : body));
                default -> b.GET();
            }
            return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiClientException(0, "INTERRUPTED", "网络请求被中断");
        } catch (IOException e) {
            throw new ApiClientException(0, "NETWORK_ERROR", "无法连接服务端 (" + serverUrl + ")，已切换至断网保护");
        }
    }

    private ApiClientException parseError(HttpResponse<String> res) {
        String code = "HTTP_" + res.statusCode();
        String msg = "服务端返回错误 (" + res.statusCode() + ")";
        try {
            JsonNode n = OM.readTree(res.body());
            if (n.has("code")) code = n.get("code").asText();
            if (n.has("message")) msg = n.get("message").asText();
        } catch (Exception ignored) {
        }
        return new ApiClientException(res.statusCode(), code, msg);
    }
}
