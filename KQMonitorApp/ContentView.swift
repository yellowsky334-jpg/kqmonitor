import SwiftUI

struct ContentView: View {
    @EnvironmentObject var app: AppState

    var body: some View {
        TabView {
            StatusView()
                .tabItem { Label("看板", systemImage: "checkmark.circle") }
            ConfigView()
                .tabItem { Label("配置", systemImage: "gearshape") }
            DoctorView()
                .tabItem { Label("自检", systemImage: "stethoscope") }
            ServerView()
                .tabItem { Label("关于", systemImage: "info.circle") }
        }
        .overlay(alignment: .bottom) {
            if let toast = app.toast {
                Text(toast)
                    .font(.subheadline)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 10)
                    .background(.ultraThinMaterial, in: Capsule())
                    .padding(.bottom, 70)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                    .animation(.easeInOut, value: app.toast)
            }
        }
    }
}

func showToast(_ app: AppState, _ msg: String) {
    // AppState 是 @MainActor；用 @MainActor Task 包住全部访问，
    // 这样本函数从任何（隔离或非隔离）上下文调用都安全。
    Task { @MainActor in
        app.toast = msg
        try? await Task.sleep(nanoseconds: 2_000_000_000)
        if app.toast == msg { app.toast = nil }
    }
}
