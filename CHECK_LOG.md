# 云端定时检测日志

运行编号：157
触发方式：schedule / 25 10 * * *
检查班次：evening
运行时刻（UTC）：2026-12-14 12:13:03
退出码：0

```text
[KQ-CHECK] 登录成功，今日打卡记录数: 3 记录: [('08:19', '工业园打卡'), ('12:01', '工业园打卡'), ('17:55', '工业园打卡')]
[KQ-CHECK] 下班打卡 已打卡 [{'time': '17:55', 'location': '工业园打卡'}]
[KQ-CHECK] 完成: {"date": "2026-12-14", "run_at": "2026-12-14 20:12:58", "dry_run": false, "results": [{"slot": "evening", "shift": "下班打卡", "punched": true, "note": "窗口 17:30~18:00 已打卡 [{'time': '17:55', 'location': '工业园打卡'}]", "hits": [{"time": "17:55", "location": "工业园打卡"}]}], "skipped": false}
```

## 结构化结果
```json
{
  "date": "2026-12-14",
  "run_at": "2026-12-14 20:12:58",
  "dry_run": false,
  "results": [
    {
      "slot": "evening",
      "shift": "下班打卡",
      "punched": true,
      "note": "窗口 17:30~18:00 已打卡 [{'time': '17:55', 'location': '工业园打卡'}]",
      "hits": [
        {
          "time": "17:55",
          "location": "工业园打卡"
        }
      ]
    }
  ],
  "skipped": false
}```
