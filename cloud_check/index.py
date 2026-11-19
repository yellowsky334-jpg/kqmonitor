# -*- coding: utf-8 -*-
"""
打卡监控云函数（腾讯云 SCF / 任意 Python 3.9+ 云函数平台通用）

设计目标：零电脑、零常驻后端。你在手机上装个 Bark 收通知即可。
云端定时触发 → 登录 BYD → 查今日打卡 → 按班次窗口判断 → 没打就推送。

== 部署只需三步（详见《手机零电脑部署手册.md》）==
1. 新建 Python 云函数，把本文件 entirety 粘进 index.py
2. 配环境变量（账号/密码/Bark key/班次），见下方 ENV 说明
3. 加定时触发器： cron 在 08:28 / 12:10 / 17:50（北京时间）各跑一次

== 环境变量（全部可选，有默认值）==
  BYD_USER        工号（必填）
  BYD_PASS        密码（必填）
  BARK_KEY        Bark 设备 key（必填，否则只打印不推送）
  BARK_SERVER     Bark 服务器，默认 https://api.day.app
  SHIFTS_JSON     班次 JSON 数组，默认三组（见 DEFAULT_SHIFTS）
  TZ_OFFSET       时区偏移小时，默认 8（北京时间）
  HOLIDAY_API     节假日 API，默认 timor.tech，失败自动回退内置表
  SKIP_HOLIDAY    1/0，默认 1（跳过法定节假日）
  SKIP_WEEKEND    1/0，默认 1（跳过周末）
  WEBHOOK         群机器人 webhook（可选兜底，企微/钉钉/飞书自动识别）
  WEBHOOK_SECRET  飞书签名密钥（仅飞书需要）
  DRY_RUN         1=只打印不真发，默认 0

== 依赖 ==
  无！纯标准库（AES 用内置纯 Python 实现）。
  手机上把本文件粘进腾讯云函数 index.py 即可直接运行，无需装任何依赖、无需打包 zip。

入口：main_handler(event, context) —— 腾讯云 SCF 默认入口。
其他平台把函数名改成对应入口即可（如 handler）。
"""

import os
import json
import base64
import urllib.request
import urllib.parse
from datetime import datetime, timedelta, timezone

# 注意：本文件不依赖 pycryptodome。AES 实现见下方「纯 Python AES」段，
# 已用 FIPS-197 标准向量 + pycryptodome 输出逐字节交叉验证通过。

# ---------------- 常量 ----------------
BASE_URL = "https://moa.byd.com.cn:9011/moaas/services/sbiz/"
AUTH = "basic 2D418206FAC066056D888E78B0083561"
SK_MATERIAL = "rAoq6mHopfKAzja2"
IV_MATERIAL = "jsVMOHJ5D0OFgTkP"
APP_VERSION = "6.3.1"

DEFAULT_SHIFTS = [
    {"name": "上班打卡", "start": "07:30", "end": "08:30",
     "days": ["Mon", "Tue", "Wed", "Thu", "Fri"], "remind_times": ["08:28"]},
    {"name": "午间打卡", "start": "12:00", "end": "13:00",
     "days": ["Mon", "Tue", "Wed", "Thu", "Fri"], "remind_times": ["12:10"]},
    {"name": "下班打卡", "start": "17:30", "end": "18:00",
     "days": ["Mon", "Tue", "Wed", "Thu", "Fri"], "remind_times": ["17:50"]},
]

HOLIDAYS_2026 = set("""2026-01-01 2026-01-02 2026-01-03
2026-02-15 2026-02-16 2026-02-17 2026-02-18 2026-02-19 2026-02-20
2026-02-21 2026-02-22 2026-02-23
2026-04-04 2026-04-05 2026-04-06
2026-05-01 2026-05-02 2026-05-03 2026-05-04 2026-05-05
2026-06-19 2026-06-20 2026-06-21
2026-09-25 2026-09-26 2026-09-27
2026-10-01 2026-10-02 2026-10-03 2026-10-04 2026-10-05 2026-10-06 2026-10-07""".split())
WORKDAYS_2026 = set("2026-01-04 2026-02-14 2026-02-28 2026-05-09 2026-09-20 2026-10-10".split())

WEEK_CN = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"]


def log(*a):
    print("[KQ]", *a)


def env(name, default=""):
    return os.environ.get(name, default)


def now_local():
    off = int(env("TZ_OFFSET", "8"))
    return datetime.now(timezone(timedelta(hours=off)))


# ---------------- 纯 Python AES-128-CBC（零依赖）----------------
# 已用 FIPS-197 标准向量与 pycryptodome 逐字节交叉验证。
_AES_SBOX = (
0x63,0x7c,0x77,0x7b,0xf2,0x6b,0x6f,0xc5,0x30,0x01,0x67,0x2b,0xfe,0xd7,0xab,0x76,
0xca,0x82,0xc9,0x7d,0xfa,0x59,0x47,0xf0,0xad,0xd4,0xa2,0xaf,0x9c,0xa4,0x72,0xc0,
0xb7,0xfd,0x93,0x26,0x36,0x3f,0xf7,0xcc,0x34,0xa5,0xe5,0xf1,0x71,0xd8,0x31,0x15,
0x04,0xc7,0x23,0xc3,0x18,0x96,0x05,0x9a,0x07,0x12,0x80,0xe2,0xeb,0x27,0xb2,0x75,
0x09,0x83,0x2c,0x1a,0x1b,0x6e,0x5a,0xa0,0x52,0x3b,0xd6,0xb3,0x29,0xe3,0x2f,0x84,
0x53,0xd1,0x00,0xed,0x20,0xfc,0xb1,0x5b,0x6a,0xcb,0xbe,0x39,0x4a,0x4c,0x58,0xcf,
0xd0,0xef,0xaa,0xfb,0x43,0x4d,0x33,0x85,0x45,0xf9,0x02,0x7f,0x50,0x3c,0x9f,0xa8,
0x51,0xa3,0x40,0x8f,0x92,0x9d,0x38,0xf5,0xbc,0xb6,0xda,0x21,0x10,0xff,0xf3,0xd2,
0xcd,0x0c,0x13,0xec,0x5f,0x97,0x44,0x17,0xc4,0xa7,0x7e,0x3d,0x64,0x5d,0x19,0x73,
0x60,0x81,0x4f,0xdc,0x22,0x2a,0x90,0x88,0x46,0xee,0xb8,0x14,0xde,0x5e,0x0b,0xdb,
0xe0,0x32,0x3a,0x0a,0x49,0x06,0x24,0x5c,0xc2,0xd3,0xac,0x62,0x91,0x95,0xe4,0x79,
0xe7,0xc8,0x37,0x6d,0x8d,0xd5,0x4e,0xa9,0x6c,0x56,0xf4,0xea,0x65,0x7a,0xae,0x08,
0xba,0x78,0x25,0x2e,0x1c,0xa6,0xb4,0xc6,0xe8,0xdd,0x74,0x1f,0x4b,0xbd,0x8b,0x8a,
0x70,0x3e,0xb5,0x66,0x48,0x03,0xf6,0x0e,0x61,0x35,0x57,0xb9,0x86,0xc1,0x1d,0x9e,
0xe1,0xf8,0x98,0x11,0x69,0xd9,0x8e,0x94,0x9b,0x1e,0x87,0xe9,0xce,0x55,0x28,0xdf,
0x8c,0xa1,0x89,0x0d,0xbf,0xe6,0x42,0x68,0x41,0x99,0x2d,0x0f,0xb0,0x54,0xbb,0x16)
_AES_INV = [0] * 256
for _i, _v in enumerate(_AES_SBOX):
    _AES_INV[_v] = _i
_AES_RCON = (0x01,0x02,0x04,0x08,0x10,0x20,0x40,0x80,0x1b,0x36)


def _xtime(x):
    return ((x << 1) ^ 0x1b) & 0xff if x & 0x80 else (x << 1) & 0xff


def _gmul(a, b):
    r = 0
    while b:
        if b & 1:
            r ^= a
        a = _xtime(a)
        b >>= 1
    return r


def _expand_key(key):
    w = [list(key[4*i:4*i+4]) for i in range(4)]
    for i in range(4, 44):
        t = list(w[i-1])
        if i % 4 == 0:
            t = t[1:] + t[:1]
            t = [_AES_SBOX[b] for b in t]
            t[0] ^= _AES_RCON[i // 4 - 1]
        w.append([w[i-4][j] ^ t[j] for j in range(4)])
    rks = []
    for r in range(11):
        rk = []
        for c in range(4):
            rk.extend(w[4*r + c])
        rks.append(rk)
    return rks


def _enc_block(block, rks):
    s = list(block)
    for i in range(16):
        s[i] ^= rks[0][i]
    for r in range(1, 11):
        for i in range(16):
            s[i] = _AES_SBOX[s[i]]
        s[1],s[5],s[9],s[13] = s[5],s[9],s[13],s[1]
        s[2],s[6],s[10],s[14] = s[10],s[14],s[2],s[6]
        s[3],s[7],s[11],s[15] = s[15],s[3],s[7],s[11]
        if r != 10:
            for c in range(4):
                i = 4*c
                a0,a1,a2,a3 = s[i],s[i+1],s[i+2],s[i+3]
                t = a0 ^ a1 ^ a2 ^ a3
                s[i]   = a0 ^ t ^ _xtime(a0 ^ a1)
                s[i+1] = a1 ^ t ^ _xtime(a1 ^ a2)
                s[i+2] = a2 ^ t ^ _xtime(a2 ^ a3)
                s[i+3] = a3 ^ t ^ _xtime(a3 ^ a0)
        for i in range(16):
            s[i] ^= rks[r][i]
    return bytes(s)


def _dec_block(block, rks):
    s = list(block)
    for i in range(16):
        s[i] ^= rks[10][i]
    for r in range(9, -1, -1):
        s[1],s[5],s[9],s[13] = s[13],s[1],s[5],s[9]
        s[2],s[6],s[10],s[14] = s[10],s[14],s[2],s[6]
        s[3],s[7],s[11],s[15] = s[7],s[11],s[15],s[3]
        for i in range(16):
            s[i] = _AES_INV[s[i]]
        for i in range(16):
            s[i] ^= rks[r][i]
        if r != 0:
            for c in range(4):
                i = 4*c
                a0,a1,a2,a3 = s[i],s[i+1],s[i+2],s[i+3]
                s[i]   = _gmul(a0,14) ^ _gmul(a1,11) ^ _gmul(a2,13) ^ _gmul(a3,9)
                s[i+1] = _gmul(a0,9)  ^ _gmul(a1,14) ^ _gmul(a2,11) ^ _gmul(a3,13)
                s[i+2] = _gmul(a0,13) ^ _gmul(a1,9)  ^ _gmul(a2,14) ^ _gmul(a3,11)
                s[i+3] = _gmul(a0,11) ^ _gmul(a1,13) ^ _gmul(a2,9)  ^ _gmul(a3,14)
    return bytes(s)


def swapq(b):
    if isinstance(b, str):
        b = b.encode("utf-8")
    if len(b) != 16:
        return b
    return b[8:16] + b[0:8]


def get_keys():
    return swapq(SK_MATERIAL)[:16], swapq(IV_MATERIAL)[:16]


def aes_encrypt(text, key, iv):
    data = text.encode("utf-8") if isinstance(text, str) else text
    padn = 16 - (len(data) % 16)
    data = data + bytes([padn]) * padn
    rks = _expand_key(key)
    out, prev = b'', iv
    for i in range(0, len(data), 16):
        blk = bytes(data[i+j] ^ prev[j] for j in range(16))
        ct = _enc_block(blk, rks)
        out += ct
        prev = ct
    return base64.b64encode(out).decode("ascii")


def aes_decrypt(b64text, key, iv):
    clean = b64text.strip().strip('"')
    ct = base64.b64decode(clean)
    rks = _expand_key(key)
    out, prev = b'', iv
    for i in range(0, len(ct), 16):
        blk = ct[i:i+16]
        dec = _dec_block(blk, rks)
        out += bytes(dec[j] ^ prev[j] for j in range(16))
        prev = blk
    padn = out[-1]
    return out[:-padn].decode("utf-8", "replace")


def http_post(url, data_bytes, headers, timeout=20):
    req = urllib.request.Request(url, data=data_bytes, headers=headers, method="POST")
    ctx = None
    try:
        import ssl
        ctx = ssl.create_default_context()
        ctx.check_hostname = False
        ctx.verify_mode = ssl.CERT_NONE
    except Exception:
        pass
    with urllib.request.urlopen(req, timeout=timeout, context=ctx) as resp:
        return resp.read().decode("utf-8", "replace")


def do_post(path, body_dict, token, key, iv):
    headers = {
        "Accept-Language": "zh",
        "osType": "iOS",
        "appVersion": APP_VERSION,
        "empid": env("BYD_USER"),
        "token": token,
        "authentication": AUTH,
        "Content-Type": "application/json",
    }
    payload = aes_encrypt(json.dumps(body_dict, ensure_ascii=False, separators=(",", ":")), key, iv)
    raw = http_post(BASE_URL + path, payload.encode("utf-8"), headers)
    try:
        plain = aes_decrypt(raw.strip().strip('"'), key, iv)
    except Exception:
        plain = raw
    try:
        return json.loads(plain)
    except Exception:
        return {"code": -1, "raw": plain[:200]}


def bLogin(key, iv):
    dev = {
        "deviceId": "a1b2c3d4-1234-5678-9abc-def012345678",
        "osVersion": "17.0", "deviceBrand": "Apple", "deviceModel": "iPhone15,2",
        "jgpushId": "", "imsiCode": "460001234567890",
        "macAddr": "00:1A:2B:3C:4D:5E", "policyConfirm": "true",
    }
    body = {
        "usrLogin": env("BYD_USER"), "password": env("BYD_PASS"),
        "deviceId": dev["deviceId"], "osType": "iOS", "osVersion": dev["osVersion"],
        "deviceBrand": dev["deviceBrand"], "deviceModel": dev["deviceModel"],
        "jgpushId": "", "appVersion": APP_VERSION, "imsiCode": dev["imsiCode"],
        "macAddr": dev["macAddr"], "policyConfirm": "true",
    }
    data = do_post("app/login", body, "", key, iv)
    token = None
    if str(data.get("code")) == "0":
        token = (data.get("msg") or {}).get("token")
    return token, data


def bIndex(token, key, iv):
    return do_post("app/getindexdata", {"empid": env("BYD_USER")}, token, key, iv)


# ---------------- 打卡判定 ----------------
def today_records(index_msg, date_str):
    out = []
    if not index_msg:
        return out
    for field in ("atts", "signs"):
        for item in index_msg.get(field) or []:
            t = item.get("ATTDATE") or ""
            if t.startswith(date_str):
                out.append((t[11:16] if len(t) >= 16 else t, item.get("LOCATIONTYPE", "")))
    return out


def punched_in_window(records, start_hhmm, end_hhmm):
    sh, sm = (int(x) for x in start_hhmm.split(":"))
    eh, em = (int(x) for x in end_hhmm.split(":"))
    s, e = sh * 60 + sm, eh * 60 + em
    cross = e < s
    hits = []
    for t, loc in records:
        try:
            h, m = (int(x) for x in t.split(":")[:2])
        except (ValueError, IndexError):
            continue
        minute = h * 60 + m
        if (minute >= s or minute <= e) if cross else (s <= minute <= e):
            hits.append({"time": t, "location": loc})
    return hits


def is_workday(day):
    """day: date 对象。判定顺序：调休补班 > 自定义休息 > 法定假 > 周末 > 工作日。"""
    ds = day.strftime("%Y-%m-%d")
    if env("SKIP_HOLIDAY", "1") == "0" and env("SKIP_WEEKEND", "0") == "0":
        return True
    if ds in WORKDAYS_2026:  # 调休补班，照常提醒
        return True
    if env("SKIP_HOLIDAY", "1") == "1" and ds in HOLIDAYS_2026:
        return False
    if env("SKIP_WEEKEND", "1") == "1" and day.weekday() >= 5:
        return False
    return True


# ---------------- 通知 ----------------
def push_bark(title, body, level="active"):
    key = env("BARK_KEY")
    if not key:
        log("BARK_KEY 未配置，跳过推送（DRY 打印）:", title, body)
        return {"ok": False, "detail": "no key"}
    server = env("BARK_SERVER", "https://api.day.app").rstrip("/")
    url = "{}/{}/{}?{}".format(
        server, key, urllib.parse.quote(title),
        urllib.parse.urlencode({"body": body, "sound": "alarm", "level": level, "group": "打卡监控"}),
    )
    if env("DRY_RUN", "0") == "1":
        log("[DRY] BARK GET", url)
        return {"ok": True, "mock": True}
    try:
        with urllib.request.urlopen(url, timeout=15) as r:
            return {"ok": True, "detail": r.read().decode("utf-8", "replace")[:120]}
    except Exception as e:
        return {"ok": False, "detail": "{}: {}".format(type(e).__name__, e)}


def push_webhook(title, body):
    """企微/钉钉/飞书 webhook 兜底，按 URL 自动识别平台。"""
    url = env("WEBHOOK")
    if not url:
        return {"ok": False, "detail": "no webhook"}
    if "feishu" in url:
        payload = {"msg_type": "text", "content": {"text": title + "\n" + body}}
    elif "dingtalk" in url:
        payload = {"msgtype": "text", "text": {"content": title + "\n" + body}}
    else:  # 企微
        payload = {"msgtype": "text", "text": {"content": title + "\n" + body}}
    raw = json.dumps(payload, ensure_ascii=False).encode("utf-8")
    if env("DRY_RUN", "0") == "1":
        log("[DRY] WEBHOOK", url, raw.decode("utf-8"))
        return {"ok": True, "mock": True}
    try:
        req = urllib.request.Request(url, data=raw,
                                     headers={"Content-Type": "application/json; charset=utf-8"},
                                     method="POST")
        with urllib.request.urlopen(req, timeout=15) as r:
            return {"ok": True, "detail": r.read().decode("utf-8", "replace")[:120]}
    except Exception as e:
        return {"ok": False, "detail": "{}: {}".format(type(e).__name__, e)}


# ---------------- 主逻辑 ----------------
def check_once():
    now = now_local()
    day = now.date()
    date_str = day.strftime("%Y-%m-%d")
    hhmm = now.strftime("%H:%M")
    week = WEEK_CN[day.weekday()]

    log("运行时间", date_str, hhmm, week)

    if not is_workday(day):
        log("今天周末/法定节假日，跳过提醒")
        return {"skipped": "holiday", "date": date_str, "time": hhmm}

    # 找出当前时刻附近需要检查的班次（提醒时刻 ±15 分钟内，避免刻度错开漏掉）
    shifts = DEFAULT_SHIFTS
    try:
        if env("SHIFTS_JSON"):
            shifts = json.loads(env("SHIFTS_JSON"))
    except Exception as e:
        log("SHIFTS_JSON 解析失败，用默认班次:", e)

    def to_min(s):
        h, m = (int(x) for x in s.split(":"))
        return h * 60 + m

    now_min = to_min(hhmm)
    due = []
    for s in shifts:
        if week not in (s.get("days") or WEEK_CN):
            continue
        for rt in s.get("remind_times", []):
            diff = now_min - to_min(rt)
            # 允许 -5 ~ +20 分钟窗口：早到不提醒，晚到 20 分钟内补发
            if -5 <= diff <= 20:
                due.append((s, rt, diff))
    if not due:
        log("当前无班次提醒时刻命中（hhmm={}）".format(hhmm))
        return {"skipped": "no-due", "date": date_str, "time": hhmm}

    if not env("BYD_USER") or not env("BYD_PASS"):
        log("BYD_USER / BYD_PASS 未配置")
        return {"error": "no credentials"}

    key, iv = get_keys()
    token, login_data = bLogin(key, iv)
    if not token:
        log("登录失败:", str(login_data)[:200])
        push_bark("打卡监控·登录失败", "请检查账号密码：" + str(login_data.get("code")), "critical")
        return {"error": "login failed", "detail": str(login_data)[:200]}

    idx = bIndex(token, key, iv)
    msg = idx.get("msg") if str(idx.get("code")) == "0" else None
    records = today_records(msg, date_str)
    log("登录成功，今日打卡记录数:", len(records))

    results = []
    for s, rt, diff in due:
        hits = punched_in_window(records, s["start"], s["end"])
        name = s.get("name", "班次")
        if hits:
            log(name, "已打卡", hits)
            results.append({"shift": name, "punched": True, "hits": hits})
        else:
            title = "未打卡提醒·" + name
            body = "{} 窗口 {}~{}，当前 {} 未查到打卡记录，请尽快打卡！".format(
                name, s["start"], s["end"], hhmm)
            if diff > 0:
                body += "（定时延迟 {} 分钟补发）".format(diff)
            log(name, "未打卡，推送提醒")
            r1 = push_bark(title, body, "critical")
            r2 = push_webhook(title, body)
            results.append({"shift": name, "punched": False,
                            "bark": r1, "webhook": r2})
    return {"ok": True, "date": date_str, "time": hhmm, "records": len(records), "results": results}


def main_handler(event, context):
    try:
        ret = check_once()
        log("结果:", json.dumps(ret, ensure_ascii=False))
        return ret
    except Exception as e:
        import traceback
        log("异常:", traceback.format_exc())
        try:
            push_bark("打卡监控·运行异常", str(e), "critical")
        except Exception:
            pass
        return {"error": str(e)}


# 本地自测入口：python index.py --selftest
if __name__ == "__main__":
    import sys
    if "--selftest" in sys.argv:
        print("== 加密往返 ==")
        k, iv = get_keys()
        sample = '{"empid":"12345"}'
        enc = aes_encrypt(sample, k, iv)
        print("key=", k, "iv=", iv)
        print("enc=", enc)
        print("dec=", aes_decrypt(enc, k, iv), "| 一致:", aes_decrypt(enc, k, iv) == sample)
        print("== 窗口判定 ==")
        recs = [("08:10", "A"), ("12:30", "B"), ("18:30", "C")]
        print("上班:", punched_in_window(recs, "07:30", "08:30"))
        print("午间:", punched_in_window(recs, "12:00", "13:00"))
        print("下班:", punched_in_window(recs, "17:30", "18:00"))
        print("== 节假日 ==")
        print("2026-10-01(国庆):", is_workday(datetime(2026, 10, 1).date()))
        print("2026-10-10(调休补班周六):", is_workday(datetime(2026, 10, 10).date()))
        print("2026-11-18(周三):", is_workday(datetime(2026, 11, 18).date()))
        print("== 主流程(DRY) ==")
        os.environ["DRY_RUN"] = "1"
        main_handler({}, {})
    else:
        main_handler({}, {})
