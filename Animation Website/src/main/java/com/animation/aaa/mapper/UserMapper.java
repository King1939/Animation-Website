package com.animation.aaa.mapper;

import com.animation.aaa.model.User;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 用户表 Mapper。
 * 方法：
 *   findByUsername：按用户名查询
 *   updateAvatar：更新头像 URL
 *   insert：插入新用户并回填自增主键
 */
@Mapper
public interface UserMapper {

    /**
     * 按用户名查询（用于注册查重、后续登录）。
     */
    @Select("SELECT id, username, password, nickname, avatar, create_time FROM `user` WHERE username = #{username}")
    User findByUsername(@Param("username") String username);

    /** 更新头像 URL（用户名唯一）。 */
    @Update("UPDATE `user` SET avatar = #{avatar} WHERE username = #{username}")
    int updateAvatar(@Param("username") String username, @Param("avatar") String avatar);

    /**
     * 插入新用户，回填自增主键。
     */
    @Insert("INSERT INTO `user`(username, password, nickname, create_time) " +
            "VALUES(#{username}, #{password}, #{nickname}, #{createTime})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(User user);
}
