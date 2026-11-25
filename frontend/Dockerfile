# 前端镜像：Vite 构建 -> Nginx 托管静态资源 + 反代后端
# 构建上下文是 ./frontend

# ---------- 阶段 1：前端构建 ----------
FROM node:22-alpine AS build
WORKDIR /app

# 国内机器走 npmmirror，避免拉不动 registry.npmjs.org
COPY package.json package-lock.json ./
RUN npm ci --registry=https://registry.npmmirror.com

COPY . .
RUN npm run build

# ---------- 阶段 2：Nginx ----------
FROM nginx:1.27-alpine
ENV TZ=Asia/Shanghai
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 80
