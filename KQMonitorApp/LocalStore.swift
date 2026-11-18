import Foundation
import Security

/// 本地存储层——彻底取代后端。
/// - 账号 / 密码 / Bark key / webhook 等敏感项存 Keychain（加密、不进沙箱明文）
/// - 班次、提醒方式、节假日规则存 UserDefaults
/// 所有数据只在用户自己的 iPhone 上，App 不上传任何配置到外部服务器。
class LocalStore {
    static let shared = LocalStore()
    private init() {}

    private let defaults = UserDefaults.standard
    private let cfgKey = "kq.local.config.v1"

    // MARK: - Keychain（敏感项）

    private let keychainService = "com.byd.kqmonitor.credentials"

    private func keychainSet(_ value: String, forKey key: String) {
        guard let data = value.data(using: .utf8) else { return }
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: keychainService,
            kSecAttrAccount as String: key,
        ]
        SecItemDelete(query as CFDictionary)
        let add: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: keychainService,
            kSecAttrAccount as String: key,
            kSecValueData as String: data,
            kSecAttrAccessible as String: kSecAttrAccessibleWhenUnlockedThisDeviceOnly,
        ]
        SecItemAdd(add as CFDictionary, nil)
    }

    private func keychainGet(_ key: String) -> String {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: keychainService,
            kSecAttrAccount as String: key,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var item: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &item) == errSecSuccess,
              let data = item as? Data else { return "" }
        return String(data: data, encoding: .utf8) ?? ""
    }

    var username: String {
        get { keychainGet("username") }
        set { keychainSet(newValue, forKey: "username") }
    }
    var password: String {
        get { keychainGet("password") }
        set { keychainSet(newValue, forKey: "password") }
    }
    var barkKey: String {
        get { keychainGet("barkKey") }
        set { keychainSet(newValue, forKey: "barkKey") }
    }
    var botWebhook: String {
        get { keychainGet("botWebhook") }
        set { keychainSet(newValue, forKey: "botWebhook") }
    }
    var botSecret: String {
        get { keychainGet("botSecret") }
        set { keychainSet(newValue, forKey: "botSecret") }
    }

    // MARK: - 配置（UserDefaults）

    /// 加载配置；首次启动返回内嵌的默认配置（三组班次 + 2026 节假日）。
    func loadConfig() -> AppConfig {
        guard let data = defaults.data(forKey: cfgKey),
              let cfg = try? JSONDecoder().decode(AppConfig.self, from: data) else {
            return defaultConfig()
        }
        return cfg
    }

    func saveConfig(_ cfg: AppConfig) {
        if let data = try? JSONEncoder().encode(cfg) {
            defaults.set(data, forKey: cfgKey)
        }
    }

    /// 是否已配置账号（决定 App 能否开始查询）。
    func hasCredentials() -> Bool {
        !username.trimmingCharacters(in: .whitespaces).isEmpty &&
        !password.isEmpty
    }

    // MARK: - 默认配置（内嵌，开箱即用）

    func defaultConfig() -> AppConfig {
        var cfg = AppConfig()
        cfg.reminder = ReminderConfig(methods: ["ring", "forced"], catchupMinutes: 55)
        cfg.holiday = HolidayConfig(
            skipHoliday: true,
            skipWeekend: true,
            holidays: Self.holidays2026,
            workdays: Self.workdays2026,
            extraHolidays: [],
            extraWorkdays: []
        )
        // Shift 自定义了 init()，须用 init() 后逐字段赋值
        var s1 = Shift(); s1.name = "上班打卡"; s1.start = "07:30"; s1.end = "08:30"
        s1.days = ["Mon","Tue","Wed","Thu","Fri"]; s1.remindTimes = ["08:28"]
        var s2 = Shift(); s2.name = "午间打卡"; s2.start = "12:00"; s2.end = "13:00"
        s2.days = ["Mon","Tue","Wed","Thu","Fri"]; s2.remindTimes = ["12:10"]
        var s3 = Shift(); s3.name = "下班打卡"; s3.start = "17:30"; s3.end = "18:00"
        s3.days = ["Mon","Tue","Wed","Thu","Fri"]; s3.remindTimes = ["17:50"]
        cfg.shifts = [s1, s2, s3]
        cfg.bark = BarkConfig(deviceKey: "", server: "https://api.day.app", sound: "alarm", group: "打卡监控")
        cfg.bot = BotConfig()
        cfg.credential = CredentialView(username: "", passwordSet: false, osType: "iOS", appVersion: "6.3.1", hasToken: false)
        return cfg
    }

    /// 内嵌的 2026 节假日 / 调休补班表（国务院放假安排）。
    static let holidays2026: [String] = [
        "2026-01-01","2026-01-02","2026-01-03",
        "2026-02-15","2026-02-16","2026-02-17","2026-02-18","2026-02-19","2026-02-20","2026-02-21","2026-02-22","2026-02-23",
        "2026-04-04","2026-04-05","2026-04-06",
        "2026-05-01","2026-05-02","2026-05-03","2026-05-04","2026-05-05",
        "2026-06-19","2026-06-20","2026-06-21",
        "2026-09-25","2026-09-26","2026-09-27",
        "2026-10-01","2026-10-02","2026-10-03","2026-10-04","2026-10-05","2026-10-06","2026-10-07",
    ]
    static let workdays2026: [String] = [
        "2026-01-04","2026-02-14","2026-02-28","2026-05-09","2026-09-20","2026-10-10",
    ]
}
