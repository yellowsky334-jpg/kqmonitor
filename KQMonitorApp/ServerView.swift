import SwiftUI

/// 「关于」页——本 App 完全自包含，无需任何后端或云函数。
/// 保留此页用于说明工作原理、自检入口与清除本地数据。
struct ServerView: View {
    @EnvironmentObject var app: AppState
    @State private var showClearConfirm = false

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    HStack {
                        Image(systemName: "checkmark.shield.fill").foregroundStyle(.green).font(.title2)
                        VStack(alignment: .leading, spacing: 2) {
                            Text("完全在本机运行").font(.headline)
                            Text("无需电脑、后端或云函数").font(.caption).foregroundStyle(.secondary)
                        }
                    }
                    .padding(.vertical, 4)
                } header: {
                    Text("工作方式")
                } footer: {
                    Text("账号密码只存在这台 iPhone 的钥匙串里。点「立即检查」时，App 自己加密登录 BYD、查询今日打卡， Local 判定后弹提醒。到点提醒由 iOS 系统本地通知调度，即使 App 被杀也照常响。")
                }

                Section("提醒链路") {
                    Label("本地通知（主通道，必达）", systemImage: "bell.badge.fill")
                    Label("Bark 强提醒（可选，配置页填 key 才启用）", systemImage: "waveform.path.ecg")
                    Label("企业微信/钉钉/飞书机器人（可选）", systemImage: "paperplane.fill")
                }

                Section("iOS 的能力边界") {
                    Text("iOS 不允许 App 在后台常驻联网查询，所以“到点是否漏打”的判断发生在你打开 App 或点「立即检查」时；到点提醒本身由系统本地通知保证准时。若你需要真正的“后台自动查、没打才推”，那必须有云端值守——但那已不是纯 App，需另配服务器。")
                        .font(.caption).foregroundStyle(.secondary)
                }

                Section {
                    Button("清除本机账号与配置", role: .destructive) { showClearConfirm = true }
                } footer: {
                    Text("清除后需重新在「配置」页填写工号密码。")
                }
            }
            .navigationTitle("关于")
            .confirmationDialog("确认清除？", isPresented: $showClearConfirm, titleVisibility: .visible) {
                Button("清除全部本地数据", role: .destructive) { clearAll() }
                Button("取消", role: .cancel) {}
            }
        }
    }

    func clearAll() {
        let s = LocalStore.shared
        s.username = ""; s.password = ""; s.barkKey = ""; s.botWebhook = ""; s.botSecret = ""
        s.saveConfig(s.defaultConfig())
        app.config = s.defaultConfig()
        app.status = nil
        NotificationScheduler.shared.clearAll()
        showToast(app, "已清除本地账号与配置")
    }
}
