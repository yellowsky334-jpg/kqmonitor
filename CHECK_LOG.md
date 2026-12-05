# 云端定时检测日志

运行编号：99
触发方式：schedule / 5 1 * * *
检查班次：morning
运行时刻（UTC）：2026-12-05 02:32:13
退出码：0

```text
[KQ-CHECK] 非工作日，跳过: 2026-12-05
```

## 结构化结果
```json
{
  "date": "2026-12-05",
  "run_at": "2026-12-05 10:32:13",
  "dry_run": false,
  "results": [],
  "skipped": true,
  "skip_reason": "非工作日（周末/法定节假日，且非调休补班）"
}```
