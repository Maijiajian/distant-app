package com.ourspace.app.data

/**
 * SharedState 的无冲突合并（G-Set + LWW）。
 * 两个设备各自离线修改后再上线，merge 后结果一致：
 *  - 追加型数据（消息、签到）按 id 求并集；
 *  - 可编辑数据（照片、地点、纪念日、时间轴、资料、设置）按 updatedAt 取新；
 *  - 单例（元信息、观影房间）按 updatedAt / version 取新。
 */
object Merge {
    const val MAX_MESSAGES = 150
    const val MAX_PHOTOS = 90
    const val MAX_EVENTS = 90
    const val MAX_FILMS = 90
    const val MAX_MSG_AGE_DAYS = 120

    fun merge(a: SharedState, b: SharedState): SharedState {
        if (a == b) return a

        val meta = if (b.meta.updatedAt > a.meta.updatedAt) b.meta else a.meta

        val profiles = HashMap(a.profiles)
        b.profiles.forEach { (k, v) ->
            val cur = profiles[k]
            if (cur == null || v.updatedAt > cur.updatedAt) profiles[k] = v
        }

        val tombMap = HashMap<String, Long>()
        (a.tombstones + b.tombstones).forEach { t ->
            val cur = tombMap[t.key]
            if (cur == null || t.updatedAt > cur) tombMap[t.key] = t.updatedAt
        }

        val anniversaries = mergeLww(a.anniversaries, b.anniversaries, "anniv:", tombMap, { it.id }, { it.updatedAt }, { it.deleted })
        val photos = mergeLww(a.photos, b.photos, "photo:", tombMap, { it.id }, { it.updatedAt }, { it.deleted })
            .sortedBy { it.ts }.takeLast(MAX_PHOTOS)
        val places = mergeLww(a.places, b.places, "place:", tombMap, { it.id }, { it.updatedAt }, { it.deleted })
        val events = mergeLww(a.events, b.events, "event:", tombMap, { it.id }, { it.updatedAt }, { it.deleted })
            .sortedBy { it.ts }.takeLast(MAX_EVENTS)

        val messages = (a.messages.asSequence() + b.messages.asSequence())
            .associateBy { it.id }.values
            .sortedBy { it.ts }.takeLast(MAX_MESSAGES)

        val checkins = (a.checkins.asSequence() + b.checkins.asSequence())
            .associateBy { it.id }.values
            .sortedBy { it.ts }.takeLast(200)

        val locations = HashMap(a.locations)
        b.locations.forEach { (k, v) ->
            val cur = locations[k]
            if (cur == null || v.updatedAt > cur.updatedAt) locations[k] = v
        }

        val roomWinner = when {
            b.filmRoom.version > a.filmRoom.version -> b.filmRoom
            b.filmRoom.version < a.filmRoom.version -> a.filmRoom
            b.filmRoom.updatedAt > a.filmRoom.updatedAt -> b.filmRoom
            else -> a.filmRoom
        }
        val filmRoom = roomWinner.copy(
            endedBy = (a.filmRoom.endedBy + b.filmRoom.endedBy).distinct().sorted()
        )

        val filmHistory = mergeLww(a.filmHistory, b.filmHistory, "film:", tombMap, { it.id }, { it.updatedAt }, { it.deleted })
            .sortedBy { it.ts }.takeLast(MAX_FILMS)

        val quickPrefs = HashMap(a.quickPrefs)
        b.quickPrefs.forEach { (k, v) ->
            val cur = quickPrefs[k]
            if (cur == null || v.updatedAt > cur.updatedAt) quickPrefs[k] = v
        }

        val unbound = a.unbound || b.unbound
        val unboundAt = maxOf(a.unboundAt, b.unboundAt)
        val leftUsers = (a.leftUsers + b.leftUsers).filter { it.isNotEmpty() }.distinct()

        return SharedState(
            meta = meta,
            profiles = profiles,
            anniversaries = anniversaries,
            messages = messages,
            photos = photos,
            places = places,
            events = events,
            checkins = checkins,
            locations = locations,
            filmRoom = filmRoom,
            filmHistory = filmHistory,
            quickPrefs = quickPrefs,
            tombstones = tombMap.entries.map { Tombstone(it.key, it.value) }.sortedBy { it.updatedAt }.takeLast(400),
            unbound = unbound,
            unboundAt = unboundAt,
            leftUsers = leftUsers
        )
    }

    private fun <T> mergeLww(
        a: List<T>,
        b: List<T>,
        prefix: String,
        tombstones: Map<String, Long>,
        id: (T) -> String,
        updatedAt: (T) -> Long,
        deleted: (T) -> Boolean
    ): List<T> {
        val map = LinkedHashMap<String, T>()
        a.forEach { map[id(it)] = it }
        b.forEach { item ->
            val cur = map[id(item)]
            if (cur == null || updatedAt(item) > updatedAt(cur)) map[id(item)] = item
        }
        return map.values.filter { item ->
            val tombTs = tombstones[prefix + id(item)]
            !deleted(item) && (tombTs == null || updatedAt(item) > tombTs)
        }
    }
}
