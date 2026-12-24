# 云端定时检测日志

运行编号：217
触发方式：schedule / 25 10 * * *
检查班次：evening
运行时刻（UTC）：2026-12-24 17:23:28
退出码：0

```text
[KQ-CHECK] 登录失败: {'code': '1', 'msg': '登录失败，原因：账号或密码错误，可尝试点找回密码重置', 'detailCode': '0'}
```

## 结构化结果
```json
{
  "date": "2026-12-25",
  "run_at": "2026-12-25 01:23:24",
  "dry_run": false,
  "results": [],
  "skipped": false,
  "error": "登录失败: {'code': '1', 'msg': '登录失败，原因：账号或密码错误，可尝试点找回密码重置', 'detailCode': '0'}"
}```
