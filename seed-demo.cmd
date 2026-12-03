@echo off
REM [ENCODING] This file is GBK (CP936) *on purpose* -- do NOT re-save it as UTF-8.
REM   cmd.exe 在中文 Windows 上按 ANSI 代码页解析 .cmd，UTF-8 的中文注释会被从中间
REM   截断、后半段被当成命令真的执行。实测：GBK 0 处报错，UTF-8 有 3 处。
REM   GitHub 上本文显示乱码属预期，详见 docs/20 坑 44。
REM ============================================================================
REM  AI_PLM 演示数据一键注入
REM ----------------------------------------------------------------------------
REM  把 13 个零件 / 5 棵 BOM 结构写进开发库，让刚 clone 下来的环境
REM  立刻有数据可看可改，而不是满屏空白列表。
REM
REM  可重复执行：先删后插，跑第二遍结果一致。
REM
REM  前置：开发库容器已启动（先跑 dev.cmd，或 docker compose up -d）
REM  口令不是本地默认值时，先 set PLM_DB_PASS=你的口令 再跑本脚本。
REM ============================================================================
setlocal

set CONTAINER=plm-mysql-public
set DB=ai_plm
set DBUSER=root
if "%PLM_DB_PASS%"=="" set PLM_DB_PASS=plm123456
set SQLFILE=%~dp0tools\demo\demo_seed.sql

where docker >nul 2>nul
if errorlevel 1 (
    echo [X] 没找到 docker 命令，请先安装并启动 Docker Desktop
    exit /b 1
)

docker inspect -f "{{.State.Running}}" %CONTAINER% >nul 2>nul
if errorlevel 1 (
    echo [X] 容器 %CONTAINER% 不存在。先在仓库根跑 dev.cmd，或 docker compose up -d
    exit /b 1
)

echo [1/2] 注入演示数据到 %DB% ...
docker exec -i %CONTAINER% mysql -u%DBUSER% -p%PLM_DB_PASS% --default-character-set=utf8mb4 %DB% < "%SQLFILE%"
if errorlevel 1 (
    echo [X] 注入失败，见上面的报错
    exit /b 1
)

echo.
echo [2/2] 完成。接下来：
echo     · 登录用 admin / Abcd@1234
echo     · 零件列表有 DEMO- 开头的 13 个件
echo     · BOM 结构页有 5 棵结构，打开 DEMO-1000 减速机总成能展开 3 层
echo     · 想体验闭包反查 where-used：在 BOM 页把 DEMO-1000 发布一次
echo.
endlocal
