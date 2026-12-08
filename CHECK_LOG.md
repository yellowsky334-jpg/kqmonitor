# 云端定时检测日志

运行编号：117
触发方式：schedule / 5 1 * * *
检查班次：morning
运行时刻（UTC）：2026-12-08 02:26:01
退出码：0

```text
[KQ-CHECK] 登录成功，今日打卡记录数: 0 记录: []
[KQ-CHECK] 上班打卡 未打卡，推送结果: {'ok': True, 'detail': '{"code":200,"message":"success","timestamp":1796696761}'} {'ok': False, 'detail': 'no webhook'}
[KQ-CHECK] 完成: {"date": "2026-12-08", "run_at": "2026-12-08 10:25:55", "dry_run": false, "results": [{"slot": "morning", "shift": "上班打卡", "punched": false, "note": "窗口 07:30~08:30 未打卡，已推送提醒", "bark": {"ok": true, "detail": "{\"code\":200,\"message\":\"success\",\"timestamp\":1796696761}"}, "webhook": {"ok": false, "detail": "no webhook"}}], "skipped": false}
```

## 结构化结果
```json
{
  "date": "2026-12-08",
  "run_at": "2026-12-08 10:25:55",
  "dry_run": false,
  "results": [
    {
      "slot": "morning",
      "shift": "上班打卡",
      "punched": false,
      "note": "窗口 07:30~08:30 未打卡，已推送提醒",
      "bark": {
        "ok": true,
        "detail": "{\"code\":200,\"message\":\"success\",\"timestamp\":1796696761}"
      },
      "webhook": {
        "ok": false,
        "detail": "no webhook"
      }
    }
  ],
  "skipped": false
}```
