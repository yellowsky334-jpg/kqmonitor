# -*- coding: utf-8 -*-
"""脱敏版冒烟自检：版本、组件、dex、签名、合规边界（无代打卡接口/无定位改写）。"""
import os
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile

PROJ = os.path.dirname(os.path.abspath(__file__))
SDK = r"D:\Codex\打卡\android-sdk"
BT = os.path.join(SDK, "build-tools", "34.0.0")
AAPT = os.path.join(BT, "aapt.exe")
APKSIGNER_JAR = os.path.join(BT, "lib", "apksigner.jar")
JAVA = r"D:\Codex\打卡\rea-tools\jdk\jdk-21.0.13+9"
JAVA_EXE = os.path.join(JAVA, "bin", "java.exe")

EXPECT_VER = "8.5"
APK = os.path.join(PROJ, "BydReminder-v%s.apk" % EXPECT_VER)
_tmp = os.path.join(tempfile.gettempdir(), "byd_smoke_ws.apk")

results = []


def check(name, ok, detail=""):
    results.append((bool(ok), name, detail))


if not os.path.exists(APK):
    print("!! 找不到 APK：%s" % APK)
    sys.exit(1)

shutil.copy(APK, _tmp)

try:
    out = subprocess.run([AAPT, "dump", "badging", _tmp],
                         capture_output=True).stdout.decode("utf-8", "replace")
    m = re.search(r"versionName='([^']+)'", out)
    check("APK 版本号", bool(m) and m.group(1) == EXPECT_VER,
          "" if not m else m.group(1))
    vc = re.search(r"versionCode='(\d+)'", out)
    check("APK versionCode", bool(vc) and vc.group(1) == "76",
          "" if not vc else vc.group(1))
except Exception as e:
    check("APK 版本解析", False, str(e))

try:
    xml = subprocess.run([AAPT, "dump", "xmltree", _tmp, "AndroidManifest.xml"],
                         capture_output=True).stdout.decode("utf-8", "replace")
    for comp in ["MainActivity", "AlertActivity", "DemoPunchActivity",
                 "MonitorService", "AlertService", "ScreenCaptureService", "ClockService",
                 "AlarmReceiver", "BootReceiver", "UnlockReceiver",
                 "PunchPhotoActivity", "PunchLocationActivity"]:
        check("Manifest 组件 " + comp, ("." + comp) in xml)
    check("Manifest 无 MapPickerActivity", "MapPickerActivity" not in xml)
    check("Manifest 无 MOCK 权限", "ACCESS_MOCK_LOCATION" not in xml)
except Exception as e:
    check("Manifest 解析", False, str(e))

with zipfile.ZipFile(_tmp) as z:
    dex = z.read("classes.dex")

for cls in ["MainActivity", "AlertActivity", "AlertService", "UnlockReceiver", "Reminder",
            "MonitorService", "BootReceiver", "ClockService", "ScreenCaptureService",
            "DemoPunchActivity", "AlarmReceiver", "Config", "Scheduler", "PunchChecker",
            "PunchPhotoActivity", "PunchLocationActivity", "AttendanceApi", "FaceUtil"]:
    check("dex 类 " + cls, (b"Lcom/byd/reminder/" + cls.encode() + b";") in dex)

# 合规边界：不得出现任何代打卡/定位改写实现
forbidden = [
    ("无打卡提交接口 attsubmit", b"app/attsubmit"),
    ("无打卡提交接口 attsubmitnofile", b"app/attsubmitnofile"),
    ("无厂区状态查询 getlocationtype", b"app/getlocationtype"),
    ("无 Mock Provider 注入", b"addTestProvider"),
    ("无定位改写类 LocationOverride", b"LocationOverride"),
    ("无地图选点类 MapPickerActivity", b"MapPickerActivity"),
    ("无坐标转换 wgs2gcj", b"wgs2gcj"),
    ("无模拟环境字段 simulation", b"simulation"),
    ("无修正位置字段 locationfixed", b"locationfixed"),
]
for name, needle in forbidden:
    check(name, needle not in dex)

for name, needle in [
    ("打卡查询接口 getindexdata", b"app/getindexdata"),
    ("本地厂区判断文案", "厂区判断：".encode("utf-8")),
    ("手动打开按钮", "打开 BYD App 手动打卡".encode("utf-8")),
]:
    check(name, needle in dex)

try:
    v = subprocess.run([JAVA_EXE, "-jar", APKSIGNER_JAR, "verify", "--verbose", _tmp],
                       capture_output=True).stdout.decode("utf-8", "replace")
    check("签名 v1", "v1 scheme (JAR signing): true" in v)
    check("签名 v2", "v2 scheme (APK Signature Scheme v2): true" in v)
    check("签名 v3", "v3 scheme (APK Signature Scheme v3): true" in v)
except Exception as e:
    check("签名校验", False, str(e))

failed = [r for r in results if not r[0]]
for ok, name, detail in results:
    print(("  OK  " if ok else " FAIL ") + name + ("  " + detail if detail else ""))
print("\n总计 %d 项，失败 %d 项" % (len(results), len(failed)))
sys.exit(1 if failed else 0)
