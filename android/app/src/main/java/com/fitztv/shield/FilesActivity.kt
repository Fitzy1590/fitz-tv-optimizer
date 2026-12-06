package com.fitztv.shield

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.format.Formatter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import okio.sink
import okio.source

/**
 * Two-way file transfer over Wi-Fi: browse the Shield's storage (/sdcard) and
 * upload phone files into the current folder, or download Shield files to the
 * phone. Streams over the same ADB connection as the rest of the app.
 */
class FilesActivity : Screen() {
    private class Entry(val name: String, val dir: Boolean, val size: Long)

    private val root = "/sdcard"
    private var path = root
    private lateinit var pathView: TextView
    private lateinit var status: TextView
    private lateinit var list: LinearLayout
    private var pendingDownload: Entry? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val c = column()
        c.addView(text("Shield files", 26f, bold = true))
        pathView = text(path, 14f, color = COLOR_SAFE)
        c.addView(pathView)
        status = text("Tap a folder to open it. Tap a file, or long-press anything, for Download / Delete.", 12f, color = COLOR_MUTED)
        c.addView(status)
        c.addView(row().apply {
            addView(small("⬆ Up") { up() })
            addView(small("Upload here") { pickUpload() })
            addView(small("New folder") { newFolder() })
            addView(small("Refresh") { load() })
        })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        c.addView(list)
        setContentView(ScrollView(this).apply { addView(c) })
        load()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (path != root) up() else super.onBackPressed() }

    private fun up() {
        if (path == root) return
        path = path.substringBeforeLast('/').ifEmpty { root }; load()
    }

    private fun load() {
        pathView.text = path
        background(work = {
            val out = Engine.shell(host(), "ls -lA ${q(path)}/ 2>&1")
            out.lines().mapNotNull(::parse).sortedWith(compareBy({ !it.dir }, { it.name.lowercase() }))
        }) { r ->
            r.onFailure { status.text = error(it) }
            r.onSuccess { render(it) }
        }
    }

    private fun render(entries: List<Entry>) {
        list.removeAllViews()
        status.text = if (entries.isEmpty()) "Empty folder." else "${entries.size} items"
        for (e in entries.take(500)) {
            val label = if (e.dir) "📁  ${e.name}" else "${e.name}\n${Formatter.formatShortFileSize(this, e.size)}"
            list.addView(button(label) { if (e.dir) { path = "$path/${e.name}"; load() } else actions(e) }.apply {
                setOnLongClickListener { actions(e); true }
            })
        }
        if (entries.size > 500) list.addView(text("Showing the first 500 items.", 12f, color = COLOR_MUTED))
    }

    private fun actions(e: Entry) {
        val items = if (e.dir) arrayOf("Delete folder") else arrayOf("Download to phone", "Delete")
        AlertDialog.Builder(this).setTitle(e.name).setItems(items) { _, i ->
            if (!e.dir && i == 0) {
                pendingDownload = e
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"; putExtra(Intent.EXTRA_TITLE, e.name)
                }, REQ_SAVE)
            } else confirm("Delete ${e.name}?", "This permanently removes it from the Shield${if (e.dir) ", with everything inside it" else ""}.", "Delete") { delete(e) }
        }.show()
    }

    private fun delete(e: Entry) {
        val target = "$path/${e.name}"
        background(work = { Engine.shell(host(), "rm -r ${q(target)} 2>&1") }) { r ->
            r.onFailure { status.text = error(it) }
            r.onSuccess { if (it.isNotEmpty()) status.text = it; load() }
        }
    }

    private fun newFolder() {
        val input = EditText(this).apply { hint = "Folder name"; isSingleLine = true }
        AlertDialog.Builder(this).setTitle("New folder").setView(input)
            .setPositiveButton("Create") { _, _ ->
                val n = clean(input.text.toString())
                if (n.isEmpty()) return@setPositiveButton
                background(work = { Engine.shell(host(), "mkdir -p ${q("$path/$n")} 2>&1") }) { r ->
                    r.onFailure { status.text = error(it) }
                    r.onSuccess { if (it.isNotEmpty()) status.text = it; load() }
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun pickUpload() = startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"; putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
    }, REQ_UPLOAD)

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        when (requestCode) {
            REQ_UPLOAD -> {
                val uris = data.clipData?.let { cd -> (0 until cd.itemCount).map { cd.getItemAt(it).uri } }
                    ?: listOfNotNull(data.data)
                upload(uris)
            }
            REQ_SAVE -> data.data?.let { download(pendingDownload ?: return, it) }
        }
    }

    private fun upload(uris: List<Uri>) {
        val dest = path
        background(work = {
            uris.mapIndexed { i, uri ->
                val name = clean(displayName(uri))
                runOnUiThread { status.text = "Uploading ${i + 1}/${uris.size}: $name…" }
                contentResolver.openInputStream(uri)!!.use { Engine.push(host(), it.source(), "$dest/$name") }
                name
            }
        }) { r ->
            r.onFailure { status.text = error(it) }
            r.onSuccess { status.text = "Uploaded ${it.size} file(s) to $dest"; load() }
        }
    }

    private fun download(e: Entry, to: Uri) {
        val from = "$path/${e.name}"
        background(work = {
            runOnUiThread { status.text = "Downloading ${e.name}…" }
            contentResolver.openOutputStream(to, "w")!!.use { Engine.pull(host(), from, it.sink()) }
        }) { r ->
            r.onFailure { status.text = error(it) }
            r.onSuccess { status.text = "Saved ${e.name} (${Formatter.formatShortFileSize(this, e.size)}) to your phone." }
        }
    }

    private fun displayName(uri: Uri): String =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: "file"

    /** Strips path separators and shell-hostile characters from a file/folder name. */
    private fun clean(n: String) = n.replace(Regex("[/\\\\\u0000-\u001f]"), "_").trim().trim('.')

    private fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"

    /** Parses one `ls -lA` line: `-rw-rw---- 1 u0_a1 sdcard_rw 1234 2024-05-01 12:00 name`. */
    private fun parse(line: String): Entry? {
        val m = LS.matchEntire(line) ?: return null
        val kind = m.groupValues[1][0]
        if (kind != 'd' && kind != '-') return null
        return Entry(m.groupValues[3], kind == 'd', m.groupValues[2].toLongOrNull() ?: 0)
    }

    companion object {
        private const val REQ_UPLOAD = 11
        private const val REQ_SAVE = 12
        private val LS = Regex("""^(\S{10})\s+\d+\s+\S+\s+\S+\s+(\d+)\s+\d{4}-\d\d-\d\d\s+\d\d:\d\d\s+(.+)$""")
    }
}
