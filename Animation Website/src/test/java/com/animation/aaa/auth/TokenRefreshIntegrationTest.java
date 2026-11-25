package com.animation.aaa.auth;

import com.animation.aaa.service.RefreshTokenStore;
import com.animation.aaa.utils.JwtUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 双 token 刷新链路的集成测试：真起容器打真实接口，走 Redis 白名单。
 * 关注三件事：
 *   1. refresh 能换出新的一对 token，且新 access 立刻可用
 *   2. 轮换后旧的 refresh 立即作废（防止refresh被复制后长期续命）
 *   3. 退出登录后 refresh 立刻失效；access 冒充 refresh 会被拒
 *   4. 退出登录后未过期的 access 立刻失效（jti 黑名单）；refresh 不能当 access 用
 * 依赖本机 MySQL 与 Redis（与运行环境一致），不访问第三方站点。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TokenRefreshIntegrationTest {

    private static final Pattern TOKEN = Pattern.compile("\"token\":\"([^\"]+)\"");
    private static final Pattern REFRESH = Pattern.compile("\"refreshToken\":\"([^\"]+)\"");

    @LocalServerPort
    private int port;

    @Autowired
    private RefreshTokenStore refreshStore;

    private final HttpClient client = HttpClient.newHttpClient();
    private final String username = "refresh-integration-test";

    @AfterEach
    void tearDown() {
        refreshStore.remove(username);
    }

    /** 签发一个"已登录"状态的 refresh，并像登录接口那样写进白名单 */
    private String issueRefresh() {
        String refresh = JwtUtils.generateRefreshToken(username);
        refreshStore.save(username, JwtUtils.parseToken(refresh).getId());
        return refresh;
    }

    @Test
    void refreshRotatesTokensAndInvalidatesOldOne() throws Exception {
        String refresh = issueRefresh();

        String first = post("/user/refresh", body(refresh));
        assertTrue(first.contains("\"code\":0"), first);
        String newAccess = match(TOKEN, first);
        String newRefresh = match(REFRESH, first);
        assertNotEquals(refresh, newRefresh, "刷新必须轮换 refresh token");

        // 新 access 立刻可用，说明换出来的确实是有效凭证
        String info = get("/api/user/info", newAccess);
        assertTrue(info.contains("\"code\":0"), info);
        assertTrue(info.contains(username), info);

        // 旧的 refresh 已经被覆盖，再拿它续期应当失败
        String again = post("/user/refresh", body(refresh));
        assertFalse(again.contains("\"code\":0"), again);
    }

    @Test
    void logoutInvalidatesRefresh() throws Exception {
        String refresh = issueRefresh();

        String out = post("/user/logout", body(refresh));
        assertTrue(out.contains("\"code\":0"), out);

        String resp = post("/user/refresh", body(refresh));
        assertFalse(resp.contains("\"code\":0"), resp);
    }

    /** access token 签名同样有效，但 issuer 不同，不能当刷新凭证用（否则等于永不过期） */
    @Test
    void accessTokenCannotBeUsedAsRefresh() throws Exception {
        String access = JwtUtils.generateToken(username);

        String resp = post("/user/refresh", body(access));
        assertFalse(resp.contains("\"code\":0"), resp);
    }

    /** 反过来同样要挡：refresh 有 7 天有效期，能当 access 用就等于一张万能票 */
    @Test
    void refreshTokenCannotBeUsedAsAccess() throws Exception {
        String refresh = issueRefresh();

        HttpResponse<String> resp = getRaw("/api/user/info", refresh);
        assertEquals(401, resp.statusCode(), resp.body());
    }

    /** 退出登录后，手里还没过期的 access 立刻失效（否则登出后 15 分钟内仍能冒充本人） */
    @Test
    void logoutInvalidatesAccessToken() throws Exception {
        String access = JwtUtils.generateToken(username);
        String refresh = issueRefresh();

        HttpResponse<String> before = getRaw("/api/user/info", access);
        assertEquals(200, before.statusCode(), before.body());
        assertTrue(before.body().contains("\"code\":0"), before.body());

        String out = postWithToken("/user/logout", body(refresh), access);
        assertTrue(out.contains("\"code\":0"), out);

        HttpResponse<String> after = getRaw("/api/user/info", access);
        assertEquals(401, after.statusCode(), after.body());
    }

    @Test
    void missingRefreshTokenIsRejected() throws Exception {
        String resp = post("/user/refresh", "{}");
        assertFalse(resp.contains("\"code\":0"), resp);
    }

    private String body(String refreshToken) {
        return "{\"refreshToken\":\"" + refreshToken + "\"}";
    }

    private String post(String path, String json) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(base() + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> resp = client.send(request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertEquals(200, resp.statusCode(), resp.body());
        return resp.body();
    }

    private String get(String path, String token) throws Exception {
        HttpResponse<String> resp = getRaw(path, token);
        assertEquals(200, resp.statusCode(), resp.body());
        return resp.body();
    }

    /** 不校验状态码的 GET：用来断言 401 */
    private HttpResponse<String> getRaw(String path, String token) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(base() + path))
                .header("token", token)
                .GET()
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    /** 带 token 头的 POST：退出登录需要同时提交 access 与 refresh */
    private String postWithToken(String path, String json, String token) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(base() + path))
                .header("Content-Type", "application/json")
                .header("token", token)
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> resp = client.send(request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertEquals(200, resp.statusCode(), resp.body());
        return resp.body();
    }

    private String match(Pattern pattern, String text) {
        Matcher m = pattern.matcher(text);
        assertTrue(m.find(), "响应里没有匹配字段: " + text);
        return m.group(1);
    }

    private String base() {
        return "http://localhost:" + port;
    }
}
