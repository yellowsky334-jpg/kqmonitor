# 云端定时检测日志

运行编号：252
触发方式：schedule / 55 9 * * *
检查班次：evening
运行时刻（UTC）：2026-12-30 17:20:39
退出码：0

```text
[KQ-CHECK] 登录失败: {'code': '1', 'msg': '登录失败，原因：账号或密码错误，可尝试点找回密码重置', 'detailCode': '0'}
```

## 结构化结果
```json
{
  "date": "2026-12-31",
  "run_at": "2026-12-31 01:20:36",
  "dry_run": false,
  "results": [],
  "skipped": false,
  "error": "登录失败: {'code': '1', 'msg': '登录失败，原因：账号或密码错误，可尝试点找回密码重置', 'detailCode': '0'}"
}```
