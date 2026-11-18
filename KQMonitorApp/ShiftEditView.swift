import SwiftUI

/// 新增/编辑单个班次。
struct ShiftEditView: View {
    @Environment(\.dismiss) var dismiss
    @State var shift: Shift
    @State private var newTime = ""
    let onSave: (Shift) -> Void

    private let weekdays = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"]
    private let dayNames = ["一", "二", "三", "四", "五", "六", "日"]

    var body: some View {
        NavigationStack {
            Form {
                Section("名称") {
                    TextField("如：上班打卡", text: $shift.name)
                }
                Section("时间窗口") {
                    DatePicker("开始", selection: Binding(
                        get: { dateFromHHMM(shift.start) },
                        set: { shift.start = hhmmFromDate($0) }
                    ), displayedComponents: .hourAndMinute)
                    DatePicker("结束", selection: Binding(
                        get: { dateFromHHMM(shift.end) },
                        set: { shift.end = hhmmFromDate($0) }
                    ), displayedComponents: .hourAndMinute)
                }
                Section("生效星期") {
                    ForEach(weekdays.indices, id: \.self) { i in
                        Toggle("周\(dayNames[i])", isOn: Binding(
                            get: { shift.days.contains(weekdays[i]) },
                            set: { on in
                                if on { shift.days.append(weekdays[i]) }
                                else { shift.days.removeAll { $0 == weekdays[i] } }
                            }
                        ))
                    }
                }
                Section("提醒时刻（未打卡则在这些时刻提醒）") {
                    ForEach(shift.remindTimes, id: \.self) { t in
                        HStack {
                            Text(t).monospacedDigit()
                            Spacer()
                            Button(role: .destructive) {
                                shift.remindTimes.removeAll { $0 == t }
                            } label: {
                                Image(systemName: "minus.circle")
                            }
                        }
                    }
                    HStack {
                        TextField("如 08:28", text: $newTime)
                            .keyboardType(.numbersAndPunctuation)
                        Button("添加") {
                            let t = normalizeTime(newTime)
                            if !t.isEmpty && !shift.remindTimes.contains(t) {
                                shift.remindTimes.append(t)
                                shift.remindTimes.sort()
                                newTime = ""
                            }
                        }
                    }
                    Text("提醒时刻由 iPhone 本地通知系统调度，无需 App 后台运行。")
                        .font(.caption).foregroundStyle(.secondary)
                }
                Section("告警") {
                    Toggle("窗口内未打卡提醒", isOn: $shift.inWindowRemind)
                    Toggle("窗口结束漏打告警", isOn: $shift.overdueRemind)
                }
            }
            .navigationTitle(shift.name.isEmpty ? "新增班次" : "编辑班次")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") {
                        onSave(shift)
                        dismiss()
                    }.disabled(shift.name.isEmpty)
                }
            }
        }
    }

    func dateFromHHMM(_ s: String) -> Date {
        let p = s.split(separator: ":").map { Int($0) ?? 0 }
        var cal = Calendar.current
        cal.timeZone = .current
        return cal.date(from: DateComponents(hour: p.first ?? 0, minute: p.count > 1 ? p[1] : 0)) ?? Date()
    }

    func hhmmFromDate(_ d: Date) -> String {
        let cal = Calendar.current
        let h = cal.component(.hour, from: d)
        let m = cal.component(.minute, from: d)
        return String(format: "%02d:%02d", h, m)
    }

    func normalizeTime(_ raw: String) -> String {
        let parts = raw.split(separator: ":").map { Int($0) ?? -1 }
        guard parts.count == 2, parts[0] >= 0, parts[0] < 24, parts[1] >= 0, parts[1] < 60 else {
            return ""
        }
        return String(format: "%02d:%02d", parts[0], parts[1])
    }
}
