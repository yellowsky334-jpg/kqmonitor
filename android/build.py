# -*- coding: utf-8 -*-
import os, sys, glob, subprocess, shutil

PROJ = os.path.dirname(os.path.abspath(__file__))   # 自包含：脚本所在目录即项目根，移动工程后无需改路径
SDK = r"D:\Codex\打卡\android-sdk"                  # 公共编译工具链（不在项目内，全局复用）
BT = os.path.join(SDK, "build-tools", "34.0.0")
JAR = os.path.join(SDK, "platforms", "android-34", "android.jar")
JAVA = r"D:\Codex\打卡\rea-tools\jdk\jdk-21.0.13+9"

# aapt2/d8 等在 Windows 无法处理中文路径 -> 全部在纯英文目录编译
WORK = r"C:\temp\bydbuild_ws"   # 独立工作目录，避免与原工程同时构建时互相覆盖
SRC = os.path.join(WORK, "src")
BUILD = os.path.join(WORK, "build")

env = os.environ.copy()
env["JAVA_HOME"] = JAVA
env["PATH"] = os.path.join(JAVA, "bin") + os.pathsep + BT + os.pathsep + env.get("PATH", "")

def run(cmd, name):
    print("\n===== [%s] =====" % name, flush=True)
    p = subprocess.run(cmd, env=env, cwd=WORK,
                       stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    out = p.stdout.decode("utf-8", "replace")
    print(out[-4000:], flush=True)
    if p.returncode != 0:
        print("!! FAILED: %s (exit %d)" % (name, p.returncode), flush=True)
        sys.exit(1)
    return out

print("===== [0] prepare ASCII workdir =====", flush=True)
if os.path.isdir(WORK):
    shutil.rmtree(WORK)
for d in [WORK, SRC, BUILD, os.path.join(BUILD, "res"),
          os.path.join(BUILD, "gen"), os.path.join(BUILD, "classes"),
          os.path.join(BUILD, "dex")]:
    os.makedirs(d, exist_ok=True)
# 拷贝源码与资源
shutil.copytree(os.path.join(PROJ, "java"), os.path.join(SRC, "java"))
shutil.copytree(os.path.join(PROJ, "res"), os.path.join(SRC, "res"))
shutil.copy(os.path.join(PROJ, "AndroidManifest.xml"), os.path.join(SRC, "AndroidManifest.xml"))

# android.jar 复制到纯英文路径（aapt2/javac 对中文路径敏感）
JAR_LOCAL = os.path.join(WORK, "android.jar")
shutil.copy(JAR, JAR_LOCAL)

aapt2 = os.path.join(BT, "aapt2.exe")
zipalign = os.path.join(BT, "zipalign.exe")
apksigner_bat = os.path.join(BT, "apksigner.bat")
d8_bat = os.path.join(BT, "d8.bat")
keytool = os.path.join(JAVA, "bin", "keytool.exe")
javac = os.path.join(JAVA, "bin", "javac.exe")
manifest = os.path.join(SRC, "AndroidManifest.xml")
resdir = os.path.join(SRC, "res")
reszip = os.path.join(BUILD, "res.zip")
baseapk = os.path.join(BUILD, "base.apk")

run([aapt2, "compile", "--dir", resdir, "-o", reszip], "aapt2 compile")
run([aapt2, "link", "-o", baseapk, "-I", JAR_LOCAL, "--manifest", manifest,
     "-R", reszip, "--java", os.path.join(BUILD, "gen"),
     "--auto-add-overlay",
     "--min-sdk-version", "21", "--target-sdk-version", "34",
     "--version-code", "76", "--version-name", "8.5"], "aapt2 link")

sources = glob.glob(os.path.join(SRC, "java", "**", "*.java"), recursive=True)
sources += glob.glob(os.path.join(BUILD, "gen", "**", "*.java"), recursive=True)
slist = os.path.join(BUILD, "sources.txt")
with open(slist, "w", encoding="utf-8") as f:
    f.write("\n".join(sources))
run([javac, "-encoding", "UTF-8", "-source", "8", "-target", "8",
     "-bootclasspath", JAR_LOCAL, "-classpath", JAR_LOCAL, "-d", os.path.join(BUILD, "classes"),
     "@" + slist], "javac")

classes = glob.glob(os.path.join(BUILD, "classes", "**", "*.class"), recursive=True)
clist = os.path.join(BUILD, "classes.txt")
with open(clist, "w", encoding="utf-8") as f:
    f.write("\n".join(classes))
dexdir = os.path.join(BUILD, "dex")
# 用新版 d8 8.10.9：旧版 8.2.2 无法处理 JDK21 编译的匿名内部类
d8_jar = os.path.join(SDK, "d8_new.jar")
run([os.path.join(JAVA, "bin", "java.exe"), "-cp", d8_jar, "com.android.tools.r8.D8",
     "--lib", JAR_LOCAL, "--min-api", "21", "--output", dexdir,
     "@" + clist], "d8")

import zipfile
dex = os.path.join(dexdir, "classes.dex")
if not os.path.exists(dex):
    print("!! classes.dex 未生成", flush=True); sys.exit(1)
with zipfile.ZipFile(baseapk, "a", zipfile.ZIP_DEFLATED) as z:
    z.write(dex, "classes.dex")
print("===== [dex] 已写入 APK =====", flush=True)

aligned = os.path.join(BUILD, "aligned.apk")
run([zipalign, "-f", "-p", "4", baseapk, aligned], "zipalign")

# 签名密钥：从环境变量读取路径与口令，密钥文件不入库。
# 本地使用：set BYD_KEYSTORE=路径 && set BYD_KEYSTORE_PASS=口令
ks = os.environ.get("BYD_KEYSTORE", "").strip('"')
kspass = os.environ.get("BYD_KEYSTORE_PASS", "")
if not ks or not os.path.exists(ks):
    print("!! 致命错误：请设置 BYD_KEYSTORE 指向本地 .jks 文件（密钥不应提交到仓库）", flush=True)
    sys.exit(1)
if not kspass:
    print("!! 致命错误：请设置 BYD_KEYSTORE_PASS 环境变量", flush=True)
    sys.exit(1)
print("===== [key] 使用本地签名密钥 %s =====" % ks, flush=True)

out_apk_ascii = os.path.join(WORK, "BydReminder.apk")
apksigner_jar = os.path.join(BT, "lib", "apksigner.jar")
java_exe = os.path.join(JAVA, "bin", "java.exe")
run([java_exe, "-jar", apksigner_jar, "sign", "--ks", ks,
     "--ks-pass", "pass:" + kspass, "--key-pass", "pass:" + kspass,
     "--out", out_apk_ascii, aligned], "apksigner sign")
run([java_exe, "-jar", apksigner_jar, "verify", "--verbose", out_apk_ascii], "apksigner verify")

# 拷回中文交付目录
VER = "8.5"
out_apk = os.path.join(PROJ, "BydReminder-v%s.apk" % VER)   # 交付包：文件名带版本号
shutil.copy(out_apk_ascii, out_apk)
# 同时保留一份固定名，方便覆盖安装时定位最新包
shutil.copy(out_apk_ascii, os.path.join(PROJ, "BydReminder.apk"))
size = os.path.getsize(out_apk)
print("\n===== BUILD OK =====", flush=True)
print("APK: %s" % out_apk, flush=True)
print("SIZE: %.2f MB (%d bytes)" % (size/1048576, size), flush=True)

# ===== 可选：构建成功后自动上传蒲公英 =====
if "--publish" in sys.argv:
    print("\n===== [publish] 上传蒲公英 =====", flush=True)
    pub = os.path.join(PROJ, "publish_pgyer.py")
    r = subprocess.run([sys.executable, pub], cwd=PROJ)
    if r.returncode != 0:
        print("!! 蒲公英上传失败（APK 已生成，可手动重试）", flush=True)
        sys.exit(r.returncode)