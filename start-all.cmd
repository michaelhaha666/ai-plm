@echo off
REM [ENCODING] This file is GBK (CP936) *on purpose* -- do NOT re-save it as UTF-8.
REM AI_PLM 一键启动：开发数据库 -> 后端 -> 前端 -> 登录页。
REM 后端和前端各有一个窗口，关闭对应窗口即可停止服务。
setlocal DisableDelayedExpansion
if not defined PLM_PORT set "PLM_PORT=18082"
set "PLM_API_TARGET=http://127.0.0.1:%PLM_PORT%"
if /i "%~1"=="__frontend" goto :frontend

cd /d "%~dp0"
title AI_PLM 一键启动
if not defined PLM_DB_PORT set "PLM_DB_PORT=13316"
if not defined PLM_DB_NAME set "PLM_DB_NAME=ai_plm"
if not defined PLM_DB_USER set "PLM_DB_USER=root"
if not defined PLM_DB_PASSWORD set "PLM_DB_PASSWORD=plm123456"
set "WEB=http://127.0.0.1:4210"
set "LOGIN=%WEB%/#/login?prompt=login"

where curl.exe >nul 2>nul
if errorlevel 1 (
    echo [X] 未找到 curl.exe，请确认 Windows 自带的 curl 可用。
    goto :fail
)

echo [1/5] 检查 Docker ...
where docker >nul 2>nul
if errorlevel 1 (
    echo [X] 未找到 docker，请先安装 Docker Desktop。
    goto :fail
)
docker info >nul 2>nul
if not errorlevel 1 goto :docker_ok
echo       正在启动 Docker Desktop ...
if exist "%ProgramFiles%\Docker\Docker\Docker Desktop.exe" start "" "%ProgramFiles%\Docker\Docker\Docker Desktop.exe"
set /a N=0
:wait_docker
ping -n 4 127.0.0.1 >nul
docker info >nul 2>nul
if not errorlevel 1 goto :docker_ok
set /a N+=1
if %N% lss 60 goto :wait_docker
echo [X] 等待 Docker 超时。请检查 Docker Desktop 状态。
goto :fail
:docker_ok
echo       Docker 已就绪。

echo [2/5] 启动开发数据库 plm-mysql-public ...
docker container inspect plm-mysql-public >nul 2>nul
if errorlevel 1 (
    docker compose -f "%~dp0docker-compose.yml" up -d mysql
) else (
    docker start plm-mysql-public >nul
)
if errorlevel 1 (
    echo [X] 无法启动开发数据库。请查看上方 Docker 报错。
    goto :fail
)
set "MYSQL_PWD=%PLM_DB_PASSWORD%"
set /a N=0
:wait_db
call :query_db >nul 2>nul
if not errorlevel 1 goto :wait_db_port
set /a N+=1
if %N% geq 60 (
    echo [X] 容器内的 MySQL 查询失败。请检查库名、账号或容器日志。
    call :query_db
    goto :fail
)
ping -n 3 127.0.0.1 >nul
goto :wait_db

:wait_db_port
set "MYSQL_PWD="
set /a N=0
:probe_db_port
REM 容器内 SQL 成功后，还要从 Windows 读取映射端口的 MySQL 握手包。
powershell.exe -NoProfile -NonInteractive -Command "$client = New-Object Net.Sockets.TcpClient; try { if (-not $client.ConnectAsync('127.0.0.1', [int]$env:PLM_DB_PORT).Wait(1000)) { exit 1 }; $stream = $client.GetStream(); $stream.ReadTimeout = 1000; $header = (New-Object IO.BinaryReader($stream)).ReadBytes(5); if ($header.Length -ne 5 -or $header[3] -ne 0 -or $header[4] -ne 10) { exit 1 }; exit 0 } catch { exit 1 } finally { $client.Dispose() }"
if not errorlevel 1 goto :db_ok
set /a N+=1
if %N% geq 10 (
    echo [X] 容器内 MySQL 已就绪，但 Windows 无法从 127.0.0.1:%PLM_DB_PORT% 收到 MySQL 握手。
    echo     请检查 Docker Desktop 到 Windows 的端口转发，以及 PLM_DB_PORT 是否与下方映射一致。
    docker port plm-mysql-public 3306/tcp
    goto :fail
)
ping -n 3 127.0.0.1 >nul
goto :probe_db_port
:db_ok
echo       容器内查询成功，Windows 已收到 MySQL 握手。

echo [3/5] 检查后端 %PLM_API_TARGET% ...
call :probe_backend
if not errorlevel 1 (
    echo       后端已就绪，复用现有服务。
    goto :start_fe
)
start "AI_PLM 后端" "%ComSpec%" /d /k call "%~dp0dev.cmd" || goto :fail

:start_fe
echo [4/5] 检查前端 %WEB% ...
call :probe_frontend
if not errorlevel 1 (
    echo       前端已运行，复用现有服务。
    goto :wait_all
)
where npm.cmd >nul 2>nul
if errorlevel 1 (
    echo [X] 未找到 npm.cmd，请先安装 Node.js。
    goto :fail
)
start "AI_PLM 前端" "%ComSpec%" /d /k call "%~f0" __frontend || goto :fail

:wait_all
echo [5/5] 等待后端、登录页和 API 代理就绪 ...
set /a N=0
:wait_be
call :probe_backend
if not errorlevel 1 goto :be_ok
set /a N+=1
if %N% geq 200 (
    echo [X] 等待后端超时。请查看 AI_PLM 后端窗口。
    goto :fail
)
ping -n 4 127.0.0.1 >nul
goto :wait_be

:be_ok
set /a N=0
:wait_web
call :probe_frontend
if not errorlevel 1 goto :check_proxy
set /a N+=1
if %N% geq 100 (
    echo [X] 等待前端超时。请查看 AI_PLM 前端窗口。
    goto :fail
)
ping -n 4 127.0.0.1 >nul
goto :wait_web

:check_proxy
call :probe_app "%WEB%/api/meta/ping"
if errorlevel 1 (
    echo [X] 前端已响应，但 API 代理未连通。请检查前端窗口及其 PLM_API_TARGET。
    goto :fail
)
start "" "%LOGIN%" || (
    echo [X] 无法启动默认浏览器。登录地址为 %LOGIN%
    goto :fail
)
echo [OK] 已请求默认浏览器打开 %LOGIN%
exit /b 0

:query_db
docker exec --env MYSQL_PWD plm-mysql-public mysql --protocol=TCP --host=127.0.0.1 --user="%PLM_DB_USER%" --database="%PLM_DB_NAME%" --connect-timeout=3 -Nse "SELECT 1"
exit /b

:probe_backend
call :probe_app "%PLM_API_TARGET%/api/meta/ping"
if errorlevel 1 exit /b 1
curl.exe --noproxy "*" -fsS -m 3 "%PLM_API_TARGET%/actuator/health" >nul 2>nul
exit /b

:probe_app
curl.exe --noproxy "*" -fsS -m 3 "%~1" 2>nul | findstr.exe /l /c:"AI_PLM" >nul
exit /b

:probe_frontend
curl.exe --noproxy "*" -fsS -m 5 "%WEB%/src/views/LoginView.vue" 2>nul | findstr.exe /l /c:"plm-login-wrap" >nul
exit /b

:frontend
cd /d "%~dp0plm-ui"
title AI_PLM 前端
if not exist "node_modules\.bin\vite.cmd" (
    echo 首次运行，安装前端依赖 ...
    call npm.cmd ci
    if errorlevel 1 (
        echo [X] npm ci 失败，请查看上方报错。
        exit /b 1
    )
)
call npm.cmd run dev -- --port 4210 --strictPort
exit /b

:fail
pause
exit /b 1
