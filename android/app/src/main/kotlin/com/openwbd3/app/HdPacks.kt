package com.openwbd3.app

import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.media.Enhancements
import com.openwbd3.core.media.HdPack
import com.openwbd3.core.media.MediaState
import com.openwbd3.core.media.withPack
import java.io.File
import java.io.InputStream

/** Only touch an app-private copy. Validation and preparation precede the same-directory rename. */
internal class HdPacks(private val directory: File) {
    private fun file(archive: DcrArchive) = File(directory, "hd-${archive.sha256}.zip")

    fun load(archive: DcrArchive): HdPack? =
        file(archive).takeIf { it.isFile }?.let { HdPack.read(it, archive, ::decodeImage) }

    fun install(input: InputStream, archive: DcrArchive, options: Enhancements): MediaState {
        val temp = File.createTempFile("pack-", ".tmp", directory)
        try {
            temp.outputStream().use { HdPack.copy(input, it) }
            val pack = HdPack.read(temp, archive, ::decodeImage)
            val prepared = MediaState.classic.change(archive, options.withPack(pack), pack)
            check(temp.renameTo(file(archive))) { "Could not save the selected pack." }
            return prepared
        } finally {
            temp.delete()
        }
    }

    fun detach(archive: DcrArchive) {
        val target = file(archive)
        check(!target.exists() || target.delete()) { "Could not detach the pack." }
    }
}
