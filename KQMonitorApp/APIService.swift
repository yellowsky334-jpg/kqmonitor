// APIService.swift
//
// 已废弃（自包含版）。
//
// 旧架构里本文件是"遥控器"：所有登录 / AES / 查打卡都在后端 Python，
// App 只通过 HTTP 调后端 /api/*。这导致必须长期运行一个后端（电脑或云函数），
// 也就产生了"填 key / 上云 / 签名"等一连串麻烦。
//
// 自包含版已把它彻底替换为：
//   - BYDService.swift      App 内直接登录 BYD + AES 加密 + 查打卡
//   - LocalStore.swift      账号存 Keychain、配置存 UserDefaults
//   - LocalBackend.swift    提供与旧 APIService 相同的方法签名，但在本地完成全部运算
//   - ExternalChannels.swift  Bark / 群机器人可选推送
//
// 所有 View 已改为调用 LocalBackend.shared。本文件保留仅为说明沿革，无类型定义。
