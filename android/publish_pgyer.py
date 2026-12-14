# -*- coding: utf-8 -*-
"""构建产物自动上传蒲公英（纯标准库，不依赖 curl）。

用法:
    python publish_pgyer.py                 # 上传 manifest 版本对应的 APK
    python publish_pgyer.py --note "说明"    # 自定义更新说明
    python publish_pgyer.py --verify-only    # 只核对线上最新版本并刷新二维码
    python publish_pgyer.py --qr-only        # 只刷新最新版本的安装二维码
"""
import json
import mimetypes
import os
import re
import sys
import urllib.parse
import urllib.request
import uuid

PROJ = os.path.dirname(os.path.abspath(__file__))
MANIFEST = os.path.join(PROJ, "AndroidManifest.xml")

# 凭据只从环境变量读取，禁止写死在源码里。
# 本地使用：set PGYER_API_KEY=... && set PGYER_APP_KEY=...
API_KEY = os.environ.get("PGYER_API_KEY", "")
APP_KEY = os.environ.get("PGYER_APP_KEY", "")


def require_keys():
    if not API_KEY or not APP_KEY:
        raise SystemExit("!! 请先设置环境变量 PGYER_API_KEY 与 PGYER_APP_KEY")
UPLOAD = "https://www.pgyer.com/apiv2/app/upload"
BUILDS = "https://www.pgyer.com/apiv2/app/builds"


def read_version():
    with open(MANIFEST, encoding="utf-8") as f:
        xml = f.read()
    name = re.search(r'android:versionName="([^"]+)"', xml)
    code = re.search(r'android:versionCode="([^"]+)"', xml)
    if not name or not code:
        raise SystemExit("!! 读不到 manifest 版本号")
    return name.group(1), code.group(1)


def apk_path(version):
    p = os.path.join(PROJ, "BydReminder-v%s.apk" % version)
    if not os.path.exists(p):
        raise SystemExit("!! 找不到 %s，先跑 build.py" % p)
    return p


def _multipart(fields, file_field, file_path):
    boundary = "----dsh" + uuid.uuid4().hex
    out = []
    for k, v in fields.items():
        out.append(("--%s\r\nContent-Disposition: form-data; name=\"%s\"\r\n\r\n%s\r\n"
                    % (boundary, k, v)).encode("utf-8"))
    name = os.path.basename(file_path)
    ctype = mimetypes.guess_type(name)[0] or "application/octet-stream"
    out.append(("--%s\r\nContent-Disposition: form-data; name=\"%s\"; filename=\"%s\"\r\n"
                "Content-Type: %s\r\n\r\n" % (boundary, file_field, name, ctype)).encode("utf-8"))
    with open(file_path, "rb") as f:
        out.append(f.read())
    out.append(("\r\n--%s--\r\n" % boundary).encode("utf-8"))
    return b"".join(out), "multipart/form-data; boundary=%s" % boundary


def http_post(url, body, ctype, timeout=300):
    req = urllib.request.Request(url, data=body, headers={"Content-Type": ctype})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return r.read().decode("utf-8", "replace")


def http_get(url, timeout=120):
    req = urllib.request.Request(url, headers={"User-Agent": "BydReminder-publish/1.0"})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return r.read()


def upload(apk, version, code, note):
    print("== 上传 %s (v%s / code %s) ==" % (os.path.basename(apk), version, code), flush=True)
    fields = {
        "_api_key": API_KEY,
        "buildUpdateDescription": note,
    }
    body, ctype = _multipart(fields, "file", apk)
    out = http_post(UPLOAD, body, ctype)
    try:
        data = json.loads(out)
    except Exception:
        raise SystemExit("!! 响应不是 JSON: " + out[:400])
    if data.get("code") != 0:
        raise SystemExit("!! 上传失败: " + out[:400])
    d = data["data"]
    print("   buildKey     : %s" % d.get("buildKey"))
    print("   版本         : %s / code %s" % (d.get("buildVersion"), d.get("buildVersionNo")))
    print("   蒲公英构建号 : %s" % d.get("buildBuildVersion"))
    print("   安装页       : https://www.pgyer.com/%s" % d.get("buildShortcutUrl"))
    print("   上传时间     : %s" % d.get("buildCreated"))
    return d


def list_builds():
    url = BUILDS + "?" + urllib.parse.urlencode({"_api_key": API_KEY, "appKey": APP_KEY})
    out = http_get(url).decode("utf-8", "replace")
    try:
        data = json.loads(out)
    except Exception:
        raise SystemExit("!! 版本列表不是 JSON: " + out[:300])
    lst = (data.get("data") or {}).get("list") or []
    if not lst:
        raise SystemExit("!! 版本列表为空")
    return lst


def save_qr(item, version=None):
    url = item.get("buildQRCodeURL")
    if not url:
        print("   (该版本没有二维码地址)")
        return None
    ver = version or item.get("buildVersion")
    out = os.path.join(PROJ, "蒲公英安装二维码-v%s.png" % ver)
    data = http_get(url)
    with open(out, "wb") as f:
        f.write(data)
    print("   二维码       : %s (%d bytes)" % (os.path.basename(out), len(data)))
    return out


def print_builds(lst, n=3):
    print("== 线上最近 %d 个版本 ==" % n)
    for b in lst[:n]:
        print("   v%s / code %s / build %s / %s / latest=%s" % (
            b.get("buildVersion"), b.get("buildVersionNo"), b.get("buildBuildVersion"),
            b.get("buildCreated"), b.get("buildIsLastest")))


def main():
    require_keys()
    args = sys.argv[1:]
    note = args[args.index("--note") + 1] if "--note" in args else ""
    verify_only = "--verify-only" in args
    qr_only = "--qr-only" in args

    version, code = read_version()
    lst = list_builds()
    print_builds(lst)

    if qr_only:
        save_qr(lst[0])
        return

    if not verify_only:
        apk = apk_path(version)
        if not note:
            note = "v%s 打卡提醒助手：缺卡提醒 + 拍照留证 + 只读查询" % version
        d = upload(apk, version, code, note)
        save_qr(d, version)
        lst = list_builds()
        print_builds(lst)

    latest = lst[0]
    ok = str(latest.get("buildVersion")) == str(version)
    print("== 校验：线上最新 v%s，期望 v%s -> %s ==" % (
        latest.get("buildVersion"), version, "PASS" if ok else "FAIL"))
    if ok:
        shortcut = (d.get("buildShortcutUrl") if not verify_only else None) or "dakatixingzhushou"
        print("\n== 发布完成：https://www.pgyer.com/%s（build %s） ==" % (
            shortcut, latest.get("buildBuildVersion")))
    sys.exit(0 if ok else 1)


if __name__ == "__main__":
    main()
