import SwiftUI

struct StatusView: View {
    @EnvironmentObject var app: AppState

    var body: some View {
        NavigationStack {
            Group {
                if !app.isConfigured {
                    ContentUnavailableView("尚未配置账号", systemImage: "person.crop.circle.badge.questionmark",
                                           description: Text("请到「配置」页填写工号和密码，本机即可查询打卡"))
                } else {
                    statusContent
                }
            }
            .navigationTitle("今日打卡")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button { Task { await refresh() } } label: {
                        Label("刷新", systemImage: "arrow.clockwise")
                    }.disabled(app.isLoading)
                }
            }
            .refreshable { await refresh() }
            .onReceive(NotificationCenter.default.publisher(for: UIApplication.didBecomeActiveNotification)) { _ in
                // 借鉴安卓 v4.1：回到前台静默查一次打卡，20 秒冷却防抖。
                Task { await autoSyncIfNeeded() }
            }
            .alert("错误", isPresented: Binding(
                get: { app.errorMessage != nil },
                set: { if !$0 { app.errorMessage = nil } }
            )) {
                Button("好", role: .cancel) {}
            } message: {
                Text(app.errorMessage ?? "")
            }
        }
    }

    var statusContent: some View {
        ScrollView {
            VStack(spacing: 16) {
                if let s = app.status, s.ok {
                    summaryCard(s)
                    ForEach(s.shifts) { shift in shiftCard(shift) }
                } else if let s = app.status, !s.ok {
                    ContentUnavailableView("查询失败", systemImage: "exclamationmark.triangle",
                                           description: Text(s.error ?? "未知错误"))
                } else {
                    ProgressView().padding(.top, 60)
                }

                HStack(spacing: 12) {
                    Button("立即检查并通知") { Task { await check(notify: true) } }
                        .buttonStyle(.borderedProminent)
                    Button("仅刷新状态") { Task { await refresh() } }
                        .buttonStyle(.bordered)
                }
                .disabled(app.isLoading)
                .padding(.top)
            }
            .padding()
        }
        .task {
            if app.status == nil {
                await refresh()
            } else {
                await autoSyncIfNeeded()
            }
        }
    }

    /// 静默自动同步：刷新看板但不弹提示，带 20 秒冷却防抖。
    func autoSyncIfNeeded() async {
        guard app.isConfigured, app.shouldAutoSync() else { return }
        do {
            app.status = try await LocalBackend.shared.getStatus(base: app.serverURL)
            app.lastAutoSync = Date()
        } catch {
            // 静默失败：不影响手动刷新，也不弹错误（可能在非同一 WiFi）。
        }
    }

    func summaryCard(_ s: StatusResult) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Image(systemName: s.allPunched == true ? "checkmark.circle.fill" : "clock.badge.exclamationmark")
                    .foregroundStyle(s.allPunched == true ? .green : .orange)
                    .font(.title2)
                VStack(alignment: .leading) {
                    Text(s.allPunched == true ? "今日已全部打卡" : "今日尚有班次未打卡")
                        .font(.headline)
                    if let q = s.queriedAt {
                        Text("更新于 \(q)").font(.caption).foregroundStyle(.secondary)
                    }
                }
            }
            if let total = s.totalRecords {
                Text("共 \(total) 条打卡记录").font(.caption).foregroundStyle(.secondary)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding()
        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 14))
    }

    func shiftCard(_ shift: ShiftStatus) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text(shift.name).font(.headline)
                Spacer()
                Label(shift.punched ? "已打卡" : "未打卡",
                      systemImage: shift.punched ? "checkmark.circle.fill" : "xmark.circle")
                    .foregroundStyle(shift.punched ? .green : .orange)
                    .font(.subheadline)
            }
            Text("窗口 \(shift.start) ~ \(shift.end)").font(.caption).foregroundStyle(.secondary)
            if !shift.records.isEmpty {
                Divider()
                ForEach(shift.records) { r in
                    HStack {
                        Image(systemName: "clock").font(.caption)
                        Text(r.time).monospacedDigit()
                        Spacer()
                        Text(r.location).font(.caption).foregroundStyle(.secondary)
                    }
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding()
        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 14))
    }

    func refresh() async {
        app.isLoading = true; defer { app.isLoading = false }
        do { app.status = try await LocalBackend.shared.getStatus(base: app.serverURL) }
        catch { app.errorMessage = error.localizedDescription }
    }

    func check(notify: Bool) async {
        app.isLoading = true; defer { app.isLoading = false }
        do {
            app.status = try await LocalBackend.shared.check(base: app.serverURL, notify: notify)
            showToast(app, notify ? "已检查并发送提醒" : "检查完成")
        } catch { app.errorMessage = error.localizedDescription }
    }
}
