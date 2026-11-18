import SwiftUI
import UserNotifications

@main
struct KQMonitorApp: App {
    @StateObject private var appState = AppState()
    @UIApplicationDelegateAdaptor(AppDelegate.self) var delegate
    /// 上次续期本地通知的时间，避免每次前台都重建（带冷却）。
    @State private var lastSchedule: Date? = nil

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environmentObject(appState)
                .onReceive(NotificationCenter.default.publisher(for: UIApplication.didBecomeActiveNotification)) { _ in
                    // 每次回到前台，用本地最新配置续期本地通知（滚动覆盖未来 30 天）。
                    // 这是"保活"的正确做法：不靠 App 常驻后台，靠系统调度的本地通知。
                    Task { await refreshSchedules() }
                }
        }
    }

    /// 从本地配置重建本地通知（滚动覆盖未来 30 天）。不依赖任何后端。
    private func refreshSchedules() async {
        guard appState.isConfigured else { return }
        // 30 分钟内已续期过则跳过，避免频繁重建通知触发系统限流。
        if let last = lastSchedule, Date().timeIntervalSince(last) < 30 * 60 { return }
        let cfg = LocalStore.shared.loadConfig()
        let needsCritical = cfg.reminder.methods.contains("forced") || cfg.reminder.methods.contains("flash")
        NotificationScheduler.shared.requestAuthorization(includeCritical: needsCritical) { granted in
            guard granted else { return }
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
            ) { _ in
                self.lastSchedule = Date()
            }
        }
    }
}

/// 处理通知授权与前台刷新。
class AppDelegate: NSObject, UIApplicationDelegate {
    func application(_ application: UIApplication,
                     didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        UNUserNotificationCenter.current().delegate = self
        return true
    }
}

extension AppDelegate: UNUserNotificationCenterDelegate {
    /// App 在前台时也显示通知（横幅），否则默认前台不弹。
    func userNotificationCenter(_ center: UNUserNotificationCenter,
                                willPresent notification: UNNotification,
                                withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void) {
        if #available(iOS 14.0, *) {
            completionHandler([.banner, .sound, .list])
        } else {
            completionHandler([.alert, .sound, .list])
        }
    }
}
