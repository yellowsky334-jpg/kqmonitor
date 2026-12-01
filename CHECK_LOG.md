# 云端定时检测日志

运行编号：74
触发方式：schedule / 35 0 * * *
检查班次：morning
运行时刻（UTC）：2026-12-01 02:35:35
退出码：0

```text
[KQ-CHECK] 登录成功，今日打卡记录数: 1 记录: [('08:07', '工业园打卡')]
[KQ-CHECK] 上班打卡 已打卡 [{'time': '08:07', 'location': '工业园打卡'}]
[KQ-CHECK] 完成: {"date": "2026-12-01", "run_at": "2026-12-01 10:35:32", "dry_run": false, "results": [{"slot": "morning", "shift": "上班打卡", "punched": true, "note": "窗口 07:30~08:30 已打卡 [{'time': '08:07', 'location': '工业园打卡'}]", "hits": [{"time": "08:07", "location": "工业园打卡"}]}], "skipped": false}
```

## 结构化结果
```json
{
  "date": "2026-12-01",
  "run_at": "2026-12-01 10:35:32",
  "dry_run": false,
  "results": [
    {
      "slot": "morning",
      "shift": "上班打卡",
      "punched": true,
      "note": "窗口 07:30~08:30 已打卡 [{'time': '08:07', 'location': '工业园打卡'}]",
      "hits": [
        {
          "time": "08:07",
          "location": "工业园打卡"
        }
      ]
    }
  ],
  "skipped": false
}```
