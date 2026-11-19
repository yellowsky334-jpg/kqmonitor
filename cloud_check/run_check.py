# -*- coding: utf-8 -*-
"""
GitHub Actions 定时检测入口。

与 index.py 的 check_once()（按“当前时刻在不在窗口内”猜班次）不同，
本脚本由定时器显式传入要检查的班次列表，避免因 GitHub schedule 延迟
（常见 5~30 分钟）错过窗口导致漏检。

用法：
  python run_check.py --slots morning,noon,evening
  python run_check.py --slots evening --date 2026-11-19 --dry-run

参数：
  --slots   要检查的班次：morning(上班) / noon(午间) / evening(下班)，逗号分隔
  --date    指定检查日期 YYYY-MM-DD（默认当天，按 TZ_OFFSET 时区）
  --dry-run 只查询+判定+打印，不发推送
  --force   忽略“今天已通知过”的幂等标记，强制检测

凭证全部从环境变量读取（BYD_USER / BYD_PASS / BARK_KEY / ...），由 workflow 从
GitHub Secrets 注入。本文件不含任何明文账号密码。

结果回写：
  - check_result.json  每次运行覆盖，便于外部用 git 读取最近一次结果
  - state/YYYY-MM-DD.json  当天各槽位的通知状态，用于幂等去重
"""
import os
import sys
import json
import argparse
from datetime import datetime, timedelta, timezone

import index as engine

HERE = os.path.dirname(os.path.abspath(__file__))
STATE_DIR = os.path.join(HERE, "state")
RESULT_FILE = os.path.join(HERE, "check_result.json")

# 班次定义：键名 -> (显示名, 窗口起, 窗口止, 提醒时刻)
SLOTS = {
    "morning": {"name": "上班打卡", "start": "07:30", "end": "08:30", "remind": "08:28"},
    "noon":    {"name": "午间打卡", "start": "12:00", "end": "13:00", "remind": "12:10"},
    "evening": {"name": "下班打卡", "start": "17:30", "end": "18:00", "remind": "17:50"},
}


def log(*a):
    print("[KQ-CHECK]", *a, flush=True)


def load_state(date_str):
    p = os.path.join(STATE_DIR, date_str + ".json")
    if os.path.exists(p):
        try:
            with open(p, encoding="utf-8") as f:
                return json.load(f)
        except Exception:
            pass
    return {}


def save_state(date_str, state):
    os.makedirs(STATE_DIR, exist_ok=True)
    p = os.path.join(STATE_DIR, date_str + ".json")
    with open(p, "w", encoding="utf-8") as f:
        json.dump(state, f, ensure_ascii=False, indent=2)


def save_result(result):
    with open(RESULT_FILE, "w", encoding="utf-8") as f:
        json.dump(result, f, ensure_ascii=False, indent=2)


def write_summary(result):
    """写到 GitHub Step Summary，打开网页即可看到本次检测结论。"""
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if not summary:
        return
    try:
        with open(summary, "a", encoding="utf-8") as f:
            f.write("## 打卡检测结果\n\n")
            f.write("- 日期：{}\n- 运行时刻：{}\n".format(
                result.get("date", ""), result.get("run_at", "")))
            for r in result.get("results", []):
                flag = "✅ 已打卡" if r.get("punched") else "🔴 未打卡/已提醒"
                f.write("- **{}**：{} {}\n".format(r.get("shift"), flag, r.get("note", "")))
    except Exception as e:
        log("写 summary 失败:", e)


def run(slots, date_str=None, dry_run=False, force=False):
    now = engine.now_local()
    day = datetime.strptime(date_str, "%Y-%m-%d").date() if date_str else now.date()
    date_str = day.strftime("%Y-%m-%d")
    run_at = now.strftime("%Y-%m-%d %H:%M:%S")

    result = {"date": date_str, "run_at": run_at, "dry_run": dry_run,
              "results": [], "skipped": False}

    # 1) 工作日判定（周末/法定节假日跳过，调休补班日照常）
    if not engine.is_workday(day):
        result["skipped"] = True
        result["skip_reason"] = "非工作日（周末/法定节假日，且非调休补班）"
        log("非工作日，跳过:", date_str)
        save_result(result)
        write_summary(result)
        return result

    # 2) 幂等状态
    state = load_state(date_str)
    changed_state = False

    # 3) 凭证检查
    if not engine.env("BYD_USER") or not engine.env("BYD_PASS"):
        result["error"] = "BYD_USER / BYD_PASS 未配置"
        log(result["error"])
        save_result(result)
        write_summary(result)
        return result

    # 4) 登录 + 拉一次今日打卡记录（三个班次共用一次查询）
    key, iv = engine.get_keys()
    token, login_data = engine.bLogin(key, iv)
    if not token:
        result["error"] = "登录失败: " + str(login_data)[:200]
        log(result["error"])
        engine.push_bark("打卡监控·登录失败", "请检查账号密码或网络：" + str(login_data.get("code")), "critical")
        save_result(result)
        write_summary(result)
        return result

    idx = engine.bIndex(token, key, iv)
    msg = idx.get("msg") if str(idx.get("code")) == "0" else None
    records = engine.today_records(msg, date_str)
    log("登录成功，今日打卡记录数:", len(records), "记录:", records)

    # 5) 逐个班次判定
    for slot in slots:
        cfg = SLOTS.get(slot)
        if not cfg:
            continue
        name = cfg["name"]
        st = state.get(slot, {})

        # 幂等：今天该槽已成功推送过，就不再重复打扰
        if st.get("notified") and not force:
            result["results"].append({
                "slot": slot, "shift": name, "punched": False,
                "note": "今日已提醒过，跳过（幂等）", "dedup": True,
            })
            log(name, "今日已提醒过，跳过")
            continue

        hits = engine.punched_in_window(records, cfg["start"], cfg["end"])
        if hits:
            result["results"].append({
                "slot": slot, "shift": name, "punched": True,
                "note": "窗口 {}~{} 已打卡 {}".format(cfg["start"], cfg["end"], hits),
                "hits": hits,
            })
            log(name, "已打卡", hits)
            # 记录已打卡，避免之后重复查询时误报
            state[slot] = {"status": "punched", "hits": hits, "checked_at": run_at}
            changed_state = True
        else:
            title = "未打卡提醒·" + name
            body = "{} 窗口 {}~{}，截至 {} 未查到打卡记录，请尽快打卡！".format(
                name, cfg["start"], cfg["end"], now.strftime("%H:%M"))
            if dry_run:
                log("[DRY] 将推送:", title, body)
                r1 = {"ok": True, "mock": True}
                r2 = {"ok": True, "mock": True}
            else:
                r1 = engine.push_bark(title, body, "critical")
                r2 = engine.push_webhook(title, body)
            result["results"].append({
                "slot": slot, "shift": name, "punched": False,
                "note": "窗口 {}~{} 未打卡，已推送提醒".format(cfg["start"], cfg["end"]),
                "bark": r1, "webhook": r2,
            })
            log(name, "未打卡，推送结果:", r1, r2)
            if not dry_run:
                state[slot] = {"status": "notified", "notified_at": run_at}
                changed_state = True

    if changed_state:
        save_state(date_str, state)

    save_result(result)
    write_summary(result)
    log("完成:", json.dumps(result, ensure_ascii=False))
    return result


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--slots", default="morning,noon,evening")
    ap.add_argument("--date", default=None)
    ap.add_argument("--dry-run", action="store_true")
    ap.add_argument("--force", action="store_true")
    args = ap.parse_args()

    slots = [s.strip() for s in args.slots.split(",") if s.strip()]
    # 也支持环境变量注入（workflow 用）
    if os.environ.get("CHECK_SLOTS"):
        slots = [s.strip() for s in os.environ["CHECK_SLOTS"].split(",") if s.strip()]
    dry = args.dry_run or engine.env("DRY_RUN", "0") == "1"
    force = args.force or engine.env("FORCE_CHECK", "0") == "1"

    try:
        run(slots, args.date or os.environ.get("CHECK_DATE"), dry, force)
    except Exception as e:
        import traceback
        log("异常:", traceback.format_exc())
        try:
            engine.push_bark("打卡监控·检测异常", str(e), "critical")
        except Exception:
            pass
        save_result({"error": str(e), "run_at": engine.now_local().strftime("%Y-%m-%d %H:%M:%S")})
        sys.exit(1)


if __name__ == "__main__":
    main()
