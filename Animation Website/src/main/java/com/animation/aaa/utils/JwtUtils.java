package com.animation.aaa.utils;
import io.jsonwebtoken.*;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.io.Encoders;
import io.jsonwebtoken.security.Keys;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * JWT 工具类（适配 JJWT 0.12.3）：令牌生成、解析、校验与刷新。
 * 方法：
 *   generateToken：生成 JWT 令牌（可附带自定义声明）
 *   generateAccessToken：生成短期 Access Token
 *   generateRefreshToken：生成长期 Refresh Token
 *   parseToken：解析并验证令牌，返回 Claims
 *   validateToken：校验令牌是否有效
 *   isTokenExpired：检查令牌是否过期
 *   getSubjectFromToken：提取令牌主题（用户名）
 *   getClaimFromToken：提取指定自定义声明
 *   getExpirationDateFromToken：提取过期时间
 *   refreshAccessToken：用 Refresh Token 换新 Access Token
 *   parseRefreshToken：只接受 Refresh Token 的解析（拒绝把 Access Token 当刷新凭证）
 *   refreshTtlSeconds：Refresh Token 有效期（秒），存 Redis 白名单时用
 *   isAccessToken：按 issuer 判断是否为 Access Token（挡住拿 refresh 冒充）
 *   getRemainingTime：计算令牌剩余有效秒数
 *   remainingSeconds：按已解析的 Claims 算剩余秒数，写黑名单 TTL 时用
 *   isTokenExpiringSoon：判断令牌是否即将过期
 *   verifyIssuer：校验令牌签发者
 *   generateLongLivedToken：生成长期有效令牌
 *   generateSecretKey：生成随机 HS256 密钥
 *   createSecretKeyFromBase64：从 Base64 字符串创建密钥
 */
public class JwtUtils {

    /**
     * 签名密钥
     * 启动时有JwtKeyConfig从配置注入，源码不再保留任何密钥
     */
    private static volatile SecretKey CURRENT_KEY;
    /**
     * 初始化密钥，防止配置缺失或者长度不足
     */
    public static void init(String secret){
        if(secret==null||secret.isBlank()){
            throw new IllegalStateException("jwt.secret未配置：请在application-local.yml中配置");
        }
        byte[] keyBytes;
        try{
            keyBytes=Decoders.BASE64.decode(secret.trim());
        }catch (Exception e){
            throw new IllegalStateException("jwt.secret不是合法的Base64字符串",e);
        }
        if(keyBytes.length<32){
            throw new IllegalStateException("jwt.secret解码后不足32字节");
        }
        CURRENT_KEY=Keys.hmacShaKeyFor(keyBytes);
    }
    /**取密钥:未初始化时给出可读的报错
     */
    private static SecretKey key(){
        SecretKey k=CURRENT_KEY;
        if(k==null){
            throw new IllegalStateException("jwt密钥尚未初始化");
        }
        return k;
    }
    /**
     * Access Token过期时间（毫秒）
     * 默认15分钟，用于API访问验证
     */
    private static final long ACCESS_TOKEN_EXPIRATION = 15 * 60 * 1000;

    /**
     * Refresh Token过期时间（毫秒）
     * 默认7天，用于刷新Access Token
     */
    private static final long REFRESH_TOKEN_EXPIRATION = 7 * 24 * 60 * 60 * 1000;

    /**
     * 签发者
     * 标识Token的签发系统，建议从配置文件读取
     */
    private static final String ISSUER = "system";

    /**
     * Refresh Token 专用签发者
     * 两种 token 用同一个密钥签名，靠 issuer 区分：
     * 不区分的话，拿 Access Token 去换新 token 也能通过，等于永不过期
     */
    private static final String REFRESH_ISSUER = ISSUER + "-refresh";

    /**
     * 生成基础的JWT令牌
     * 包含标准声明：sub（主题）、iss（签发者）、iat（签发时间）、exp（过期时间）、jti（唯一标识）
     *
     * @param subject 令牌主题，通常是用户ID或用户名，必填
     * @return 生成的JWT令牌字符串
     */
    public static String generateToken(String subject) {
        Date now = new Date();
        Date exp = new Date(now.getTime() + ACCESS_TOKEN_EXPIRATION);

        return Jwts.builder()
                .subject(subject)                                    // 设置主题（用户标识）
                .issuer(ISSUER)                                      // 设置签发者
                .issuedAt(now)                                       // 设置签发时间
                .expiration(exp)                                     // 设置过期时间
                .id(UUID.randomUUID().toString())                    // 设置JWT ID，用于防重放攻击
                .signWith(key(), Jwts.SIG.HS256)                // 使用HS256算法签名
                .compact();                                          // 生成紧凑的JWT字符串
    }

    /**
     * 生成包含自定义声明的JWT令牌
     *
     * @param subject 令牌主题，通常是用户ID或用户名，必填
     * @param claims 自定义声明数据，可包含用户角色、权限等信息，可为null
     * @return 生成的JWT令牌字符串
     */
    public static String generateToken(String subject, Map<String, Object> claims) {
        Date now = new Date();
        Date exp = new Date(now.getTime() + ACCESS_TOKEN_EXPIRATION);

        JwtBuilder builder = Jwts.builder()
                .subject(subject)
                .issuer(ISSUER)
                .issuedAt(now)
                .expiration(exp)
                .id(UUID.randomUUID().toString())
                .signWith(key(), Jwts.SIG.HS256);

        // 如果有自定义声明，添加到JWT中
        if (claims != null && !claims.isEmpty()) {
            builder.claims(claims);
        }

        return builder.compact();
    }

    /**
     * 生成Access Token
     * Access Token用于API访问验证，有效期较短（默认15分钟）
     *
     * @param subject 令牌主题，通常是用户ID或用户名
     * @param claims 自定义声明数据，如用户角色、权限等
     * @return 生成的Access Token字符串
     */
    public static String generateAccessToken(String subject, Map<String, Object> claims) {
        Date now = new Date();
        Date exp = new Date(now.getTime() + ACCESS_TOKEN_EXPIRATION);

        JwtBuilder builder = Jwts.builder()
                .subject(subject)
                .issuer(ISSUER)
                .issuedAt(now)
                .expiration(exp)
                .id(UUID.randomUUID().toString())
                .signWith(key(), Jwts.SIG.HS256);

        if (claims != null && !claims.isEmpty()) {
            builder.claims(claims);
        }

        return builder.compact();
    }

    /**
     * 生成Refresh Token
     * Refresh Token用于刷新Access Token，有效期较长（默认7天）
     * 建议将Refresh Token存储在数据库或Redis中
     *
     * @param subject 令牌主题，通常是用户ID或用户名
     * @return 生成的Refresh Token字符串
     */
    public static String generateRefreshToken(String subject) {
        Date now = new Date();
        Date exp = new Date(now.getTime() + REFRESH_TOKEN_EXPIRATION);

        return Jwts.builder()
                .subject(subject)
                .issuer(REFRESH_ISSUER)                              // Refresh Token的签发者标识
                .issuedAt(now)
                .expiration(exp)
                .id(UUID.randomUUID().toString())
                .signWith(key(), Jwts.SIG.HS256)
                .compact();
    }

    /**
     * 解析并验证JWT令牌
     * 验证内容包括：签名、过期时间、格式等
     *
     * @param token 待解析的JWT令牌字符串
     * @return 解析出的Claims对象，包含所有声明
     * @throws JwtException 令牌无效
     */
    public static Claims parseToken(String token) throws JwtException {
        return Jwts.parser()
                .verifyWith(key())                              // 设置验证密钥
                .build()
                .parseSignedClaims(token)                            // 解析JWT
                .getPayload();                                       // 获取载荷（Claims）
    }

    /**
     * 解析并验证 Refresh Token：除签名与过期外，还要求 issuer 是 refresh 专用值。
     *
     * @param token 待解析的令牌
     * @return 解析出的 Claims
     * @throws JwtException 不是有效的 Refresh Token
     */
    public static Claims parseRefreshToken(String token) throws JwtException {
        Claims claims = parseToken(token);
        if (!REFRESH_ISSUER.equals(claims.getIssuer())) {
            throw new JwtException("不是 Refresh Token");
        }
        return claims;
    }

    /** Refresh Token 有效期（秒），写 Redis 白名单时作为 TTL 使用 */
    public static long refreshTtlSeconds() {
        return REFRESH_TOKEN_EXPIRATION / 1000;
    }

    /**
     * 验证令牌的有效性
     * 不返回详细信息，只验证令牌是否有效
     *
     * @param token 待验证的JWT令牌字符串
     * @return true表示令牌有效，false表示令牌无效
     */
    public static boolean validateToken(String token) {
        try {
            parseToken(token);
            return true;
        } catch (JwtException e) {
            return false;
        }
    }

    /**
     * 检查令牌是否过期
     *
     * @param token 待检查的JWT令牌字符串
     * @return true表示令牌已过期，false表示令牌未过期
     */
    public static boolean isTokenExpired(String token) {
        try {
            Claims claims = parseToken(token);
            Date expiration = claims.getExpiration();
            return expiration.before(new Date());
        } catch (ExpiredJwtException e) {
            return true;                                            // 捕获过期异常，直接返回true
        } catch (JwtException e) {
            return true;                                            // 其他异常也视为过期
        }
    }

    /**
     * 从令牌中提取主题（通常是用户ID）
     *
     * @param token JWT令牌字符串
     * @return 令牌的主题
     */
    public static String getSubjectFromToken(String token) {
        Claims claims = parseToken(token);
        return claims.getSubject();
    }

    /**
     * 从令牌中获取指定的自定义声明
     *
     * @param token JWT令牌字符串
     * @param claimName 声明的名称
     * @return 声明的值（转换为String类型）
     */
    public static String getClaimFromToken(String token, String claimName) {
        Claims claims = parseToken(token);
        return claims.get(claimName, String.class);
    }

    /**
     * 从令牌中获取指定类型的自定义声明
     *
     * @param token JWT令牌字符串
     * @param claimName 声明的名称
     * @param clazz 期望的类型
     * @param <T> 泛型类型
     * @return 声明的值
     */
    public static <T> T getClaimFromToken(String token, String claimName, Class<T> clazz) {
        Claims claims = parseToken(token);
        return claims.get(claimName, clazz);
    }

    /**
     * 从令牌中获取过期时间
     *
     * @param token JWT令牌字符串
     * @return 令牌的过期时间
     */
    public static Date getExpirationDateFromToken(String token) {
        Claims claims = parseToken(token);
        return claims.getExpiration();
    }

    /**
     * 使用Refresh Token刷新Access Token
     *
     * @param refreshToken Refresh Token字符串
     * @return 新的Access Token字符串
     * @throws JwtException Refresh Token无效或过期
     */
    public static String refreshAccessToken(String refreshToken) throws JwtException {
        // 解析 Refresh Token（同时挡住拿 Access Token 冒充的请求）
        Claims claims = parseRefreshToken(refreshToken);

        // 提取用户标识
        String subject = claims.getSubject();

        // 获取Refresh Token中的自定义声明（如果有）
        Map<String, Object> newClaims = new HashMap<>();
        for (Map.Entry<String, Object> entry : claims.entrySet()) {
            if (!entry.getKey().equals("iss")) {                     // 排除签发者
                newClaims.put(entry.getKey(), entry.getValue());
            }
        }

        // 生成新的Access Token
        return generateAccessToken(subject, newClaims);
    }

    /**
     * 计算Token的剩余有效时间（秒）
     *
     * @param token JWT令牌字符串
     * @return 剩余有效时间（秒），如果Token已过期返回0
     */
    public static long getRemainingTime(String token) {
        try {
            return remainingSeconds(parseToken(token));
        } catch (JwtException e) {
            return 0;
        }
    }

    /**
     * 按已解析的 Claims 计算剩余有效秒数，避免为了取 TTL 再解析一遍令牌。
     * 已过期或缺少 exp 时返回 0（调用方据此跳过写黑名单）。
     *
     * @param claims 已解析的声明集
     * @return 剩余有效秒数
     */
    public static long remainingSeconds(Claims claims) {
        Date expiration = claims.getExpiration();
        if (expiration == null) {
            return 0;
        }
        long remaining = (expiration.getTime() - System.currentTimeMillis()) / 1000;
        return remaining > 0 ? remaining : 0;
    }

    /**
     * 是否为 Access Token。
     * 两类令牌用同一把密钥签名，只有 issuer 不同；不判断的话，
     * 一张 7 天有效的 Refresh Token 可以直接当 Access Token 调所有接口。
     *
     * @param claims 已解析的声明集
     * @return true 表示是 Access Token
     */
    public static boolean isAccessToken(Claims claims) {
        return ISSUER.equals(claims.getIssuer());
    }

    /**
     * 检查Token是否即将过期
     *
     * @param token JWT令牌字符串
     * @param thresholdSeconds 阈值（秒），在此时间范围内视为即将过期
     * @return true表示Token即将过期，false表示Token还有足够长的有效期
     */
    public static boolean isTokenExpiringSoon(String token, long thresholdSeconds) {
        long remainingTime = getRemainingTime(token);
        return remainingTime > 0 && remainingTime <= thresholdSeconds;
    }

    /**
     * 验证Token是否符合指定的签发者
     *
     * @param token JWT令牌字符串
     * @param expectedIssuer 期望的签发者
     * @return true表示签发者匹配，false表示不匹配
     */
    public static boolean verifyIssuer(String token, String expectedIssuer) {
        try {
            Claims claims = parseToken(token);
            String issuer = claims.getIssuer();
            return expectedIssuer.equals(issuer);
        } catch (JwtException e) {
            return false;
        }
    }

    /**
     * 生成一个长期有效的Token
     * 用于某些特殊场景，如激活链接、密码重置等
     *
     * @param subject 令牌主题
     * @param expirationHours 有效期（小时）
     * @return 生成的Token字符串
     */
    public static String generateLongLivedToken(String subject, long expirationHours) {
        Date now = new Date();
        Date exp = new Date(now.getTime() + expirationHours * 60 * 60 * 1000);

        return Jwts.builder()
                .subject(subject)
                .issuer(ISSUER)
                .issuedAt(now)
                .expiration(exp)
                .id(UUID.randomUUID().toString())
                .signWith(key(), Jwts.SIG.HS256)
                .compact();
    }

    /**
     * 生成安全的随机密钥
     * 可用于生成新的密钥对
     *
     * @return Base64编码的密钥
     */
    public static String generateSecretKey() {
        SecretKey key = Keys.secretKeyFor(SignatureAlgorithm.HS256);
        return Encoders.BASE64.encode(key.getEncoded());
    }

    /**
     * 从Base64字符串创建密钥
     *
     * @param base64Key Base64编码的密钥
     * @return SecretKey对象
     */
    public static SecretKey createSecretKeyFromBase64(String base64Key) {
        byte[] keyBytes = Decoders.BASE64.decode(base64Key);
        return Keys.hmacShaKeyFor(keyBytes);
    }
}
