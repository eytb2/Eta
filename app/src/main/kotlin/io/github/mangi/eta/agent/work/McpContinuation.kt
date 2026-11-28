package io.github.mangi.eta.agent.work

import org.json.JSONArray
import org.json.JSONObject

/** Only explicit server contracts can authorize a continuation. Never guesses a tools/call replay. */
internal object McpContinuation {
    fun contract(result: JSONObject, resolveTool: (String) -> String?): JSONObject? {
        val next = result.optJSONObject("continuation") ?: return null
        val tool = resolveTool(next.optString("tool")) ?: return null
        val bindings = next.optJSONObject("arguments") ?: return null
        val schema = next.optJSONObject("inputSchema") ?: result.optJSONObject("inputSchema") ?: return null
        val fields = schema.optJSONObject("properties") ?: return null
        if (fields.keys().asSequence().any { key -> fields.optJSONObject(key)?.let { it.optString("format") == "password" || it.optBoolean("writeOnly") } == true }) return null
        if (fields.length() !in 1..30 || (bindings.keys().asSequence().toSet() intersect fields.keys().asSequence().toSet()).isNotEmpty()) return null
        val contract = JSONObject().put("tool", tool).put("bindings", bindings).put("input_fields", fields)
            .put("required", schema.optJSONArray("required") ?: JSONArray())
        return contract.takeIf { it.toString().length <= 16000 }
    }
    fun validateInput(contract: JSONObject, input: JSONObject) {
        require(input.toString().length <= 16000) { "输入过长" }
        val fields = contract.getJSONObject("input_fields")
        val keys = input.keys().asSequence().toSet()
        require(keys.all { fields.has(it) }) { "输入包含服务器未请求的字段" }
        val required = contract.getJSONArray("required")
        require((0 until required.length()).all { input.has(required.getString(it)) }) { "仍有必填字段未回答" }
        keys.forEach { key ->
            val spec = fields.getJSONObject(key)
            val value = input.opt(key)
            spec.optJSONArray("enum")?.let { options ->
                require((0 until options.length()).any { WorkSession.canonical(options.opt(it)) == WorkSession.canonical(value) }) { "$key 不在候选项中" }
            }
            val type = spec.optString("type")
            require(when (type) {
                "string" -> value is String; "boolean" -> value is Boolean
                "integer" -> value is Number && value.toDouble().isFinite() && value.toDouble() % 1.0 == 0.0
                "number" -> value is Number && value.toDouble().isFinite()
                "object" -> value is JSONObject; "array" -> value is JSONArray; "null" -> value == JSONObject.NULL
                else -> true // Remaining schema semantics are validated by the server, never guessed by the client.
            }) { "$key 的输入类型无效" }
        }
    }
    fun accepts(contract: JSONObject, input: JSONObject, tool: String, args: JSONObject): Boolean = runCatching {
        validateInput(contract, input)
        val expected = JSONObject(contract.getJSONObject("bindings").toString())
        input.keys().forEach { key -> expected.put(key, input.get(key)) }
        tool == contract.getString("tool") && WorkSession.canonical(expected) == WorkSession.canonical(args)
    }.getOrDefault(false)
}
