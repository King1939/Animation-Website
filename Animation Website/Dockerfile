# syntax=docker/dockerfile:1
# 后端镜像：多阶段构建（Maven 打包 -> 精简 JRE 运行）
# 构建上下文必须是本项目根目录（含 pom.xml 的 "Animation Website" 文件夹）

# ---------- 阶段 1：编译打包 ----------
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build

# 先只拷 pom，改业务代码时不会重新下载依赖（缓存命中快很多）
COPY pom.xml .
RUN mvn -B -q -DskipTests dependency:go-offline

COPY src ./src
# 镜像内跳过单测：IntegrationTest 依赖本机 MySQL，应在宿主机 mvn test 里跑
RUN mvn -B -q clean package -DskipTests
# 产物名是 aaa-0.0.1-SNAPSHOT.jar，统一改成 app.jar 便于启动脚本引用
RUN cp target/*.jar /build/app.jar

# ---------- 阶段 2：运行 ----------
FROM eclipse-temurin:21-jre-jammy
ENV TZ=Asia/Shanghai \
    # 2C2G 小机器：堆按容器内存比例分配 + 串行 GC 更省内存
    JAVA_OPTS="-XX:MaxRAMPercentage=70 -XX:+UseSerialGC -Duser.timezone=Asia/Shanghai -Dfile.encoding=UTF-8"
WORKDIR /app
COPY --from=build /build/app.jar /app/app.jar

# 非 root 运行
RUN groupadd -r app && useradd -r -g app app && chown -R app:app /app
USER app

EXPOSE 8080
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
