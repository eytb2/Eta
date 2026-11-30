package io.github.mangi.eta.agent.callai

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.core.ModuleConfig
import io.github.mangi.eta.core.safeLogType
import io.github.mangi.eta.data.datastore.SettingsDataStore
import io.github.mangi.eta.data.repository.ProviderRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/**
 * 面向 `com.xiaomi.aiasst.service` Hook 的双向同步 Binder 通道。
 *
 * 相较于异步 oneway `Messenger`，`ContentProvider.call()` 会直接传递调用方前台优先级、
 * 在独立 Binder 工作线程执行并精准提供 `Binder.getCallingUid()`，降低主线程调度依赖，明确返回超时和失败；系统电池策略仍可能中断网络。
 */
internal class CallAiBridgeProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != METHOD_CALL && method != METHOD_PING) return null
        val appContext = context?.applicationContext ?: return null
        val callingUid = Binder.getCallingUid()
        if (!isCallerAllowed(appContext, callingUid)) {
            val packages = runCatching {
                appContext.packageManager.getPackagesForUid(callingUid)?.joinToString(",")
            }.getOrNull().orEmpty()
            AndroidAgentLogger.warn("CallAI bridge rejected uid=$callingUid pkgs=$packages")
            closeExtraPfd(extras)
            return CallAiServiceBackend.failureBundle(
                fallbackStock = true,
                error = "unauthorized_caller:$callingUid",
            )
        }

        val identity = Binder.clearCallingIdentity()
        return try {
            handleAuthorizedCall(appContext, method, extras)
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    private fun handleAuthorizedCall(appContext: Context, method: String, extras: Bundle?): Bundle {
        ensureAppRepositoriesInitialized(appContext)
        if (method == METHOD_PING) {
            return Bundle().apply {
                putBoolean(CallAiServiceBackend.KEY_OK, true)
                putBoolean(KEY_IGNORE_BATTERY_OPTIMIZATIONS, isIgnoringBatteryOptimizations(appContext))
            }
        }

        val requestCopy = extras?.let(::Bundle) ?: return CallAiServiceBackend.failureBundle(
            fallbackStock = true,
            error = "missing_request_bundle",
        )
        val op = requestCopy.getString(CallAiServiceBackend.KEY_OP).orEmpty()
        val timeoutMs = timeoutMsForOp(op, requestCopy.getBoolean(CallAiServiceBackend.KEY_IS_PARTIAL))
        val startedAt = SystemClock.elapsedRealtime()

        return try {
            val result = runBlocking(Dispatchers.IO) {
                withTimeout(timeoutMs) {
                    CallAiServiceBackend.handle(appContext, requestCopy)
                }
            }
            val elapsedMs = SystemClock.elapsedRealtime() - startedAt
            val ok = result.getBoolean(CallAiServiceBackend.KEY_OK, false)
            val error = result.getString(CallAiServiceBackend.KEY_ERROR).orEmpty()
            if (ok) {
                AndroidAgentLogger.info("CallAI bridge op=$op ok=true elapsedMs=$elapsedMs")
            } else {
                AndroidAgentLogger.warn("CallAI bridge op=$op ok=false elapsedMs=$elapsedMs error=$error")
            }
            result
        } catch (_: TimeoutCancellationException) {
            closeExtraPfd(requestCopy)
            val elapsedMs = SystemClock.elapsedRealtime() - startedAt
            AndroidAgentLogger.warn("CallAI bridge timeout op=$op elapsedMs=$elapsedMs")
            CallAiServiceBackend.failureBundle(
                fallbackStock = true,
                error = "backend_timeout:$op",
            ).apply {
                putString(
                    CallAiServiceBackend.KEY_REQUEST_ID,
                    requestCopy.getString(CallAiServiceBackend.KEY_REQUEST_ID).orEmpty(),
                )
            }
        } catch (throwable: Throwable) {
            closeExtraPfd(requestCopy)
            AndroidAgentLogger.warn("CallAI bridge op=$op failed: type=${throwable.safeLogType()}")
            CallAiServiceBackend.failureBundle(
                fallbackStock = true,
                error = throwable.message ?: throwable.safeLogType(),
            ).apply {
                putString(
                    CallAiServiceBackend.KEY_REQUEST_ID,
                    requestCopy.getString(CallAiServiceBackend.KEY_REQUEST_ID).orEmpty(),
                )
            }
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    private fun closeExtraPfd(bundle: Bundle?) {
        if (bundle == null) return
        val pfd = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            bundle.getParcelable(CallAiServiceBackend.KEY_PCM_PFD, ParcelFileDescriptor::class.java)
        } else {
            @Suppress("DEPRECATION")
            bundle.getParcelable(CallAiServiceBackend.KEY_PCM_PFD)
        }
        runCatching { pfd?.close() }
    }

    companion object {
        const val AUTHORITY = "io.github.mangi.eta.callai.bridge"
        const val METHOD_CALL = "call"
        const val METHOD_PING = "ping"
        const val KEY_IGNORE_BATTERY_OPTIMIZATIONS = "call_ai_ignore_battery"

        private val PROVIDER_URI = Uri.parse("content://$AUTHORITY")

        fun uri(): Uri = PROVIDER_URI

        internal fun timeoutMsForOp(op: String, partial: Boolean = false): Long = when (op) {
            CallAiServiceBackend.OP_ASR -> if (partial) 7_000L else 22_000L
            CallAiServiceBackend.OP_NLP -> 14_000L
            CallAiServiceBackend.OP_TTS -> 18_000L
            CallAiServiceBackend.OP_RESET -> 3_000L
            else -> 12_000L
        }

        internal fun isCallerAllowed(
            context: Context,
            callingUid: Int,
            myUid: Int = Process.myUid(),
            resolvePackagesForUid: (Int) -> Array<String>? = { uid ->
                runCatching { context.packageManager.getPackagesForUid(uid) }.getOrNull()
            },
        ): Boolean {
            if (callingUid == myUid) return true
            val packages = resolvePackagesForUid(callingUid).orEmpty()
            return packages.any { it in ModuleConfig.AGENT_RUNTIME_ENTRY_PACKAGES }
        }

        internal fun isIgnoringBatteryOptimizations(context: Context): Boolean {
            val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            return powerManager?.isIgnoringBatteryOptimizations(context.packageName) ?: false
        }

        private fun ensureAppRepositoriesInitialized(appContext: Context) {
            SettingsDataStore.init(appContext)
            ProviderRepository.init(appContext)
        }
    }
}
