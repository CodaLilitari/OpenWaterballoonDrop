package com.openwbd3.core.media

import com.openwbd3.core.dcr.DcrArchive

/** Immutable after preparation. Players swap it on the UI thread without restarting the round. */
class MediaState private constructor(
    val options: Enhancements,
    val pack: HdPack?,
    val effects: EnhancedEffects?,
) {
    val status: String get() = buildString {
        append(pack?.let { "Pack · ${it.summary}" } ?: "No custom pack")
        if (effects != null && (effects.count != pack?.soundCount || effects.skipped > 0)) {
            append("   ·   ${effects.count} HD sound")
            if (effects.count != 1) append("s")
            if (effects.skipped > 0) append(" (${effects.skipped} skipped)")
        }
    }

    fun change(archive: DcrArchive, next: Enhancements, newPack: HdPack? = pack): MediaState {
        val updated = when {
            !next.hdSound -> null
            effects != null && pack === newPack -> effects
            else -> EnhancedEffects.prepare(archive, newPack)
        }
        return MediaState(next, newPack, updated)
    }

    companion object {
        val classic = MediaState(Enhancements(), null, null)
    }
}

/** Import turns on only the features represented in this pack. */
fun Enhancements.withPack(pack: HdPack) = copy(
    hdTextures = hdTextures || pack.textureCount > 0,
    hdSound = hdSound || pack.soundCount > 0,
)
