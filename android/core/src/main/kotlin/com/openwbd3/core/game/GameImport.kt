package com.openwbd3.core.game

import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.dcr.GameVariant
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.MessageDigest

const val MAX_MOVIE_SIZE = 8 * 1024 * 1024

/** Document providers need not expose a length. Both front ends use the same limit. */
fun readMovie(input: InputStream): ByteArray {
    val data = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val n = input.read(buffer)
        if (n < 0) break
        require(data.size() + n <= MAX_MOVIE_SIZE) { "Choose a .dcr file up to 8 MiB." }
        data.write(buffer, 0, n)
    }
    return data.toByteArray()
}

/** Check identity and playable data before touching a previous library entry. */
fun openMovie(bytes: ByteArray, expected: GameVariant? = null): Wbd3Engine {
    // The Wayback index labels the unconfirmed earlier movie with a SHA-1 digest.
    // Never let the trilogy's fallback assign it to the player's WBD3 slot.
    val historicalId = MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it) }
    require(historicalId != "595244cdafaadb69d47f209cb59195e871d71586") {
        "This matches 3DJROOF.dcr (1997). Its identity is under study and it is not playable yet."
    }
    val archive = DcrArchive(bytes)
    val engine = Wbd3Engine(archive)
    require(expected == null || expected == engine.gameVariant) { "This file has changed. Import it again." }
    require(engine.levels.isNotEmpty() && engine.stageWidth in 1..2048 && engine.stageHeight in 1..1536) {
        "No playable levels or valid stage in this movie."
    }
    if (archive.sha256 !in DcrArchive.KNOWN_RETAIL_HASHES) {
        require(archive.memberNumberByName("Center Bomber")?.let { it in archive.bitmaps } == true) {
            "This edition is missing the rooftop player."
        }
    }
    return engine
}
