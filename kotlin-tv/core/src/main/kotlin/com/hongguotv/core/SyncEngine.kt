// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

/**
 * 云账号与本机数据的合并引擎（纯逻辑，无 IO、无 Android 依赖）。
 *
 * 三种开启模式（均为「首次登录时的首次同步方案」；首次成功后上层降级为 MERGE，往后恒为双向同步）：
 * - [SyncMode.MERGE]：合并云端数据（默认）。收藏按 id 取并集、历史按 updatedAt 取新；
 *   本机有云端无 → 上传，云端有本机无 → 下载，命中墓碑的本机删除不被复活。
 * - [SyncMode.CLOUD_WINS]：云端覆盖到本地。本机收藏/历史被云端全集替换，
 *   本机独有的项被丢弃；墓碑清空（本机删除语义让位于云端）。
 * - [SyncMode.LOCAL_WINS]：本地覆盖到云端。本机全集上行到云端，云端本机没有的项
 *   从云端删除（收藏取消 / 历史软删除）；本机全集为最终写回结果。
 *
 * [SyncMode.OFF] 下不合并：本机保持原样，也不产生任何上传动作（账号数据只读隔离）。
 */
object SyncEngine {

    data class Input(
        val mode: SyncMode,
        val cloudFavorites: List<CloudFavorite>,
        val cloudHistory: List<CloudProgress>,
        val localFavorites: List<Series>,
        val localHistory: List<BackupProgress>,
        val record: SyncRecord,
    )

    data class Result(
        /** 合并后应写回本机的收藏全集。 */
        val mergedFavorites: List<Series>,
        /** 合并后应写回本机的历史全集。 */
        val mergedHistory: List<BackupProgress>,
        /** 需要上传到云端的新增收藏（本机有云端无）。 */
        val favoritesToUpload: List<Series>,
        /** 需要取消云端收藏的 seriesId（本机墓碑、云端仍存在）。 */
        val favoriteIdsToRemove: List<String>,
        /** 需要上传云端的进度（云端缺失，或本机更新）。 */
        val progressToUpload: List<CloudProgress>,
        /** 需要从云端软删除的历史（LOCAL_WINS 覆盖时，云端有本机无的项）。 */
        val historyToRemove: List<CloudProgress> = emptyList(),
        /** 各维度计数，供 UI 展示「已合并 N 条」。 */
        val downloadedFavorites: Int,
        val downloadedHistory: Int,
        val uploadedFavorites: Int,
        val uploadedHistory: Int,
    ) {
        val totalChanges: Int
            get() = downloadedFavorites + downloadedHistory + uploadedFavorites + uploadedHistory
    }

    fun merge(input: Input): Result = when (input.mode) {
        SyncMode.OFF -> offResult(input)
        SyncMode.MERGE -> mergeBoth(input)
        SyncMode.CLOUD_WINS -> cloudWins(input)
        SyncMode.LOCAL_WINS -> localWins(input)
    }

    /** 关闭态：保持本机原样，不下载、不上传、不删墓碑。 */
    private fun offResult(input: Input) = Result(
        mergedFavorites = input.localFavorites,
        mergedHistory = input.localHistory,
        favoritesToUpload = emptyList(),
        favoriteIdsToRemove = emptyList(),
        progressToUpload = emptyList(),
        downloadedFavorites = 0, downloadedHistory = 0,
        uploadedFavorites = 0, uploadedHistory = 0,
    )

    /** 以账号为准：本机收藏/历史被云端全集替换，本机独有项丢弃。 */
    private fun cloudWins(input: Input): Result {
        val localFavById = input.localFavorites.associateBy { it.id }
        val localHistById = input.localHistory.associateBy { it.series.id }
        val cloudFav = input.cloudFavorites.map { mergeSeriesMeta(it.series, localFavById[it.series.id]) }
        val cloudHist = input.cloudHistory.map {
            val converted = it.toLocalProgress()
            val localSeries = localHistById[it.series.id]?.series
            if (localSeries != null) converted.copy(series = mergeSeriesMeta(converted.series, localSeries)) else converted
        }
        return Result(
            mergedFavorites = cloudFav,
            mergedHistory = cloudHist,
            favoritesToUpload = emptyList(),
            favoriteIdsToRemove = emptyList(),
            progressToUpload = emptyList(),
            downloadedFavorites = cloudFav.size,
            downloadedHistory = cloudHist.size,
            uploadedFavorites = 0,
            uploadedHistory = 0,
        )
    }

    /** 以本机为准：本机全集上行，云端多余的项从云端删除，本机全集为最终结果。 */
    private fun localWins(input: Input): Result {
        val favTombstones = input.record.tombstones.filter { it.kind == SyncTombstone.Kind.FAVORITE }
            .map { it.seriesId }.toSet()
        val histTombstones = input.record.tombstones.filter { it.kind == SyncTombstone.Kind.HISTORY }
            .map { it.seriesId }.toSet()

        val localFavById = input.localFavorites.associateBy { it.id }
        val localHistById = input.localHistory.associateBy { it.series.id }
        val cloudFavById = input.cloudFavorites.associateBy { it.series.id }
        val cloudHistById = input.cloudHistory.associateBy { it.series.id }

        // 本机全集（剔除墓碑项）即最终结果，也是要全量上行的集合。
        val finalFav = localFavById.filterKeys { it !in favTombstones }.values.toList()
        val finalHist = localHistById.filterKeys { it !in histTombstones }.values.toList()

        // 云端有、本机没有的项 → 从云端删除（覆盖语义）。
        // 命中墓碑的本机项已不在 final 里，云端若仍存在也一并删除。
        val favIdsToRemove = (cloudFavById.keys - finalFav.map { it.id }.toSet()).toList() +
            favTombstones.filter { it in cloudFavById }
        val historyToRemove =
            (cloudHistById.keys - finalHist.map { it.series.id }.toSet()).mapNotNull { cloudHistById[it] }

        return Result(
            mergedFavorites = finalFav,
            mergedHistory = finalHist,
            favoritesToUpload = finalFav,
            favoriteIdsToRemove = favIdsToRemove.distinct(),
            progressToUpload = finalHist.map { it.toCloudProgress() },
            historyToRemove = historyToRemove,
            downloadedFavorites = 0,
            downloadedHistory = 0,
            uploadedFavorites = finalFav.size,
            uploadedHistory = finalHist.size,
        )
    }

    /** 双向合并（默认）：并集，历史按 updatedAt 取新，墓碑阻止复活。 */
    private fun mergeBoth(input: Input): Result {
        val favTombstones = input.record.tombstones.filter { it.kind == SyncTombstone.Kind.FAVORITE }
            .associateBy { it.seriesId }
        val histTombstones = input.record.tombstones.filter { it.kind == SyncTombstone.Kind.HISTORY }
            .associateBy { it.seriesId }

        val cloudFavById = input.cloudFavorites.associateBy { it.series.id }
        val localFavById = input.localFavorites.associateBy { it.id }

        // ---- 收藏：并集，剔除墓碑 ----
        // 本机项若命中收藏墓碑 → 视为已删，不保留、不上传。
        val localFavAlive = localFavById.filterKeys { it !in favTombstones }
        val mergedFav = LinkedHashMap<String, Series>()
        var downloadedFav = 0
        var uploadedFav = 0
        val favToUpload = ArrayList<Series>()
        cloudFavById.forEach { (id, cf) ->
            if (id in favTombstones) return@forEach // 本机已删，云端项不下载
            // 云端收藏接口不下发剧种/tags（脚本条目只有 id/标题/封面），只能落成默认 SHORT。
            // 两边都有时保留本机的剧种与题材元数据，避免同步把漫剧/AI 剧刷成真人剧。
            mergedFav[id] = mergeSeriesMeta(cf.series, localFavById[id])
            // 只有云端有、本机确实没有的才算「下载」——两边都有的那条本机早就有，
            // 再计入会让「已同步 · 下载 N 条」恒等于云端收藏总数（几百条），
            // totalChanges 也永远 >0，用户永远看不到「已是最新」。
            if (id !in localFavById) downloadedFav++
        }
        localFavAlive.forEach { (id, series) ->
            if (mergedFav.containsKey(id)) return@forEach
            mergedFav[id] = series
            favToUpload += series
            uploadedFav++
        }
        // 云端命中收藏墓碑的项，需要推取消收藏。
        val favIdsToRemove = cloudFavById.keys.filter { it in favTombstones }

        // ---- 历史：并集，按 updatedAt 取新，剔除墓碑 ----
        val cloudHistById = input.cloudHistory.associateBy { it.series.id }
        val localHistById = input.localHistory.associateBy { it.series.id }
        val mergedHist = LinkedHashMap<String, BackupProgress>()
        var downloadedHist = 0
        var uploadedHist = 0
        val progressToUpload = ArrayList<CloudProgress>()

        val allIds = (cloudHistById.keys + localHistById.keys).distinct().filter { it !in histTombstones }
        allIds.forEach { id ->
            val cloud = cloudHistById[id]
            val local = localHistById[id]
            when {
                cloud == null && local != null -> {
                    // 本机有云端无 → 保留本机并上传进度。
                    mergedHist[id] = local
                    progressToUpload += local.toCloudProgress()
                    uploadedHist++
                }
                cloud != null && local == null -> {
                    // 云端有本机无 → 下载。
                    mergedHist[id] = cloud.toLocalProgress()
                    downloadedHist++
                }
                cloud != null && local != null -> {
                    // 修复「片尾退出不算看完」之前，本机把看完的位置归零后才上行，云端于是
                    // 存着 position=0 的记录。那不是「一帧没看」：若按 updatedAt 让云端覆盖，
                    // 用户刚修好的已看完状态会被拉回未看完（历史页又挂上「看至第 24 集」）。
                    // 这类记录一律以本机为准，并立刻补传一次（toCloudProgress 会补成片尾）。
                    val staleCloudZero = cloud.position <= 0L && local.completed
                    if (cloud.updatedAt > local.updatedAt && !staleCloudZero) {
                        // 云端更新 → 用云端覆盖本机；云端行同样不带剧种/tags，保留本机剧种的元数据。
                        mergedHist[id] = cloud.toLocalProgress().let {
                            it.copy(series = mergeSeriesMeta(it.series, local.series))
                        }
                        downloadedHist++
                    } else {
                        // 本机更新或相同 → 保留本机；仅本机明显更新时上行。
                        mergedHist[id] = local
                        if (local.updatedAt > cloud.updatedAt || staleCloudZero) {
                            progressToUpload += local.toCloudProgress()
                            uploadedHist++
                        }
                    }
                }
            }
        }

        // 云端命中历史墓碑但本机已删的项：与收藏 favIdsToRemove 同构，合并结果里给出待删除清单。
        // 不能只依赖 outbox：关闭同步会清队列、队列溢出也会丢弃删除意图；缺了这份兜底，
        // 云端旧记录永远删不掉，墓碑又会永久挡住本机重看（新进度被合并结果剔除）。
        val histIdsToRemove = cloudHistById.keys
            .filter { it in histTombstones }
            .mapNotNull { cloudHistById[it] }

        return Result(
            mergedFavorites = mergedFav.values.toList(),
            mergedHistory = mergedHist.values.toList(),
            favoritesToUpload = favToUpload,
            favoriteIdsToRemove = favIdsToRemove,
            progressToUpload = progressToUpload,
            historyToRemove = histIdsToRemove,
            downloadedFavorites = downloadedFav,
            downloadedHistory = downloadedHist,
            uploadedFavorites = uploadedFav,
            uploadedHistory = uploadedHist,
        )
    }

    /**
     * 云端列表条目（收藏/历史）脚本不解析 contentType/tags，Kotlin 侧一律落成 SHORT+空题材。
     * 本机已有同一部剧的完整元数据时（详情/收藏/历史带来的剧种、题材、角标、分集）优先保留，
     * 只采用云端较新的标题/封面/简介等展示字段，避免同步把漫剧/AI 剧覆盖成真人剧。
     */
    private fun mergeSeriesMeta(cloud: Series, local: Series?): Series {
        if (local == null) return cloud
        // 云端默认 SHORT 既可能是真·真人剧，也可能是接口没下发剧种时的兜底；
        // 本机已经识别成漫剧/AI剧时保留本机剧种，否则同步一次就把分类刷回真人剧。
        val keepLocalType = cloud.contentType == ContentType.SHORT && local.contentType != ContentType.SHORT
        if (cloud.tags.isNotBlank() && !keepLocalType) return cloud
        return cloud.copy(
            contentType = if (keepLocalType) local.contentType else cloud.contentType,
            tags = cloud.tags.ifBlank { local.tags },
            badge = cloud.badge.ifBlank { local.badge },
            episodes = cloud.episodes.ifEmpty { local.episodes },
            description = cloud.description.ifBlank { local.description },
        )
    }

    private fun BackupProgress.toCloudProgress() = CloudProgress(
        series = series,
        episodeId = episodeId,
        episodeIndex = episodeIndex,
        // 云端没有 completed 字段，只能按「位置/时长」推断看完；而本地看完会把位置归零，
        // 直接上行会让别的设备以为这一集一帧没看（进度条空、也不显示已看完）。
        // 这里补成片尾，云端与本机口径才对得上。
        position = if (completed && duration > 0L) duration else position,
        duration = duration,
        updatedAt = updatedAt,
    )

    private fun CloudProgress.toLocalProgress() = BackupProgress(
        series = series,
        episodeId = episodeId,
        episodeIndex = episodeIndex,
        position = position,
        duration = duration,
        // 云端没有 completed 字段，且官方 read_history/list 的 current_play_position 是「当前集
        // 播放位置」（看完归零）、duration 是「整剧累计时长」（几百万 ms），两者语义与本地
        // 「单集位置/单集时长」不同，单纯靠 isFinished(position,duration) 判不出看完——
        // 实测官方 APP 已看完的 110 条到这里全被判成未看完，本机只剩 1 条。
        // 官方是以「看到最后一集」(vid_index>=episode_cnt) 认定已看完的，这里对齐同一口径：
        // episodeIndex 是 0-based（见 mapProgress），>= 最后一集即视为整部看完。
        // 位置/时长的片尾余量判据仍保留，兼容历史/别的设备写来的单集口径进度。
        completed = WatchState.isFinished(position, duration) ||
            (episodeCount > 0 && episodeIndex >= episodeCount - 1),
        updatedAt = updatedAt,
        // 云端进度自带总集数，下行时带上，海报卡才能显示「共 N 集」。
        episodeCount = episodeCount,
    )
}
