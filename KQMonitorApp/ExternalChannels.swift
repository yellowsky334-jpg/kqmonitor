import Foundation
import CryptoKit

/// Bark 推送发送器（可选通道，从后端 Python 移植到 App 本地）。
/// 不填 key 时 App 完全不调用它，本地通知仍是主通道、必达。
enum BarkSender {
    static func send(key: String, server: String, sound: String, title: String, body: String) async -> Bool {
        let base = server.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard let url = URL(string: "\(base)/\(key)") else { return false }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        let payload: [String: Any] = [
            "title": title,
            "body": body,
            "sound": sound,
            "group": "打卡监控",
            "level": "critical",   // 强提醒：突破静音/专注（需 Bark 授权临界警报）
        ]
        req.httpBody = try? JSONSerialization.data(withJSONObject: payload, options: [])
        do {
            let (_, resp) = try await URLSession.shared.data(for: req)
            return (resp as? HTTPURLResponse)?.statusCode == 200
        } catch { return false }
    }
}

/// 群机器人 webhook（企业微信 / 钉钉 / 飞书），从 bot_notifier.py 移植。
enum BotSender {
    static func send(platform: String, webhook: String, secret: String, name: String,
                     crazy: Bool, title: String, body: String) async -> Bool {
        var urlString = webhook
        var payload: [String: Any] = [:]

        switch platform {
        case "wecom":
            payload = ["msgtype": "text", "text": ["content": "\(title)\n\(body)"]]
        case "dingtalk":
            payload = ["msgtype": "text", "text": ["content": "\(title)\n\(body)"]]
        case "feishu":
            payload = ["msg_type": "text", "content": ["text": "\(title)\n\(body)"]]
            if !secret.isEmpty {
                let ts = Int(Date().timeIntervalSince1970)
                let sign = Self.feishuSign(secret: secret, timestamp: ts)
                urlString += "?timestamp=\(ts)&sign=\(sign)"
                payload["timestamp"] = String(ts)
                payload["sign"] = sign
            }
        default:
            return false
        }

        guard let url = URL(string: urlString) else { return false }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = try? JSONSerialization.data(withJSONObject: payload, options: [])

        let times = crazy ? 10 : 1
        var allOk = true
        for i in 0..<times {
            if i > 0 { try? await Task.sleep(nanoseconds: 1_000_000_000) }
            do {
                let (data, _) = try await URLSession.shared.data(for: req)
                let obj = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
                let errcode = (obj?["errcode"] as? Int) ?? 0
                let code = (obj?["code"] as? Int) ?? 0
                if errcode != 0 || code != 0 { allOk = false }
            } catch { allOk = false }
        }
        return allOk
    }

    /// 飞书签名：HmacSHA256(secret, keyString) 后 Base64。
    /// keyString = timestamp + "\n" + secret
    private static func feishuSign(secret: String, timestamp: Int) -> String {
        let keyString = "\(timestamp)\n\(secret)"
        let key = SymmetricKey(data: secret.data(using: .utf8)!)
        let mac = HMAC<SHA256>.authenticationCode(for: keyString.data(using: .utf8)!, using: key)
        return Data(mac).base64EncodedString()
    }
}
