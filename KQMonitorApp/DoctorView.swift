import SwiftUI
import UserNotifications

/// 状态自检页（借鉴安卓项目 v1.2 诊断日志 + v1.3 状态自检）。
/// 一键体检：本机链路（凭证/登录/查询/节假日/通道）+ iOS 通知权限。
struct DoctorView: View {
    @EnvironmentObject var app: AppState
    @State private var report: DoctorReport? = nil
    @State private var loading = false
    @State private var pendingCount: Int? = nil
    @State private var notifAuthorized: Bool? = nil

    var body: some View {
        NavigationStack {
            Group {
                if !app.isConfigured {
                    ContentUnavailableView("尚未配置账号", systemImage: "person.crop.circle.badge.questionmark",
                                           description: Text("请到「配置」页填写工号和密码"))
                } else {
                    content
                }
            }
            .navigationTitle("自检")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button { Task { await run() } } label: {
                        Label("体检", systemImage: "arrow.triangle.2.circlepath")
                    }.disabled(loading)
                }
            }
            .task { if report == nil { await run() } }
            .alert("错误", isPresented: Binding(
                get: { app.errorMessage != nil },
                set: { if !$0 { app.errorMessage = nil } }
            )) {
                Button("好", role: .cancel) {}
            } message: { Text(app.errorMessage ?? "") }
        }
    }

    var content: some View {
        ScrollView {
            VStack(spacing: 16) {
                if loading {
                    ProgressView("正在体检…").padding(.top, 60)
                } else if let r = report {
                    summaryCard(r)
                    localSection
                    SectionCard(title: "本机链路自检") {
                        ForEach(r.items) { item in
                            itemRow(item)
                        }
                    }
                    if let t = r.checkedAt {
                        Text("检查时间 \(t)").font(.caption).foregroundStyle(.secondary)
                    }
                } else {
                    ContentUnavailableView("尚未体检", systemImage: "stethoscope",
                                           description: Text("点右上角「体检」开始"))
                }
            }
            .padding()
        }
    }

    func summaryCard(_ r: DoctorReport) -> some View {
        let fails = r.items.filter { $0.state == "fail" }.count
        let warns = r.items.filter { $0.state == "warn" }.count
        return HStack(spacing: 12) {
            Image(systemName: fails == 0 ? "checkmark.shield.fill" : "exclamationmark.shield.fill")
                .font(.title)
                .foregroundStyle(fails == 0 ? .green : .orange)
            VStack(alignment: .leading, spacing: 2) {
                Text(fails == 0 ? "链路正常" : "发现 \(fails) 项异常")
                    .font(.headline)
                Text("警告 \(warns) 项 · 共 \(r.items.count) 项检查")
                    .font(.caption).foregroundStyle(.secondary)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding()
        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 14))
    }

    var localSection: some View {
        SectionCard(title: "iPhone 本地") {
            HStack {
                Label("通知权限", systemImage: "bell.badge")
                Spacer()
                if let ok = notifAuthorized {
                    Text(ok ? "已授权" : "未授权")
                        .foregroundStyle(ok ? .green : .orange)
                } else {
                    Text("未知").foregroundStyle(.secondary)
                }
            }
            HStack {
                Label("已注册提醒", systemImage: "calendar.badge.clock")
                Spacer()
                if let n = pendingCount {
                    Text("\(n) 条（未来30天）").foregroundStyle(n > 0 ? .green : .orange)
                } else {
                    Text("未知").foregroundStyle(.secondary)
                }
            }
            Text("提醒由 iOS 系统调度，App 被冻结/杀死也照常触发。")
                .font(.caption).foregroundStyle(.secondary)
        }
    }

    func itemRow(_ item: DoctorItem) -> some View {
        HStack(alignment: .top, spacing: 10) {
            Image(systemName: stateIcon(item.state))
                .foregroundStyle(stateColor(item.state))
            VStack(alignment: .leading, spacing: 2) {
                Text(item.name).font(.subheadline)
                Text(item.detail).font(.caption).foregroundStyle(.secondary)
            }
            Spacer()
        }
        .padding(.vertical, 4)
    }

    func stateIcon(_ s: String) -> String {
        switch s {
        case "ok": return "checkmark.circle.fill"
        case "warn": return "exclamationmark.triangle.fill"
        case "fail": return "xmark.circle.fill"
        default: return "info.circle.fill"
        }
    }

    func stateColor(_ s: String) -> Color {
        switch s {
        case "ok": return .green
        case "warn": return .orange
        case "fail": return .red
        default: return .secondary
        }
    }

    func run() async {
        loading = true; defer { loading = false }
        do {
            report = try await LocalBackend.shared.doctor(base: app.serverURL)
            await loadLocalInfo()
        } catch { app.errorMessage = error.localizedDescription }
    }

    func loadLocalInfo() async {
        let center = UNUserNotificationCenter.current()
        let settings = await center.notificationSettings()
        notifAuthorized = settings.authorizationStatus == .authorized || settings.authorizationStatus == .provisional
        let requests = await withCheckedContinuation { (cont: CheckedContinuation<[UNNotificationRequest], Never>) in
            center.getPendingNotificationRequests { cont.resume(returning: $0) }
        }
        pendingCount = requests.filter { $0.identifier.hasPrefix("kq:") }.count
    }
}

/// 简单的分组卡片容器（content 用闭包参数，@ViewBuilder 语义最稳妥）
struct SectionCard<Content: View>: View {
    let title: String
    let content: Content
    init(title: String, @ViewBuilder content: () -> Content) {
        self.title = title
        self.content = content()
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title).font(.headline)
            content
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding()
        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 14))
    }
}
