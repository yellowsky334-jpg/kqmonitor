# 云端定时检测日志

运行编号：113
触发方式：schedule / 45 4 * * *
检查班次：noon
运行时刻（UTC）：2026-12-07 05:53:15
退出码：0

```text
[KQ-CHECK] 登录成功，今日打卡记录数: 0 记录: []
[KQ-CHECK] 午间打卡 未打卡，推送结果: {'ok': True, 'detail': '{"code":200,"message":"success","timestamp":1796622795}'} {'ok': False, 'detail': 'no webhook'}
[KQ-CHECK] 完成: {"date": "2026-12-07", "run_at": "2026-12-07 13:53:10", "dry_run": false, "results": [{"slot": "noon", "shift": "午间打卡", "punched": false, "note": "窗口 12:00~13:00 未打卡，已推送提醒", "bark": {"ok": true, "detail": "{\"code\":200,\"message\":\"success\",\"timestamp\":1796622795}"}, "webhook": {"ok": false, "detail": "no webhook"}}], "skipped": false}
```

## 结构化结果
```json
{
  "date": "2026-12-07",
  "run_at": "2026-12-07 13:53:10",
  "dry_run": false,
  "results": [
    {
      "slot": "noon",
      "shift": "午间打卡",
      "punched": false,
      "note": "窗口 12:00~13:00 未打卡，已推送提醒",
      "bark": {
        "ok": true,
        "detail": "{\"code\":200,\"message\":\"success\",\"timestamp\":1796622795}"
      },
      "webhook": {
        "ok": false,
        "detail": "no webhook"
      }
    }
  ],
  "skipped": false
}```
