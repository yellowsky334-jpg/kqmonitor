# 云端定时检测日志

运行编号：97
触发方式：schedule / 25 10 * * *
检查班次：evening
运行时刻（UTC）：2026-12-04 11:24:38
退出码：0

```text
[KQ-CHECK] 登录成功，今日打卡记录数: 2 记录: [('10:11', '工业园打卡'), ('12:15', '工业园打卡')]
[KQ-CHECK] 下班打卡 未打卡，推送结果: {'ok': True, 'detail': '{"code":200,"message":"success","timestamp":1796383478}'} {'ok': False, 'detail': 'no webhook'}
[KQ-CHECK] 完成: {"date": "2026-12-04", "run_at": "2026-12-04 19:24:30", "dry_run": false, "results": [{"slot": "evening", "shift": "下班打卡", "punched": false, "note": "窗口 17:30~18:00 未打卡，已推送提醒", "bark": {"ok": true, "detail": "{\"code\":200,\"message\":\"success\",\"timestamp\":1796383478}"}, "webhook": {"ok": false, "detail": "no webhook"}}], "skipped": false}
```

## 结构化结果
```json
{
  "date": "2026-12-04",
  "run_at": "2026-12-04 19:24:30",
  "dry_run": false,
  "results": [
    {
      "slot": "evening",
      "shift": "下班打卡",
      "punched": false,
      "note": "窗口 17:30~18:00 未打卡，已推送提醒",
      "bark": {
        "ok": true,
        "detail": "{\"code\":200,\"message\":\"success\",\"timestamp\":1796383478}"
      },
      "webhook": {
        "ok": false,
        "detail": "no webhook"
      }
    }
  ],
  "skipped": false
}```
