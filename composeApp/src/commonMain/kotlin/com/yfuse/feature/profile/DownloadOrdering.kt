package com.yfuse.feature.profile

import com.yfuse.core.offline.DownloadStatus
import com.yfuse.core.offline.OfflineMedia
import com.yfuse.core.offline.offlineAddedComparator

enum class DownloadFilter(
    val label: String,
) {
    All("全部"),
    Active("进行中"),
    Completed("已完成"),
    Failed("失败"),
}

enum class DownloadSort(
    val label: String,
) {
    Added("添加顺序"),
    Name("名称"),
    Size("大小"),
}

internal data class DownloadOrderingKey(
    val id: String,
    val status: DownloadStatus,
    val order: Long,
    val name: String?,
    val size: Long?,
    val completedBytes: Long,
    val retryScheduled: Boolean,
)

internal fun OfflineMedia.orderingKey(sort: DownloadSort) =
    DownloadOrderingKey(
        id,
        status,
        addedOrder,
        title.takeIf { sort == DownloadSort.Name },
        totalBytes.takeIf { sort == DownloadSort.Size },
        if (status == DownloadStatus.Completed) downloadedBytes else 0L,
        status == DownloadStatus.Queued && nextRetryAt > 0L,
    )

internal fun filterAndSortDownloads(
    items: List<OfflineMedia>,
    filter: DownloadFilter,
    sort: DownloadSort,
): List<OfflineMedia> =
    items
        .filter { item ->
            when (filter) {
                DownloadFilter.All -> true
                DownloadFilter.Active ->
                    item.status in
                        setOf(
                            DownloadStatus.Queued,
                            DownloadStatus.WaitingForWifi,
                            DownloadStatus.Downloading,
                            DownloadStatus.Paused,
                        )
                DownloadFilter.Completed -> item.status == DownloadStatus.Completed
                DownloadFilter.Failed -> item.status == DownloadStatus.Failed
            }
        }.let { values ->
            when (sort) {
                DownloadSort.Added -> values.sortedWith(offlineAddedComparator)
                DownloadSort.Name -> {
                    val names = values.associate { it.id to it.title.lowercase() }
                    values.sortedWith(
                        compareBy<OfflineMedia> { names[it.id] }.then(offlineAddedComparator),
                    )
                }
                DownloadSort.Size ->
                    values.sortedWith(
                        compareByDescending<OfflineMedia> {
                            it.totalBytes.coerceAtLeast(0L)
                        }.then(offlineAddedComparator),
                    )
            }
        }
