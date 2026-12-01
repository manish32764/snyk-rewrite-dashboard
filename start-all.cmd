@echo off
rem Start PostgreSQL, the backend (8080) and the frontend (5173) - each only if it is not already running.
setlocal
set "ROOT=%~dp0"
set "AGENT=C:\1____MY_DATA\Claude_Agent"
set "MVN=%AGENT%\tools\apache-maven-3.9.16\bin\mvn.cmd"
set "JAR=%ROOT%backend\target\snyk-rewrite-dashboard-1.0.0-SNAPSHOT.jar"
rem JDK 21 from Claude_Agent\tools (unpacked one folder deeper, e.g. jdk21\jdk-21.0.13.1+2); else the java on PATH
for /d %%d in ("%AGENT%\tools\jdk21\jdk-21*") do if exist "%%d\bin\java.exe" set "JAVA_HOME=%%d"
if defined JAVA_HOME set "PATH=%JAVA_HOME%\bin;%PATH%"

rem ---- 1. Database (port 5432) ----
call :listening 5432
if errorlevel 1 (
  echo [db]       starting PostgreSQL...
  call "%AGENT%\database\start-database.cmd"
  if errorlevel 1 exit /b 1
  echo [db]       started.
) else echo [db]       already running on 5432.

rem ---- 2. Backend (port 8080) ----
call :listening 8080
if errorlevel 1 (
  if not exist "%JAR%" (
    echo [backend]  jar not found, building with Maven...
    pushd "%ROOT%backend" & call "%MVN%" -q -DskipTests package & popd
    if not exist "%JAR%" (echo [backend]  build failed. & exit /b 1)
  )
  echo [backend]  starting on 8080 ^(log: backend\backend.log^)...
  start "Snyk Dashboard - backend" /min cmd /c "cd /d "%ROOT%backend" && java -jar "%JAR%" > backend.log 2> backend-error.log"
) else echo [backend]  already running on 8080.

rem ---- 3. Frontend (port 5173) ----
call :listening 5173
if errorlevel 1 (
  if not exist "%ROOT%frontend\node_modules" (
    echo [frontend] installing npm packages...
    pushd "%ROOT%frontend" & call npm install & popd
  )
  echo [frontend] starting on 5173...
  start "Snyk Dashboard - frontend" /min cmd /c "cd /d "%ROOT%frontend" && npm run dev"
) else echo [frontend] already running on 5173.

rem ---- wait for the backend, then open the browser ----
echo Waiting for the backend...
for /l %%i in (1,1,90) do (
  call :listening 8080 && goto ready
  ping -n 3 127.0.0.1 >nul
)
echo Backend did not open port 8080 yet - check backend\backend.log
goto end
:ready
echo.
echo All up:  UI http://localhost:5173   API http://localhost:8080/swagger-ui.html   DB localhost:5432
start "" http://localhost:5173
:end
endlocal
exit /b 0

rem errorlevel 0 when something is LISTENING on port %1
:listening
netstat -ano | findstr /r /c:":%1 .*LISTENING" >nul
exit /b %errorlevel%
