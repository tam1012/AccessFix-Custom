@echo off
rem Build AccessFix for Android -> dist\AccessFix-Android.apk
rem If toolchain\ (JDK + Android SDK + Gradle) sits next to this file it is used as-is.
rem Otherwise you need JAVA_HOME (JDK 17+), an Android SDK (ANDROID_HOME) and Gradle 9.6+ on PATH.
setlocal
set "ROOT=%~dp0"
set "ROOT=%ROOT:~0,-1%"

if exist "%ROOT%\toolchain\jdk\bin\java.exe" (
    set "JAVA_HOME=%ROOT%\toolchain\jdk"
    set "ANDROID_HOME=%ROOT%\toolchain\android-sdk"
    set "ANDROID_SDK_ROOT=%ANDROID_HOME%"
    set "ANDROID_USER_HOME=%ROOT%\android-user-home"
    set "GRADLE_USER_HOME=%ROOT%\gradle-home"
    set "PATH=%JAVA_HOME%\bin;%PATH%"
)
cd /d "%ROOT%"
if not exist "dist" mkdir "dist"

if exist "%ROOT%\toolchain\gradle-9.6.0\bin\gradle.bat" (
    call "%ROOT%\toolchain\gradle-9.6.0\bin\gradle.bat" --no-daemon --console=plain assembleRelease
) else (
    where gradle >nul 2>nul
    if errorlevel 1 (
        echo Gradle not found. Install Gradle 9.6+ or open the "android" folder in Android Studio.
        goto :err
    )
    call gradle --no-daemon --console=plain assembleRelease
)
if errorlevel 1 goto :err
copy /y "%ROOT%\app\build\outputs\apk\release\app-release.apk" "%ROOT%\dist\AccessFix-Android.apk" >nul
if errorlevel 1 goto :err
echo.
echo DONE: %ROOT%\dist\AccessFix-Android.apk
if not defined CI pause
exit /b 0
:err
echo.
echo BUILD FAILED. See messages above.
if not defined CI pause
exit /b 1
