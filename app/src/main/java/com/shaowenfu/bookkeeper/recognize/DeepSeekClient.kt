package com.shaowenfu.bookkeeper.recognize

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * OpenAI 兼容的 Chat Completions 调用（DeepSeek）。只用标准库，不引入 OkHttp。
 * 图片用 image_url + base64 data URL 传入。
 */
class DeepSeekClient(private val baseUrl: String, private val apiKey: String) {

    class ApiException(val code: Int, message: String) : IOException(message)

    /** 模型没给出正文（思考用完了输出额度、或者接口偶发返回空）。可以重试 */
    class EmptyOutputException(val finishReason: String?) :
        IOException("模型返回空内容" + (finishReason?.let { "（finish_reason=$it）" } ?: ""))

    /**
     * 识别用：返回模型输出的文字（通常是 JSON 字符串）。
     * 关掉思考模式：deepseek-flash 默认会先“思考”，订单详情这种文字多的页面，思考会把 max_tokens 用完，
     * 正文就是空的（2026-12-10 淘宝订单连续三次 20 秒后返回空内容就是这个原因）。抽取字段不需要思考。
     */
    fun chat(model: String, system: String, userText: String, imagesBase64Jpeg: List<String> = emptyList()): String {
        val userContent: Any = if (imagesBase64Jpeg.isEmpty()) {
            userText
        } else {
            JSONArray().apply {
                imagesBase64Jpeg.forEach { b64 ->
                    put(JSONObject().put("type", "image_url").put(
                        "image_url", JSONObject().put("url", "data:image/jpeg;base64,$b64").put("detail", "high"),
                    ))
                }
                put(JSONObject().put("type", "text").put("text", userText))
            }
        }
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", system))
            .put(JSONObject().put("role", "user").put("content", userContent))

        val body = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("temperature", 0)
            .put("max_tokens", 8000)
            .put("response_format", JSONObject().put("type", "json_object"))
            .put("thinking", JSONObject().put("type", "disabled"))

        // 换了别家 OpenAI 兼容接口时，可能不认识 thinking / response_format：去掉不认识的参数再试
        repeat(3) {
            try {
                val r = post(body)
                val out = stripFences(r.content)
                if (out.isBlank()) throw EmptyOutputException(r.finishReason)
                return out
            } catch (e: ApiException) {
                val msg = e.message.orEmpty()
                when {
                    e.code == 400 && body.has("thinking") && msg.contains("thinking", ignoreCase = true) -> body.remove("thinking")
                    e.code == 400 && body.has("response_format") && msg.contains("response_format", ignoreCase = true) -> body.remove("response_format")
                    else -> throw e
                }
            }
        }
        throw IOException("接口参数不兼容")
    }

    /** 助手对话：多轮消息，返回模型的原始文字（不强制 JSON）。 */
    fun converse(model: String, messages: JSONArray, maxTokens: Int = 8000): String {
        val body = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("temperature", 0.2)
            .put("max_tokens", maxTokens)
        return post(body).content
    }

    private class Result(val content: String, val finishReason: String?)

    private fun post(body: JSONObject): Result {
        val conn = (URL("$baseUrl/chat/completions").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 90_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer $apiKey")
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw ApiException(code, "HTTP $code: ${text.take(500)}")
            val choice = JSONObject(text).getJSONArray("choices").getJSONObject(0)
            val msg = choice.getJSONObject("message")
            val content = if (msg.isNull("content")) "" else msg.optString("content")
            return Result(content, choice.optString("finish_reason").takeIf { it.isNotEmpty() && it != "null" })
        } finally {
            conn.disconnect()
        }
    }

    private fun stripFences(s: String): String {
        val t = s.trim()
        if (!t.startsWith("```")) return t
        return t.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
    }
}
