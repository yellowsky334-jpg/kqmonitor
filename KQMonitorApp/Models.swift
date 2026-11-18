import Foundation

// MARK: - 班次配置
struct Shift: Codable, Identifiable, Hashable {
    var id: String = UUID().uuidString
    var name: String = "未命名班次"
    var start: String = "08:00"
    var end: String = "09:30"
    var days: [String] = ["Mon", "Tue", "Wed", "Thu", "Fri"]
    var remindTimes: [String] = []
    var inWindowRemind: Bool = true
    var overdueRemind: Bool = true

    enum CodingKeys: String, CodingKey {
        case name, start, end, days
        case remindTimes = "remind_times"
        case inWindowRemind = "in_window_remind"
        case overdueRemind = "overdue_remind"
        // id 不传给后端，本地用 name 作标识
    }

    init() {}

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? "未命名班次"
        start = try c.decodeIfPresent(String.self, forKey: .start) ?? "08:00"
        end = try c.decodeIfPresent(String.self, forKey: .end) ?? "09:30"
        days = try c.decodeIfPresent([String].self, forKey: .days) ?? []
        remindTimes = try c.decodeIfPresent([String].self, forKey: .remindTimes) ?? []
        inWindowRemind = try c.decodeIfPresent(Bool.self, forKey: .inWindowRemind) ?? true
        overdueRemind = try c.decodeIfPresent(Bool.self, forKey: .overdueRemind) ?? true
        id = name
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(name, forKey: .name)
        try c.encode(start, forKey: .start)
        try c.encode(end, forKey: .end)
        try c.encode(days, forKey: .days)
        try c.encode(remindTimes, forKey: .remindTimes)
        try c.encode(inWindowRemind, forKey: .inWindowRemind)
        try c.encode(overdueRemind, forKey: .overdueRemind)
    }
}

// MARK: - 通知通道配置
struct ChannelConfig: Codable {
    var enabled: Bool = true
    var level: String? = nil
    var repeatCount: Int? = nil
    var urlScheme: String? = nil
    var title: String? = nil

    enum CodingKeys: String, CodingKey {
        case enabled, level, title
        case repeatCount = "repeat"
        case urlScheme = "url_scheme"
    }
}

// MARK: - Bark 配置
struct BarkConfig: Codable {
    var deviceKey: String = ""
    var server: String = "https://api.day.app"
    var sound: String = "alarm"
    var group: String = "打卡监控"

    enum CodingKeys: String, CodingKey {
        case server, sound, group
        case deviceKey = "device_key"
    }
}

// MARK: - 凭证视图（脱敏）
struct CredentialView: Codable {
    var username: String = ""
    var passwordSet: Bool = false
    var osType: String = "iOS"
    var appVersion: String = "6.3.1"
    var hasToken: Bool = false

    enum CodingKeys: String, CodingKey {
        case username, osType, appVersion
        case passwordSet = "password_set"
        case hasToken = "has_token"
    }
}

// MARK: - 提醒策略
struct ReminderConfig: Codable {
    var methods: [String] = ["ring"]     // ring / forced / flash / fakecall
    var catchupMinutes: Int = 55

    enum CodingKeys: String, CodingKey {
        case methods
        case catchupMinutes = "catchup_minutes"
    }
}

// MARK: - 节假日配置（仅取 App 调度本地通知所需字段）
struct HolidayConfig: Codable {
    var skipHoliday: Bool = true
    var skipWeekend: Bool = true
    var holidays: [String] = []
    var workdays: [String] = []
    var extraHolidays: [String] = []
    var extraWorkdays: [String] = []

    enum CodingKeys: String, CodingKey {
        case skipHoliday = "skip_holiday"
        case skipWeekend = "skip_weekend"
        case holidays = "holidays_2026"
        case workdays = "workdays_2026"
        case extraHolidays = "extra_holidays"
        case extraWorkdays = "extra_workdays"
    }

    /// 转成调度器需要的字典
    func asDict() -> [String: Any] {
        [
            "skip_holiday": skipHoliday,
            "skip_weekend": skipWeekend,
            "holidays_2026": holidays,
            "workdays_2026": workdays,
            "extra_holidays": extraHolidays,
            "extra_workdays": extraWorkdays,
        ]
    }
}

// MARK: - 群机器人配置（借鉴安卓项目 v4.3/v4.4）
struct BotConfig: Codable {
    var enabled: Bool = false
    var platform: String = "wecom"     // wecom / dingtalk / feishu
    var webhook: String = ""
    var secret: String = ""            // 仅飞书需要
    var name: String = "打卡机器人"
    var crazy: Bool = false            // 疯狂提醒：1 秒 1 条 ×10

    enum CodingKeys: String, CodingKey {
        case enabled, platform, webhook, secret, name, crazy
    }

    static let platforms = ["wecom", "dingtalk", "feishu"]
    static let platformLabels: [String: String] = [
        "wecom": "企业微信", "dingtalk": "钉钉", "feishu": "飞书"
    ]
    var platformLabel: String { Self.platformLabels[platform] ?? platform }
}

// MARK: - 自检报告（借鉴安卓项目 v1.2 诊断日志 + v1.3 状态自检）
struct DoctorItem: Codable, Identifiable {
    var id: String { name }
    var name: String
    var state: String      // ok / warn / fail / info
    var detail: String
}

struct DoctorReport: Codable {
    var ok: Bool
    var checkedAt: String?
    var items: [DoctorItem]

    enum CodingKeys: String, CodingKey {
        case ok, items
        case checkedAt = "checked_at"
    }
}

// MARK: - 后端返回的完整配置
struct AppConfig: Codable {
    var bark: BarkConfig = BarkConfig()
    var channels: [String: ChannelConfig] = [:]
    var reminder: ReminderConfig = ReminderConfig()
    var holiday: HolidayConfig = HolidayConfig()
    var bot: BotConfig = BotConfig()
    var shifts: [Shift] = []
    var credential: CredentialView = CredentialView()

    enum CodingKeys: String, CodingKey {
        case bark, channels, reminder, holiday, bot, shifts, credential
    }

    init() {}

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        bark = try c.decodeIfPresent(BarkConfig.self, forKey: .bark) ?? BarkConfig()
        channels = try c.decodeIfPresent([String: ChannelConfig].self, forKey: .channels) ?? [:]
        reminder = try c.decodeIfPresent(ReminderConfig.self, forKey: .reminder) ?? ReminderConfig()
        holiday = try c.decodeIfPresent(HolidayConfig.self, forKey: .holiday) ?? HolidayConfig()
        bot = try c.decodeIfPresent(BotConfig.self, forKey: .bot) ?? BotConfig()
        shifts = try c.decodeIfPresent([Shift].self, forKey: .shifts) ?? []
        credential = try c.decodeIfPresent(CredentialView.self, forKey: .credential) ?? CredentialView()
    }
}

struct ConfigResponse: Codable {
    var ok: Bool
    var config: AppConfig
}

// MARK: - 打卡记录
struct PunchRecord: Codable, Identifiable, Hashable {
    var id: String { time + location }
    var time: String
    var location: String
}

// MARK: - 班次状态
struct ShiftStatus: Codable, Identifiable {
    var id: String { name }
    var name: String
    var start: String
    var end: String
    var punched: Bool
    var records: [PunchRecord]
}

// MARK: - 状态查询结果
struct StatusResult: Codable {
    var ok: Bool
    var date: String?
    var queriedAt: String?
    var allPunched: Bool?
    var totalRecords: Int?
    var shifts: [ShiftStatus]
    var error: String?

    enum CodingKeys: String, CodingKey {
        case ok, date, shifts, error
        case queriedAt = "queried_at"
        case allPunched = "all_punched"
        case totalRecords = "total_records"
    }
}

// MARK: - 通用响应
struct OkResponse: Codable {
    var ok: Bool
    var message: String?
    var error: String?
    var results: String?
    var hasToken: Bool?

    enum CodingKeys: String, CodingKey {
        case ok, message, error, results
        case hasToken = "has_token"
    }
}

struct InfoResponse: Codable {
    var ok: Bool
    var lanIps: [String]
    var hostname: String?

    enum CodingKeys: String, CodingKey {
        case ok, hostname
        case lanIps = "lan_ips"
    }
}

/// 群机器人测试响应
struct BotTestResponse: Codable {
    var ok: Bool
    var platform: String?
    var detail: String?
    var error: String?
}

// MARK: - App 全局状态
@MainActor
class AppState: ObservableObject {
    @Published var serverURL: String {
        didSet { UserDefaults.standard.set(serverURL, forKey: "serverURL") }
    }
    @Published var config: AppConfig? = nil
    @Published var status: StatusResult? = nil
    @Published var isLoading = false
    @Published var toast: String? = nil
    @Published var errorMessage: String? = nil
    /// 上次自动同步时间（借鉴安卓 v4.1 onResume 静默查询的 20 秒冷却防抖）
    var lastAutoSync: Date? = nil

    init() {
        self.serverURL = UserDefaults.standard.string(forKey: "serverURL") ?? ""
        // 自包含版：首次启动从本地加载配置与账号，不再依赖后端地址。
        let store = LocalStore.shared
        self.config = store.loadConfig()
        self.config?.credential.username = store.username
        self.config?.credential.passwordSet = !store.password.isEmpty
        self.config?.bark.deviceKey = store.barkKey
    }

    /// 是否允许自动同步（距上次超过冷却秒数）
    func shouldAutoSync(cooldown: TimeInterval = 20) -> Bool {
        guard let last = lastAutoSync else { return true }
        return Date().timeIntervalSince(last) >= cooldown
    }

    /// 是否已配置账号（本地 Keychain 有工号和密码）——取代原来的"是否填了后端地址"。
    var isConfigured: Bool { LocalStore.shared.hasCredentials() }
}
