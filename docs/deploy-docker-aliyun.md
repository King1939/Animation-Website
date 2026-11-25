# Docker 本地测试 + 阿里云学生机部署上线

> 项目形态：Spring Boot 4 / Java 21 后端（MySQL + Redis + RabbitMQ + OSS + WebSocket） + Vue3 + Vite 前端
> 目标：本地用 Docker 一键跑通 → 推到阿里云学生免费服务器上线

---

## 0. 整体架构与端口

```
                    ┌──────────────────── 阿里云 ECS（2C2G / 1M）────────────────────┐
浏览器 ── 80/8081 ──▶│ frontend (nginx)  / 静态资源 + 反代                            │
                    │      ├── /api/**  /user/**  ──▶ backend:8080                   │
                    │      └── /ws/**（WebSocket 透传 Upgrade）                       │
                    │ backend (Spring Boot 8080) ──▶ mysql:3306                      │
                    │      ├── redis:6379（可选，挂了自动直查库）                     │
                    │      └── rabbitmq:5672（可选，挂了改同步直写）                   │
                    └────────────────────────────────────────────────────────────────┘
```

| 端口 | 谁在听 | 是否对外 |
|---|---|---|
| `${WEB_PORT}`（默认 8081） | frontend nginx | 是，安全组要放行 |
| 8080 | backend | 否，仅容器网络内 |
| 3306（映射 127.0.0.1:13306） | mysql | 否，只绑回环 |
| 6379 / 5672 | redis / rabbitmq | 否 |

---

## 1. 已准备好的文件

| 文件 | 作用 |
|---|---|
| `docker-compose.yml` | 本地/单机编排：mysql + backend + frontend（redis/rabbitmq 走 `full` profile） |
| `docker-compose.prod.yml` | 服务器覆盖层：改拉 ACR 镜像、收紧堆内存 |
| `.env.example` | 环境变量模板，复制成 `.env` |
| `Animation Website/Dockerfile` | 后端多阶段构建（Maven → JRE 21） |
| `Animation Website/.dockerignore` | 排除 target、本地敏感配置 |
| `frontend/Dockerfile` | 前端构建（Node22 → nginx） |
| `frontend/nginx.conf` | 静态资源 + 接口/WS 反代 + 视频流不缓冲 |
| `frontend/.dockerignore` | 排除 node_modules、dist |

---

## 2. 本地 Docker 测试

### 2.1 装 Docker Desktop（Windows）

1. 官网下载 Docker Desktop，安装时勾选 WSL2 backend。
2. 装完启动，右下角鲸鱼图标变绿；`docker version` 能输出 Client 和 Server 两段才算成功。
3. 设置里 `Resources → Memory` 至少给 4GB（MySQL + 后端 + 前端构建同时跑）。

### 2.2 准备 `.env`

在**项目根目录**（和 `docker-compose.yml` 同级）：

```bash
cp .env.example .env
```

然后填 4 个必填项。JWT 密钥必须是 **Base64 且解码后 ≥ 32 字节**，否则启动直接抛
`IllegalStateException: jwt.secret解码后不足32字节`：

```bash
# Git Bash / Linux / macOS 都能用
openssl rand -base64 48
```

`.env` 关键内容：

```ini
DB_ROOT_PASSWORD=换成强密码
DB_PASSWORD=换成强密码
JWT_SECRET=（上面 openssl 的输出，一整行，别加引号）
OSS_ACCESS_KEY_ID=你的AK
OSS_ACCESS_KEY_SECRET=你的SK
OSS_BUCKET=java-192-168
WEB_PORT=8081
```

> OSS 密钥是**必填**：`OssService` 在构造时就会 `new OSSClientBuilder().build(...)`，
> 密钥为空会导致整个应用起不来，不是"只有上传头像才用到"。

### 2.3 启动

> 注意：compose 在**执行任何子命令前都会先做变量插值**，所以 `.env` 没准备好时
> 连 `docker compose build` 都会直接报 `required variable JWT_SECRET is missing a value`。
> 另外 Docker Desktop 必须先启动（鲸鱼图标变绿），否则报
> `failed to connect to the docker API ... dockerDesktopLinuxEngine`。

```bash
cd "E:/Intellij+datagrip/Intellij idea/Code/Aniamtion Website"

# 精简版（2C2G 够用）：mysql + backend + frontend
docker compose up -d --build

# 完整依赖版（建议 2C4G 以上）：多起 redis + rabbitmq
docker compose --profile full up -d --build
```

首次构建会下载 Maven 依赖和 npm 包，5~15 分钟正常。构建完成后：

```bash
docker compose ps                 # 三个服务都应是 running/healthy
docker compose logs -f backend    # 看到 "Started AnimationWebsiteApplication" 即启动成功
```

打开 <http://localhost:8081>。

### 2.4 验收清单（本地必过）

- [ ] 首页能出番剧列表（数据来自 Bangumi 定时同步，刚启动为空就等它抓一轮，日志里能看到抓取记录）
- [ ] 注册 → 登录 → 刷新页面登录态还在（JWT + `/user/refresh` 正常）
- [ ] 头像上传成功（说明 OSS 通）
- [ ] 进播放页能出画面（`/api/source/proxy` 签名拉流正常）
- [ ] 发评论 → 另一个账号回复 → 顶栏铃铛未读数变化（WebSocket `/ws/notify` 通）
- [ ] 直接访问 `http://localhost:8081/anime/xxx` 再刷新，页面不 404（SPA 回退正常）

### 2.5 常用命令与排错

```bash
docker compose ps                      # 状态
docker compose logs -f backend         # 后端日志
docker compose logs -f frontend        # nginx 日志（看有没有 502）
docker compose restart backend         # 只重启后端
docker compose down                    # 停止（保留数据）
docker compose down -v                 # 连数据卷一起删（重建库，schema.sql 会重新执行）
docker exec -it anim-mysql mysql -uroot -p animation   # 进库看表
```

| 现象 | 原因 / 处理 |
|---|---|
| backend 起不来，日志报 `Could not resolve placeholder 'JWT_SECRET'` | `.env` 没填或没在同一目录 |
| 报 `Public Key Retrieval is not allowed` | 连接串缺 `allowPublicKeyRetrieval=true`（compose 里已带） |
| 前端 502 | backend 没起来，先看 backend 日志 |
| 页面能开但接口全 401 | 正常，登录白名单之外都要 token；先登录 |
| 首页番剧空白 | Bangumi 抓取没通；本机可让容器走代理：`.env` 里 `ANIME_HTTP_PROXY_HOST=host.docker.internal` + `ANIME_HTTP_PROXY_PORT=7897`，并在 Clash 里打开「允许局域网连接」（见 8.7） |
| 精简模式下日志刷 Redis/RabbitMQ 连接告警 | 预期降级行为，不影响核心功能；想干净就开 `--profile full` |

---

## 3. 领阿里云学生免费服务器

两条路，选一条：

**A. 高校计划（学生专属，最长 7 个月）**

1. 阿里云注册 → 账号中心完成**个人实名认证**（支付宝刷脸，几分钟）。
2. 进入「高校计划」→ 学生认证（支付宝授权，自动校验学信网学籍）。
3. 学生权益专区点「免费领取」：2核2G / 1M带宽 / 40G 云盘，地域限**河源、乌兰察布**，先领 1 个月。
4. 1 个月内完成两项任务可 0 元续领 6 个月：①《ECS 云服务器新手上路》实验；②拿到《弹性计算 Clouder 认证：ECS 快速入门》证书。
5. 也有的账号走「300 元学生代金券」通道，直接抵扣一台 2核2G 包年，下单时勾选代金券到 0 元。

**B. 免费试用中心（新用户，最长 3 个月）**

`free.aliyun.com` → 计算 → 云服务器 ECS → 选 2核2G 经济型 e / Alibaba Cloud Linux 3 / 就近地域 →
**公网 IP 选「按使用流量」**（选固定带宽会很快吃光免费额度）→ 系统盘用默认 40G，别加数据盘 → 0 元下单。

拿到机器后必须做两件事：

1. 实例列表 → **重置实例密码**（root），重启后才生效。
2. 记下**公网 IP**。

> 学生机在地域上属于**中国大陆**，意味着：域名想用 80/443 必须先备案。没备案就先用
> `http://公网IP:8081` 访问（本项目默认就是这个端口），别用 80，会被阿里云拦。

---

## 4. 服务器初始化

```bash
ssh root@你的公网IP
```

### 4.1 加 2G swap（2G 内存跑 MySQL + JVM，不加 swap 很容易被 OOM Killer 干掉）

```bash
dd if=/dev/zero of=/swapfile bs=1M count=2048
chmod 600 /swapfile
mkswap /swapfile
swapon /swapfile
echo '/swapfile none swap sw 0 0' >> /etc/fstab
free -h    # 确认 Swap 一行有 2.0Gi
```

### 4.2 装 Docker + compose 插件

Alibaba Cloud Linux 3 / CentOS 系：

```bash
dnf install -y dnf-utils
dnf config-manager --add-repo=https://mirrors.aliyun.com/docker-ce/linux/centos/docker-ce.repo
sed -i 's+download.docker.com+mirrors.aliyun.com/docker-ce+' /etc/yum.repos.d/docker-ce.repo
dnf install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
systemctl enable --now docker
docker compose version    # 输出 v2.x 才算装好
```

Ubuntu / Debian：

```bash
curl -fsSL https://get.docker.com | sh -s -- --mirror Aliyun
systemctl enable --now docker
```

### 4.3 配镜像加速（国内直连 Docker Hub 基本拉不动）

阿里云控制台 → 容器镜像服务 ACR → 镜像工具 → **镜像加速器**，拿到专属地址后：

```bash
mkdir -p /etc/docker
cat > /etc/docker/daemon.json <<'EOF'
{
  "registry-mirrors": ["https://你的ID.mirror.aliyuncs.com"],
  "log-driver": "json-file",
  "log-opts": { "max-size": "10m", "max-file": "3" }
}
EOF
systemctl daemon-reload && systemctl restart docker
docker info | grep -A2 "Registry Mirrors"
```

### 4.4 安全组放行

ECS 控制台 → 实例 → 安全组 → 配置规则 → 入方向添加：

| 端口 | 用途 | 授权对象 |
|---|---|---|
| 22 | SSH | 建议只填你本机公网 IP |
| 8081 | 网站 | 0.0.0.0/0 |

**不要**放行 3306 / 6379 / 5672，数据库和中间件只走容器内部网络。

---

## 5. 把镜像送上去

### 方案 A（推荐）：本地构建 → 推 ACR → 服务器只拉镜像

2 核 2G 上跑 Maven 编译 + 前端打包，大概率 OOM 或耗时半小时以上。本地构建完推registry更稳。

1. ACR 控制台开通**个人版实例**（免费）→ 创建命名空间 `anim`（你自己的名字）→ 建两个仓库
   `animation-backend`、`animation-frontend`。
2. 本地构建并打标签（把 `REGISTRY` 换成 `registry.cn-hangzhou.aliyuncs.com/anim`）：

```bash
cd "E:/Intellij+datagrip/Intellij idea/Code/Aniamtion Website"
docker compose build

docker login --username=你的阿里云账号 registry.cn-hangzhou.aliyuncs.com
docker tag animation-backend:local  registry.cn-hangzhou.aliyuncs.com/anim/animation-backend:1.0.0
docker tag animation-frontend:local registry.cn-hangzhou.aliyuncs.com/anim/animation-frontend:1.0.0
docker push registry.cn-hangzhou.aliyuncs.com/anim/animation-backend:1.0.0
docker push registry.cn-hangzhou.aliyuncs.com/anim/animation-frontend:1.0.0
```

### 方案 B：服务器上直接构建

先在服务器加完 swap（4.1），再 `git clone` 仓库后执行 `docker compose build`。
Maven 建议加速（可选，写个 `~/.m2/settings.xml` 指向阿里云 Maven 镜像），否则依赖下载会很慢。

---

## 6. 部署上线

```bash
mkdir -p /opt/animation && cd /opt/animation
git clone https://你的仓库地址.git .        # 或者把仓库打包 scp 上来
cp .env.example .env && vi .env
```

生产 `.env` 与本地不同的地方：

```ini
WEB_PORT=8081
REGISTRY=registry.cn-hangzhou.aliyuncs.com/anim
TAG=1.0.0
# 如果 OSS 想用独立子账号/RAM 用户，只给 PutObject 权限，别用主账号 AK
OSS_ACCESS_KEY_ID=生产专用AK
OSS_ACCESS_KEY_SECRET=生产专用SK
```

启动：

```bash
docker login --username=你的阿里云账号 registry.cn-hangzhou.aliyuncs.com
docker compose -f docker-compose.yml -f docker-compose.prod.yml pull
docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --no-build

docker compose -f docker-compose.yml -f docker-compose.prod.yml ps
docker compose -f docker-compose.yml -f docker-compose.prod.yml logs -f backend
```

看到 `Started AnimationWebsiteApplication` 后，浏览器打开：

```
http://你的公网IP:8081
```

> `schema.sql` 是通过 compose 挂载进 MySQL 的，所以服务器上必须有
> `Animation Website/src/main/resources/schema.sql` 这个文件（整仓 clone 就自动有了）。
> 它只在数据卷为空的**首次**启动执行；想重建库：`docker compose down -v` 再 up。

---

## 7. 上线后验收 + 日常运维

### 验收（服务器上先自测，再公网访问）

```bash
curl -I http://127.0.0.1:8081            # 200
curl -s http://127.0.0.1:8081 | head -5  # 能出 index.html
docker compose -f docker-compose.yml -f docker-compose.prod.yml logs --tail=100 backend
```

公网再走一遍 2.4 的清单（注册/登录/头像/播放/评论通知/刷新不 404）。

### 日常

```bash
# 看资源（2C2G 要盯内存）
docker stats --no-stream
free -h ; df -h

# 更新版本：本地 build → push 新 TAG → 服务器改 .env 的 TAG → pull + up
docker compose ... pull && docker compose ... up -d --no-build

# 备份数据库（强烈建议配成定时任务，学生机到期数据就没了）
docker exec anim-mysql sh -c 'exec mysqldump -uroot -p"$MYSQL_ROOT_PASSWORD" animation' > /root/backup-$(date +%F).sql

# 重启单个服务
docker compose ... restart backend
```

---

## 8. 踩坑清单（按踩到概率排序）

1. **80/443 需要备案**。大陆节点没备案，绑域名访问 80 会被拦截。先用 `IP:8081`，等备案下来再改 `WEB_PORT=80` + 上 HTTPS。
2. **1M 带宽 ≈ 128KB/s**。首屏 gzip 后大概几百 KB，等于 3~5 秒。想快就换 3M 带宽（学生优惠外要花钱），或者把图片压小/走 CDN。
3. **2G 内存很紧**。`mysql 768m + backend 640m + nginx 64m`，必须加 swap；如果开了 `--profile full` 再加 rabbitmq 512m 就会开始抢内存，建议 full 模式上 2C4G。
4. **JWT 必须是 Base64**。直接写 `mysecret123` 会报"不是合法的Base64字符串"或"不足32字节"。用 `openssl rand -base64 48`。
5. **OSS 密钥必填且桶要同地域**。`endpoint` 是 `oss-cn-beijing`，桶不在北京会报 `AccessDenied`/找不到桶；生产建议用 RAM 子账号只授权该桶。
6. **`application-local.yml` 绝不能进镜像或进 git**。里面是明文 AK/SK。`.dockerignore` 已排除，容器里用 `SPRING_PROFILES_ACTIVE=prod` 绕开本地 profile。如果这个文件曾经提交过，去阿里云把 AK 轮换掉。
7. **Bangumi 抓取依赖出网**。`ANIME_HTTP_PROXY_HOST` / `ANIME_HTTP_PROXY_PORT` 这两个变量是给
   **Bangumi 番剧抓取**（`AnimeService`，`anime.http.proxy-*`）和**第三方视频源抓取**（`SourceHttp`，
   `anime.source.proxy-*` 会回退取 `anime.http.proxy-*`）用的，不是浏览器/接口的代理。
   容器里 HOST 留空即强制直连；抓不到就先验证出网：`docker exec anim-backend curl -I https://api.bgm.tv/calendar`。
   本机调试要走 Clash 的话：HOST 填 `host.docker.internal`、PORT 填 Clash 混合端口，
   并且 Clash 必须开「允许局域网连接」——容器访问的是宿主机网卡 IP，不是 127.0.0.1。
   另外代码判定条件是 **host 非空 && port > 0**，只填 HOST 不填 PORT 就会沿用 yml 里的 7897，
   端口不一致时会静默走错，两个一起配。
8. **nginx 反代 WebSocket 必须带 Upgrade 头**，否则铃铛永远不亮（`frontend/nginx.conf` 已处理）。
9. **视频流代理要关 buffering**，不然 hls.js 卡首帧（已在 `/api/source/proxy` 单独配置）。
10. **时区**。MySQL 用 `--default-time-zone=+08:00`，JVM 用 `-Duser.timezone=Asia/Shanghai`，否则播放记录时间会差 8 小时。
11. **别把 3306 放公网**。学生机被扫库是常态，compose 里已经绑 `127.0.0.1`。
12. **学生机有到期时间**。到期实例会被释放、数据清空，提前做 dump 备份。
13. **磁盘只有 40G**，镜像 + 日志会慢慢吃满；`docker system prune -af` 定期清理，日志已配 10m×3 滚动。

---

## 9. 之后可以继续做的

- **备案 + 域名 + HTTPS**：备案通过后 `WEB_PORT=80`，用阿里云免费证书或 certbot，nginx 里加 443 与 80→443 跳转。
- **CI 自动化**：把"构建 → 推 ACR → SSH 到服务器 pull/up"写成 GitHub Actions，每次 push 自动发布。
- **监控**：阿里云云监控免费额度 + `docker stats` 定时落日志，先看内存水位。
