# 构建阶段：以根 pom 为入口，保证 plm-common / plm-core / plm-web 的版本始终一致。
FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /workspace

COPY pom.xml ./
COPY plm-common/ plm-common/
COPY plm-core/ plm-core/
COPY plm-web/ plm-web/
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -Dmaven.wagon.http.retryHandler.count=5 -pl :plm-web -am -DskipTests package

# 运行阶段：sql 与 jar 同镜像发布，避免容器内 Flyway 指到宿主机路径。
#
# ★ 刻意不执行 apt-get install：本基底镜像已自带 curl / wget / bash
#   （编排里 app 的 healthcheck 用到 curl）。曾经在这里多装一层 curl，代价是
#   每次构建都要 apt-get update —— 既慢，又让**离线客户环境直接构建失败**
#   （私有化部署常见，而失败信息是杂乱的 apt 报错，看不出是网络问题）。
#   镜像里多一个包，就要为它多承担一次外部依赖。
FROM eclipse-temurin:21-jre-jammy

WORKDIR /opt/aiplm
COPY --from=build /workspace/plm-web/target/ai-plm.jar /opt/aiplm/ai-plm.jar
COPY sql/ /opt/aiplm/sql/

# ★ /data/exchange 必须与 /data/vault 一起建：ERP 集成的 FILE 交换模式在
#   plm.integration.exchange-root 未配置时，会取「vault 根目录的兄弟目录」
#   （IntegrationServiceImpl#exchangeDir），即 /data/vault 的父目录 + exchange。
#   只建 /data/vault 的话，/data 归 root 所有，plm 无法在其中新建子目录，
#   表现是集成任务每轮刷一条 AccessDeniedException（见 docs/20 坑 149）。
RUN useradd --system --uid 10001 --create-home plm \
    && mkdir -p /data/vault /data/exchange \
    && chown -R plm:plm /opt/aiplm /data/vault /data/exchange

USER plm
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/opt/aiplm/ai-plm.jar"]
