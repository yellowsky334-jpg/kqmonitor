import Foundation

/// 本地后端——完全取代原来的 HTTP APIService。
///
/// 方法签名与原 APIService 保持一致（base 参数保留但忽略，仅为兼容调用点），
/// 但所有运算都在 App 本地完成：
///   - getConfig / updateConfig  → LocalStore（Keychain + UserDefaults）
///   - getStatus / check         → BYDService 登录查询 + 班次窗口判定
///   - 提醒                       → iOS 本地通知（必达）+ 可选 Bark / 群机器人
/// 账号密码只在内存中传给 BYDService，用完即弃，绝不写文件或上报。
class LocalBackend {
    static let shared = LocalBackend()
    private init() {}

    private let store = LocalStore.shared

    // MARK: - 配置读写

    /// 返回当前本地配置；把 Keychain 中的敏感值注入视图字段供界面回填。
    func getConfig(base: String = "") async throws -> AppConfig {
        var cfg = store.loadConfig()
        cfg.credential = CredentialView(
            username: store.username,
            passwordSet: !store.password.isEmpty,
            osType: "iOS",
            appVersion: "6.3.1",
            hasToken: false
        )
        cfg.bark.deviceKey = store.barkKey
        cfg.bot.webhook = store.botWebhook
        cfg.bot.secret = store.botSecret
        return cfg
    }

    /// 解析 View 传来的 payload 并写入本地存储。
    @discardableResult
    func updateConfig(base: String = "", payload: [String: Any]) async throws -> AppConfig {
        var cfg = store.loadConfig()

        if let bark = payload["bark"] as? [String: Any] {
            if let k = bark["device_key"] as? String { store.barkKey = k }
            if let s = bark["server"] as? String { cfg.bark.server = s }
            if let s = bark["sound"] as? String { cfg.bark.sound = s }
        }
        if let rem = payload["reminder"] as? [String: Any] {
            if let m = rem["methods"] as? [String] { cfg.reminder.methods = m }
            if let c = rem["catchup_minutes"] as? Int { cfg.reminder.catchupMinutes = c }
        }
        if let hol = payload["holiday"] as? [String: Any] {
            if let v = hol["skip_holiday"] as? Bool { cfg.holiday.skipHoliday = v }
            if let v = hol["skip_weekend"] as? Bool { cfg.holiday.skipWeekend = v }
        }
        if let cred = payload["credential"] as? [String: Any] {
            if let u = cred["username"] as? String { store.username = u }
            if let p = cred["password"] as? String, !p.isEmpty { store.password = p }
        }
        if let shiftArr = payload["shifts"] as? [[String: Any]],
           let data = try? JSONSerialization.data(withJSONObject: shiftArr, options: []),
           let shifts = try? JSONDecoder().decode([Shift].self, from: data) {
            cfg.shifts = shifts
        }
        if let bot = payload["bot"] as? [String: Any] {
            if let v = bot["enabled"] as? Bool { cfg.bot.enabled = v }
            if let v = bot["platform"] as? String { cfg.bot.platform = v }
            if let v = bot["webhook"] as? String { store.botWebhook = v }
            if let v = bot["secret"] as? String { store.botSecret = v }
            if let v = bot["name"] as? String { cfg.bot.name = v }
            if let v = bot["crazy"] as? Bool { cfg.bot.crazy = v }
        }

        store.saveConfig(cfg)
        return try await getConfig()
    }

    // MARK: - 打卡查询

    /// 查询今日打卡状态（静默，不发通知）。
    func getStatus(base: String = "") async throws -> StatusResult {
        await performQuery(notify: false)
    }

    /// 查询并在未打卡时发提醒。
    func check(base: String = "", notify: Bool) async throws -> StatusResult {
        await performQuery(notify: notify)
    }

    private func performQuery(notify: Bool) async -> StatusResult {
        let cfg = store.loadConfig()
        let username = store.username
        let password = store.password
        guard !username.isEmpty, !password.isEmpty else {
            return StatusResult(ok: false, date: nil, queriedAt: nil, allPunched: nil,
                                totalRecords: nil, shifts: [], error: "尚未在「配置」页填写工号和密码")
        }

        let records: [BYDService.AttRecord]
        do {
            records = try await BYDService.shared.query(username: username, password: password)
        } catch {
            return StatusResult(ok: false, date: nil, queriedAt: nil, allPunched: nil,
                                totalRecords: nil, shifts: [], error: error.localizedDescription)
        }

        let date = Self.todayKey()
        var shiftStatuses: [ShiftStatus] = []
        var missed: [Shift] = []
        var totalHits = 0

        for shift in cfg.shifts {
            // 只显示今天生效的班次（按 days）
            if !Self.shiftActiveToday(shift, date: date) { continue }
            let result = BYDService.punchedInWindow(records: records, date: date,
                                                    start: shift.start, end: shift.end)
            totalHits += result.hits.count
            let recs = result.hits.map { PunchRecord(time: $0.time, location: $0.location) }
            shiftStatuses.append(ShiftStatus(name: shift.name, start: shift.start, end: shift.end,
                                             punched: result.punched, records: recs))
            if !result.punched { missed.append(shift) }
        }

        let allPunched = missed.isEmpty
        let result = StatusResult(
            ok: true,
            date: date,
            queriedAt: Self.nowHHMMSS(),
            allPunched: allPunched,
            totalRecords: totalHits,
            shifts: shiftStatuses,
            error: nil
        )

        if notify && !allPunched {
            let title = "打卡提醒 · 今日尚有 \(missed.count) 项未打卡"
            let body = missed.map { "\($0.name)（\($0.start)~\($0.end)）" }.joined(separator: "、")
            NotificationScheduler.shared.fireNow(title: title, body: body,
                                                  critical: cfg.reminder.methods.contains("forced") || cfg.reminder.methods.contains("flash"))
            // 可选外部通道（填了才发，不填不影响本地通知必达）
            Task.detached { [self] in
                if !store.barkKey.isEmpty { _ = await BarkSender.send(key: store.barkKey, server: cfg.bark.server, sound: cfg.bark.sound, title: title, body: body) }
                if cfg.bot.enabled && !store.botWebhook.isEmpty {
                    _ = await BotSender.send(platform: cfg.bot.platform, webhook: store.botWebhook,
                                         secret: store.botSecret, name: cfg.bot.name,
                                         crazy: cfg.bot.crazy, title: title, body: body)
                }
            }
        }
        return result
    }

    // MARK: - 测试 / 自检

    /// 测试所有提醒通道（本地通知 + 已填的外部通道）。
    @discardableResult
    func testNotify(base: String = "") async throws -> OkResponse {
        let cfg = store.loadConfig()
        NotificationScheduler.shared.fireNow(
            title: "打卡提醒测试",
            body: "这是一条测试通知，收到即表示提醒通道正常。",
            critical: cfg.reminder.methods.contains("forced") || cfg.reminder.methods.contains("flash")
        )
        var parts: [String] = ["本地通知已发送"]
        if !store.barkKey.isEmpty {
            let ok = await BarkSender.send(key: store.barkKey, server: cfg.bark.server,
                                           sound: cfg.bark.sound, title: "打卡提醒测试", body: "Bark 通道测试")
            parts.append(ok ? "Bark 已发送" : "Bark 发送失败")
        }
        if cfg.bot.enabled && !store.botWebhook.isEmpty {
            let ok = await BotSender.send(platform: cfg.bot.platform, webhook: store.botWebhook,
                                          secret: store.botSecret, name: cfg.bot.name, crazy: false,
                                          title: "打卡提醒测试", body: "群机器人通道测试")
            parts.append(ok ? "机器人已发送" : "机器人发送失败")
        }
        return OkResponse(ok: true, message: parts.joined(separator: " / "), error: nil, results: nil, hasToken: nil)
    }

    /// 单独测试群机器人 webhook。
    func testBot(base: String = "") async throws -> BotTestResponse {
        let cfg = store.loadConfig()
        guard cfg.bot.enabled && !store.botWebhook.isEmpty else {
            return BotTestResponse(ok: false, platform: cfg.bot.platform, detail: "机器人未启用或未填 webhook", error: nil)
        }
        let ok = await BotSender.send(platform: cfg.bot.platform, webhook: store.botWebhook,
                                      secret: store.botSecret, name: cfg.bot.name, crazy: false,
                                      title: "打卡机器人测试", body: "webhook 连通性测试")
        return BotTestResponse(ok: ok, platform: cfg.bot.platform, detail: ok ? "发送成功" : "发送失败", error: nil)
    }

    /// 本地自检：账号、通知权限、待触发通知数、节假日、连通性。
    func doctor(base: String = "") async throws -> DoctorReport {
        var items: [DoctorItem] = []
        items.append(DoctorItem(name: "账号配置", state: store.hasCredentials() ? "ok" : "fail",
                                detail: store.hasCredentials() ? "工号与密码已保存在本机 Keychain" : "请在配置页填写工号和密码"))
        let granted = await NotificationScheduler.shared.authorizationGranted()
        items.append(DoctorItem(name: "通知权限", state: granted ? "ok" : "warn",
                                detail: granted ? "已授权本地通知" : "未授权，请到系统设置开启"))
        let pending = await NotificationScheduler.shared.pendingCountAsync()
        items.append(DoctorItem(name: "已排提醒", state: pending > 0 ? "ok" : "warn",
                                detail: "未来 30 天已注册 \(pending) 条本地提醒"))
        let cfg = store.loadConfig()
        items.append(DoctorItem(name: "节假日", state: "info",
                                detail: "跳过节假日=\(cfg.holiday.skipHoliday) 跳过周末=\(cfg.holiday.skipWeekend)，调休补班日照常提醒"))
        // 连通性：真查一次（不弹通知）
        let status = await performQuery(notify: false)
        items.append(DoctorItem(name: "BYD 查询", state: status.ok ? "ok" : "fail",
                                detail: status.ok ? "查询成功，今日 \(status.totalRecords ?? 0) 条记录" : (status.error ?? "查询失败")))
        return DoctorReport(ok: items.allSatisfy { $0.state != "fail" }, checkedAt: Self.nowHHMMSS(), items: items)
    }

    /// 兼容原调用点：本地无 token 概念，重新查询即等效刷新登录。
    @discardableResult
    func login(base: String = "") async throws -> OkResponse {
        let status = await performQuery(notify: false)
        return OkResponse(ok: status.ok, message: status.ok ? "登录并查询成功" : status.error,
                          error: status.error, results: nil, hasToken: status.ok)
    }

    func health(base: String = "") async throws -> Bool { true }

    func info(base: String = "") async throws -> InfoResponse {
        InfoResponse(ok: true, lanIps: [], hostname: "本机（无需后端）")
    }

    // MARK: - 工具

    private static func todayKey() -> String {
        let f = DateFormatter()
        f.dateFormat = "yyyy-MM-dd"
        f.locale = Locale(identifier: "en_US_POSIX")
        return f.string(from: Date())
    }

    private static func nowHHMMSS() -> String {
        let f = DateFormatter()
        f.dateFormat = "HH:mm:ss"
        return f.string(from: Date())
    }

    private static func shiftActiveToday(_ shift: Shift, date: String) -> Bool {
        guard !shift.days.isEmpty else { return true }
        let f = DateFormatter()
        f.dateFormat = "yyyy-MM-dd"
        f.locale = Locale(identifier: "en_US_POSIX")
        guard let d = f.date(from: date) else { return true }
        let w = Calendar.current.component(.weekday, from: d)
        let key: String
        switch w {
        case 1: key = "Sun"; case 2: key = "Mon"; case 3: key = "Tue"; case 4: key = "Wed"
        case 5: key = "Thu"; case 6: key = "Fri"; case 7: key = "Sat"; default: key = ""
        }
        return shift.days.contains(key)
    }
}
