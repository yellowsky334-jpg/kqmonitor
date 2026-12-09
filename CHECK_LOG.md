# 云端定时检测日志

运行编号：126
触发方式：schedule / 55 9 * * *
检查班次：evening
运行时刻（UTC）：2026-12-09 11:29:55
退出码：0

```text
[KQ-CHECK] 登录成功，今日打卡记录数: 0 记录: []
[KQ-CHECK] 下班打卡 未打卡，推送结果: {'ok': True, 'detail': '{"code":200,"message":"success","timestamp":1796815795}'} {'ok': False, 'detail': 'no webhook'}
[KQ-CHECK] 完成: {"date": "2026-12-09", "run_at": "2026-12-09 19:29:50", "dry_run": false, "results": [{"slot": "evening", "shift": "下班打卡", "punched": false, "note": "窗口 17:30~18:00 未打卡，已推送提醒", "bark": {"ok": true, "detail": "{\"code\":200,\"message\":\"success\",\"timestamp\":1796815795}"}, "webhook": {"ok": false, "detail": "no webhook"}}], "skipped": false}
```

## 结构化结果
```json
{
  "date": "2026-12-09",
  "run_at": "2026-12-09 19:29:50",
  "dry_run": false,
  "results": [
    {
      "slot": "evening",
      "shift": "下班打卡",
      "punched": false,
      "note": "窗口 17:30~18:00 未打卡，已推送提醒",
      "bark": {
        "ok": true,
        "detail": "{\"code\":200,\"message\":\"success\",\"timestamp\":1796815795}"
      },
      "webhook": {
        "ok": false,
        "detail": "no webhook"
      }
    }
  ],
  "skipped": false
}```
