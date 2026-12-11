# 云端定时检测日志

运行编号：134
触发方式：schedule / 35 0 * * *
检查班次：morning
运行时刻（UTC）：2026-12-11 02:15:42
退出码：0

```text
[KQ-CHECK] 登录成功，今日打卡记录数: 1 记录: [('08:59', '工业园打卡')]
[KQ-CHECK] 上班打卡 未打卡，推送结果: {'ok': True, 'detail': '{"code":200,"message":"success","timestamp":1796955342}'} {'ok': False, 'detail': 'no webhook'}
[KQ-CHECK] 完成: {"date": "2026-12-11", "run_at": "2026-12-11 10:15:37", "dry_run": false, "results": [{"slot": "morning", "shift": "上班打卡", "punched": false, "note": "窗口 07:30~08:30 未打卡，已推送提醒", "bark": {"ok": true, "detail": "{\"code\":200,\"message\":\"success\",\"timestamp\":1796955342}"}, "webhook": {"ok": false, "detail": "no webhook"}}], "skipped": false}
```

## 结构化结果
```json
{
  "date": "2026-12-11",
  "run_at": "2026-12-11 10:15:37",
  "dry_run": false,
  "results": [
    {
      "slot": "morning",
      "shift": "上班打卡",
      "punched": false,
      "note": "窗口 07:30~08:30 未打卡，已推送提醒",
      "bark": {
        "ok": true,
        "detail": "{\"code\":200,\"message\":\"success\",\"timestamp\":1796955342}"
      },
      "webhook": {
        "ok": false,
        "detail": "no webhook"
      }
    }
  ],
  "skipped": false
}```
