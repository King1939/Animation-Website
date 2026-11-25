package com.animation.aaa.service;

import com.animation.aaa.model.User;
import com.animation.aaa.mapper.UserMapper;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * 用户业务逻辑：注册、查询、密码校验。
 * 方法：
 *   existsByUsername：判断用户名是否已存在
 *   findByUsername：按用户名查询用户
 *   updateAvatar：更新用户头像 URL
 *   register：注册新用户并入库
 *   matchesPassword：校验密码是否一致（BCrypt比对）
 *   密码以 BCrypt 哈希存储，库里不保留明文。
 */
@Service
public class UserService {

    private final UserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    public UserService(UserMapper userMapper,PasswordEncoder passwordEncoder) {
        this.userMapper = userMapper;
        this.passwordEncoder=passwordEncoder = passwordEncoder;
    }

    /** 用户名是否已存在。 */
    public boolean existsByUsername(String username) {
        return userMapper.findByUsername(username) != null;
    }

    /** 按用户名查询。 */
    public User findByUsername(String username) {
        return userMapper.findByUsername(username);
    }

    /** 更新用户头像 URL；返回受影响行数。 */
    public int updateAvatar(String username, String avatarUrl) {
        return userMapper.updateAvatar(username, avatarUrl);
    }

    /**
     * 注册新用户并入库。密码先 BCrypt 哈希再落库。
     */
    public User register(String username, String password, String nickname) {
        User user = new User();
        user.setUsername(username);
        //落库前哈希，变为密文
        user.setPassword(passwordEncoder.encode(password));
        user.setNickname((nickname == null || nickname.isBlank()) ? username : nickname);
        user.setCreateTime(LocalDateTime.now());
        userMapper.insert(user);
        return user;
    }

    /**
     * 校验输入的密码与库中存储的密码是否一致(BCrypt对比)
     */
    public boolean matchesPassword(String rawPassword, String storedPassword) {
        if (rawPassword == null || storedPassword == null) {
            return false;
        }
        return passwordEncoder.matches(rawPassword,storedPassword);
    }
}
