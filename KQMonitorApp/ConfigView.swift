import SwiftUI
import UserNotifications

struct ConfigView: View {
    @EnvironmentObject var app: AppState
    @State private var username = ""
    @State private var password = ""
    @State private var showPassword = false
    @State private var barkKey = ""
    @State private var barkServer = "https://api.day.app"
    @State private var sound = "alarm"
    @State private var policyConfirm = true
    // 全局提醒方式（所有班次通用，与后端 reminder.methods 打通）
    @State private var methodRing = true
    @State private var methodForced = false
    @State private var methodFlash = false
    @State private var methodFakeCall = false
    @State private var catchupMinutes = 55
    // 节假日
    @State private var skipHoliday = true
    @State private var skipWeekend = true
    @State private var saving = false
    @State private var showAddShift = false
    @State private var showBotConfig = false

    private let methodLabels: [(key: String, title: String, desc: String)] = [
        ("ring", "响铃", "普通通知横幅 + 声音"),
        ("forced", "强制响铃", "突破静音/专注，需临界警报授权"),
        ("flash", "闪频提醒", "静音 + 系统 LED 闪烁"),
        ("fakecall", "模拟来电", "点通知跳转 CallKit 来电界面"),
    ]

    var body: some View {
        NavigationStack {
            Form {
                accountSection
                barkSection
                methodSection
                holidaySection
                botSection
                shiftsSection
                actionSection
            }
            .navigationTitle("配置")
            .task { await load() }
            .sheet(isPresented: $showAddShift) {
                ShiftEditView(shift: Shift()) { newShift in
                    var shifts = app.config?.shifts ?? []
                    shifts.append(newShift)
                    Task { await save(shifts: shifts) }
                }
            }
            .sheet(isPresented: $showBotConfig) {
                BotConfigView(bot: app.config?.bot ?? BotConfig()) { newBot in
                    Task { await save(bot: newBot) }
                }
            }
            .alert("错误", isPresented: Binding(
                get: { app.errorMessage != nil },
                set: { if !$0 { app.errorMessage = nil } }
            )) {
                Button("好", role: .cancel) {}
            } message: { Text(app.errorMessage ?? "") }
        }
    }

    // MARK: - 账号（密码显隐，借鉴安卓 v4.1）
    var accountSection: some View {
        Section {
            TextField("工号", text: $username)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
            HStack {
                Group {
                    if showPassword {
                        TextField("密码（留空表示不修改）", text: $password)
                    } else {
                        SecureField("密码（留空表示不修改）", text: $password)
                    }
                }
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                Button {
                    showPassword.toggle()
                } label: {
                    Image(systemName: showPassword ? "eye.slash" : "eye")
                        .foregroundStyle(.secondary)
                }
                .buttonStyle(.plain)
            }
            Toggle("已同意隐私政策（policyConfirm）", isOn: $policyConfirm)
            if let cred = app.config?.credential {
                HStack {
                    Label(cred.passwordSet ? "密码已保存" : "尚未设置密码",
                          systemImage: cred.passwordSet ? "checkmark.circle.fill" : "exclamationmark.circle")
                    Spacer()
                    if cred.hasToken { Text("登录态有效").font(.caption).foregroundStyle(.green) }
                }
                .font(.caption).foregroundStyle(.secondary)
            }
        } header: {
            Text("打卡账号")
        } footer: {
            Text("账号密码只存本机钥匙串（Keychain），不上传任何服务器。修改账号后会自动重新登录，无需手动操作。")
        }
    }

    // MARK: - Bark
    var barkSection: some View {
        Section {
            TextField("设备 key", text: $barkKey)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
            TextField("服务器", text: $barkServer)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .keyboardType(.URL)
            TextField("铃声", text: $sound)
                .textInputAutocapitalization(.never)
        } header: {
            Text("Bark 推送")
        } footer: {
            Text("key 是 Bark App 首页 https://api.day.app/ 后面那串。留空则 Bark 通道只打印不发送。")
        }
    }

    // MARK: - 全局提醒方式（打通 reminder.methods）
    var methodSection: some View {
        Section {
            Toggle("响铃", isOn: $methodRing)
            Toggle("强制响铃", isOn: $methodForced)
            Toggle("闪频提醒", isOn: $methodFlash)
            Toggle("模拟来电", isOn: $methodFakeCall)
            Stepper("补触发回看 \(catchupMinutes) 分钟", value: $catchupMinutes, in: 5...120, step: 5)
        } header: {
            Text("提醒方式（所有班次通用）")
        } footer: {
            Text("强制响铃/闪频需 Critical Alerts 授权；闪频的 LED 灯光由系统辅助功能开关控制。补触发配合 15 分钟定时，保证任意提醒时刻最多晚 15 分钟必命中。")
        }
    }

    // MARK: - 节假日
    var holidaySection: some View {
        Section {
            Toggle("跳过法定节假日", isOn: $skipHoliday)
            Toggle("跳过周末", isOn: $skipWeekend)
        } header: {
            Text("节假日")
        } footer: {
            Text("默认跳过周末/法定节假日；调休补班日照常提醒。内置 2026 放假 33 天/补班 6 天，可在配置中追加特殊安排。")
        }
    }

    // MARK: - 群机器人入口
    var botSection: some View {
        Section {
            NavigationLink {
                BotConfigView(bot: app.config?.bot ?? BotConfig()) { newBot in
                    Task { await save(bot: newBot) }
                }
            } label: {
                HStack {
                    Image(systemName: "paperplane.circle.fill")
                        .foregroundStyle(.blue)
                    VStack(alignment: .leading, spacing: 2) {
                        Text("群机器人推送")
                        Text(botSummary)
                            .font(.caption).foregroundStyle(.secondary)
                    }
                }
            }
        } footer: {
            Text("企业微信/钉钉/飞书 webhook，独立于 Bark 的兜底通道（借鉴安卓项目）。")
        }
    }

    var botSummary: String {
        guard let bot = app.config?.bot else { return "未配置" }
        if bot.enabled && !bot.webhook.isEmpty {
            return "\(bot.platformLabel) · 已启用"
        }
        return "未启用"
    }

    // MARK: - 班次窗口
    var shiftsSection: some View {
        Section {
            ForEach(app.config?.shifts ?? []) { shift in
                NavigationLink {
                    ShiftEditView(shift: shift) { edited in
                        var shifts = app.config?.shifts ?? []
                        if let idx = shifts.firstIndex(where: { $0.name == shift.name }) {
                            shifts[idx] = edited
                        }
                        Task { await save(shifts: shifts) }
                    }
                } label: {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(shift.name).font(.body)
                        Text("\(shift.start) ~ \(shift.end) · 提醒 \(shift.remindTimes.joined(separator: "、"))")
                            .font(.caption).foregroundStyle(.secondary)
                    }
                }
            }
            Button("添加班次") { showAddShift = true }
            Button("同步本地通知到 iPhone") { scheduleLocalNotifications() }
        } header: {
            Text("班次窗口与提醒时刻")
        }
    }

    var actionSection: some View {
        Section {
            Button("测试通知（全通道）") { Task { await testNotify() } }
            Button("测试登录并查询打卡") { Task { await relogin() } }
            if saving { ProgressView() }
        }
    }

    // MARK: - 加载 / 保存
    func load() async {
        do {
            let cfg = try await LocalBackend.shared.getConfig(base: app.serverURL)
            app.config = cfg
            username = cfg.credential.username
            barkKey = cfg.bark.deviceKey
            barkServer = cfg.bark.server
            sound = cfg.bark.sound
            let methods = Set(cfg.reminder.methods)
            methodRing = methods.contains("ring")
            methodForced = methods.contains("forced")
            methodFlash = methods.contains("flash")
            methodFakeCall = methods.contains("fakecall")
            catchupMinutes = cfg.reminder.catchupMinutes > 0 ? cfg.reminder.catchupMinutes : 55
            skipHoliday = cfg.holiday.skipHoliday
            skipWeekend = cfg.holiday.skipWeekend
        } catch { app.errorMessage = error.localizedDescription }
    }

    /// 统一的保存入口：可按需要只更新某几段，其余从当前状态带上。
    func save(shifts: [Shift]? = nil, bot: BotConfig? = nil) async {
        saving = true; defer { saving = false }

        var methods: [String] = []
        if methodRing { methods.append("ring") }
        if methodForced { methods.append("forced") }
        if methodFlash { methods.append("flash") }
        if methodFakeCall { methods.append("fakecall") }
        if methods.isEmpty { methods = ["ring"] }

        var payload: [String: Any] = [
            "bark": ["device_key": barkKey, "server": barkServer, "sound": sound],
            "reminder": ["methods": methods, "catchup_minutes": catchupMinutes],
            "holiday": ["skip_holiday": skipHoliday, "skip_weekend": skipWeekend],
        ]
        if !username.isEmpty {
            var cred: [String: Any] = ["username": username]
            if !password.isEmpty { cred["password"] = password }
            payload["credential"] = cred
        }
        if let shifts = shifts {
            payload["shifts"] = shifts.map { encodeShift($0) }
        }
        if let bot = bot {
            payload["bot"] = [
                "enabled": bot.enabled, "platform": bot.platform,
                "webhook": bot.webhook, "secret": bot.secret,
                "name": bot.name, "crazy": bot.crazy,
            ]
            // bot 通道开关与 bot.enabled 保持一致
            payload["channels"] = ["bot": ["enabled": bot.enabled]]
        }
        do {
            app.config = try await LocalBackend.shared.updateConfig(base: app.serverURL, payload: payload)
            password = ""
            showToast(app, "配置已保存")
            scheduleLocalNotifications()
        } catch { app.errorMessage = error.localizedDescription }
    }

    func encodeShift(_ s: Shift) -> [String: Any] {
        [
            "name": s.name, "start": s.start, "end": s.end, "days": s.days,
            "remind_times": s.remindTimes,
            "in_window_remind": s.inWindowRemind, "overdue_remind": s.overdueRemind,
        ]
    }

    func testNotify() async {
        do {
            let r = try await LocalBackend.shared.testNotify(base: app.serverURL)
            showToast(app, "通知结果：\(r.results ?? (r.ok ? "已发送" : "失败"))")
        } catch { app.errorMessage = error.localizedDescription }
    }

    func relogin() async {
        do {
            let r = try await LocalBackend.shared.login(base: app.serverURL)
            showToast(app, r.ok ? "登录成功" : (r.message ?? "登录失败"))
            await load()
        } catch { app.errorMessage = error.localizedDescription }
    }

    /// 把提醒时刻注册为 iPhone 本地通知，交给 iOS 系统调度。
    func scheduleLocalNotifications() {
        guard let cfg = app.config else {
            app.errorMessage = "配置尚未加载，请稍候重试"
            return
        }
        let needsCritical = cfg.reminder.methods.contains("forced") || cfg.reminder.methods.contains("flash")
        // ConfigView 是 struct，不能用 weak self；先取出环境对象引用（class）再捕获，避免 struct 逃逸捕获歧义。
        let appRef = app
        NotificationScheduler.shared.requestAuthorization(includeCritical: needsCritical) { granted in
            if !granted {
                DispatchQueue.main.async { appRef.errorMessage = "未获得通知权限，请在设置中开启" }
                return
            }
            let shiftDicts: [[String: Any]] = cfg.shifts.map { s in
                [
                    "name": s.name, "start": s.start, "end": s.end, "days": s.days,
                    "remind_times": s.remindTimes, "overdue_remind": s.overdueRemind,
                ]
            }
            NotificationScheduler.shared.reschedule(
                shifts: shiftDicts,
                methods: cfg.reminder.methods,
                holiday: cfg.holiday.asDict()
            ) { count in
                DispatchQueue.main.async {
                    showToast(appRef, "已注册 \(count) 条本地提醒（未来30天）")
                }
            }
        }
    }
}
