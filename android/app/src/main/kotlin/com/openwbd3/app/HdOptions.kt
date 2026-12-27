package com.openwbd3.app

import android.app.Activity
import android.app.AlertDialog
import android.widget.ArrayAdapter
import com.openwbd3.core.media.Enhancements
import com.openwbd3.core.media.MediaState
import com.openwbd3.core.media.Picture

/** Keep these controls scrollable on small and split-screen devices. */
internal fun Activity.showHdOptions(
    media: MediaState,
    initial: Enhancements,
    applyChanges: (Enhancements) -> Unit,
    importZip: (Enhancements) -> Unit,
    detach: (Enhancements) -> Unit,
    cancel: () -> Unit,
) {
    var next = initial
    fun rows() = listOf(
        "HD textures    ·    ${if (next.hdTextures) "On" else "Off"}",
        "Picture scaling    ·    ${next.picture.label}",
        "HD sound    ·    ${if (next.hdSound) "48 kHz" else "Off"}",
        media.status,
    )
    val builder = AlertDialog.Builder(this)
    val adapter = object : ArrayAdapter<String>(builder.context, android.R.layout.simple_list_item_1, rows().toMutableList()) {
        override fun isEnabled(position: Int) = position < 3
        override fun areAllItemsEnabled() = false
    }
    builder.setTitle("HD picture & sound")
        .setAdapter(adapter, null)
        .setPositiveButton("Apply") { _, _ -> applyChanges(next) }
        .setNeutralButton("Import ZIP") { _, _ -> importZip(next) }
        .setOnCancelListener { cancel() }
    if (media.pack != null) builder.setNegativeButton("Detach") { _, _ -> detach(next) }
    val dialog = builder.show()
    dialog.listView.setOnItemClickListener { _, _, which, _ ->
        next = when (which) {
            0 -> next.copy(hdTextures = !next.hdTextures)
            1 -> next.copy(picture = Picture.entries[(next.picture.ordinal + 1) % Picture.entries.size])
            2 -> next.copy(hdSound = !next.hdSound)
            else -> return@setOnItemClickListener
        }
        adapter.setNotifyOnChange(false)
        adapter.clear()
        adapter.addAll(rows())
        adapter.notifyDataSetChanged()
    }
}
