# KQMonitor iOS App · Xcode 组装与安装说明（自包含版 v2）

## 一个重要变化：不再需要任何后端 / 云函数 / 填 key

v2 把原来跑在后端 Python 的**全部逻辑用 Swift 重写、内嵌进 App**：

- 登录 BYD、AES-CBC 加密、查 `getindexdata` → `BYDService.swift`（App 内直接跑）
- 账号密码保存 → 本机 **Keychain**（不上传任何服务器）
- 配置保存 → 本机 UserDefaults
- 打卡窗口判定、节假日跳过 → App 内
- 到点提醒 → iOS **本地通知**（系统调度，App 被杀也照常响）

**你不需要电脑、不需要后端、不需要云函数、不需要在腾讯云/蒲公英填任何 key。** 装到 iPhone 上，在 App 里填账号密码就能用。

## 这个 App 能做什么

- **看板**：点「立即检查」，App 自己登录 BYD 查今日打卡，按三组班次窗口显示已打/未打。
- **配置**：在 App 里填工号密码（存 Keychain，眼睛图标显隐）、Bark key（可选）、提醒方式、节假日规则、班次窗口与提醒时刻。
- **提醒**：到点由 iOS 本地通知提醒（必达）；可选叠加 Bark 强提醒、企业微信/钉钉/飞书机器人。
- **自检**：一键体检账号/登录/查询/节假日/通知权限。
- **关于**：查看工作原理、清除本机数据。

## 关于"后台不被杀"和"没打卡才提醒"——必须理解的能力边界

这是 iOS 的硬限制，我把话说透：

| 你想要的效果 | 能不能做到 | 靠什么 |
|---|---|---|
| 到点准时提醒（8:28/12:10/17:50） | ✅ 能，必达 | iOS 本地通知，系统调度，App 被杀也响 |
| 打开 App / 点「立即检查」时查出打没打卡 | ✅ 能 | App 内嵌 BYD 查询引擎 |
| 提醒里带上"你今天到底打没打卡"的实时判断 | ⚠️ 部分 | 打开 App 触发检查时，判断结果可即时推送；纯到点提醒是静态内容 |
| App 在后台自己定时登录 BYD、发现没打才推 | ❌ 做不到 | iOS 禁止 App 后台常驻联网，谁的纯 App 都做不到 |

**结论**：纯 iOS App 能保证"到点提醒必达"和"你打开就能查"。若你要"后台自动查、没打才推、带实时状态"，那必须有云端值守——但那已不是纯 App，需要服务器，就是之前那条路。你要纯 App，就接受"到点提醒 + 自己打开查"这个组合——这是 iOS 上最可靠的形态。

## 文件清单（15 个 .swift + Info.plist）

```
KQMonitorApp/
├── KQMonitorApp.swift          App 入口 + 通知授权 + 前台续期（读本地配置，30分钟节流）
├── Models.swift                数据模型 + AppState（启动从本地加载）
├── BYDService.swift            ★核心 内嵌 BYD 引擎：AES-CBC(CommonCrypto)+登录+查打卡+判定
├── LocalStore.swift            ★新增 本地存储：Keychain 存密码 + UserDefaults 存配置 + 节假日表
├── LocalBackend.swift          ★新增 本地后端：与旧 API 同签名，全部本地完成
├── ExternalChannels.swift      ★新增 Bark / 群机器人 webhook 本地发送
├── NotificationScheduler.swift 本地通知调度器 + fireNow 即时通知
├── ContentView.swift           TabView（看板/配置/自检/关于）
├── StatusView.swift            看板页（本地查询）
├── ConfigView.swift            配置页（账号显隐/提醒方式/节假日/班次）
├── BotConfigView.swift         群机器人配置（企微/钉钉/飞书）
├── DoctorView.swift            自检页
├── ShiftEditView.swift         班次编辑
├── ServerView.swift            「关于」页（自包含说明 + 清除数据）
├── APIService.swift            已废弃（保留沿革说明，无代码）
└── Info.plist                  允许任意网络加载（BYD 自签证书 + Bark HTTP 需要）
```

## 组装步骤（在 Mac 上操作）

### 1. 最快方式：用 project.yml 一键生成工程（推荐）

```bash
brew install xcodegen
cd kq_ios
xcodegen generate -s project.yml        # 生成 KQMonitor.xcodeproj
open KQMonitor.xcodeproj
```

### 2. 或手动新建 Xcode 工程

1. Xcode → `File` → `New` → `Project` → **iOS App** → Product Name `KQMonitor`，Interface **SwiftUI**，Language **Swift**。
2. 删除自动生成的 `KQMonitorApp.swift`、`ContentView.swift`。
3. 把 `KQMonitorApp/` 下**全部 15 个 .swift** 拖进工程（勾选 Copy items，确认 Target Membership）。
4. 用本目录 `Info.plist` 覆盖工程的 Info.plist（或 Target → Build Settings → `Info.plist File` 指向它）。

### 3. 配置签名

1. Target → `Signing & Capabilities` → 勾 `Automatically manage signing`，Team 选你的 Apple ID。
2. Bundle Identifier 改成唯一值，如 `com.yourname.kqmonitor`。
3. iPhone 数据线连 Mac，设备上信任此电脑。

### 4. 编译安装

选连接的 iPhone → `Cmd + R`。首次在 iPhone 设置 → 通用 → VPN与设备管理 里信任证书。

免费 Apple ID 签名 7 天过期需重装（可用 NB助手等手机端续签工具免电脑续期）；正式长期分发需付费开发者账号或 TestFlight。

## 首次使用

1. 打开 App → 「配置」页 → 填**工号 + 密码**（只存本机钥匙串）、提醒方式、节假日 → 保存。
2. 核对三组默认班次（上班 07:30~08:30/提醒 08:28、午间 12:00~13:00/提醒 12:10、下班 17:30~18:00/提醒 17:50），可点班次修改。
3. 点「同步本地通知到 iPhone」→ 授权通知（要强制响铃/闪频勾选 Critical Alerts）。
4. 「看板」页 → 点「立即检查」验证能否查出今日打卡（这一步会真实登录你的 BYD 账号）。
5. （可选）填 Bark key 叠加强提醒；群机器人页填 webhook。
6. 「自检」页 → 体检，确认全绿。

## 手机端一次性系统设置

- **强制响铃**：App 请求时勾选「临界警报」；或 设置 → 通知 → KQMonitor → 开「临界警报」。
- **闪频**：设置 → 辅助功能 → 音频/视觉 → 开「LED 闪烁以示提醒」（系统级，任何通知都闪）。
- **模拟来电**：捷径App建名为「模拟来电」的快捷指令；需点一下通知才跳转（iOS 限制）。

## 验证加密一致性（可选，在 Xcode 里跑）

`BYDService.selftest()` 会打印 AES 密文并与 Python(pycryptodome) 标准向量比对：
- 明文 `{"empid":"12345"}` 应得密文 `z6aBY9ViA93f9Jv+NAd0hwcQtChWkN1dMWSZ6BPvMfA=`
- "与 Python 向量一致: true" 即表示 Swift 与后端加密完全等价，接口能通。

## 前提与限制

1. **本机无法编译验证**：在 Windows 交付源码，已做括号/API/符号静态检查，但需在 Mac + Xcode 编译确认。Xcode 报任何错误，把报错发我修正。
2. **CommonCrypto**：`import CommonCrypto` 用系统内置 module（Xcode 10.2+ 直接可用），无需 bridging header。
3. **本地通知滚动 30 天**：每 30 天至少打开一次 App 自动续期。
4. **后台边界**：见上方能力边界表——纯 App 做不到后台自动查打卡。
5. **账号密码安全**：只存本机 Keychain（`kSecAttrAccessibleWhenUnlockedThisDeviceOnly`，不进 iCloud、不备份）；App 不上传任何配置。
