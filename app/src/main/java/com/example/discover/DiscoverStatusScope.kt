package com.example.discover

import com.example.i18n.tr

/** A ranking's meaning takes precedence over a leftover status selection. */
internal data class DiscoverStatusScope(val completedOnly: Boolean = false, val newWorks: Boolean = false) {
    val showStatusChoices get() = !completedOnly && !newWorks
    val hint get() = when {
        completedOnly -> tr("仅显示已确认完结的作品")
        newWorks -> tr("按原站新上架排序，作品可能仍在连载")
        else -> null
    }
    fun effectiveStatus(selection: SerialStatus): SerialStatus = when {
        completedOnly -> SerialStatus.COMPLETED
        newWorks -> SerialStatus.ALL
        else -> selection
    }
}

internal fun discoverStatusScope(dimension: DiscoverDimension, range: String, feedId: String?,
    categoryId: String?, catalog: DiscoverCatalog? = null): DiscoverStatusScope {
    val label = when {
        categoryId != null -> catalog?.categories?.firstOrNull { it.id == categoryId }?.label
        feedId == "native" -> catalog?.feeds?.firstOrNull { it.kind != "personal" }?.label
        feedId != null -> catalog?.feeds?.firstOrNull { it.id == feedId || it.legacyId == feedId }?.label
        dimension == DiscoverDimension.RANKING -> range
        else -> null
    }.orEmpty()
    // Negative labels such as 未完结 / uncompleted must never become completed feeds.
    val completed = !Regex("未完[结結]|未[结結]束|不完[结結]|未完成|not\\s+(?:yet\\s+)?(?:completed|finished)|uncompleted|incomplete|unfinished|ongoing|连载|連載", RegexOption.IGNORE_CASE).containsMatchIn(label) &&
        Regex("完[结結]|已完成|(?<![a-z])(?:completed|finished|ended)(?![a-z])", RegexOption.IGNORE_CASE).containsMatchIn(label)
    val newWorks = Regex("新作|新[书書]|上架|(?<![a-z])new(?:\\s+(?:releases|works))?(?![a-z])|recently\\s+added", RegexOption.IGNORE_CASE).containsMatchIn(label)
    return DiscoverStatusScope(completedOnly = completed, newWorks = newWorks && !completed)
}

internal enum class SerialStatus(val key: String) {
    ALL("全部"), ONGOING("连载"), COMPLETED("完结"), HIATUS("停更"), UNKNOWN("状态未知");

    val label get() = tr(key)
    val isActiveOrComplete get() = this == ONGOING || this == COMPLETED
}

internal fun discoverStatusChoices(scope: DiscoverStatusScope, selection: SerialStatus, entries: List<DiscoverEntry>): List<SerialStatus> {
    if (!scope.showStatusChoices) return emptyList()
    return buildList {
        add(SerialStatus.ALL)
        add(SerialStatus.ONGOING)
        add(SerialStatus.COMPLETED)
        if (selection == SerialStatus.HIATUS || entries.any { serialStatus(it.book.discoverStatus) == SerialStatus.HIATUS })
            add(SerialStatus.HIATUS)
        add(SerialStatus.UNKNOWN)
    }
}

internal fun serialStatus(status: String?): SerialStatus = when (status?.trim()?.lowercase(java.util.Locale.ROOT)) {
    "ongoing", "publishing", "serial", "连载", "連載", "连载中", "連載中", "1" -> SerialStatus.ONGOING
    "completed", "complete", "finished", "ended", "完结", "完結", "已完结", "已完結", "2" -> SerialStatus.COMPLETED
    "hiatus", "cancelled", "停更", "休刊", "暂停更新", "已暂停", "3", "4" -> SerialStatus.HIATUS
    else -> SerialStatus.UNKNOWN
}

internal fun serialLabel(status: String?) = serialStatus(status).label

internal fun filterWorkStatus(works: List<DiscoverWork>, status: SerialStatus): List<DiscoverWork> =
    if (status == SerialStatus.ALL) works else works.mapNotNull { work ->
        work.variants.filter { serialStatus(it.book.discoverStatus) == status }
            .takeIf { it.isNotEmpty() }?.let { work.copy(variants = it) }
    }

internal fun workSerialStatus(work: DiscoverWork): SerialStatus {
    val statuses = work.variants.map { serialStatus(it.book.discoverStatus) }
    return listOf(SerialStatus.COMPLETED, SerialStatus.ONGOING, SerialStatus.HIATUS)
        .firstOrNull { it in statuses } ?: SerialStatus.UNKNOWN
}
