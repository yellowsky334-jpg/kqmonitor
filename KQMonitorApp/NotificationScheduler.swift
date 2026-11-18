import Foundation
import UserNotifications

/// 本地通知调度器。
///
/// 设计要点：所有提醒都交给 iOS 系统的 UNUserNotificationCenter 调度。
/// App 只负责在用户配置时把"未来 N 天、每个生效日、每个提醒时刻"注册成
/// 一次性本地通知。之后即使 App 被系统冻结、杀死，通知仍由系统准时弹出。
/// App 不需要、也无法在 iOS 上保证后台常驻——这是系统限制。
///
/// 节假日处理：注册时按内置/配置的节假日表逐日判断，法定节假日与周末不注册，
/// 调休补班日照常注册。用户每 30 天打开一次 App 即可滚动续期（HORIZON_DAYS）。
class NotificationScheduler {

    static let shared = NotificationScheduler()
    private let center = UNUserNotificationCenter.current()
    private let categoryId = "KQ_REMINDER"
    private let horizonDays = 30          // 一次最多排未来 30 天
    private let prefix = "kq:"            // 本 App 的通知标识符前缀

    // MARK: - 授权

    /// 请求通知授权。forced/flash 需要 critical 级别，需单独勾选 Critical Alerts。
    func requestAuthorization(includeCritical: Bool, completion: ((Bool) -> Void)? = nil) {
        var options: UNAuthorizationOptions = [.alert, .sound, .badge]
        if includeCritical {
            if #available(iOS 12.0, *) {
                options.insert(.criticalAlert)
            }
        }
        center.requestAuthorization(options: options) { granted, error in
            if let error = error {
                print("通知授权失败: \(error.localizedDescription)")
            }
            DispatchQueue.main.async {
                completion?(granted)
            }
        }
        registerCategories()
    }

    private func registerCategories() {
        // 分类让通知在通知中心可长按操作；这里只声明，不强制动作。
        let view = UNNotificationAction(identifier: "VIEW", title: "查看打卡", options: [.foreground])
        let category = UNNotificationCategory(
            identifier: categoryId,
            actions: [view],
            intentIdentifiers: [],
            options: []
        )
        center.setNotificationCategories([category])
    }

    // MARK: - 调度主入口

    /// 根据后端配置重建未来 N 天的全部本地通知。
    /// - Parameters:
    ///   - shifts: 班次列表（含 remind_times / start / end / days）
    ///   - methods: 全局提醒方式，如 ["ring","forced"]；决定声音与级别
    ///   - holiday: 节假日配置字典（skip_holiday/skip_weekend/holidays/workdays/extra_*）
    ///   - completion: 完成回调，参数为注册条数
    func reschedule(
        shifts: [[String: Any]],
        methods: [String],
        holiday: [String: Any],
        completion: ((Int) -> Void)? = nil
    ) {
        // 先清掉本 App 的旧通知，避免重复；保留其它 App 的通知不受影响。
        center.getPendingNotificationRequests { [weak self] requests in
            guard let self = self else { completion?(0); return }
            let ids = requests.map { $0.identifier }.filter { $0.hasPrefix(self.prefix) }
            self.center.removePendingNotificationRequests(withIdentifiers: ids)

            let calendar = Calendar.current
            let today = calendar.startOfDay(for: Date())
            let holidaySet = Self.stringSet(holiday["holidays_2026"])
            let workdaySet = Self.stringSet(holiday["workdays_2026"])
            let extraHoliday = Self.stringSet(holiday["extra_holidays"])
            let extraWorkday = Self.stringSet(holiday["extra_workdays"])
            let skipHoliday = holiday["skip_holiday"] as? Bool ?? true
            let skipWeekend = holiday["skip_weekend"] as? Bool ?? true

            var requests: [UNNotificationRequest] = []

            for offset in 0..<self.horizonDays {
                guard let day = calendar.date(byAdding: .day, value: offset, to: today) else { continue }
                let ds = Self.dateKey(day)
                let weekday = calendar.component(.weekday, from: day)   // 1=周日 ... 7=周六

                // 判定当天是否跳过
                if Self.isSkippedDay(
                    dateKey: ds,
                    weekday: weekday,
                    skipHoliday: skipHoliday,
                    skipWeekend: skipWeekend,
                    holidays: holidaySet,
                    workdays: workdaySet,
                    extraHolidays: extraHoliday,
                    extraWorkdays: extraWorkday
                ) {
                    continue
                }

                for shift in shifts {
                    let name = shift["name"] as? String ?? "未命名班次"
                    let days = Self.stringSet(shift["days"])
                    if !days.isEmpty && !days.contains(Self.weekdayKey(weekday)) {
                        continue
                    }
                    var times = Self.stringArray(shift["remind_times"])
                    if let overdue = shift["overdue_remind"] as? Bool, overdue,
                       let end = shift["end"] as? String, !times.contains(end) {
                        times.append(end)     // 窗口结束的漏打告警
                    }
                    for t in times {
                        guard let (h, m) = Self.parseHHMM(t) else { continue }
                        var comps = DateComponents()
                        comps.year = calendar.component(.year, from: day)
                        comps.month = calendar.component(.month, from: day)
                        comps.day = calendar.component(.day, from: day)
                        comps.hour = h
                        comps.minute = m
                        comps.second = 0
                        guard let fireDate = calendar.date(from: comps), fireDate > Date() else { continue }

                        let isOverdue = (t == shift["end"] as? String)
                        let trigger = UNCalendarNotificationTrigger(dateMatching: comps, repeats: false)
                        let content = UNMutableNotificationContent()
                        content.categoryIdentifier = self.categoryId
                        content.title = isOverdue ? "漏打告警 · \(name)" : "该打卡了 · \(name)"
                        content.body = isOverdue
                            ? "打卡窗口已结束，仍未记录打卡，请及时处理。"
                            : "打卡窗口 \(shift["start"] as? String ?? "")~\(shift["end"] as? String ?? "")，请打开 App 确认。"
                        content.userInfo = ["shift": name, "time": t, "overdue": isOverdue]
                        content.threadIdentifier = "kq-\(name)"

                        let useCritical = methods.contains("forced") || methods.contains("flash")
                        let flashOnly = methods.contains("flash") && !methods.contains("forced") && !methods.contains("ring")
                        if #available(iOS 12.0, *) {
                            content.sound = useCritical
                                ? UNNotificationSound.defaultCritical
                                : UNNotificationSound.default
                        } else {
                            content.sound = .default
                        }
                        // 闪频：静音 critical（灯光由系统辅助功能「LED 闪烁」开关控制）
                        if flashOnly, #available(iOS 12.0, *) {
                            content.sound = UNNotificationSound(named: UNNotificationSoundName("none.aiff"))
                        }

                        let id = "\(self.prefix)\(ds)|\(name)|\(t)"
                        requests.append(UNNotificationRequest(identifier: id, content: content, trigger: trigger))
                    }
                }
            }

            // 一次注册过多可能被系统限流，这里批量加入（系统支持一次数千条）。
            let group = DispatchGroup()
            for req in requests {
                group.enter()
                self.center.add(req) { _ in group.leave() }
            }
            group.notify(queue: .main) {
                completion?(requests.count)
            }
        }
    }

    /// 立刻发一条本地通知（用于「检查并通知」和测试，无需等到点）。
    func fireNow(title: String, body: String, critical: Bool) {
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        content.categoryIdentifier = categoryId
        if #available(iOS 12.0, *) {
            content.sound = critical ? UNNotificationSound.defaultCritical : .default
        } else {
            content.sound = .default
        }
        // 1 秒后触发，确保 content 已就绪
        let trigger = UNTimeIntervalNotificationTrigger(timeInterval: 1, repeats: false)
        let req = UNNotificationRequest(identifier: "\(prefix)now-\(UUID().uuidString)", content: content, trigger: trigger)
        center.add(req, withCompletionHandler: nil)
    }

    /// 查询当前通知授权状态（async，供自检页使用）。
    func authorizationGranted() async -> Bool {
        let settings = await center.notificationSettings()
        return settings.authorizationStatus == .authorized || settings.authorizationStatus == .provisional
    }

    /// 查询已注册的本 App 通知数量（async）。
    func pendingCountAsync() async -> Int {
        let requests = await center.pendingNotificationRequests()
        return requests.filter { $0.identifier.hasPrefix(self.prefix) }.count
    }

    /// 仅清除本 App 的本地通知。
    func clearAll() {
        center.getPendingNotificationRequests { [weak self] requests in
            guard let self = self else { return }
            let ids = requests.map { $0.identifier }.filter { $0.hasPrefix(self.prefix) }
            self.center.removePendingNotificationRequests(withIdentifiers: ids)
        }
    }

    /// 查询已注册的本地通知数量。
    func pendingCount(completion: @escaping (Int) -> Void) {
        center.getPendingNotificationRequests { requests in
            completion(requests.filter { $0.identifier.hasPrefix(self.prefix) }.count)
        }
    }

    // MARK: - 工具

    private static func isSkippedDay(
        dateKey: String,
        weekday: Int,
        skipHoliday: Bool,
        skipWeekend: Bool,
        holidays: Set<String>,
        workdays: Set<String>,
        extraHolidays: Set<String>,
        extraWorkdays: Set<String>
    ) -> Bool {
        if extraWorkdays.contains(dateKey) { return false }   // 最高优先：自定义补班
        if extraHolidays.contains(dateKey) { return true }    // 自定义休息
        if workdays.contains(dateKey) { return false }        // 调休补班
        if skipHoliday && holidays.contains(dateKey) { return true }
        let isWeekend = (weekday == 1 || weekday == 7)
        return skipWeekend && isWeekend
    }

    private static func parseHHMM(_ s: String) -> (Int, Int)? {
        let p = s.split(separator: ":").map { Int($0) ?? 0 }
        guard p.count == 2 else { return nil }
        return (p[0], p[1])
    }

    private static func weekdayKey(_ w: Int) -> String {
        // Calendar.weekday: 1=周日 ... 7=周六 → 后端 Mon..Sun
        switch w {
        case 1: return "Sun"; case 2: return "Mon"; case 3: return "Tue"
        case 4: return "Wed"; case 5: return "Thu"; case 6: return "Fri"
        case 7: return "Sat"; default: return ""
        }
    }

    private static func dateKey(_ d: Date) -> String {
        let f = DateFormatter()
        f.dateFormat = "yyyy-MM-dd"
        f.locale = Locale(identifier: "en_US_POSIX")
        return f.string(from: d)
    }

    private static func stringSet(_ v: Any?) -> Set<String> {
        guard let arr = v as? [String] else { return [] }
        return Set(arr)
    }

    private static func stringArray(_ v: Any?) -> [String] {
        v as? [String] ?? []
    }
}
