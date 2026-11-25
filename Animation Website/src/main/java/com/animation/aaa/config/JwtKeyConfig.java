package com.animation.aaa.config;

import com.animation.aaa.utils.JwtUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

/**
 * JWT密钥注入：把配置里的Base64密钥交给字段
 */
@Slf4j
@Configuration
public class JwtKeyConfig {
    public JwtKeyConfig(@Value("${jwt.secret}")String secret){
        JwtUtils.init(secret);
        log.info("JWT签名密钥已从配置注入");
    }
}
