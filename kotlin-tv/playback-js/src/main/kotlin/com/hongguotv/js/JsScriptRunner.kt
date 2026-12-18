// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.js

import android.os.SystemClock

import com.dokar.quickjs.QuickJs
import com.hongguotv.core.RequestScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.InterruptedIOException
import java.security.MessageDigest

/** 脚本调用结果：[data] 是 API 返回值的 JSON 文本，由调用方按需解析。 */
class JsCallResult(
    val ok: Boolean,
    val data: String?,
    val error: String?,
    val code: String?,
)

/**
 * QuickJS 运行时宿主：常驻 runtime 池 + 一次调用借一个 runtime。
 *
 * 为什么是池而不是「一次调用一个 runtime」：quickjs-kt 1.0.18 的 native 层把 jclass
 * 全局引用放在进程级 static、全程无锁，运行期 create/close 并发会触发 native SIGABRT。
 * 池把全部 create 集中到预热阶段（[runtimeGate] 下串行完成），运行期只借还不创建，
 * static 槽冻结后 evaluate 可安全并发——既保住稳定性，又恢复任务并发、省掉每次新建开销。
 *
 * 状态隔离：每次借出都会重装 host 绑定、注入设备身份、重新 evaluate(main.js 字节码)，
 * 把 globalThis 上的 HongguoAPI 等导出重建一遍，语义等同「全新 runtime」；调用结束归还。
 * 超时/异常也不销毁——官方测试证明中断后 runtime 仍可复用，下次借出会重建状态。
 *
 * 其它要点（对应 README §宿主怎么调用）：
 *  - main.js 编译成 QuickJS 字节码缓存（内存 + 可选磁盘），509KB 源码不重复编译；
 *  - quickjs-kt 的 evaluate 会驱动 JS 微任务直到 Promise 落定（evalAndAwait），
 *    main.js「全部导出 async」的契约因此直接成立，无需手动泵微任务；
 *  - withTimeout 取消协程时会中断 evaluate（1.0.18 起支持），JS 死循环也能掐掉。
 */
class JsScriptRunner(
    private val host: JsEngineHost,
    private val scriptSource: () -> ByteArray,
    private val bytecodeCache: JsBytecodeCache = JsBytecodeCache.memoryOnly(),
    private val jobDispatcher: CoroutineDispatcher = JsRuntimeThreads.dispatcher,
) {
    /** 脚本标识（内容 sha256 前 16 位），用于字节码缓存键与诊断日志。每次调用都要用，缓存一份。 */
    private val digest: String by lazy {
        val bytes = scriptSource()
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes)
        hash.take(8).joinToString("") { "%02x".format(it) }
    }

    fun scriptDigest(): String = digest

    /**
     * 调用 main.js 的导出函数。
     * @param function HongguoAPI 上的函数名（白名单字符校验，防注入）
     * @param argsJson 位置参数数组的 JSON 文本，如 `[{"dramaId":"123"}]`
     */
    suspend fun call(
        function: String,
        argsJson: String,
        timeoutMillis: Long = DEFAULT_TIMEOUT_MS,
    ): JsCallResult {
        require(FUNCTION_NAME.matches(function)) { "非法函数名：$function" }
        // TimeoutCancellationException cancels a child job, not the navigation parent Job.
        // Capture the propagated scope so timeout and caller cancellation both abort OkHttp.
        val requestScope = RequestScope.currentScope()
        val callStarted = SystemClock.elapsedRealtime()
        JsRuntimeDiagnostics.event("JS_CALL_START", mapOf("function" to function, "timeoutMs" to timeoutMillis))
        return try {
            withTimeout(timeoutMillis) {
                val timeoutJob = currentCoroutineContext()[kotlinx.coroutines.Job]
                val timeoutCancellation = if (requestScope != null && timeoutJob != null) {
                    requestScope.cancelOnCancellation(timeoutJob)
                } else null
                try {
                    val waitStarted = SystemClock.elapsedRealtime()
                    // 首次调用触发全局池预热（串行 create）；之后运行期只借还，不再 create/close。
                    // 优先级从协程上下文读：取流路径会包 JsPriority.INTERACTIVE，可占预留位，
                    // 不用排在前面的后台预热之后；其余调用默认走后台队列。
                    val interactive = JsPriority.isInteractive(currentCoroutineContext())
                    val runtime = JsRuntimeThreads.borrow(interactive)
                    JsRuntimeDiagnostics.event(
                        "JS_RUNTIME_ACQUIRED",
                        mapOf(
                            "function" to function,
                            "waitMs" to (SystemClock.elapsedRealtime() - waitStarted),
                            "interactive" to interactive,
                        ),
                    )
                    try {
                        withContext(jobDispatcher) {
                            // 池是全局共享的（热更新前后 host 不同）：每次借用都用当前 host
                            // 重装绑定，define 为覆盖式、实例级操作，独占借用期间安全。
                            with(host) { runtime.install() }
                            invokeOn(runtime, function, argsJson)
                        }
                    } finally {
                        // 超时/异常也归还：官方测试证明中断后 runtime 仍可复用，
                        // 下次借用会重新 evaluate bytecode 重建 globalThis 状态。
                        JsRuntimeThreads.recycle(runtime)
                    }
                } finally {
                    timeoutCancellation?.dispose()
                }
            }
        } catch (error: TimeoutCancellationException) {
            JsRuntimeDiagnostics.event(
                "JS_CALL_TIMEOUT",
                mapOf(
                    "function" to function,
                    "timeoutMs" to timeoutMillis,
                    "elapsedMs" to (SystemClock.elapsedRealtime() - callStarted),
                ),
            )
            requestScope?.cancel()
            JsCallResult(false, null, "脚本执行超时（${timeoutMillis}ms）", "SCRIPT_TIMEOUT")
        } catch (error: CancellationException) {
            requestScope?.cancel()
            throw error
        } finally {
            JsRuntimeDiagnostics.event(
                "JS_CALL_END",
                mapOf("function" to function, "elapsedMs" to (SystemClock.elapsedRealtime() - callStarted)),
            )
        }
    }

    /**
     * 在一次借出的 runtime 上执行脚本。
     *
     * 状态隔离：每次都重新注入设备身份、重新 evaluate bytecode。这样即便上一次调用
     * 被中断留下了未完成的 promise/全局残留，本次也会把 globalThis 上的 HongguoAPI 等
     * 导出整体重建，语义等同「全新 runtime」，无需 create/close。
     *
     * 为什么 evaluate 必须幂等：池里同一个 runtime 会被反复借出，源码里的顶层 `const meta`
     * 等声明第二次求值时会撞上「redeclaration of meta」（全局词法环境里已存在）。
     * 解决办法见 [loadBytecode]：把源码包进 IIFE，顶层 const/let/var 全部降为函数局部变量，
     * 每次 evaluate 都是全新作用域，可无限次重复。唯一需要显式挂回 globalThis 的是顶层
     * `var HongguoApp`（脚本内部有 g.HongguoApp 读取）。
     */
    private suspend fun invokeOn(quickJs: QuickJs, function: String, argsJson: String): JsCallResult {
        return try {
            // 在 main.js 求值前注入设备身份：命中缓存则跳过 device_register 网络往返。
            with(host) { quickJs.injectDeviceIdentity() }
            val bytecode = loadBytecode(quickJs)
            quickJs.evaluate<Any?>(bytecode)
            val payload = callFunction(quickJs, function, argsJson)
            JsCallResult(true, payload, null, null)
        } catch (error: CancellationException) {
            // 页面销毁 / 请求取消 / 超时中断：向上传播，runtime 由调用方归还池。
            throw error
        } catch (error: Throwable) {
            JsCallResult(false, null, error.message ?: error.javaClass.simpleName, classify(error))
        }
    }

    private fun loadBytecode(quickJs: QuickJs): ByteArray {
        // 加 iife 版本后缀：磁盘上可能存着旧版（未包裹）的 bytecode，必须让它失效，
        // 否则命中旧缓存后 evaluate 仍会在同一 runtime 上重复声明顶层 const。
        val key = scriptDigest() + "@" + quickJs.version + "@iife1"
        bytecodeCache.get(key)?.let { return it }
        val source = String(scriptSource(), Charsets.UTF_8)
        val bytecode = quickJs.compile(wrapInIife(source), filename = "main.js")
        bytecodeCache.put(key, bytecode)
        return bytecode
    }

    /**
     * 把 main.js 包进一层 IIFE，使源码里约 26 个顶层 const/let 与 7 个顶层 var 变成
     * 函数局部变量——这样同一个 runtime 重复 evaluate 不会触发 redeclaration。
     *
     * 脚本大部分模块本身就是 `(function(g){...})(globalThis)` 形态，靠 g 挂载共享状态；
     * 唯一在顶层 `var HongguoApp=...` 定义、又被别处用 `g.HongguoApp` 读取的声明，
     * 包裹后会丢失全局可见性，故在 IIFE 末尾显式挂回 globalThis。
     * 导出面（HongguoAPI 的 33 个键）与未包裹时逐字节一致，已在 Node vm 下验证。
     */
    private fun wrapInIife(source: String): String =
        "(function(g){\n${patchScript(source)}\nif(typeof HongguoApp!=='undefined')g.HongguoApp=HongguoApp;\n})(globalThis);"

    /**
     * 宿主侧脚本补丁：放行「系列剧」(series_album) 榜单分组。
     *
     * 官方热更脚本(v1.0.46 实测)的 rankingBoards() 白名单只认 4 个分组，spider.rankings()
     * 的正则也不含 series_album，导致本 App 内置的「系列剧」剧种签永远拿不到榜单数据——
     * 即使 Kotlin 侧 resolveBoardId 造出 id，也会被脚本判 INVALID_BOARD。数据源头在远程脚本，
     * App 侧无法改服务端，故在源码编译前对这两处白名单做精确字符串补丁。
     *
     * 每处都做「命中才替换、找不到就跳过」的容错：脚本哪天官方自己放行了，替换自然落空，
     * 不会重复插入；脚本结构大改导致字符串对不上时也只是补丁失效（系列剧仍无数据），
     * 绝不让整份脚本编译失败、拖垮其它榜单。补丁内容固定，bytecode 缓存键含脚本摘要，
     * 脚本一变缓存自动失效，无需额外版本号。
     */
    private fun patchScript(source: String): String {
        var patched = source
        // ① rankingBoards() 的分组白名单：补上 series_album。
        val groupWhitelist = "['all', 'human', 'comic_series_rank', 'ai_playlet']"
        if (patched.contains(groupWhitelist)) {
            patched = patched.replace(
                groupWhitelist,
                "['all', 'human', 'comic_series_rank', 'ai_playlet', 'series_album']",
            )
        }
        // ② spider.rankings() 的 boardId 正则：补上 series_album。
        val idRegex = "(all|human|comic_series_rank|ai_playlet)"
        if (patched.contains(idRegex)) {
            patched = patched.replace(
                idRegex,
                "(all|human|comic_series_rank|ai_playlet|series_album)",
            )
        }
        return patched
    }

    /**
     * 三段式调用：注入参数 → 执行 async 导出（evaluate 内部等 Promise 落定）→ 取回 JSON。
     * 用全局变量传参而不是字符串拼接函数体，参数永远走 JSON 解析路径。
     */
    private suspend fun callFunction(quickJs: QuickJs, function: String, argsJson: String): String {
        val args = runCatching {
            org.json.JSONTokener(argsJson).nextValue() as? org.json.JSONArray
        }.getOrNull() ?: org.json.JSONArray()
        // 池 runtime 复用：清掉上一次调用（尤其超时中断）可能残留的结果，
        // 避免本次 promise 尚未落定时误读到旧值。
        quickJs.evaluate<Any?>("globalThis.__thlResult = undefined; globalThis.__thlArgs = $args;")
        val runner = """
            (function () {
              var api = globalThis.HongguoAPI;
              if (!api || typeof api["$function"] === 'undefined') {
                globalThis.__thlResult = { ok: false, error: '脚本缺少导出：$function', code: 'MISSING_EXPORT' };
                return;
              }
              // 属性型导出（如 meta: {id,name,version}）直接返回值，不走调用路径。
              if (typeof api["$function"] !== 'function') {
                globalThis.__thlResult = { ok: true, data: api["$function"] };
                return;
              }
              var promise;
              try {
                promise = api["$function"].apply(null, globalThis.__thlArgs);
              } catch (error) {
                globalThis.__thlResult = { ok: false, error: String((error && error.message) || error), code: error && error.code != null ? String(error.code) : null };
                return;
              }
              Promise.resolve(promise).then(function (value) {
                globalThis.__thlResult = { ok: true, data: value === undefined ? null : value };
              }, function (error) {
                globalThis.__thlResult = { ok: false, error: String((error && error.message) || error), code: error && error.code != null ? String(error.code) : null };
              });
            })();
        """.trimIndent()
        quickJs.evaluate<Any?>(runner)
        val raw = quickJs.evaluate<String>(
            "globalThis.__thlResult === undefined ? 'null' : JSON.stringify(globalThis.__thlResult)"
        )
        val json = org.json.JSONObject(raw)
        if (!json.optBoolean("ok")) {
            throw JsCallException(
                json.optString("error").ifBlank { "脚本调用失败" },
                json.optString("code").ifBlank { "SCRIPT_ERROR" },
            )
        }
        return json.opt("data")?.toString() ?: "null"
    }

    private fun classify(error: Throwable): String = when (error) {
        is InterruptedIOException -> "CANCELLED"
        is java.util.concurrent.CancellationException -> "CANCELLED"
        is JsCallException -> error.code
        else -> "SCRIPT_ERROR"
    }

    /** 脚本主动抛出的业务错误（带 vendor 的 code，如 INVALID_CHAPTER / PLAYBACK_FAILED）。 */
    class JsCallException(message: String, val code: String) : RuntimeException(message)

    companion object {
        const val DEFAULT_TIMEOUT_MS = 25_000L
        private val FUNCTION_NAME = Regex("[A-Za-z_$][A-Za-z0-9_$]{0,63}")
    }
}


/** App 层注入持久化接收器；JS 模块不反向依赖播放器或设置页面。 */
object JsRuntimeDiagnostics {
    @Volatile private var sink: ((String, Map<String, Any?>) -> Unit)? = null

    fun install(receiver: ((String, Map<String, Any?>) -> Unit)?) {
        sink = receiver
    }

    internal fun event(name: String, fields: Map<String, Any?> = emptyMap()) {
        runCatching { sink?.invoke(name, fields) }
    }
}
