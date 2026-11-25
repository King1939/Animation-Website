-- 用户表：注册信息落库
CREATE TABLE IF NOT EXISTS `user` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `username`    VARCHAR(50)  NOT NULL COMMENT '用户名（唯一）',
    `password`    VARCHAR(64)  NOT NULL COMMENT '密码（BCrypt 哈希，60 字符）',
    `nickname`    VARCHAR(50)  DEFAULT NULL COMMENT '昵称',
    `avatar`      VARCHAR(512) DEFAULT NULL COMMENT '头像 URL（阿里云 OSS）',
    `create_time` DATETIME     DEFAULT NULL COMMENT '创建时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_username` (`username`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '用户表';

-- Bangumi 当季番剧表：定时同步 api.bgm.tv /calendar（列表）+ /v0/subjects/{id}（详情补全）
-- 页面只读本表；中文标题/简介天然齐全，封面存 lain.bgm.tv URL 由浏览器直连（不再磁盘缓存）
-- 旧 AniList 表 anime / anime_archive 已废弃，可在 DataGrip 中确认后手动 DROP
CREATE TABLE IF NOT EXISTS `bgm_subject` (
    `id`                INT          NOT NULL COMMENT 'Bangumi subject ID（主键）',
    `name`              VARCHAR(255) NOT NULL COMMENT '原始标题（日文/罗马音）',
    `name_cn`           VARCHAR(255) DEFAULT NULL COMMENT '简体中文标题',
    `cover`             VARCHAR(512) DEFAULT NULL COMMENT '封面大图地址（lain.bgm.tv）',
    `summary`           MEDIUMTEXT   DEFAULT NULL COMMENT '中文简介（详情接口补全）',
    `tags`              VARCHAR(512) DEFAULT NULL COMMENT '中文标签，逗号分隔（详情接口补全）',
    `total_episodes`    INT          DEFAULT NULL COMMENT '总集数（详情接口补全）',
    `air_date`          VARCHAR(20)  DEFAULT NULL COMMENT '开播日期 yyyy-MM-dd',
    `air_weekday`       INT          DEFAULT NULL COMMENT '更新日 1-7（周一~周日）',
    `rating_score`      DECIMAL(4,2) DEFAULT NULL COMMENT 'Bangumi 评分 0-10',
    `rating_total`      INT          DEFAULT NULL COMMENT '评分人数（首页热度排序依据）',
    `rating_rank`       INT          DEFAULT NULL COMMENT 'Bangumi 排名（详情接口补全）',
    `wish`              INT          DEFAULT NULL COMMENT '想看人数',
    `doing`             INT          DEFAULT NULL COMMENT '在看人数',
    `collect`           INT          DEFAULT NULL COMMENT '看过人数',
    `hold`              INT          DEFAULT NULL COMMENT '搁置人数',
    `dropped`           INT          DEFAULT NULL COMMENT '丢弃人数',
    `bgm_url`           VARCHAR(255) DEFAULT NULL COMMENT 'Bangumi 条目页外链',
    `sync_time`         DATETIME     DEFAULT NULL COMMENT '列表同步时间',
    `detail_sync_time`  DATETIME     DEFAULT NULL COMMENT '详情补全时间',
    PRIMARY KEY (`id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT 'Bangumi 当季番剧（定时同步，中文标题/简介）';

-- Bangumi 全量动漫目录表：结构与 bgm_subject 完全一致，区别在于数据源为 /v0/subjects?type=2 分页遍历（约 2.9 万部）。
-- 定位：空库时由启动自愈（CatalogBootstrapRunner）自动全量（基础+简介+标签+评分+收藏数，total_episodes 走详情页懒补），
--       之后由定时任务做秒级增量（列表按 id 升序，新番落在尾部 → 判断 total>本地count 后只拉最后几页）。
CREATE TABLE IF NOT EXISTS `bgm_anime` (
    `id`                INT          NOT NULL COMMENT 'Bangumi subject ID（主键）',
    `name`              VARCHAR(255) NOT NULL COMMENT '原始标题（日文/罗马音）',
    `name_cn`           VARCHAR(255) DEFAULT NULL COMMENT '简体中文标题',
    `cover`             VARCHAR(512) DEFAULT NULL COMMENT '封面大图地址（lain.bgm.tv）',
    `summary`           MEDIUMTEXT   DEFAULT NULL COMMENT '中文简介（列表可能为空，详情懒补）',
    `tags`              VARCHAR(512) DEFAULT NULL COMMENT '中文标签，逗号分隔',
    `total_episodes`    INT          DEFAULT NULL COMMENT '总集数（详情接口补全）',
    `air_date`          VARCHAR(20)  DEFAULT NULL COMMENT '开播日期 yyyy-MM-dd',
    `air_weekday`       INT          DEFAULT NULL COMMENT '更新日 1-7（列表无此字段，仅当季番剧有）',
    `rating_score`      DECIMAL(4,2) DEFAULT NULL COMMENT 'Bangumi 评分 0-10',
    `rating_total`      INT          DEFAULT NULL COMMENT '评分人数（热度排序依据）',
    `rating_rank`       INT          DEFAULT NULL COMMENT 'Bangumi 排名',
    `wish`              INT          DEFAULT NULL COMMENT '想看人数',
    `doing`             INT          DEFAULT NULL COMMENT '在看人数',
    `collect`           INT          DEFAULT NULL COMMENT '看过人数',
    `hold`              INT          DEFAULT NULL COMMENT '搁置人数',
    `dropped`           INT          DEFAULT NULL COMMENT '丢弃人数',
    `bgm_url`           VARCHAR(255) DEFAULT NULL COMMENT 'Bangumi 条目页外链',
    `sync_time`         DATETIME     DEFAULT NULL COMMENT '列表同步时间',
    `detail_sync_time`  DATETIME     DEFAULT NULL COMMENT '详情补全时间',
    PRIMARY KEY (`id`),
    KEY `idx_rating_total` (`rating_total`),
    KEY `idx_sync_time` (`sync_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT 'Bangumi 全量动漫目录（一次性全量+定时增量）';

-- 番剧标签关系表：将 bgm_anime.tags 的逗号分隔标签拆成 (tag, anime_id) 行。
-- 定位：标签的“反向索引”——按标签计数/分类栏 TopN 统计都走覆盖索引，
--       替代 FIND_IN_SET 全表扫描（13ms → 0.4ms）和递归 CTE 拆逗号（440ms → 40ms）。
-- 维护：全量同步后整表重建；增量同步/详情补全按 anime_id 先删后插。
CREATE TABLE IF NOT EXISTS `bgm_anime_tag` (
    `tag`      VARCHAR(64) NOT NULL COMMENT '题材标签',
    `anime_id` INT         NOT NULL COMMENT 'bgm_anime.id',
    PRIMARY KEY (`tag`, `anime_id`),
    KEY `idx_anime` (`anime_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '番剧标签关系表（标签→番剧反向索引，用于快速计数/统计）';

-- 标签计数物化表：bgm_anime_tag 按 tag 聚合后的计数快照。
-- 定位：分类栏每次直读本表（走 idx_count 取前 N 行，约 0.2ms），
--       不再每次对 18 万行关系表做 GROUP BY（约 40ms），也不依赖进程内 TTL 缓存。
-- 维护：关系表变更（全量重建/增量同步/详情懒补）后打脏标记，按最小间隔节流异步重建；
--       重建为事务内 DELETE + INSERT 整表覆盖，读请求看到旧快照而非空表。
CREATE TABLE IF NOT EXISTS `bgm_tag_stat` (
    `tag`         VARCHAR(64) NOT NULL COMMENT '标签名（口径同 bgm_anime_tag.tag）',
    `anime_count` INT         NOT NULL DEFAULT 0 COMMENT '该标签命中的番剧数',
    `update_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最近统计时间',
    PRIMARY KEY (`tag`),
    KEY `idx_count` (`anime_count` DESC, `tag`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '标签计数物化表（分类栏 TopN 直读）';

-- 用户追番记录表：详情页点击“想看/在看/看过/搁置/丢弃”写入
CREATE TABLE IF NOT EXISTS `user_collection` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT,
    `username`    VARCHAR(50)  NOT NULL COMMENT '用户名(关联user.username)',
    `subject_id`  INT          NOT NULL COMMENT 'Bangumi subject ID(关联bgm_subject.id)',
    `status`      ENUM('wish','doing','collect','hold','dropped') NOT NULL COMMENT '追番状态',
    `remark`      VARCHAR(255) DEFAULT NULL COMMENT '个人备注(预留)',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_user_subject` (`username`, `subject_id`),
    KEY `idx_username_status` (`username`, `status`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '用户追番记录';

-- 用户番剧评论表：支持半星评分（0.5 步进）与楼中楼回复
-- root_id：所属主评论 id（主评论为 NULL）；parent_id：直接回复的评论 id（主评论为 NULL）
-- 主评论一人一条由业务层保证（先查后更新），回复数量不限
CREATE TABLE IF NOT EXISTS `user_comment` (
    `id`          BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `username`    VARCHAR(50)   NOT NULL COMMENT '用户名(关联user.username)',
    `subject_id`  INT           NOT NULL COMMENT 'Bangumi subject ID(关联bgm_anime.id)',
    `root_id`     BIGINT        DEFAULT NULL COMMENT '所属主评论 id（主评论为 NULL，回复指向所属主评论）',
    `parent_id`   BIGINT        DEFAULT NULL COMMENT '直接回复的评论 id（主评论为 NULL）',
    `score`       DECIMAL(2,1)  DEFAULT NULL COMMENT '评分 0.5-5.0 星（0.5 步进；主评论必填，回复为 NULL）',
    `content`     VARCHAR(1000) NOT NULL COMMENT '评论内容',
    `like_count`  INT           NOT NULL DEFAULT 0 COMMENT '点赞数（点赞/取消点赞时同步维护）',
    `create_time` DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '发表时间',
    PRIMARY KEY (`id`),
    KEY `idx_subject_parent` (`subject_id`, `parent_id`, `create_time`),
    KEY `idx_root_time` (`root_id`, `create_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '用户番剧评论（支持楼中楼回复）';

-- 已存在的老库升级：
-- ALTER TABLE `user_comment` ADD COLUMN `like_count` INT NOT NULL DEFAULT 0 COMMENT '点赞数' AFTER `content`;

-- 评论点赞明细表：(username, comment_id) 联合主键保证一人一条评论只能赞一次，取消点赞即删行
-- like_count 冗余在 user_comment 上，点赞/取消时同步 ±1，避免列表聚合 COUNT
CREATE TABLE IF NOT EXISTS `user_comment_like` (
    `comment_id`  BIGINT      NOT NULL COMMENT '评论 id(关联user_comment.id)',
    `username`    VARCHAR(50) NOT NULL COMMENT '点赞人(关联user.username)',
    `create_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '点赞时间',
    PRIMARY KEY (`username`, `comment_id`),
    KEY `idx_comment` (`comment_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '评论点赞明细';

-- 用户消息通知表：评论被回复/被点赞时写一条，顶栏铃铛红点显示未读数
-- 定位：WebSocket（/ws/notify）只做“在线推送未读数”，消息本体落库保证离线不丢
-- 维护：回复/点赞落库时插入（点赞取消息删）；前端点开条目/全部已读时置 is_read = 1
CREATE TABLE IF NOT EXISTS `user_notification` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `username`    VARCHAR(50)  NOT NULL COMMENT '接收者(关联user.username，被回复评论的作者)',
    `type`        VARCHAR(20)  NOT NULL COMMENT '通知类型：reply(评论回复) / like(评论被点赞)',
    `actor`       VARCHAR(50)  NOT NULL COMMENT '触发者(关联user.username，回复人)',
    `comment_id`  BIGINT       NOT NULL COMMENT '新回复的评论 id(关联user_comment.id)',
    `subject_id`  INT          NOT NULL COMMENT 'Bangumi subject ID(点击跳详情页)',
    `root_id`     BIGINT       DEFAULT NULL COMMENT '所属主评论 id(关联user_comment.id)',
    `content`     VARCHAR(200) DEFAULT NULL COMMENT '回复内容摘要(截取前60字)',
    `is_read`     TINYINT      NOT NULL DEFAULT 0 COMMENT '是否已读：0未读 1已读',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '产生时间',
    PRIMARY KEY (`id`),
    KEY `idx_user_unread` (`username`, `is_read`, `id`),
    KEY `idx_user_time` (`username`, `id`),
    KEY `idx_user_type` (`username`, `type`, `id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '用户消息通知（评论被回复/被点赞提醒）';

-- 私信会话表：两人一个会话，user_a/user_b 按字典序存放（a < b）保证唯一
-- last_* 冗余最新一条消息，私信列表直接读，不用对消息表做聚合
CREATE TABLE IF NOT EXISTS `user_conversation` (
    `id`           BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_a`       VARCHAR(50) NOT NULL COMMENT '会话成员A（字典序较小）',
    `user_b`       VARCHAR(50) NOT NULL COMMENT '会话成员B（字典序较大）',
    `last_message` VARCHAR(200) DEFAULT NULL COMMENT '最新消息摘要（列表展示）',
    `last_sender`  VARCHAR(50) DEFAULT NULL COMMENT '最新消息发送人',
    `last_time`    DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '最新消息时间',
    `create_time`  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '会话创建时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_pair` (`user_a`, `user_b`),
    KEY `idx_a_time` (`user_a`, `last_time`),
    KEY `idx_b_time` (`user_b`, `last_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '私信会话（两人一条）';

-- 私信消息表：is_read 由接收方进入会话时批量置 1，未读数按 receiver + is_read 统计
CREATE TABLE IF NOT EXISTS `user_message` (
    `id`              BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `conversation_id` BIGINT        NOT NULL COMMENT '会话 id(关联user_conversation.id)',
    `sender`          VARCHAR(50)   NOT NULL COMMENT '发送人(关联user.username)',
    `receiver`        VARCHAR(50)   NOT NULL COMMENT '接收人(关联user.username)',
    `content`         VARCHAR(1000) NOT NULL COMMENT '消息内容',
    `is_read`         TINYINT       NOT NULL DEFAULT 0 COMMENT '是否已读：0未读 1已读',
    `create_time`     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '发送时间',
    PRIMARY KEY (`id`),
    KEY `idx_conv` (`conversation_id`, `id`),
    KEY `idx_receiver_unread` (`receiver`, `is_read`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '私信消息';

-- 私信副作用失败/毒丸隔离表：重试超限的事件在此归档，保证毒丸只阻塞自身，不阻塞整个消费管道
CREATE TABLE IF NOT EXISTS `dm_side_effect_fail` (
    `id`              BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `event_id`        VARCHAR(64)   DEFAULT NULL COMMENT '事件UUID',
    `conversation_id` BIGINT        NOT NULL COMMENT '会话 id',
    `sender`          VARCHAR(50)   NOT NULL COMMENT '发送人',
    `receiver`        VARCHAR(50)   NOT NULL COMMENT '接收人',
    `content`         VARCHAR(1000) NOT NULL COMMENT '消息内容',
    `error_msg`       TEXT          DEFAULT NULL COMMENT '失败原因',
    `create_time`     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '丢弃时间',
    PRIMARY KEY (`id`),
    KEY `idx_event` (`event_id`),
    KEY `idx_conv` (`conversation_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '私信副作用死信隔离表';

-- 播放记录表：观看页边看边上报（每 5 秒 + 暂停/播完/关页面时），一人一部番一条（uk_user_subject）
-- 定位：侧边栏「播放记录」只读本表；点击条目时按 rule_id + detail_url 重新拿分集，
--       再按 episode_url 定位到那一集，position_seconds 即续播进度。
-- anime_name / rule_name / episode_name / cover 都是快照：源站改名或下架、本站换了封面，历史列表仍能正常显示。
CREATE TABLE IF NOT EXISTS `user_play_history` (
    `id`               BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `username`         VARCHAR(50)   NOT NULL COMMENT '用户名(关联user.username)',
    `subject_id`       INT           NOT NULL COMMENT 'Bangumi subject ID(关联bgm_anime.id)',
    `anime_name`       VARCHAR(255)  DEFAULT NULL COMMENT '番剧名快照（源站搜索关键词/详情页标题）',
    `cover`            VARCHAR(512)  DEFAULT NULL COMMENT '封面快照',
    `rule_id`          BIGINT        NOT NULL COMMENT '视频源规则 id(关联source_rule.id)',
    `rule_name`        VARCHAR(100)  DEFAULT NULL COMMENT '源名快照',
    `detail_url`       VARCHAR(1000) DEFAULT NULL COMMENT '详情页地址（搜索结果 url，续播时用它重取分集）',
    `episode_name`     VARCHAR(255)  DEFAULT NULL COMMENT '集名快照（如 第01集）',
    `episode_url`      VARCHAR(1000) DEFAULT NULL COMMENT '该集地址（分集列表里的 url，用于定位集号）',
    `position_seconds` INT           NOT NULL DEFAULT 0 COMMENT '播放到第几秒',
    `duration_seconds` INT           NOT NULL DEFAULT 0 COMMENT '该集总时长（秒，0=未知）',
    `create_time`      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '首次观看时间',
    `update_time`      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最近观看时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_user_subject` (`username`, `subject_id`),
    KEY `idx_user_time` (`username`, `update_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '播放记录（续播进度）';

-- ============================================================
-- 视频源规则表：一条规则描述一个资源站点的搜索/分集/直链解析方式
-- 新增站点只需 insert 一条规则，不改代码；规则内容由使用者自行填写
-- search_mode: xpath(抓网页) / api(抓JSON) / maccms(苹果CMS采集接口)
-- api_headers: 附加请求头，每行一条 key: value（自定义头、鉴权 token 都放这里）
-- play_cfg: 多段播放解析，每行 key=value；url/urlField/regex/template 四段，用于「接口给中间页→页面提片段→拼CDN地址」
-- ============================================================
CREATE TABLE IF NOT EXISTS `source_rule` (
    `id`              BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `name`            VARCHAR(100)  NOT NULL COMMENT '规则名/资源站名',
    `base_url`        VARCHAR(500)  NOT NULL COMMENT '站点根地址，用于拼接相对链接',
    `search_url`      VARCHAR(1000) DEFAULT NULL COMMENT '搜索地址模板，用 @keyword 占位',
    `use_post`        TINYINT       NOT NULL DEFAULT 0 COMMENT '搜索是否用 POST 表单：0否 1是',
    `search_mode`     VARCHAR(10)   NOT NULL DEFAULT 'xpath' COMMENT '搜索模式：xpath/api/maccms',
    `chapter_mode`    VARCHAR(10)   NOT NULL DEFAULT 'xpath' COMMENT '分集模式：xpath/api',
    `search_list`     VARCHAR(1000) DEFAULT NULL COMMENT '搜索结果列表选择器',
    `search_name`     VARCHAR(1000) DEFAULT NULL COMMENT '搜索结果名称选择器（相对列表项）',
    `search_result`   VARCHAR(1000) DEFAULT NULL COMMENT '搜索结果详情页链接选择器（相对列表项）',
    `chapter_roads`   VARCHAR(2000) DEFAULT NULL COMMENT '详情页线路容器选择器',
    `chapter_result`  VARCHAR(2000) DEFAULT NULL COMMENT '线路内分集选择器（相对线路容器）',
    `search_api_cfg`  TEXT          DEFAULT NULL COMMENT 'api 模式搜索配置(JSON)，预留',
    `chapter_api_cfg` TEXT          DEFAULT NULL COMMENT 'api 模式分集配置(JSON)，预留',
    `mac_cms_api`     VARCHAR(500)  DEFAULT NULL COMMENT 'maccms 采集接口根地址',
    `match_video_url` VARCHAR(1000) DEFAULT NULL COMMENT '自定义直链正则，留空用内置 m3u8/mp4 正则',
    `user_agent`      VARCHAR(500)  DEFAULT NULL COMMENT '请求 User-Agent',
    `referer`         VARCHAR(500)  DEFAULT NULL COMMENT '请求 Referer（留空用 base_url）',
    `api_headers`     TEXT          DEFAULT NULL COMMENT '附加请求头，每行一条 key: value（自定义头、鉴权token）',
    `play_cfg`        TEXT          DEFAULT NULL COMMENT '多段播放解析配置，每行 key=value（url/urlField/regex/template/idParam）',
    `weight`          INT           NOT NULL DEFAULT 0 COMMENT '聚合排序权重，越大越优先',
    `enabled`         TINYINT       NOT NULL DEFAULT 1 COMMENT '是否启用：0否 1是',
    `health_status`   VARCHAR(20)   NOT NULL DEFAULT 'UNKNOWN' COMMENT '健康度：UP/DOWN/UNKNOWN',
    `success_rate`    DOUBLE        NOT NULL DEFAULT 0 COMMENT '最近成功率 0~1',
    `create_time`     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_name` (`name`),
    KEY `idx_enabled_weight` (`enabled`, `weight`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '视频源规则';
