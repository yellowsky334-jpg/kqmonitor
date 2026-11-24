# 云端定时检测日志

运行编号：32
触发方式：schedule / 35 0 * * *
检查班次：morning
运行时刻（UTC）：2026-11-24 01:49:55
退出码：0

```text
[KQ-CHECK] 登录成功，今日打卡记录数: 0 记录: []
[KQ-CHECK] 上班打卡 未打卡，推送结果: {'ok': True, 'detail': '{"code":200,"message":"success","timestamp":1795484995}'} {'ok': False, 'detail': 'no webhook'}
[KQ-CHECK] 完成: {"date": "2026-11-24", "run_at": "2026-11-24 09:49:47", "dry_run": false, "results": [{"slot": "morning", "shift": "上班打卡", "punched": false, "note": "窗口 07:30~08:30 未打卡，已推送提醒", "bark": {"ok": true, "detail": "{\"code\":200,\"message\":\"success\",\"timestamp\":1795484995}"}, "webhook": {"ok": false, "detail": "no webhook"}}], "skipped": false}
```

## 结构化结果
```json
{
  "date": "2026-11-24",
  "run_at": "2026-11-24 09:49:47",
  "dry_run": false,
  "results": [
    {
      "slot": "morning",
      "shift": "上班打卡",
      "punched": false,
      "note": "窗口 07:30~08:30 未打卡，已推送提醒",
      "bark": {
        "ok": true,
        "detail": "{\"code\":200,\"message\":\"success\",\"timestamp\":1795484995}"
      },
      "webhook": {
        "ok": false,
        "detail": "no webhook"
      }
    }
  ],
  "skipped": false
}```
