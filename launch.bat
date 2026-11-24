@echo off
cd /d "%~dp0"
echo Iniciando CloudStream Desktop Nativo (Windows x64 + libmpv)...
call gradlew.bat :desktop-app:run --console=plain
if %ERRORLEVEL% neq 0 (
    echo.
    echo Error al iniciar CloudStream Desktop (codigo %ERRORLEVEL%).
    pause
)
