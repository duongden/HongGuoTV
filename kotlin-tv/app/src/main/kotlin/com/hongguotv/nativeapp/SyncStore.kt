// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.Context
import android.content.SharedPreferences
import com.hongguotv.core.SyncMode
import com.hongguotv.core.SyncOp
import com.hongguotv.core.SyncOutbox
import com.hongguotv.core.SyncRecord
import com.hongguotv.core.SyncTombstone

/**
 * 同步状态的持久化仓库。按账号 id 分命名空间：换账号自动重置为默认关闭，
 * 退出登录不清（下次登录同一账号仍记得开关）。
 *
 * 用 SharedPreferences 而非 Library 的 serial writer：同步状态读写都在主线程/IO 轻量发生，
 * 且需要与 Library 备份完全隔离（不进导出备份，避免把 A 账号的墓碑带到 B 账号）。
 */
class SyncStore(context: Context) {
    private val app = context.applicationContext
    private val prefs: SharedPreferences = app.getSharedPreferences("cloud-sync-v1", Context.MODE_PRIVATE)

    /** 当前活跃账号的 id；未登录时为空。所有读写都针对这个账号。 */
    @Volatile
    var accountKey: String = ""
        private set

    @Synchronized
    fun bindAccount(key: String) {
        accountKey = key
    }

    private fun keyOf(suffix: String) = "sync:$accountKey:$suffix"

    @Synchronized
    fun record(): SyncRecord {
        if (accountKey.isBlank()) return SyncRecord()
        return SyncRecord.decode(prefs.getString(keyOf("record"), null))
    }

    @Synchronized
    fun save(record: SyncRecord) {
        if (accountKey.isBlank()) return
        prefs.edit().putString(keyOf("record"), record.encode()).apply()
    }

    /** 追加墓碑；同一 seriesId + kind 只保留最新一条。 */
    @Synchronized
    fun addTombstone(
        seriesId: String,
        kind: SyncTombstone.Kind,
        deletedAt: Long = System.currentTimeMillis(),
    ) {
        if (accountKey.isBlank() || seriesId.isBlank()) return
        val current = record()
        val kept = current.tombstones.filterNot { it.seriesId == seriesId && it.kind == kind } +
            SyncTombstone(seriesId, deletedAt, kind)
        save(current.copy(tombstones = kept))
    }

    /** 墓碑推云端成功后移除（收藏走取消收藏、历史走软删除）。 */
    @Synchronized
    fun clearTombstone(seriesId: String, kind: SyncTombstone.Kind) {
        if (accountKey.isBlank()) return
        val current = record()
        val kept = current.tombstones.filterNot { it.seriesId == seriesId && it.kind == kind }
        save(current.copy(tombstones = kept))
    }

    /** CLOUD_WINS 以账号为准时，本机此前的删除意图全部作废。 */
    @Synchronized
    fun clearAllTombstones() {
        if (accountKey.isBlank()) return
        save(record().copy(tombstones = emptyList()))
    }

    /**
     * 重新观看某剧时撤回「删除历史」意图：清 HISTORY 墓碑，并移除队列里同剧尚未发出的
     * 历史删除动作。漏掉队列那步的后果：重看新进度刚入队，旧的 HistoryDelete 晚到又把云端
     * 刚写入的记录删掉；漏掉墓碑那步的后果：下一轮 MERGE 按墓碑把新记录从本机抹掉。
     * 没有相关墓碑时直接返回，不产生任何读写开销。
     */
    @Synchronized
    fun clearHistoryTombstone(seriesId: String) {
        if (accountKey.isBlank() || seriesId.isBlank()) return
        val current = record()
        val hit = current.tombstones.filterNot { it.seriesId == seriesId && it.kind == SyncTombstone.Kind.HISTORY }
        if (hit.size == current.tombstones.size) return
        save(current.copy(tombstones = hit))
        val raw = prefs.getString(keyOf("outbox"), null) ?: return
        runCatching {
            val box = SyncOutbox.decode(raw)
            val stale = box.snapshot()
                .filterIsInstance<SyncOp.HistoryDelete>()
                .filter { it.seriesId == seriesId }
            if (stale.isNotEmpty()) {
                stale.forEach { box.remove(it) }
                prefs.edit().putString(keyOf("outbox"), box.encode()).apply()
            }
        }
    }

    @Synchronized
    fun setMode(mode: SyncMode) {
        if (accountKey.isBlank()) return
        save(record().copy(mode = mode))
    }

    /**
     * 同步命名空间迁移：登录或冷启动时 profile 偶发失败会先落在 deviceId/cookie 临时 key 下，
     * 之后拿到真实 profile.id 时把旧 key 的记录（开关/墓碑/游标）与待上行队列搬到正式 key。
     *
     * 旧 key 代表「当前这次登录会话」已生效的状态（含用户手动关闭的 OFF），因此整体覆盖
     * 目标 key，避免正式 key 下上次会话遗留的 MERGE 把用户手动关闭的状态又顶回开启。
     */
    @Synchronized
    fun migrate(fromKey: String, toKey: String) {
        if (fromKey.isBlank() || toKey.isBlank() || fromKey == toKey) return
        val oldRaw = prefs.getString("sync:$fromKey:record", null) ?: return
        val editor = prefs.edit().putString("sync:$toKey:record", oldRaw)
        val oldOutbox = prefs.getString("sync:$fromKey:outbox", null)
        if (oldOutbox != null) {
            editor.putString("sync:$toKey:outbox", oldOutbox)
        } else {
            editor.remove("sync:$toKey:outbox")
        }
        editor.remove("sync:$fromKey:record").remove("sync:$fromKey:outbox").apply()
    }

    @Synchronized
    fun setLastSyncAt(time: Long) {
        if (accountKey.isBlank()) return
        save(record().copy(lastSyncAt = time))
    }

    /** 账号退出时只解绑，不删数据——重新登录同一账号要记得开关与墓碑。 */
    @Synchronized
    fun unbind() {
        accountKey = ""
    }

    // ---------------------------------------------------------------- 待上行队列

    /**
     * 读当前账号的待上行队列。没有队列（或账号未绑定）时返回空队列。
     * 队列与墓碑同库不同键：墓碑防「复活」，队列防「丢失」，两者生命周期独立。
     */
    @Synchronized
    fun outbox(): SyncOutbox {
        if (accountKey.isBlank()) return SyncOutbox.empty()
        return SyncOutbox.decode(prefs.getString(keyOf("outbox"), null))
    }

    /**
     * 清空当前账号的待上行队列。
     *
     * 只有两种场景会走到这里：用户关掉同步（隔离态不上行）、单向覆盖（CLOUD_WINS/LOCAL_WINS）
     * 已经用全量结果吸收掉积压。日常排空一律用 [removeOutboxAll] —— 故意不提供「整份写回」，
     * 因为它会被误用成排空路径：上传耗时期间用户新点的收藏会被那份旧快照整片覆盖掉。
     */
    @Synchronized
    fun clearOutbox() {
        if (accountKey.isBlank()) return
        prefs.edit().putString(keyOf("outbox"), SyncOutbox.empty().encode()).apply()
    }

    /**
     * 批量移除已成功上行的动作（排空一轮结束时调一次）。
     *
     * 为什么不是「取快照 → 发完 → 整份写回」：上传一次要几十毫秒到几秒（起 JS Runtime），
     * 这段时间用户完全可能又收藏了一部剧。「读快照 → 发请求 → 把快照写回去」会把那期间
     * enqueue 的新项一起抹掉 —— 用户看到的是「刚点的收藏过一会儿自己没了」。
     *
     * 为什么也不是「发一条删一条」：删一条要 decode + encode 整份 JSON，队列积压 400 条时
     * 就是 400 次全量序列化。这里在一轮排空结束后一次性提交，正常情况只写一次盘。
     * 中途进程被杀也不会有问题：已发成功的项还在队列里，下次重发一遍而已（云端接口幂等）。
     */
    @Synchronized
    fun removeOutboxAll(ops: List<SyncOp>) {
        if (accountKey.isBlank() || ops.isEmpty()) return
        val box = SyncOutbox.decode(prefs.getString(keyOf("outbox"), null))
        ops.forEach { box.remove(it) }
        prefs.edit().putString(keyOf("outbox"), box.encode()).apply()
    }

    /**
     * 入队一个待上行动作。读-改-写在同一把锁里完成，
     * 避免「播放进度」与「收藏」两条线程同时 enqueue 时互相覆盖对方的新增项。
     */
    @Synchronized
    fun enqueueOutbox(op: SyncOp) {
        if (accountKey.isBlank()) return
        val box = SyncOutbox.decode(prefs.getString(keyOf("outbox"), null))
        box.enqueue(op)
        prefs.edit().putString(keyOf("outbox"), box.encode()).apply()
    }

    /** 待上行条数，供 UI 显示「还有 N 条没有写进云端」。 */
    fun pendingCount(): Int = outbox().size()
}
