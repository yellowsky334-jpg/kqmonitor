import Foundation
import CommonCrypto

/// BYD 打卡查询引擎——纯 Swift 内嵌实现，完全不依赖任何后端/云函数。
///
/// 由 kq_monitor/attendance_api.py 逐行移植（同版本 Android 6.3.1 逆向还原）：
///   - baseURL : https://moa.byd.com.cn:9011/moaas/services/sbiz/
///   - 登录    : POST app/login        body = AES-CBC(JSON)
///   - 记录    : POST app/getindexdata body = AES-CBC({"empid":"..."})
///   - 加密    : AES-128-CBC + PKCS7 + Base64（CryptoKit 的 CBC 自动做 PKCS7）
///   - KEY/IV  : pshufd 派生后的固定值，实测有效；SW 端无需再派生
///   - 响应    : 密文 Base64，解密后 JSON，code="0" 成功
///
/// 账号密码由用户在 App 内输入（存 Keychain），本类只在内存中短暂使用后即弃，
/// 不写入沙箱、不上传任何第三方。
class BYDService {
    static let shared = BYDService()
    private init() {}

    private let baseURL = "https://moa.byd.com.cn:9011/moaas/services/sbiz/"
    private let authentication = "basic 2D418206FAC066056D888E78B0083561"
    // 静态常量：实例方法（加解密）和类方法 selftest() 都要用。
    private static let keyString = "pfKAzja2rAoq6mHo"   // 16 bytes AES-128
    private static let ivString = "D0OFgTkPjsVMOHJ5"    // 16 bytes IV
    private let appVersion = "6.3.1"
    private let osType = "iOS"

    /// 一条打卡记录
    struct AttRecord: Codable, Hashable {
        var date: String        // 2026-11-18
        var time: String        // HH:MM
        var location: String    // LOCATIONTYPE
    }

    enum BYDError: LocalizedError {
        case badURL
        case encrypt(String)
        case http(Int)
        case notJSON(String)
        case loginFailed(String)
        case queryFailed(String)

        var errorDescription: String? {
            switch self {
            case .badURL: return "接口地址无效"
            case .encrypt(let s): return "加密失败：\(s)"
            case .http(let c): return "接口返回 HTTP \(c)"
            case .notJSON(let s): return "响应无法解析：\(s.prefix(120))"
            case .loginFailed(let s): return "登录失败：\(s)"
            case .queryFailed(let s): return "查询失败：\(s)"
            }
        }
    }

    // MARK: - AES（CommonCrypto 的 CCCrypt，AES-128-CBC-PKCS7）

    /// 与 Python `AES.new(key, CBC, iv).encrypt(pad(data,16))` 完全等价。
    private func crypt(_ op: CCOperation, data: Data) throws -> Data {
        let keyBytes = Array(Self.keyString.utf8) // 16（静态常量在实例方法中需 Self. 前缀）
        let ivBytes = Array(Self.ivString.utf8)   // 16
        guard keyBytes.count == kCCKeySizeAES128, ivBytes.count == kCCBlockSizeAES128 else {
            throw BYDError.encrypt("KEY/IV 长度不是 16 字节")
        }
        let keyLen = keyBytes.count
        let inLen = data.count
        var out = Data(count: inLen + kCCBlockSizeAES128)
        let outLen = out.count
        var moved = 0

        let status = keyBytes.withUnsafeBytes { keyBuf in
            ivBytes.withUnsafeBytes { ivBuf in
                data.withUnsafeBytes { inBuf in
                    out.withUnsafeMutableBytes { outBuf in
                        CCCrypt(op,
                                CCAlgorithm(kCCAlgorithmAES),
                                CCOptions(kCCOptionPKCS7Padding),
                                keyBuf.baseAddress, keyLen,
                                ivBuf.baseAddress,
                                inBuf.baseAddress, inLen,
                                outBuf.baseAddress, outLen,
                                &moved)
                    }
                }
            }
        }
        guard status == kCCSuccess else { throw BYDError.encrypt("CCCrypt 失败(\(status))") }
        return Data(out.prefix(moved))
    }

    /// AES-CBC-PKCS7 加密 → Base64(NO_WRAP)
    func encrypt(_ plain: String) throws -> String {
        let data = plain.data(using: .utf8)!
        let ct = try crypt(CCOperation(kCCEncrypt), data: data)
        return ct.base64EncodedString()
    }

    /// Base64 → AES-CBC-PKCS7 解密
    func decrypt(_ b64: String) throws -> String {
        let clean = b64.trimmingCharacters(in: .whitespacesAndNewlines)
                       .trimmingCharacters(in: CharacterSet(charactersIn: "\""))
        guard let data = Data(base64Encoded: clean) else {
            throw BYDError.encrypt("密文 Base64 非法")
        }
        let plain = try crypt(CCOperation(kCCDecrypt), data: data)
        return String(data: plain, encoding: .utf8) ?? ""
    }

    // MARK: - 网络

    /// BYD 接口证书链在部分网络下不受系统信任，需忽略证书校验（与 Python verify=False 等价）。
    private lazy var session: URLSession = {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 20
        cfg.timeoutIntervalForResource = 30
        return URLSession(configuration: cfg, delegate: InsecureSessionDelegate.shared, delegateQueue: nil)
    }()

    private func post(_ path: String, body: [String: Any], empid: String, token: String) async throws -> [String: Any] {
        guard let url = URL(string: baseURL + path) else { throw BYDError.badURL }
        let jsonData = try JSONSerialization.data(withJSONObject: body, options: [])
        let plain = String(data: jsonData, encoding: .utf8)!
        let enc = try encrypt(plain)

        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("zh", forHTTPHeaderField: "Accept-Language")
        req.setValue(osType, forHTTPHeaderField: "osType")
        req.setValue(appVersion, forHTTPHeaderField: "appVersion")
        req.setValue(empid, forHTTPHeaderField: "empid")
        req.setValue(token, forHTTPHeaderField: "token")
        req.setValue(authentication, forHTTPHeaderField: "authentication")
        req.httpBody = enc.data(using: .utf8)

        let (data, resp) = try await session.data(for: req)
        if let http = resp as? HTTPURLResponse, !(200..<300).contains(http.statusCode) {
            throw BYDError.http(http.statusCode)
        }
        let raw = String(data: data, encoding: .utf8) ?? ""
        var jsonString = raw
        // 响应为密文 Base64 时解密；若本身已是 JSON 则直接用。
        if let decrypted = try? decrypt(raw),
           decrypted.trimmingCharacters(in: .whitespacesAndNewlines).hasPrefix("{") {
            jsonString = decrypted
        }
        guard let jd = jsonString.data(using: .utf8),
              let obj = (try? JSONSerialization.jsonObject(with: jd)) as? [String: Any] else {
            throw BYDError.notJSON(raw)
        }
        return obj
    }

    // MARK: - 登录 / 查询

    /// 登录并返回 token（每次查询前登录一次， token 不落盘）。
    func login(username: String, password: String) async throws -> String {
        let body: [String: Any] = [
            "usrLogin": username,
            "password": password,
            "deviceId": "a1b2c3d4-1234-5678-9abc-def012345678",
            "osType": osType,
            "osVersion": "17.0",
            "deviceBrand": "Apple",
            "deviceModel": "iPhone15,2",
            "jgpushId": "",
            "appVersion": appVersion,
            "imsiCode": "460001234567890",
            "macAddr": "00:1A:2B:3C:4D:5E",
            "policyConfirm": "true",
        ]
        let obj = try await post("app/login", body: body, empid: username, token: "")
        guard String(describing: obj["code"] ?? "") == "0" else {
            let msg = obj["msg"] ?? obj["message"] ?? obj
            throw BYDError.loginFailed("\(msg)")
        }
        guard let msg = obj["msg"] as? [String: Any],
              let token = msg["token"] as? String, !token.isEmpty else {
            throw BYDError.loginFailed("响应中无 token")
        }
        return token
    }

    /// 查询 getindexdata，返回全部打卡记录（含今天及历史）。
    func fetchRecords(username: String, token: String) async throws -> [AttRecord] {
        let obj = try await post("app/getindexdata", body: ["empid": username], empid: username, token: token)
        guard String(describing: obj["code"] ?? "") == "0" else {
            let msg = obj["msg"] ?? obj["message"] ?? obj
            throw BYDError.queryFailed("\(msg)")
        }
        guard let msg = obj["msg"] as? [String: Any] else { return [] }
        var out: [AttRecord] = []
        for field in ["atts", "signs"] {
            if let arr = msg[field] as? [[String: Any]] {
                for item in arr {
                    let full = item["ATTDATE"] as? String ?? ""
                    let loc = item["LOCATIONTYPE"] as? String ?? ""
                    let parts = full.split(separator: " ")
                    let date = parts.count > 0 ? String(parts[0]) : ""
                    let timeFull = parts.count > 1 ? String(parts[1]) : ""
                    let hm = timeFull.split(separator: ":")
                    let hhmm = hm.count >= 2 ? "\(hm[0]):\(hm[1])" : timeFull
                    out.append(AttRecord(date: date, time: hhmm, location: loc))
                }
            }
        }
        return out
    }

    /// 一条龙：登录 → 查询 → 返回全部记录。
    func query(username: String, password: String) async throws -> [AttRecord] {
        let token = try await login(username: username, password: password)
        return try await fetchRecords(username: username, token: token)
    }

    // MARK: - 判定（纯函数，供本地后端复用）

    private static func minutes(_ s: String) -> Int {
        let p = s.split(separator: ":").map { Int($0) ?? 0 }
        return p.count >= 2 ? p[0] * 60 + p[1] : 0
    }

    /// 某日期下，是否有打卡落在 [start, end] 窗口内（支持跨午夜）。
    static func punchedInWindow(records: [AttRecord], date: String, start: String, end: String) -> (punched: Bool, hits: [AttRecord]) {
        let sm = minutes(start), em = minutes(end)
        let cross = em < sm
        var hits: [AttRecord] = []
        for r in records where r.date == date {
            let m = minutes(r.time)
            let inwin = cross ? (m >= sm || m <= em) : (m >= sm && m <= em)
            if inwin { hits.append(r) }
        }
        return (!hits.isEmpty, hits)
    }

    /// 离线自测向量（不联网）：验证 AES 加解密往返 + 派生常量字节数。
    static func selftest() -> String {
        var lines: [String] = []
        lines.append("KEY bytes = \(keyString.count), IV bytes = \(ivString.count)")
        let s = BYDService.shared
        let sample = "{\"empid\":\"12345\"}"
        do {
            let enc = try s.encrypt(sample)
            let dec = try s.decrypt(enc)
            lines.append("明文: \(sample)")
            lines.append("密文: \(enc)")
            lines.append("往返一致: \(dec == sample)")
            // 与 Python(pycryptodome) 生成的标准向量比对，验证跨语言一致
            let pythonVector = "z6aBY9ViA93f9Jv+NAd0hwcQtChWkN1dMWSZ6BPvMfA="
            lines.append("与 Python 向量一致: \(enc == pythonVector)")
        } catch {
            lines.append("加解密异常: \(error.localizedDescription)")
        }
        // 窗口判定自测
        let recs = [
            AttRecord(date: "2026-11-18", time: "08:10", location: "A"),
            AttRecord(date: "2026-11-18", time: "12:30", location: "B"),
        ]
        let r1 = punchedInWindow(records: recs, date: "2026-11-18", start: "07:30", end: "08:30")
        let r2 = punchedInWindow(records: recs, date: "2026-11-18", start: "17:30", end: "18:00")
        lines.append("上班窗口命中: \(r1.punched) (\(r1.hits.count) 条)")
        lines.append("下班窗口命中: \(r2.punched)")
        return lines.joined(separator: "\n")
    }
}

/// 忽略 TLS 证书校验（BYD 接口证书链在部分网络不受信任）。
/// 仅对 BYDService 的 session 生效，不影响 App 其它网络请求。
class InsecureSessionDelegate: NSObject, URLSessionDelegate {
    static let shared = InsecureSessionDelegate()

    func urlSession(_ session: URLSession,
                    didReceive challenge: URLAuthenticationChallenge,
                    completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void) {
        if challenge.protectionSpace.authenticationMethod == NSURLAuthenticationMethodServerTrust,
           let trust = challenge.protectionSpace.serverTrust {
            completionHandler(.useCredential, URLCredential(trust: trust))
        } else {
            completionHandler(.performDefaultHandling, nil)
        }
    }
}
