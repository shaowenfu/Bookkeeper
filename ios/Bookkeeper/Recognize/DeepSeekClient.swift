import Foundation

struct DeepSeekError: LocalizedError {
    let message: String
    var errorDescription: String? { message }
}

/// OpenAI 兼容的 chat/completions 接口，图片用 base64 data URL。
struct DeepSeekClient {
    let baseURL: String
    let apiKey: String
    var timeout: TimeInterval = 90

    /// 模型没给出正文（思考把输出额度用完了，或接口偶发返回空）。可以重试
    struct EmptyOutput: LocalizedError {
        let finishReason: String?
        var errorDescription: String? { "模型返回空内容" + (finishReason.map { "（finish_reason=\($0)）" } ?? "") }
    }

    /// 识别用。关掉思考模式：deepseek-flash 默认先“思考”，文字多的订单页会把 max_tokens 用完，正文就是空的。
    func chat(model: String, system: String, user: String, imagesBase64: [String]) async throws -> String {
        var thinkingOff = true, jsonMode = true
        for _ in 0..<3 {
            do {
                let out = try await send(model: model, system: system, user: user, images: imagesBase64, jsonMode: jsonMode, thinkingOff: thinkingOff)
                return out
            } catch let e as HTTPStatusError where e.code == 400 {
                // 别家 OpenAI 兼容接口可能不认识这两个参数：去掉再试
                if thinkingOff && e.body.localizedCaseInsensitiveContains("thinking") { thinkingOff = false }
                else if jsonMode { jsonMode = false }
                else { throw DeepSeekError(message: "HTTP 400：\(e.body.prefix(300))") }
            }
        }
        throw DeepSeekError(message: "接口参数不兼容")
    }

    private struct HTTPStatusError: Error { let code: Int; let body: String }

    private func send(model: String, system: String, user: String, images: [String], jsonMode: Bool, thinkingOff: Bool) async throws -> String {
        var content: [[String: Any]] = [["type": "text", "text": user]]
        for b64 in images {
            content.append(["type": "image_url", "image_url": ["url": "data:image/jpeg;base64,\(b64)"]])
        }
        var body: [String: Any] = [
            "model": model,
            "messages": [
                ["role": "system", "content": system],
                ["role": "user", "content": content],
            ],
            "temperature": 0,
            "max_tokens": 8000,
        ]
        if jsonMode { body["response_format"] = ["type": "json_object"] }
        if thinkingOff { body["thinking"] = ["type": "disabled"] }

        guard let url = URL(string: baseURL + "/chat/completions") else { throw DeepSeekError(message: "接口地址不对：\(baseURL)") }
        var req = URLRequest(url: url, timeoutInterval: timeout)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("Bearer \(apiKey)", forHTTPHeaderField: "Authorization")
        req.httpBody = try JSONSerialization.data(withJSONObject: body)

        let (data, resp) = try await URLSession.shared.data(for: req)
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        let text = String(data: data, encoding: .utf8) ?? ""
        guard (200..<300).contains(code) else {
            if code == 400 && (jsonMode || thinkingOff) { throw HTTPStatusError(code: code, body: text) }
            throw DeepSeekError(message: "HTTP \(code)：\(text.prefix(300))")
        }
        guard
            let obj = try JSONSerialization.jsonObject(with: data) as? [String: Any],
            let choices = obj["choices"] as? [[String: Any]],
            let msg = choices.first?["message"] as? [String: Any]
        else { throw DeepSeekError(message: "返回格式不对：\(text.prefix(300))") }
        let out = Self.stripFences((msg["content"] as? String) ?? "")
        if out.isEmpty { throw EmptyOutput(finishReason: choices.first?["finish_reason"] as? String) }
        return out
    }

    static func stripFences(_ s: String) -> String {
        var t = s.trimmingCharacters(in: .whitespacesAndNewlines)
        if t.hasPrefix("```") {
            if let nl = t.firstIndex(of: "\n") { t = String(t[t.index(after: nl)...]) }
            if t.hasSuffix("```") { t = String(t.dropLast(3)) }
        }
        return t.trimmingCharacters(in: .whitespacesAndNewlines)
    }
}
