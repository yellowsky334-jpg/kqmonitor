import SwiftUI

/// 群机器人配置页（借鉴安卓项目 v4.3/v4.4）。
/// 企业微信 / 钉钉 / 飞书三选一，纯 HTTP webhook，是 Bark 之外唯一独立的兜底通道。
struct BotConfigView: View {
    @Environment(\.dismiss) var dismiss
    @EnvironmentObject var app: AppState
    @State var bot: BotConfig
    @State private var testing = false
    @State private var testResult = ""
    let onSave: (BotConfig) -> Void

    private let platforms = BotConfig.platforms
    private let platformLabels = BotConfig.platformLabels

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Picker("平台", selection: $bot.platform) {
                        ForEach(platforms, id: \.self) { p in
                            Text(platformLabels[p] ?? p).tag(p)
                        }
                    }
                    .pickerStyle(.segmented)

                    Toggle("启用群机器人推送", isOn: $bot.enabled)
                } header: {
                    Text("目标平台")
                } footer: {
                    Text("群机器人不依赖 iPhone 与 APNs，Bark 收不到时它照常送达。填好 webhook 后打开开关即可。")
                }

                Section("Webhook 地址") {
                    TextField("https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=...",
                              text: $bot.webhook)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .keyboardType(.URL)

                    if bot.platform == "feishu" {
                        SecureField("签名密钥 secret（飞书必填）", text: $bot.secret)
                        Text("飞书自定义机器人开启签名校验时必填，否则消息会被拒。")
                            .font(.caption).foregroundStyle(.secondary)
                    }

                    TextField("机器人显示名", text: $bot.name)
                }

                Section {
                    Toggle("疯狂提醒（1 秒 1 条 ×10）", isOn: $bot.crazy)
                    Text("容易触发企业 IM 限流，且对打卡提醒属骚扰，默认关闭。")
                        .font(.caption).foregroundStyle(.secondary)
                } header: {
                    Text("高级")
                }

                Section {
                    platformGuide
                } header: {
                    Text("如何获取 Webhook")
                }

                Section {
                    Button {
                        Task { await test() }
                    } label: {
                        HStack {
                            Text("发送测试消息")
                            Spacer()
                            if testing { ProgressView() }
                        }
                    }
                    .disabled(bot.webhook.isEmpty || testing)
                    if !testResult.isEmpty {
                        Text(testResult)
                            .font(.caption)
                            .foregroundStyle(testResult.hasPrefix("✅") ? .green : .orange)
                    }
                } footer: {
                    Text("钉钉若开了「自定义关键词」安全设置，请把「打卡」加入关键词，否则消息被拒。")
                }
            }
            .navigationTitle("群机器人配置")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") {
                        onSave(bot)
                        dismiss()
                    }
                    .disabled(bot.webhook.isEmpty)
                }
            }
        }
    }

    @ViewBuilder
    var platformGuide: some View {
        switch bot.platform {
        case "dingtalk":
            Text("钉钉群 → 群设置 → 智能群助手 → 添加机器人 → 自定义 → 复制 Webhook 地址。若开「自定义关键词」，需含「打卡」。")
        case "feishu":
            Text("飞书群 → 设置 → 群机器人 → 添加自定义机器人 → 复制 Webhook 地址，并记下签名密钥填到上方。")
        default:
            Text("企业微信群 → 群设置 → 群机器人 → 添加 → 复制 Webhook 地址。")
        }
    }

    func test() async {
        guard app.isConfigured else {
            testResult = "❌ 请先保存配置"
            return
        }
        // 先把当前编辑值保存到本机，再测试最新配置
        var payload: [String: Any] = ["bot": [
            "enabled": bot.enabled,
            "platform": bot.platform,
            "webhook": bot.webhook,
            "secret": bot.secret,
            "name": bot.name,
        ]]
        do {
            _ = try await LocalBackend.shared.updateConfig(base: app.serverURL, payload: payload)
            testing = true
            let r = try await LocalBackend.shared.testBot(base: app.serverURL)
            testing = false
            if r.ok {
                testResult = "✅ 发送成功（\(r.platform ?? bot.platform)）"
            } else {
                testResult = "❌ \(r.error ?? r.detail ?? "发送失败")"
            }
        } catch {
            testing = false
            testResult = "❌ \(error.localizedDescription)"
        }
    }
}
