# 云端定时检测日志

运行编号：73
触发方式：schedule / 25 10 * * *
检查班次：evening
运行时刻（UTC）：2026-11-30 11:31:57
退出码：0

```text
[KQ-CHECK] 登录成功，今日打卡记录数: 3 记录: [('08:03', '工业园打卡'), ('12:10', '工业园打卡'), ('17:49', '工业园打卡')]
[KQ-CHECK] 下班打卡 已打卡 [{'time': '17:49', 'location': '工业园打卡'}]
[KQ-CHECK] 完成: {"date": "2026-11-30", "run_at": "2026-11-30 19:31:53", "dry_run": false, "results": [{"slot": "evening", "shift": "下班打卡", "punched": true, "note": "窗口 17:30~18:00 已打卡 [{'time': '17:49', 'location': '工业园打卡'}]", "hits": [{"time": "17:49", "location": "工业园打卡"}]}], "skipped": false}
```

## 结构化结果
```json
{
  "date": "2026-11-30",
  "run_at": "2026-11-30 19:31:53",
  "dry_run": false,
  "results": [
    {
      "slot": "evening",
      "shift": "下班打卡",
      "punched": true,
      "note": "窗口 17:30~18:00 已打卡 [{'time': '17:49', 'location': '工业园打卡'}]",
      "hits": [
        {
          "time": "17:49",
          "location": "工业园打卡"
        }
      ]
    }
  ],
  "skipped": false
}```
