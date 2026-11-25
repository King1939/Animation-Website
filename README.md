# Animation Website

前后端分离的番剧目录、视频播放与社区交互网站（基于 Bangumi 数据同步、第三方视频源规则解析与实时通知）。

## 技术栈

- **后端**：Java 21、Spring Boot 4.0.8、MyBatis 4.0.1、MySQL 8.4、JWT（JJWT 0.12.3）、WebSocket（`/ws/notify`）、Jsoup、阿里云 OSS（头像上传）
- **中间件（可选，不可用时代码自动降级）**：Redis 7（目录总数缓存，挂掉后直查数据库）、RabbitMQ 4（通知/私信/播放进度异步写入，挂掉后同步直写）
- **前端**：Vue 3、Vue Router 4、Vite 6、hls.js、Nginx 1.27

## 目录结构

```text
.
├── Animation Website/          # Spring Boot 后端工程（含 Dockerfile、schema.sql）
├── frontend/                   # Vue 3 + Vite 前端工程（含 Dockerfile、nginx.conf）
├── deploy/                     # 中间件配置（如 rabbitmq.conf）
├── docs/                       # 部署文档（deploy-docker-aliyun.md 等）
├── .env.example                # Docker Compose 环境变量模板
├── docker-compose.yml          # 单机标准编排（mysql + backend + frontend；full profile 含 redis/rabbitmq）
├── docker-compose.localdb.yml  # 叠加配置：容器后端直连宿主机已有 MySQL
├── docker-compose.prod.yml     # 叠加配置：生产拉取 ACR 镜像并收紧 JVM 堆内存
└── docker-compose.fastweb.yml  # 叠加配置：挂载 ./static 实现前端静态资源热更新
```

---

## 使用方法

### 方式一：Docker Compose 一键启动（推荐）

#### 1. 准备环境变量文件 `.env`

在项目根目录复制模板并填写必填项：

```bash
cp .env.example .env
```

生成符合要求的 `JWT_SECRET`（必须是 Base64 且解码后不少于 32 字节）：

```bash
openssl rand -base64 48
```

编辑 `.env`，重点配置以下必填变量：

- `DB_ROOT_PASSWORD` / `DB_PASSWORD`：MySQL 密码
- `JWT_SECRET`：上面生成的 Base64 字符串（勿加引号）
- `OSS_ACCESS_KEY_ID` / `OSS_ACCESS_KEY_SECRET` / `OSS_BUCKET`：阿里云 OSS 配置（后端启动时即初始化 OSS 客户端，不可留空）
- `WEB_PORT`：对外访问端口，默认 `8081`
- `ANIME_HTTP_PROXY_HOST` / `ANIME_HTTP_PROXY_PORT`（可选）：Bangumi 与第三方视频源抓取代理；容器直连时 `HOST` 留空，若需走宿主机 Clash 等代理可设 `ANIME_HTTP_PROXY_HOST=host.docker.internal` 与对应混合端口（如 `7897`）并开启代理软件「允许局域网连接」

#### 2. 启动服务

- **精简模式**（仅启动 MySQL + 后端 + 前端，适合 2C2G 等小内存环境）：

```bash
docker compose up -d --build
```

- **完整模式**（额外启动 Redis + RabbitMQ）：

```bash
docker compose --profile full up -d --build
```

- **连接宿主机已有 MySQL 调试**（不启动容器内 MySQL，需在 `.env` 配置 `LOCAL_DB_USERNAME` 与 `LOCAL_DB_PASSWORD`，且本机 MySQL 监听 `0.0.0.0:3306`）：

```bash
docker compose -f docker-compose.yml -f docker-compose.localdb.yml up -d
```

#### 3. 访问与检查状态

```bash
docker compose ps
docker compose logs -f backend
```

看到 `Started AnimationWebsiteApplication` 后，在浏览器打开：

```text
http://localhost:8081
```

首次空库启动时，MySQL 会自动执行 `Animation Website/src/main/resources/schema.sql` 建表，后端随后会自动同步 Bangumi 番剧数据。

---

### 方式二：本地前后端分离开发运行

#### 环境要求

- JDK 21+
- Node.js 22+（或支持 Vite 6 的 LTS 版本）
- MySQL 8.x（可选装 Redis、RabbitMQ）

#### 1. 初始化数据库

创建名为 `animation` 的数据库（`utf8mb4`），并执行建表脚本：

```text
Animation Website/src/main/resources/schema.sql
```

#### 2. 启动后端（默认端口 `8080`）

后端默认激活 `local` profile（见 `Animation Website/src/main/resources/application.yml`）。请配置环境变量 `DB_PASSWORD`、`JWT_SECRET`、`OSS_ACCESS_KEY_ID`、`OSS_ACCESS_KEY_SECRET`（或在 `Animation Website/src/main/resources/application-local.yml` 中配置本地数据库密码与 OSS 密钥，注意不要将该文件提交到 Git）。

在 `Animation Website` 目录启动：

```bash
# Linux / macOS
./mvnw spring-boot:run

# Windows (PowerShell / CMD)
.\mvnw.cmd spring-boot:run
```

#### 3. 启动前端（默认端口 `5173`）

`frontend/vite.config.js` 已配置将 `/user`、`/api` 和 WebSocket `/ws` 代理到 `http://localhost:8080`。

```bash
cd frontend
npm install
npm run dev
```

启动后访问：`http://127.0.0.1:5173`

---

## 生产环境部署

参考 [docs/deploy-docker-aliyun.md](docs/deploy-docker-aliyun.md) 获取完整的单机及阿里云 ECS（含 ACR 镜像推送、`docker-compose.prod.yml`、`docker-compose.fastweb.yml`）上线指南。

生产启动示例：

```bash
docker compose -f docker-compose.yml -f docker-compose.prod.yml pull
docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --no-build
```

## 常用维护命令

```bash
docker compose ps                        # 查看各容器状态
docker compose logs -f backend           # 查看后端实时日志
docker compose restart backend           # 重启后端服务
docker compose down                      # 停止并移除容器（保留数据库卷）
docker compose down -v                   # 停止并删除数据卷（会清空库并重新初始化）
```
