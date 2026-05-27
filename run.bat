@echo off
title Distributed Monitor - Launcher
color 0A

echo.
echo  ============================================================
echo     DISTRIBUTED MONITORING SYSTEM - LAUNCHER
echo  ============================================================
echo.

:: ---------------------------------------------------------------
::  Locate project root (same folder as this .bat file)
:: ---------------------------------------------------------------
set "PROJECT_DIR=%~dp0"
:: Remove trailing backslash
if "%PROJECT_DIR:~-1%"=="\" set "PROJECT_DIR=%PROJECT_DIR:~0,-1%"

:: ---------------------------------------------------------------
::  Check for Java
:: ---------------------------------------------------------------
where java >nul 2>&1
if %ERRORLEVEL% neq 0 (
    echo  [ERROR] Java is not installed or not in PATH.
    echo          Please install JDK 17+ and add it to your PATH.
    echo          Download: https://adoptium.net/
    pause
    exit /b 1
)
echo  [OK] Java found.

:: ---------------------------------------------------------------
::  Locate Maven (bundled or system)
:: ---------------------------------------------------------------
set "MVN_CMD="
if exist "%PROJECT_DIR%\apache-maven-3.9.6\bin\mvn.cmd" (
    set "MVN_CMD=%PROJECT_DIR%\apache-maven-3.9.6\bin\mvn.cmd"
    echo  [OK] Using bundled Maven 3.9.6
) else (
    where mvn >nul 2>&1
    if %ERRORLEVEL% neq 0 (
        echo  [ERROR] Maven is not installed and bundled Maven not found.
        echo          Please install Maven 3.8+ and add it to your PATH.
        pause
        exit /b 1
    )
    set "MVN_CMD=mvn"
    echo  [OK] Using system Maven.
)

:: ---------------------------------------------------------------
::  Build the project
:: ---------------------------------------------------------------
echo.
echo  [BUILD] Building project with Maven... (this may take a minute)
echo  ---------------------------------------------------------------
call "%MVN_CMD%" -f "%PROJECT_DIR%\pom.xml" clean package -q -DskipTests
if %ERRORLEVEL% neq 0 (
    echo.
    echo  [ERROR] Maven build failed! Check the output above for details.
    pause
    exit /b 1
)
echo.
echo  [OK] Build successful!

:: ---------------------------------------------------------------
::  Verify JARs exist
:: ---------------------------------------------------------------
if not exist "%PROJECT_DIR%\target\collector.jar" (
    echo  [ERROR] collector.jar not found in target folder.
    pause
    exit /b 1
)
if not exist "%PROJECT_DIR%\target\agent.jar" (
    echo  [ERROR] agent.jar not found in target folder.
    pause
    exit /b 1
)
echo  [OK] collector.jar found.
echo  [OK] agent.jar found.

:: ---------------------------------------------------------------
::  Launch all 3 components in separate windows
:: ---------------------------------------------------------------
echo.
echo  ============================================================
echo   Launching all components...
echo  ============================================================
echo.
echo  [1/3] Starting Collector (Server) on port 9090 ...
start "Distributed Monitor - COLLECTOR" cmd /k "cd /d "%PROJECT_DIR%" && title Distributed Monitor - COLLECTOR && color 0B && echo. && echo  === COLLECTOR (Server) === && echo. && java -jar target\collector.jar"

:: Give the collector a few seconds to start up before the agent connects
echo        Waiting 4 seconds for collector to initialise...
timeout /t 4 /nobreak >nul

echo  [2/3] Starting Agent (Client) ...
start "Distributed Monitor - AGENT" cmd /k "cd /d "%PROJECT_DIR%" && title Distributed Monitor - AGENT && color 0E && echo. && echo  === AGENT (Client) === && echo. && java -jar target\agent.jar"

:: Give the agent a moment to register
echo        Waiting 3 seconds for agent to register...
timeout /t 3 /nobreak >nul

echo  [3/3] Starting CLI Dashboard ...
start "Distributed Monitor - DASHBOARD" cmd /k "cd /d "%PROJECT_DIR%" && title Distributed Monitor - DASHBOARD && color 0D && echo. && echo  === CLI DASHBOARD === && echo. && java -cp target\collector.jar com.monitor.dashboard.CLIDashboard"

echo.
echo  ============================================================
echo   ALL COMPONENTS LAUNCHED SUCCESSFULLY!
echo  ============================================================
echo.
echo   Three new windows have been opened:
echo.
echo     [BLUE]   Collector  -  Central server, receives metrics
echo     [YELLOW] Agent      -  Collects CPU/RAM/Disk, sends to server
echo     [PURPLE] Dashboard  -  Live CLI view of all agents
echo.
echo   Press 'h' in the Dashboard to see history.
echo   Press Ctrl+C in each window to stop a component.
echo.
echo   You can close this launcher window now.
echo.
pause
