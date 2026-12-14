@echo off
setlocal
chcp 65001 >nul

for %%I in ("%~dp0.") do set "PROJ=%%~fI"
set "SDK=D:\Codex\打卡\android-sdk"
set "BT=%SDK%\build-tools\34.0.0"
set "JAR=%SDK%\platforms\android-34\android.jar"
set "JAVA=D:\Codex\打卡\rea-tools\jdk\jdk-21.0.13+9"
set "JAVA_HOME=%JAVA%"
set "PATH=%JAVA%\bin;%BT%;%PATH%"
set "BUILD=%PROJ%\build"

echo ===== [1/7] 清理构建目录 =====
if exist "%BUILD%" rmdir /s /q "%BUILD%"
mkdir "%BUILD%\res" "%BUILD%\gen" "%BUILD%\classes" "%BUILD%\dex" 2>nul

echo ===== [2/7] aapt2 编译资源 =====
aapt2 compile --dir "%PROJ%\res" -o "%BUILD%\res.zip" > "%BUILD%\aapt2_compile.log" 2>&1
if errorlevel 1 ( type "%BUILD%\aapt2_compile.log" & goto :fail )

echo ===== [3/7] aapt2 link 生成 R.java 与资源包 =====
aapt2 link -o "%BUILD%\base.apk" -I "%JAR%" --manifest "%PROJ%\AndroidManifest.xml" -R "%BUILD%\res.zip" --java "%BUILD%\gen" --min-sdk-version 21 --target-sdk-version 34 --version-code 1 --version-name 1.0 > "%BUILD%\aapt2_link.log" 2>&1
if errorlevel 1 ( type "%BUILD%\aapt2_link.log" & goto :fail )

echo ===== [4/7] javac 编译 Java =====
dir /s /b "%PROJ%\java\*.java" > "%BUILD%\sources.txt"
dir /s /b "%BUILD%\gen\*.java" >> "%BUILD%\sources.txt"
javac -encoding UTF-8 -source 8 -target 8 -bootclasspath "%JAR%" -classpath "%JAR%" -d "%BUILD%\classes" @"%BUILD%\sources.txt" > "%BUILD%\javac.log" 2>&1
if errorlevel 1 ( type "%BUILD%\javac.log" & goto :fail )

echo ===== [5/7] d8 转 dex =====
dir /s /b "%BUILD%\classes\*.class" > "%BUILD%\classes.txt"
d8 --lib "%JAR%" --min-api 21 --output "%BUILD%\dex" @"%BUILD%\classes.txt" > "%BUILD%\d8.log" 2>&1
if errorlevel 1 ( type "%BUILD%\d8.log" & goto :fail )

echo ===== [6/7] 打包 dex 进 APK =====
cd /d "%BUILD%\dex"
jar cf "%BUILD%\classes.jar" classes.dex
cd /d "%BUILD%"
jar uf "%BUILD%\base.apk" classes.dex
if errorlevel 1 goto :fail

echo ===== [7/7] zipalign + apksigner 签名 =====
zipalign -f -p 4 "%BUILD%\base.apk" "%BUILD%\aligned.apk" > "%BUILD%\zipalign.log" 2>&1
if errorlevel 1 ( type "%BUILD%\zipalign.log" & goto :fail )

if "%BYD_KEYSTORE%"=="" ( echo 请先设置 BYD_KEYSTORE 与 BYD_KEYSTORE_PASS 环境变量 & goto :fail )
if "%BYD_KEYSTORE_PASS%"=="" ( echo 请先设置 BYD_KEYSTORE_PASS 环境变量 & goto :fail )
apksigner sign --ks "%BYD_KEYSTORE%" --ks-pass pass:%BYD_KEYSTORE_PASS% --key-pass pass:%BYD_KEYSTORE_PASS% --out "%PROJ%\BydReminder.apk" "%BUILD%\aligned.apk" > "%BUILD%\sign.log" 2>&1
if errorlevel 1 ( type "%BUILD%\sign.log" & goto :fail )

echo ===== 校验 =====
apksigner verify --verbose "%PROJ%\BydReminder.apk" > "%BUILD%\verify.log" 2>&1
type "%BUILD%\verify.log"
for %%F in ("%PROJ%\BydReminder.apk") do echo APK大小: %%~zF 字节

echo.
echo ===== 编译成功: %PROJ%\BydReminder.apk =====
goto :end

:fail
echo.
echo ===== 编译失败，请查看上方错误 =====
exit /b 1

:end
endlocal
