# 部署到阿里云（公网 Demo / 单机生产）

> 目标：把这套系统挂到一台阿里云服务器上，得到一个可以发给别人点的链接。
> 本文只讲**单机 + Docker Compose**这一条路，和 `docs/deployment.md` 的「形态二」是同一套编排，
> 差别只在云上的前置动作（安全组、备案、镜像加速）和 Demo 场景的加固。

## 一、先明确两件事

**1. 备案。** 用中国大陆节点（杭州 / 北京 / 深圳等）并绑定域名对外提供网站服务，需要完成 ICP 备案，
未备案的域名指向大陆节点会被拦截。备案在阿里云控制台免费提交，周期通常 1–20 个工作日。
免备案的两个选择：中国香港 / 新加坡节点（延迟高一些），或先用 `IP:端口` 自己验证
（正式对外的站点仍建议走备案 + 域名，否则 HTTPS 证书和后续接入都会受限）。

**2. 内存。** 这台机器要同时扛 MySQL、Spring Boot、Nginx **以及镜像构建**。
Maven 与 Node 的构建阶段各要 1G 以上，2G 内存机器在 `--build` 阶段会被 OOM Killer 杀掉，
表现为构建「无声退出」或 `exit code 137`。

| 场景 | 配置 | 说明 |
|---|---|---|
| 服务器上直接构建 | 2 核 4G 起 | 最省事，`up -d --build` 一条命令 |
| 只跑不构建 | 2 核 2G 可跑 | 镜像在本地/CI 构建好推到达 ACR，服务器只 `pull` |
| 演示 Demo | 2 核 4G + 5M 带宽 | 够 20 人以内同时点 |

## 二、控制台侧（三步，都是点选）

1. **安全组**：只放行 `22`（来源填你自己的出口 IP，不要 `0.0.0.0/0`）、`80`、`443`。
   **不要**放行 `3306`、`8080`、`18082` —— 这三个是容器内部端口，编排里本来就没有对外映射。
2. **系统镜像**：Ubuntu 22.04 / 24.04 LTS。本文命令按 Ubuntu 写。
3. **（可选）容器镜像服务 ACR 个人版**：免费，作用是给 Docker 配加速地址，
   否则在国内节点 `docker pull` 官方镜像经常超时。

## 三、装 Docker

```bash
curl -fsSL https://get.docker.com | sudo sh
sudo systemctl enable --now docker
docker compose version    # 需要 v2.x，输出形如 Docker Compose version v2.29.x
```

`get.docker.com` 在国内偶发慢，失败就换成阿里云镜像站安装 docker-ce（控制台「镜像加速器」页有
对应系统的完整命令，直接复制即可）。

配加速器（把 `<你的加速地址>` 换成 ACR 给的那个，形如 `https://xxxx.mirror.aliyuncs.com`）：

```bash
sudo mkdir -p /etc/docker
sudo tee /etc/docker/daemon.json >/dev/null <<'EOF'
{ "registry-mirrors": ["<你的加速地址>"] }
EOF
sudo systemctl restart docker
```

校验：`docker info | grep -A2 "Registry Mirrors"` 能看到刚配的地址。

## 四、把代码放上去

有仓库就用 git；没有就本地打包上传（`tar.gz` 比 `scp -r` 快得多，也不会丢隐藏文件）：

```bash
# 本地
tar --exclude=node_modules --exclude=target --exclude=.git \
    -czf ai-plm.tar.gz -C /path/to AI_PLM-public
# 上传
scp ai-plm.tar.gz root@<公网IP>:/opt/
# 服务器
cd /opt && tar -xzf ai-plm.tar.gz && cd AI_PLM-public
```

## 五、写生产配置

```bash
cp .env.production.example .env.production
```

**必须换掉的三项**（其余留空即可，留空的变量走代码默认值）：

| 变量 | 怎么生成 |
|---|---|
| `MYSQL_PASSWORD` | `openssl rand -base64 24` |
| `MYSQL_ROOT_PASSWORD` | 再跑一次，不要和上面相同 |
| `PLM_SECURITY_JWT_SECRET` | `openssl rand -base64 48` |

可选：

- `PLM_HTTP_PORT=80` —— 直接占 80 口对外（只想先用 IP 访问时这样做最省事）；不填默认 8080。
- `PLM_SECRET_KEY` —— 只有「模型密钥加密存库」这一档需要，`openssl rand -base64 32`。
  **换掉它，库里已存的密钥就解不开了**，所以要进密码本长期保存。

`.env.production` 已被 `.gitignore` 排除，不要提交，也不要贴进 Issue。

## 六、起服务

> 这一步要拉 `maven`、`eclipse-temurin`、`node`、`nginx` 四个基础镜像（`mysql:8.0` 也是）。
> 国内节点不配加速器，大概率卡在 `auth.docker.io` 认证超时或 502 —— 先在 §三 配好 ACR 加速器再执行。

```bash
docker compose -f docker-compose.prod.yml --env-file .env.production up -d --build
docker compose -f docker-compose.prod.yml ps        # 三个服务都要 healthy
```

**首次启动要等。** 空库要跑完全部 Flyway 迁移，`app` 的 healthcheck 给了 300 秒宽限期；
`web` 依赖 `app` 健康后才起。`app` 长时间停在 `starting` 是正常的，看它到底在干什么：

```bash
docker compose -f docker-compose.prod.yml logs -f app | grep -i flyway
```

看到 `Successfully applied ... migrations` 后等十几秒，`ps` 就会转 `healthy`。

后端健康从容器网络里探（`/actuator` 是刻意不对公网开的，走公网会拿到 404，这是设计）：

```bash
docker compose -f docker-compose.prod.yml exec app curl -s http://127.0.0.1:8080/actuator/health
```

## 七、验证

```bash
curl -s -o /dev/null -w '%{http_code}\n' http://<公网IP>/          # 200，返回前端首页
curl -s -X POST http://<公网IP>/api/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"viewer","password":"Abcd@1234"}'
```

> 本项目的接口**HTTP 状态码恒为 200**，成功与否看响应体的 `code` 字段：
> `0` 成功，`70001` 未登录，`70012` 缺权限位，`70002` 口令错误。
> 所以上面这条要**看 body**，不能只看状态码。

演示账号（基线数据自带，三者口令都是 `Abcd@1234`）：

| 账号 | 角色 | 权限 |
|---|---|---|
| `admin` | 系统管理员 | 全部（`perm_bits=255`） |
| `engineer` | 演示工程师 | 读 + 改 + 检出 + 建版本 + 新建 |
| `viewer` | 演示阅览员 | **只读**（`perm_bits=1`） |

## 八、Demo 场景必须做的四件事

公开一个能写库的 PLM 演示站，等于把数据库交给互联网。下面四条不做，就不要挂公网。

1. **对外只发 `viewer` 账号。** 它的 ACL 只有 `READ`，写操作会被 `70012` 挡掉。
   `admin` 口令改掉，或干脆停用：`UPDATE sys_user SET status=0 WHERE username='admin';`
2. **删掉或禁用 AI 外呼的密钥。** 演示站的 AI 能力如果用你自己的模型 key，会被当成免费 API 刷。
   在「模型配置」里清空密钥，或把 AI 相关开关关掉 —— AI 入口关掉后前端按钮会消失，不是报错。
3. **每天重置数据。** 演示数据被点乱了，来的人看到的是垃圾：
   ```bash
   # 备份一份干净基线，然后每日恢复（时间自己定，凌晨执行）
   docker compose -f docker-compose.prod.yml exec -T mysql \
     sh -c 'exec mysqldump -uroot -p"$MYSQL_ROOT_PASSWORD" --databases ai_plm' > /opt/baseline.sql
   ```
   再写一条 crontab `docker compose exec -T mysql sh -c 'exec mysql -uroot -p"$MYSQL_ROOT_PASSWORD" ai_plm' < /opt/baseline.sql` 即可。
   注意 `docker-compose.backup.yml` 做的是「备份」，不是「重置」，两件事别混。
4. **上传体积上限。** Nginx 已设 `client_max_body_size 600m`，演示站建议收到 10m 以下，避免被当网盘。

## 九、绑域名 + HTTPS

1. 域名解析到服务器公网 IP（A 记录）。
2. 备案通过后，叠 TLS 编排（自签不适用于公网，证书用阿里云免费 DV 或 Let's Encrypt）：
   ```bash
   docker compose -f docker-compose.prod.yml -f docker-compose.tls.yml \
     --env-file .env.production up -d
   ```
   TLS 编排要与 prod 编排**叠加**使用，单独跑 `-f docker-compose.tls.yml` 会缺服务定义。

## 十、常见故障

| 现象 | 原因 | 处理 |
|---|---|---|
| 构建 `exit code 137` | 内存不足 | 换 4G，或本地构建推 ACR |
| `app` 一直 `starting` 超 5 分钟 | 迁移卡住 / 数据库不可达 | `logs app \| grep -iE "flyway\|Communications link"` |
| 公网 502 | `web` 起来了但 `app` 没健康 | `ps` 看 `app` 状态；不要绕开 healthcheck 直接改 `depends_on` |
| 公网访问 404 但容器内正常 | 安全组未放行 / 端口不是 `PLM_HTTP_PORT` | 查安全组与 `.env.production` |
| `/actuator/health` 公网 404 | **正常**，刻意挡掉 | 走 `exec app curl` |
| 迁移报 `Validate failed: checksum mismatch` | 改过 `sql/` 下已发布的迁移文件 | 还原文件，改数据要新增迁移 |

## 十一、实测状态

| 项 | 状态 |
|---|---|
| `docker-compose.prod.yml` 语法与依赖关系 | 已实测：`docker compose config` 通过 |
| 本机构建 jar（`mvn package`）与前端 `dist`（`npm run build`） | 已实测：`plm-web/target/ai-plm.jar`（76 MB）、`plm-ui/dist/` 均生成，与 Dockerfile 里跑的是同一条命令 |
| 镜像构建 + 三服务起栈 | **未实测**：本机到 Docker Hub 拉基础镜像被网络阻断（`auth.docker.io` 502、daocloud 镜像源同样 502），构建未进入编译阶段即失败。云上配好 ACR 加速器后按 §六 执行即可 |
| 空库 Flyway 迁移到 96 表 | 已实测（17.4 s，本机 SSD） |
| 公网入口 / 备案 / 安全组 / ACR 加速 | **未实测**（需阿里云账号，本机无法覆盖） |
| `docker-compose.tls.yml` 叠加 | **未实测**（需真实域名与证书） |

第 1、2、4 项可以直接抄；第 3 项命令来自编排文件本身且已通过 config 校验，卡点只在拉镜像；
第 5、6 项以阿里云控制台实际界面为准。

## 十二、方案 B：不装 Docker，直接跑 jar

Docker 拉不动（内网、无加速器、公司网络限制）时的退路。产物与 §六 完全一致，只是不用容器。

```bash
# 1. 数据库：本机装 MySQL 8，建库建号
sudo apt install -y mysql-server           # Ubuntu 22.04 自带 8.0
sudo mysql -e "CREATE DATABASE ai_plm DEFAULT CHARSET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
               CREATE USER 'ai_plm'@'localhost' IDENTIFIED BY '<强口令>';
               GRANT ALL ON ai_plm.* TO 'ai_plm'@'localhost';"

# 2. 后端（JDK 21 必须有；Ubuntu 24.04 可直接 apt install openjdk-21-jdk）
#    prod profile 里这几个变量没有默认值，缺一个就启动失败：
#    MYSQL_DATABASE / MYSQL_USER / MYSQL_PASSWORD / PLM_SQL_DIR / PLM_VAULT_ROOT / PLM_SECURITY_JWT_SECRET
MYSQL_DATABASE=ai_plm MYSQL_USER=ai_plm MYSQL_PASSWORD='<强口令>' \
PLM_DB_HOST=127.0.0.1 PLM_DB_PORT=3306 \
PLM_SQL_DIR=/opt/aiplm/sql PLM_VAULT_ROOT=/opt/aiplm/vault \
PLM_SECURITY_JWT_SECRET='<openssl rand -base64 48>' \
  java -jar ai-plm.jar --spring.profiles.active=prod --server.port=8080

# 3. 前端：把 dist 交给 Nginx，/api 反代到 8080
sudo cp -r plm-ui/dist/* /var/www/aiplm/
# nginx 配置照抄 plm-ui/deploy/nginx.conf，把 proxy_pass http://app:8080 改成 http://127.0.0.1:8080
```

`--spring.profiles.active=prod` **不能省**：默认 profile 是 `dev`，`dev-header-auth: true`，
带一个 `X-User-Id` 头就能免登录读数据。

方案 B 的代价是没有容器隔离，Flyway 迁移、jar、静态文件都要自己管路径；好处是 2G 内存也能跑。

