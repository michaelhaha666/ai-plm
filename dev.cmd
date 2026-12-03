@echo off
REM [ENCODING] This file is GBK (CP936) *on purpose* -- do NOT re-save it as UTF-8.
REM ★ 为什么：cmd.exe 在中文 Windows 上按 ANSI 代码页解析 .cmd 文件，UTF-8 的中文注释
REM   会被**从中间截断**，后半段当成命令**真的执行**。2026-10-14 实测四种写法：
REM     UTF-8 无 BOM → 乱码 + 3 处"不是内部或外部命令"
REM     UTF-8 + chcp 65001 → 中文可读，但仍 2 处被截断
REM     UTF-8 带 BOM → BOM 变乱码前缀，连 @echo off 都失效（最糟）
REM     GBK → 0 处报错  ← 唯一可用
REM   GitHub 网页上本文显示为乱码，属预期。详见 docs/20 坑 44。
REM ============================================================
REM  PLM 本地开发脚本 —— 双击即用
REM  作用：固定 JDK 21（本机默认 JDK 26 跑不动 Boot 3.5.x），
REM        切到工程根目录，再调 Maven。
REM  注意：不修改系统 PATH / JAVA_HOME 环境变量，
REM        只在本窗口内生效，关掉窗口即恢复。
REM ============================================================
setlocal

REM ★ 不要把任何路径写死成"某个人机器上的目录" —— 同事的机器上不存在就只会看到
REM   "未找到 JDK 21"，而真正的原因在脚本里。
REM   JDK 查找顺序：JDK21_HOME → JAVA_HOME → PATH 上的 java（where java 反推 JDK 根）。
REM   候选必须同时有 bin\java.exe 与 bin\javac.exe（Maven 编译要 javac，JRE 不算）；
REM   三处都找不到 → 报错退出，绝不带着残缺环境往下跑。
set "_PLM_JDK="
set "_PLM_JDK_FROM="
if defined JDK21_HOME call :try_jdk "%JDK21_HOME%" "JDK21_HOME"
if not defined _PLM_JDK if defined JAVA_HOME call :try_jdk "%JAVA_HOME%" "JAVA_HOME"
if not defined _PLM_JDK for /f "delims=" %%J in ('where java 2^>nul') do if not defined _PLM_JDK call :try_jdk "%%~dpJ.." "PATH: %%J"

if not defined _PLM_JDK (
    echo [ERROR] 未找到 JDK 21：JDK21_HOME / JAVA_HOME / PATH 上的 java 都不可用。
    echo         请装好 JDK 21，再用：set JDK21_HOME=^<你的 JDK 21 目录^>
    pause
    exit /b 1
)
set "JAVA_HOME=%_PLM_JDK%"
echo [JDK] %JAVA_HOME%  （来源 %_PLM_JDK_FROM%）
REM 版本不是 21 只警告不拦：Boot 3.5.x 在更高版本上可能起不来（本机 JDK 26 实测不行）。
"%JAVA_HOME%\bin\java.exe" -version 2>&1 | findstr /r /c:"version .21[^0-9]" >nul || echo [WARN] %JAVA_HOME% 不是 JDK 21，可能起不来；建议 set JDK21_HOME=^<你的 JDK 21 目录^>

REM 端口默认 18082；18082 已被占（例如另一份后端在跑）时先 set PLM_PORT=xxxx 再起。
if not defined PLM_PORT set "PLM_PORT=18082"

cd /d "%~dp0"

REM ★ 把「Flyway 迁移目录」与「文件仓库根」显式指到本脚本所在目录（= 项目根）。
REM   这样项目被 clone 到任何盘、任何目录都能直接跑，不用改 application-dev.yml。
REM   对应 application-dev.yml 里的 ${PLM_SQL_DIR:本机绝对路径} —— 这里设了就优先，
REM   没设（例如直接从 IDE 启动）才退回本机默认值。
set "PLM_SQL_DIR=%~dp0sql"
set "PLM_VAULT_ROOT=%~dp0var\vault"
REM Flyway 的 filesystem: 位置用正斜杠更稳，统一转换一次。
set "PLM_SQL_DIR=%PLM_SQL_DIR:\=/%"
set "PLM_VAULT_ROOT=%PLM_VAULT_ROOT:\=/%"

if "%~1"=="" goto :run
if /i "%~1"=="build" goto :build
if /i "%~1"=="db"    goto :db
goto :run

:build
echo === 编译打包 ===
call mvn -B clean package -DskipTests
goto :end

:db
echo === 开发库状态 ===
docker start plm-mysql-public 2>nul
docker exec plm-mysql-public mysql -uroot -pplm123456 -e "SELECT VERSION() AS mysql_version; SHOW TABLES FROM ai_plm;" 2>nul
goto :end

:run
echo === 编译（plm-web + 它依赖的 plm-common / plm-core）===
echo.
REM ★★ 必须带 -am，不能只写 -pl plm-web。
REM   Maven 的 -pl 会把 reactor 缩到只剩被选中的模块：plm-core 不参与构建，
REM   于是只能去本地仓库找 com.aiplm:plm-core:1.0.0-SNAPSHOT。而本项目
REM   **从来不需要 mvn install**，本地仓库里根本没有这个构件 ——
REM   结果是一句与真因毫不相干的报错：
REM       Could not find artifact com.aiplm:plm-core:jar:1.0.0-SNAPSHOT
REM   -am（also make）把被依赖的模块一并纳入本次构建，不依赖本地仓库。
REM   2026-10-14 实测：干净 clone 上不带 -am 必失败，带 -am 必成功。
REM ★ 用 -pl :plm-web（按 artifactId 选），不用 -pl plm-web（按目录选）：
REM   目录写法在 8.3 短路径下（如 C:\Users\ADMINI~1\...）会报
REM       Could not find the selected project in the reactor: plm-web
REM   —— Maven 拿短路径的当前目录去比长路径的模块目录，对不上。
REM   2026-10-15 同一短路径目录实测：plm-web → exit 1，:plm-web → exit 0。
call mvn -B -pl :plm-web -am -DskipTests package
if errorlevel 1 (
    echo.
    echo [ERROR] 编译失败 —— 服务没有启动。原因在上面 Maven 的输出里。
    pause
    endlocal
    exit /b 1
)

echo.
echo === 启动 AI_PLM 服务（Flyway 会自动建表 / 升级）===
echo     JDK: %JAVA_HOME%  （来源 %_PLM_JDK_FROM%）
echo     迁移目录: %PLM_SQL_DIR%
echo     文件仓库: %PLM_VAULT_ROOT%
echo     数据库: 127.0.0.1:13316 / ai_plm
echo     访问: http://localhost:%PLM_PORT%/api/meta/ping
echo.
REM ★ 用 java -jar 而不是 mvn spring-boot:run：
REM   ① spring-boot:run 在多模块下会把目标也落到父 pom / 其它模块上，报
REM      "Unable to find a suitable main class"（哪怕加了 -am）；
REM   ② 本项目没引 spring-boot-devtools，run 也没有热重载，改用 jar 无损失；
REM   ③ 直接跑 jar 启动更快，Ctrl+C 关得更干净。
REM ★ --server.port 必须显式给（默认 18082，PLM_PORT 可改）：宿主环境注入了 SERVER__PORT，
REM   Spring 的宽松绑定会用它覆盖 application.yml 的 18082，
REM   导致去抢宿主的端口并报 "Port xxxxx was already in use"。
REM   命令行参数优先级最高，写在这里才压得住。
call "%JAVA_HOME%\bin\java" -jar "plm-web\target\ai-plm.jar" --server.port=%PLM_PORT%
goto :end

:end
endlocal
exit /b

REM ---- 子程序 ------------------------------------------------
REM :try_jdk <候选 JDK 根> <来源说明>  —— 合格就写入 _PLM_JDK / _PLM_JDK_FROM
:try_jdk
if not exist "%~1\bin\java.exe" goto :try_jdk_bad
if not exist "%~1\bin\javac.exe" goto :try_jdk_bad
for %%D in ("%~1") do set "_PLM_JDK=%%~fD"
set "_PLM_JDK_FROM=%~2"
goto :eof
:try_jdk_bad
echo [WARN] 跳过 %~2：%~1 不是完整 JDK（缺 bin\java.exe 或 bin\javac.exe）
goto :eof
