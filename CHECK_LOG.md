# 云端定时检测日志

运行编号：40
触发方式：schedule / 15 4 * * *
检查班次：noon
运行时刻（UTC）：2026-11-25 05:19:12
退出码：0

```text
[KQ-CHECK] 登录成功，今日打卡记录数: 2 记录: [('10:24', '工业园打卡'), ('12:03', '工业园打卡')]
[KQ-CHECK] 午间打卡 已打卡 [{'time': '12:03', 'location': '工业园打卡'}]
[KQ-CHECK] 完成: {"date": "2026-11-25", "run_at": "2026-11-25 13:19:08", "dry_run": false, "results": [{"slot": "noon", "shift": "午间打卡", "punched": true, "note": "窗口 12:00~13:00 已打卡 [{'time': '12:03', 'location': '工业园打卡'}]", "hits": [{"time": "12:03", "location": "工业园打卡"}]}], "skipped": false}
```

## 结构化结果
```json
{
  "date": "2026-11-25",
  "run_at": "2026-11-25 13:19:08",
  "dry_run": false,
  "results": [
    {
      "slot": "noon",
      "shift": "午间打卡",
      "punched": true,
      "note": "窗口 12:00~13:00 已打卡 [{'time': '12:03', 'location': '工业园打卡'}]",
      "hits": [
        {
          "time": "12:03",
          "location": "工业园打卡"
        }
      ]
    }
  ],
  "skipped": false
}```
