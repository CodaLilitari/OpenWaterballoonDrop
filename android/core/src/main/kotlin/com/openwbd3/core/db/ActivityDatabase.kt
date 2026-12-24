package com.openwbd3.core.db

data class ButtonDef(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val castName: String,
    val locH: Int,
    val locV: Int,
    val state: String,
    val eventCode: String,
    val eventArg: Int,
    val keyEquiv: String,
) {
    val isActive: Boolean get() = state == "NORMAL" && right > left && bottom > top
    fun contains(x: Int, y: Int): Boolean = isActive && x in left..right && y in top..bottom
}

data class ActivityDef(
    val activityId: Int,
    val kind: String,
    val frameLabel: String,
    val buttons: List<ButtonDef>,
    val title: String,
    val bodyLines: List<String>,
)

data class LevelWave(
    val targetType: String,
    val difficulty: Int,
)

data class LevelDef(
    val levelNumber: Int,
    val activityId: Int,
    val title: String,
    val maxTargets: Int,
    val projectileType: String,
    val timeLimitSec: Int,
    val waves: List<LevelWave>,
)

data class ActivityDatabase(
    val activities: Map<Int, ActivityDef>,
    val orderedActivities: List<ActivityDef>,
    val levels: List<LevelDef>,
) {
    companion object {
        fun parse(rawText: String): ActivityDatabase {
            val lines = rawText
                .replace("\r\n", "\n")
                .replace("\r", "\n")
                .split("\n")
                .map { it.trim() }

            var idx = 0
            while (idx < lines.size && !lines[idx].startsWith("~")) idx++

            val activities = LinkedHashMap<Int, ActivityDef>()
            val ordered = ArrayList<ActivityDef>()
            val levels = ArrayList<LevelDef>()

            while (idx < lines.size) {
                if (lines[idx].startsWith("^")) break
                if (!lines[idx].startsWith("~")) {
                    idx++
                    continue
                }
                idx++
                if (idx >= lines.size) break
                val hdr = lines[idx].split(",").map { it.trim() }
                val actId = hdr[0].toInt()
                val kind = hdr[1].removePrefix("#").uppercase()
                idx++

                val spec = ArrayList<String>()
                while (idx < lines.size && !lines[idx].uppercase().startsWith("#BUTTON")) {
                    spec.add(lines[idx])
                    idx++
                }
                val frameLabel = spec.firstOrNull().orEmpty()

                val buttons = ArrayList<ButtonDef>()
                while (idx < lines.size && lines[idx].uppercase().startsWith("#BUTTON")) {
                    val p = lines[idx].split(",").map { it.trim() }
                    if (p.size >= 13) {
                        buttons.add(
                            ButtonDef(
                                left = p[2].toInt(),
                                top = p[3].toInt(),
                                right = p[4].toInt(),
                                bottom = p[5].toInt(),
                                castName = p[6],
                                locH = p[7].toInt(),
                                locV = p[8].toInt(),
                                state = p[9].removePrefix("#").uppercase(),
                                eventCode = p[10].removePrefix("#"),
                                eventArg = p[11].toIntOrNull() ?: 0,
                                keyEquiv = p[12].removePrefix("#").uppercase(),
                            )
                        )
                    }
                    idx++
                }

                val title = if (idx < lines.size) lines[idx++] else ""
                val body = ArrayList<String>()
                while (idx < lines.size && !lines[idx].startsWith("~") && !lines[idx].startsWith("^")) {
                    if (lines[idx].isNotEmpty()) body.add(lines[idx])
                    idx++
                }

                val act = ActivityDef(actId, kind, frameLabel, buttons, title, body)
                // Note: Rules8..Rules13 all share ID 108 in the original Main Activity DB!
                // Keep ordered list so Rules Next/Back steps through every Rules0..Rules13 screen cleanly.
                if (!activities.containsKey(actId)) activities[actId] = act
                ordered.add(act)

                if (kind == "ROOFBOMBER" && body.isNotEmpty()) {
                    val meta = body[0].split(",").map { it.trim() }
                    val waves = ArrayList<LevelWave>()
                    for (wIdx in 1 until body.size) {
                        val wp = body[wIdx].split(",").map { it.trim() }
                        if (wp.size >= 2) {
                            waves.add(LevelWave(wp[0].removePrefix("#"), wp[1].toInt()))
                        }
                    }
                    levels.add(
                        LevelDef(
                            levelNumber = levels.size + 1,
                            activityId = actId,
                            title = title,
                            maxTargets = meta[0].toInt(),
                            projectileType = meta[1].removePrefix("#").uppercase(),
                            timeLimitSec = meta[2].toInt(),
                            waves = waves,
                        )
                    )
                }
            }
            return ActivityDatabase(activities, ordered, levels)
        }
    }
}
