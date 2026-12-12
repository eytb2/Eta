package io.github.mangi.eta.agent.work

import android.content.Context
import org.robolectric.RuntimeEnvironment
import io.github.mangi.eta.agent.subagent.LegacySubagentImporter
import io.github.mangi.eta.data.db.EtaDatabase
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class SubagentPersistenceTest {
    @get:Rule val temp = TemporaryFolder()

    private val context: Context get() = RuntimeEnvironment.getApplication()

    /** 旧文件按会话哈希命名；只用已知持久会话枚举，绝不从哈希猜 key。 */
    @Test
    fun legacyFileIsOnlyMatchedThroughKnownConversationKeys() {
        val directory = temp.newFolder("contexts")
        writeLegacyFile(directory, "owner")
        val ownerFile = File(directory, LegacySubagentImporter.fileNameFor("owner"))
        assertTrue(ownerFile.exists())
        val report = LegacySubagentImporter.importKnownScopes(context, listOf("other"), directory)
        assertEquals(0, report.imported)
        assertEquals(0, report.skippedExisting)
        assertTrue(ownerFile.exists())
    }

    /** 旧上下文恢复必须保留只读限制、补齐中断工具，且导入后源文件不删除。 */
    @Test
    fun legacyDecodePreservesReadonlyAndClosesUnknownCallsWithoutReexecution() {
        val directory = temp.newFolder("contexts")
        val file = writeLegacyFile(directory, "owner", writable = false)
        val decoded = LegacySubagentImporter.decode(JSONObject(file.readText())).single()
        assertEquals("sub_1", decoded.subagentId)
        assertTrue(decoded.readonly)
        assertEquals("tool", decoded.history.last().role)
        assertTrue(decoded.history.last().content.contains("TOOL_INTERRUPTED"))
        assertTrue(file.exists())
    }

    /** Room v36 是唯一写入权威：重复导入按 (scope, id) 判重，已有行保持不被覆盖。 */
    @Test
    fun importIsIdempotentAndKeepsExistingRows() {
        val directory = temp.newFolder("contexts")
        writeLegacyFile(directory, "import-scope", writable = false)
        val first = LegacySubagentImporter.importKnownScopes(context, listOf("import-scope"), directory)
        assertEquals(1, first.imported)
        writeLegacyFile(directory, "import-scope", writable = true)
        val second = LegacySubagentImporter.importKnownScopes(context, listOf("import-scope"), directory)
        assertEquals(0, second.imported)
        assertEquals(1, second.skippedExisting)
        val row = runBlocking {
            EtaDatabase.get(context).subagentSessionDao().findRow("import-scope", "sub_1")
        }
        assertEquals("sub_1", row?.subagentId)
        assertTrue(row?.readonlyMode == true)
        assertTrue(File(directory, LegacySubagentImporter.fileNameFor("import-scope")).exists())
    }

    private fun writeLegacyFile(
        directory: File,
        conversation: String,
        writable: Boolean = true,
    ): File {
        val entry = JSONObject()
            .put("id", "sub_1")
            .put(
                "profile",
                JSONObject()
                    .put("name", "custom")
                    .put("summary", "summary")
                    .put("when", "when")
                    .put("highlights", JSONArray(listOf("read")))
                    .put("role", "role")
                    .put("write", writable)
                    .put("builtin", false)
                    .put("override", false)
                    .put("disallowed", JSONArray(listOf("terminal"))),
            )
            .put(
                "history",
                JSONArray(
                    listOf(
                        JSONObject()
                            .put("role", "user")
                            .put("content", "task"),
                        JSONObject()
                            .put("role", "assistant")
                            .put(
                                "toolCallsJson",
                                """[{"id":"pending","type":"function","function":{"name":"read_file","arguments":"{}"}}]""",
                            ),
                    ),
                ),
            )
        val file = File(directory, LegacySubagentImporter.fileNameFor(conversation))
        file.writeText(JSONObject().put("entries", JSONArray().put(entry)).toString())
        return file
    }
}
