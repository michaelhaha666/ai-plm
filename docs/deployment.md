# 部署

> 三种形态：**本机开发**（只起数据库）、**单机生产**（一个 Nginx 对外）、**叠可选能力**（TLS / 对象存储 / 监控 / 备份）。
> 本文标注了每项的实测状态。标「未实测」的，说明我在当前环境无法验证（例如 Docker daemon 未启动），
> 需要你在目标机器上跑一遍再信。

## 一、形态一：本机开发（最常用）

仓库根的 `docker-compose.yml` **只起一个 MySQL**，应用本身用 `java -jar` 或 IDE 启动 ——
开发期要的是热重载和断点，不是镜像。

```bash
docker compose up -d          # 起数据库
docker compose ps             # 等 healthcheck 变 healthy
docker compose logs -f mysql  # 看日志
```

| 项 | 值 |
|---|---|
| 项目名 | `ai-plm-public-dev`（写死，避免与生产栈同名） |
| 容器名 | `plm-mysql-public` |
| 对外端口 | `127.0.0.1:13316`（宿主 3306 通常已被本机 MySQL 占用） |
| 卷名 | `plm_public_mysql_data` |
| 库 / 账号 | `ai_plm` / `root` / `plm123456` |

然后后端：

```bash
mvn -q -pl plm-web -am package -DskipTests
PLM_DB_PORT=13316 PLM_SQL_DIR="$PWD/sql" PLM_VAULT_ROOT="$PWD/var/vault" \
  java -jar plm-web/target/ai-plm.jar --server.port=18082
```

前端：

```bash
cd plm-ui && npm ci && npm run dev     # http://127.0.0.1:4210
```

> **`PLM_SQL_DIR` 不能省**。配置里 `fail-on-missing-locations: true`，
> 目录不存在时应用**直接拒绝启动**，而不是跳过迁移 —— 这是刻意的：
> 静默跳过迁移会得到一个"能启动但表不全"的库，比启动失败难查得多。

## 二、形态二：单机生产

`docker-compose.prod.yml` 起三个服务，**只有 Nginx 对外**，MySQL 与 Spring Boot 都在内部网络。

```
浏览器 → web(Nginx:80/443) → app(Spring Boot:8080) → mysql(3306)
```

```bash
cp .env.production.example .env.production
# 逐项替换：MYSQL_PASSWORD / MYSQL_ROOT_PASSWORD / PLM_SECURITY_JWT_SECRET 必须换成随机值
#   生成随机值：openssl rand -base64 48

docker compose -f docker-compose.prod.yml --env-file .env.production up -d --build
```

| 服务 | 说明 |
|---|---|
| `mysql` | 数据卷 `ai_plm_mysql_data`；healthcheck 走 TCP（localhost 会命中初始化临时实例的 Unix Socket，造成假健康） |
| `app` | 由根 `Dockerfile` 多阶段构建；容器内 `PLM_SQL_DIR=/opt/aiplm/sql`，`sql/` 与 jar 同镜像发布 |
| `web` | 由 `plm-ui/Dockerfile` 构建；对外端口取 `${PLM_HTTP_PORT:-8080}` |

> **首次启动要等**：空库需执行全部 Flyway 迁移，`app` 的 healthcheck 给了 300 秒宽限期。
> 宽限期内探测失败不计入重试次数，但不代表不用等。

**数据卷三只，缺一不可重建**：

| 卷 | 内容 | 丢了会怎样 |
|---|---|---|
| `ai_plm_mysql_data` | 全部业务数据 | 数据全丢 |
| `ai_plm_vault_data` | 文件本体（按内容哈希分目录） | 文档元数据在、文件打不开 |
| `ai_plm_exchange_data` | ERP 文件交换的中间文件 | 「这一批数据莫名少了几条」 |

> `app` 容器以非 root 用户 `plm`（uid 10001）运行，`/data/vault` 与 `/data/exchange` 都在镜像里预建并授权。
> 若你把卷挂到宿主机目录，必须先 `chown 10001:10001`，否则报 `AccessDeniedException`。

## 三、形态三：叠可选能力

按需叠加，不叠加就不生效：

```bash
docker compose -f docker-compose.prod.yml -f docker-compose.tls.yml   --env-file .env.production up -d
docker compose -f docker-compose.prod.yml -f docker-compose.s3.yml    --env-file .env.production up -d
docker compose -f docker-compose.prod.yml -f docker-compose.minio.yml --env-file .env.production up -d
docker compose -f docker-compose.prod.yml -f docker-compose.observability.yml --env-file .env.production up -d
docker compose -f docker-compose.prod.yml -f docker-compose.backup.yml --env-file .env.production up -d
```

| 叠加文件 | 作用 | 需要额外准备的 |
|---|---|---|
| `docker-compose.tls.yml` | 443 对外，80 只做跳转 | 证书放到 `deploy/certs/`；`deploy/acme/` 给自动签发用 |
| `docker-compose.s3.yml` | 文件存对象存储，多实例共享 | `PLM_S3_ENDPOINT / ACCESS_KEY / SECRET_KEY / BUCKET / REGION` |
| `docker-compose.minio.yml` | 自建 MinIO 作为对象存储 | `PLM_MINIO_IMAGE`（离线环境请换私有仓库镜像） |
| `docker-compose.observability.yml` | Prometheus + Grafana + Alertmanager | `PLM_GRAFANA_PASSWORD`；告警模板 `deploy/alertmanager/alertmanager.yml.tmpl` |
| `docker-compose.backup.yml` | 定时备份容器 | 备份脚本 `tools/backup-job.sh`，保留策略见其 `--dry-run` |

多实例还要设 `PLM_CLUSTER_INSTANCE_ID`，**每个实例必须不同** —— 重复会让租约锁把两个实例
当成同一个持有者，表现为定时任务只在一个实例上跑、或两个实例互相抢锁。

## 四、环境变量

| 变量 | 必填 | 说明 |
|---|---|---|
| `PLM_DB_HOST` / `PLM_DB_PORT` / `PLM_DB_NAME` | 是 | 数据库连接 |
| `PLM_DB_USER` / `PLM_DB_PASSWORD` | 是 | 数据库凭据 |
| `PLM_SQL_DIR` | 是 | Flyway 迁移目录。指错 = 拒绝启动 |
| `PLM_VAULT_ROOT` | 是 | 文件仓库根目录 |
| `PLM_SECURITY_JWT_SECRET` | 生产必填 | JWT 签名密钥，至少 32 字节 |
| `PLM_SECRET_KEY` | 否 | 密钥落库主密钥（AES-256-GCM）。**格式必须对**：32 字节 Base64 或 64 位十六进制。格式不对的后果是启动时打一条 WARN、界面里"加密存库"那一档不可用（不会退化成明文） |
| `PLM_STORAGE_TYPE` | 否 | `local`（默认）/ `s3` |
| `PLM_S3_*` | 用 s3 时 | endpoint / 凭据 / 桶 / 区域 |
| `PLM_CLUSTER_INSTANCE_ID` | 多实例时 | 每实例唯一 |
| `PLM_JOB_CONVERSION_ENABLED` | 否 | 关掉异步转换（`false`），排查转换问题时用 |
| `PLM_METRICS_ENABLED` | 否 | 是否暴露 `/actuator/prometheus` |
| `PLM_SIGN_SECRET` | 签字相关时 | 电子签名摘要密钥 |

`PLM_SECRET_KEY` 的生成方式（两种格式二选一）：

```bash
openssl rand -base64 32      # 44 字符，以 = 结尾的 Base64
openssl rand -hex 32         # 64 位十六进制
```

## 五、备份与恢复

```bash
bash tools/backup-job.sh --dry-run   # 只演练保留策略，不备份不删除
bash tools/backup-job.sh             # 备份一次（需 mysqldump 客户端）
cat tools/backup-cron.sh             # 放进 crontab 的定时壳
```

备份的**不只是数据库**：`PLM_VAULT_ROOT` 下的文件本体必须一起备 ——
只备库会得到一个"文档记录都在、点开 404"的系统。

恢复顺序：先停 `app`（避免迁移与写入竞争）→ 恢复库 → 恢复 vault 目录 → 起 `app`。

## 六、健康检查与排障

| 查什么 | 怎么查 |
|---|---|
| 应用活着 | `curl http://127.0.0.1:18082/actuator/health` → `{"status":"UP"}` |
| 迁移是否成功 | 查 `flyway_schema_history`，`success=1` 且 `installed_rank` 连续 |
| 表是否建全 | 空库首次启动应为 **121 张业务表**（另有 `flyway_schema_history`） |
| 容器日志 | `docker compose -f docker-compose.prod.yml logs -f app` |
| 端口是否被占 | Windows 上看 `jcmd -l` 找 Java 进程，不要只依赖 `netstat -ano`（会漏报） |

**最常见的两类启动失败**：

1. `Migration checksum mismatch` —— 有人改了**已应用**的迁移文件。已应用的迁移一个字符都不能动，
   要改数据就新增一个迁移（见 [development](development.md) §2）。
2. `Unable to resolve location` / 目录不存在 —— `PLM_SQL_DIR` 没指对，或容器里没把 `sql/` 打进去。

## 未实测声明

| 项 | 状态 | 原因 |
|---|---|---|
| `docker compose up -d`（真实起容器） | **未实测** | 当前环境 Docker daemon 未启动 |
| `docker compose -f docker-compose.prod.yml config` | 语法合法 | `config --quiet` 退出码 0 |
| `docker-compose.tls/s3/minio/observability/backup` 的**运行时**行为 | **未实测** | 需要证书 / 对象存储 / 监控栈，当前环境不具备 |
| 空库 → 121 张表、演示账号登录、建物料/建 BOM/建 ECR/建文档 | **已实测通过** | 用本机 MySQL 8.0 起独立实例，完整走通，细节见 [quickstart](quickstart.md) |
