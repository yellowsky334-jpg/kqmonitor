# 云端定时检测日志

运行编号：31
触发方式：schedule / 25 10 * * *
检查班次：evening
运行时刻（UTC）：2026-11-23 11:25:02
退出码：0

```text
[KQ-CHECK] 登录成功，今日打卡记录数: 3 记录: [('07:53', '工业园打卡'), ('12:32', '工业园打卡'), ('18:06', '工业园打卡')]
[KQ-CHECK] 下班打卡 未打卡，推送结果: {'ok': True, 'detail': '{"code":200,"message":"success","timestamp":1795433102}'} {'ok': False, 'detail': 'no webhook'}
[KQ-CHECK] 完成: {"date": "2026-11-23", "run_at": "2026-11-23 19:24:56", "dry_run": false, "results": [{"slot": "evening", "shift": "下班打卡", "punched": false, "note": "窗口 17:30~18:00 未打卡，已推送提醒", "bark": {"ok": true, "detail": "{\"code\":200,\"message\":\"success\",\"timestamp\":1795433102}"}, "webhook": {"ok": false, "detail": "no webhook"}}], "skipped": false}
```

## 结构化结果
```json
{
  "date": "2026-11-23",
  "run_at": "2026-11-23 19:24:56",
  "dry_run": false,
  "results": [
    {
      "slot": "evening",
      "shift": "下班打卡",
      "punched": false,
      "note": "窗口 17:30~18:00 未打卡，已推送提醒",
      "bark": {
        "ok": true,
        "detail": "{\"code\":200,\"message\":\"success\",\"timestamp\":1795433102}"
      },
      "webhook": {
        "ok": false,
        "detail": "no webhook"
      }
    }
  ],
  "skipped": false
}```
