# 云端定时检测日志

运行编号：133
触发方式：schedule / 25 10 * * *
检查班次：evening
运行时刻（UTC）：2026-12-10 12:02:24
退出码：0

```text
[KQ-CHECK] 登录成功，今日打卡记录数: 3 记录: [('08:24', '工业园打卡'), ('12:17', '工业园打卡'), ('17:53', '工业园打卡')]
[KQ-CHECK] 下班打卡 已打卡 [{'time': '17:53', 'location': '工业园打卡'}]
[KQ-CHECK] 完成: {"date": "2026-12-10", "run_at": "2026-12-10 20:02:21", "dry_run": false, "results": [{"slot": "evening", "shift": "下班打卡", "punched": true, "note": "窗口 17:30~18:00 已打卡 [{'time': '17:53', 'location': '工业园打卡'}]", "hits": [{"time": "17:53", "location": "工业园打卡"}]}], "skipped": false}
```

## 结构化结果
```json
{
  "date": "2026-12-10",
  "run_at": "2026-12-10 20:02:21",
  "dry_run": false,
  "results": [
    {
      "slot": "evening",
      "shift": "下班打卡",
      "punched": true,
      "note": "窗口 17:30~18:00 已打卡 [{'time': '17:53', 'location': '工业园打卡'}]",
      "hits": [
        {
          "time": "17:53",
          "location": "工业园打卡"
        }
      ]
    }
  ],
  "skipped": false
}```
