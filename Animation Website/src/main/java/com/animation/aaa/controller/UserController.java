package com.animation.aaa.controller;

import com.animation.aaa.model.Result;
import com.animation.aaa.model.User;
import com.animation.aaa.service.AccessTokenBlacklist;
import com.animation.aaa.service.OssService;
import com.animation.aaa.service.RefreshTokenStore;
import com.animation.aaa.service.UserService;
import com.animation.aaa.utils.JwtUtils;
import io.jsonwebtoken.Claims;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;

/**
 * 用户与登录控制器（页面路由已改由 Vue Router SPA 接管，本类只提供 JSON 接口）。
 * 方法：
 *   login：登录校验并签发 access + refresh 双 token
 *   refresh：用 refresh token 换一对新 token（旧 refresh 立即作废）
 *   logout：退出登录，把 access 的 jti 记入黑名单并删除 refresh 白名单
 *   currentUser：查询当前登录用户名（token 校验示例接口）
 *   profile：查询个人信息（昵称/头像）
 *   uploadAvatar：上传头像到 OSS 并更新用户表
 *   register：注册新用户
 */
@Slf4j
@Controller
public class UserController {

    private final UserService userService;
    private final OssService ossService;
    private final RefreshTokenStore refreshStore;
    private final AccessTokenBlacklist accessBlacklist;

    public UserController(UserService userService, OssService ossService,
                          RefreshTokenStore refreshStore, AccessTokenBlacklist accessBlacklist) {
        this.userService = userService;
        this.ossService = ossService;
        this.refreshStore = refreshStore;
        this.accessBlacklist = accessBlacklist;
    }

    /**
     * 登录校验：根据用户名查库，比对密码（当前为明文比对）。
     * 校验通过后签发两种 token：access 用于日常请求（15 分钟），refresh 用于续期（7 天）。
     */
    @PostMapping("/user/login")
    @ResponseBody
    public Result<LoginResponse> login(@RequestBody LoginRequest request) {
        if (request.username() == null || request.password() == null) {
            return Result.error("用户名和密码不能为空");
        }
        User user = userService.findByUsername(request.username());
        if (user == null || !userService.matchesPassword(request.password(), user.getPassword())) {
            return Result.error("用户名或密码错误");
        }
        return Result.success("登录成功", issue(user.getUsername()));
    }

    /**
     * 用 refresh token 换一对新 token。
     * 轮换式：每次刷新都发新的 refresh 并覆盖 Redis 白名单，旧的立刻失效。
     * 本接口在 WebConfig 里免 access token（此时 access 通常已过期，凭证就是 refresh 本身）。
     */
    @PostMapping("/user/refresh")
    @ResponseBody
    public Result<LoginResponse> refresh(@RequestBody(required = false) RefreshRequest request) {
        String refreshToken = request == null ? null : request.refreshToken();
        if (refreshToken == null || refreshToken.isBlank()) {
            return Result.error("缺少刷新凭证");
        }
        Claims claims;
        try {
            claims = JwtUtils.parseRefreshToken(refreshToken);
        } catch (Exception e) {
            return Result.error("登录已过期，请重新登录");
        }
        String username = claims.getSubject();
        // 光验签不够：被登出或被新登录顶掉的 refresh 虽然签名有效，但白名单里已经不是它了
        if (username == null || !refreshStore.matches(username, claims.getId())) {
            return Result.error("登录已过期，请重新登录");
        }
        return Result.success("已刷新", issue(username));
    }

    /**
     * 退出登录：先注销手里的 access，再删除 Redis 里的刷新白名单。
     * access 从请求头取而不是靠拦截器——本接口免 token，access 已过期也必须能登出。
     * 解析不出用户名也返回成功——前端无论如何都要清本地凭证。
     */
    @PostMapping("/user/logout")
    @ResponseBody
    public Result<Void> logout(@RequestHeader(value = "token", required = false) String accessToken,
                               @RequestBody(required = false) RefreshRequest request) {
        // 1. 作废 access：jti 进黑名单，TTL 取剩余有效期，过期后条目自动消失
        if (accessToken != null && !accessToken.isBlank()) {
            try {
                Claims claims = JwtUtils.parseToken(accessToken);
                accessBlacklist.revoke(claims.getId(), JwtUtils.remainingSeconds(claims));
            } catch (Exception e) {
                // 已过期或伪造的 access 不需要注销：它本来就过不了拦截器
                log.debug("退出登录时解析 access 失败：{}", e.getMessage());
            }
        }
        // 2. 作废 refresh：删白名单，7 天内不能再拿来续期
        String refreshToken = request == null ? null : request.refreshToken();
        if (refreshToken != null && !refreshToken.isBlank()) {
            try {
                refreshStore.remove(JwtUtils.parseToken(refreshToken).getSubject());
            } catch (Exception e) {
                log.debug("退出登录时解析 refresh 失败：{}", e.getMessage());
            }
        }
        return Result.success("已退出登录", null);
    }

    /** 签发一对新 token，并把 refresh 的 jti 写入白名单 */
    private LoginResponse issue(String username) {
        String accessToken = JwtUtils.generateToken(username);
        String refreshToken = JwtUtils.generateRefreshToken(username);
        refreshStore.save(username, JwtUtils.parseToken(refreshToken).getId());
        return new LoginResponse(accessToken, refreshToken, username);
    }

    /**
     * 受保护的接口：只有携带有效 token 才能访问。
     * currentUser 由 TokenInterceptor 解析 token 后放入请求属性。
     */
    @GetMapping("/api/user/info")
    @ResponseBody
    public Result<String> currentUser(@RequestAttribute("currentUser") String currentUser) {
        return Result.success("获取成功", currentUser);
    }

    /**
     * 个人信息：用户页与顶栏头像使用（头像未设置时 avatar 为 null）。
     */
    @GetMapping("/api/user/profile")
    @ResponseBody
    public Result<UserProfile> profile(@RequestAttribute("currentUser") String currentUser) {
        User user = userService.findByUsername(currentUser);
        if (user == null) {
            return Result.error("用户不存在");
        }
        return Result.success("获取成功",
                new UserProfile(user.getUsername(), user.getNickname(), user.getAvatar()));
    }

    /**
     * 更新头像：multipart/form-data 的 file 字段（JPG/PNG/WebP，≤ 2MB）。
     * 上传到阿里云 OSS 后写入 user.avatar，并删除旧头像文件。
     */
    @PostMapping("/api/user/avatar")
    @ResponseBody
    public Result<UserProfile> uploadAvatar(@RequestAttribute("currentUser") String currentUser,
                                            @RequestParam("file") MultipartFile file) {
        User user = userService.findByUsername(currentUser);
        if (user == null) {
            return Result.error("用户不存在");
        }
        String url;
        try {
            url = ossService.uploadAvatar(user.getId(), file);
        } catch (IllegalArgumentException e) {
            return Result.error(e.getMessage());
        } catch (Exception e) {
            log.error("头像上传失败 username={}", currentUser, e);
            return Result.error("头像上传失败，请稍后重试");
        }
        userService.updateAvatar(currentUser, url);
        ossService.deleteByUrl(user.getAvatar());
        return Result.success("头像已更新",
                new UserProfile(user.getUsername(), user.getNickname(), url));
    }

    /**
     * 注册提交：校验非空 + 用户名查重，然后将用户写入数据库。
     */
    @PostMapping("/user/register")
    @ResponseBody
    public Result<Void> register(@RequestBody RegisterRequest request) {
        String username = request.username();
        String password = request.password();
        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            return Result.error("用户名和密码不能为空");
        }
        //BCrypt只处理前72字节，所有密码无法超过
        if(password.getBytes(StandardCharsets.UTF_8).length>72){
            return Result.error("密码过长，不可超过72字节");
        }
        if (userService.existsByUsername(username)) {
            return Result.error("用户名已存在");
        }
        userService.register(username, password, request.nickname());
        return Result.success("注册成功", null);
    }

    /**
     * 登录请求体。
     */
    public record LoginRequest(String username, String password) {
    }

    /**
     * 登录成功返回体：token 供后续请求携带，refreshToken 用于 access 过期后静默续期。
     */
    public record LoginResponse(String token, String refreshToken, String username) {
    }

    /**
     * 刷新 / 退出登录请求体。
     */
    public record RefreshRequest(String refreshToken) {
    }

    /**
     * 注册请求体。
     */
    public record RegisterRequest(String username, String password, String nickname) {
    }

    /**
     * 个人信息返回体：头像为 OSS 公共读 URL，未设置时为 null。
     */
    public record UserProfile(String username, String nickname, String avatar) {
    }
}
