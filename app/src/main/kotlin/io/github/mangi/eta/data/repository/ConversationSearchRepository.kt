package io.github.mangi.eta.data.repository

import android.content.Context
import android.database.Cursor
import androidx.room.withTransaction
import io.github.mangi.eta.data.db.ConversationDao
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.db.openTextStream
import io.github.mangi.eta.ui.model.MAX_SNIPPETS_PER_CONVERSATION
import io.github.mangi.eta.ui.model.SNIPPET_CONTEXT_CHARS
import io.github.mangi.eta.ui.model.SearchMatchSnippet
import io.github.mangi.eta.ui.model.findMatchRanges
import io.github.mangi.eta.ui.model.snippetAround
import io.github.mangi.eta.ui.model.snippetFromWindow
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException

/**
 * 关键字级会话搜索：按会话返回命中片段，而不只是「命中了哪些会话」。
 *
 * 正文经分块存储，单条消息可能远大于内存可承受的量，因此始终流式扫描并只保留
 * 裁剪片段所需的滚动窗口；未命中会话的正文不会被带回界面状态。
 */
internal object ConversationSearchRepository {
    /** 每个会话最多带出的命中片段数，与侧栏展示上限一致。 */
    private const val SNIPPET_LIMIT = MAX_SNIPPETS_PER_CONVERSATION

    /**
     * @return 会话 id → 该会话内的命中片段（按消息顺序，最多 [SNIPPET_LIMIT] 条）。
     * 只包含至少命中一次的会话；纯系统通知命中的会话对应空列表。
     */
    suspend fun searchMatches(
        context: Context,
        query: String,
        matchingNoticeCodes: List<String>,
    ): Map<String, List<SearchMatchSnippet>> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyMap()
        val database = EtaDatabase.get(context.applicationContext)
        database.withTransaction {
            val dao = database.conversationDao()
            val matches = searchMessageStreams(dao, query)
            // 系统通知文案按当前语言即时生成，不落库，只能按 code 反查会话。
            dao.searchSystemNotices(matchingNoticeCodes).forEach { conversationId ->
                if (conversationId !in matches) matches[conversationId] = mutableListOf()
            }
            matches
        }
    }

    private suspend fun searchMessageStreams(
        dao: ConversationDao,
        query: String,
    ): MutableMap<String, MutableList<SearchMatchSnippet>> {
        val matches = mutableMapOf<String, MutableList<SearchMatchSnippet>>()
        val cancellation = currentCoroutineContext()
        dao.messageSearchCursor().use { cursor ->
            while (cursor.moveToNext()) {
                cancellation.ensureActive()
                val conversationId = cursor.getString(1)
                if ((matches[conversationId]?.size ?: 0) >= SNIPPET_LIMIT) continue
                val messageId = cursor.getString(0)
                val type = cursor.getString(2)
                // 短字段（工具名/参数/结果/通知详情/工具汇总）优先；未命中再流式扫正文。
                // system_notice、tool_summary 不属于 textMessageTypes，不会走正文扫描。
                val snippet = detailSnippet(type, cursor, query)
                    ?: if (type in textMessageTypes) {
                        streamContentSnippet(dao, cursor.getString(3), messageId, query, cancellation)
                    } else {
                        null
                    }
                if (snippet != null) {
                    matches.getOrPut(conversationId) { mutableListOf() } += snippet
                }
            }
        }
        return matches
    }

    /** 工具与通知类消息的短字段命中：直接裁片段，无需流式读取正文。 */
    private fun detailSnippet(type: String, cursor: Cursor, query: String): SearchMatchSnippet? {
        val messageId = cursor.getString(0)
        return when (type) {
            "tool" -> {
                val toolName = cursor.getString(4).orEmpty()
                listOf(toolName to toolName, cursor.getString(5).orEmpty() to toolName, cursor.getString(6).orEmpty() to toolName)
                    .firstNotNullOfOrNull { (text, label) ->
                        text.takeIf { it.isNotEmpty() }?.let { candidate ->
                            snippetAround(candidate, query, messageId, label.takeIf { it.isNotBlank() })
                        }
                    }
            }

            "system_notice" -> cursor.getString(6)?.takeIf { it.isNotEmpty() }?.let { detail ->
                snippetAround(detail, query, messageId, label = null)
            }

            "tool_summary" -> toolNameSnippet(cursor.getString(7), query, messageId)

            else -> null
        }
    }

    /**
     * 正文命中：流式扫描分块文本，裁出首个命中的前后文片段。
     *
     * 只保留「上一轮尾部 + 本次读到的块」的滚动窗口：跨块的关键字靠尾部重叠命中，
     * 片段左侧的前后文也来自这段尾部，因此单条超长消息不会整体进内存。
     */
    private suspend fun streamContentSnippet(
        dao: ConversationDao,
        stored: String,
        messageId: String,
        query: String,
        cancellation: CoroutineContext,
    ): SearchMatchSnippet? {
        dao.openTextStream("conversation_messages", messageId, "content", stored)
            .reader(Charsets.UTF_8)
            .use { reader ->
                val buffer = CharArray(DEFAULT_BUFFER_SIZE)
                val window = StringBuilder(SNIPPET_CONTEXT_CHARS + query.length + DEFAULT_BUFFER_SIZE)
                // window 之前已经流过的字符数，用于判断片段左侧是否还有正文可省略。
                var consumedBeforeWindow = 0
                while (true) {
                    cancellation.ensureActive()
                    val count = reader.read(buffer)
                    if (count < 0) return null
                    window.append(buffer, 0, count)
                    val ranges = findMatchRanges(window.toString(), query)
                    if (ranges.isNotEmpty()) {
                        val matchStart = ranges.first().first
                        val start = (matchStart - SNIPPET_CONTEXT_CHARS).coerceAtLeast(0)
                        val end = (matchStart + query.length + SNIPPET_CONTEXT_CHARS)
                            .coerceAtMost(window.length)
                        return snippetFromWindow(
                            window = window.subSequence(start, end),
                            matchStart = matchStart - start,
                            queryLength = query.length,
                            messageId = messageId,
                            label = null,
                            hasLeading = consumedBeforeWindow + start > 0,
                            hasTrailing = end < window.length,
                        )
                    }
                    // 未命中：丢弃不可能再参与匹配的前缀，只留下能与下一块拼出关键字的尾部。
                    val keep = (SNIPPET_CONTEXT_CHARS + query.length - 1).coerceAtMost(window.length)
                    consumedBeforeWindow += window.length - keep
                    window.delete(0, window.length - keep)
                }
            }
    }

    private fun toolNameSnippet(stored: String?, query: String, messageId: String): SearchMatchSnippet? {
        val names = try {
            JSONArray(stored ?: return null)
        } catch (_: JSONException) {
            return null
        }
        for (index in 0 until names.length()) {
            val name = names.optString(index)
            snippetAround(name, query, messageId, label = name)?.let { return it }
        }
        return null
    }

    private val textMessageTypes = setOf("user", "assistant", "thinking", "tool")
}
