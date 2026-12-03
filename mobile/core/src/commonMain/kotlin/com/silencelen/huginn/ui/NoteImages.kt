package com.silencelen.huginn.ui

import com.silencelen.huginn.data.UploadResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.random.Random

/**
 * Images (and other files) in a page note: how the note REFERS to one, where the
 * reference goes, and the bookkeeping of an upload that is still on its way.
 *
 * ⚠ A REFERENCE, NOT A RENDERED IMAGE, ON PURPOSE. A page is plain text that is
 * later sent to a session as words; a picture embedded in it would be one more
 * thing the text cannot carry. What a note holds instead is one readable line
 * naming the file and where huginn stored it, in the same spirit as the chat
 * attachment marker ([AttachmentText.marker]): the person sees what was attached,
 * and a session that is handed the page can open the path with its Read tool.
 *
 * The wording differs from the chat marker (`[Attached image at …]`) deliberately.
 * That marker is matched, and collapsed to "Photo attached", by the chat views and
 * by the daemon; a note's line must not be taken for one by those scanners, and it
 * says "Image:" / "File:" so a person reading the page can tell what it is.
 */
object NoteImages {

    private const val MAX_NAME = 80

    /** Line and paragraph separators, zero-width and bidi controls. */
    private val invisible = Regex("[\\u2028\\u2029\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2069\\uFEFF]")

    /** Drops the tag block U+E0000..U+E007F, which is a surrogate pair (DB40 then DC00..DC7F) in UTF-16. */
    private fun withoutTags(s: String): String {
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            if (s[i].code == 0xDB40 && i + 1 < s.length && s[i + 1].code in 0xDC00..0xDC7F) { i += 2; continue }
            out.append(s[i]); i++
        }
        return out.toString()
    }

    /** A name fit for one line inside square brackets. */
    private fun cleanName(raw: String, fallback: String): String =
        withoutTags(raw.replace(invisible, ""))
            .map { if (it.code < 0x20 || it.code in 0x7f..0x9f || it == '[' || it == ']') ' ' else it }
            .joinToString("")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .take(MAX_NAME)
            .ifBlank { fallback }

    /**
     * The line the note receives.
     *
     * @param path where huginn stored it (the upload answer's `path`), which is
     *   what a session opens. The daemon names its files itself and never uses a
     *   bracket, a space or a newline in one.
     */
    fun reference(name: String, path: String, image: Boolean, readable: Boolean): String {
        val label = if (image) "Image" else "File"
        val n = cleanName(name, if (image) "image" else "file")
        return if (readable) "[$label: $n at $path — view it with the Read tool.]"
        else "[$label: $n at $path — a binary; inspect it with shell tools rather than Read.]"
    }

    /** The note after an insertion, and where the cursor belongs afterwards. */
    data class Inserted(val text: String, val cursor: Int)

    /**
     * Puts [ref] on a line of its own at [at]. Everything the note already said is
     * kept byte for byte; the only additions are [ref] and the line breaks it
     * needs to stand alone. The cursor lands on the line after it, so the next
     * thing typed does not run into the reference.
     */
    fun insert(text: String, at: Int, ref: String): Inserted {
        val i = at.coerceIn(0, text.length)
        val before = text.substring(0, i)
        val after = text.substring(i)
        val lead = if (before.isEmpty() || before.endsWith("\n")) "" else "\n"
        val tail = if (after.startsWith("\n")) "" else "\n"
        val head = before + lead + ref
        // When the note already breaks here, the cursor steps over that break.
        val cursor = head.length + 1
        return Inserted(head + tail + after, cursor)
    }

    /** The note after folding in landed references: [rejected] could not be placed, with the reason. */
    data class Applied(
        val text: String,
        val cursor: Int,
        val rejected: List<Pair<NoteUploads.Landed, String>>,
    )

    /**
     * Folds every item in [items] into the note, each one into the result of the
     * one before it, so two uploads that land together both stay. [cursor] is where
     * the first goes; each later one follows the one before it.
     */
    fun applyLanded(text: String, cursor: Int, items: List<NoteUploads.Landed>): Applied {
        var t = text
        var c = cursor
        val rejected = ArrayList<Pair<NoteUploads.Landed, String>>()
        for (item in items) {
            val problem = insertProblem(t, item.reference)
            if (problem != null) { rejected += item to problem; continue }
            val ins = insert(t, c, item.reference)
            t = ins.text
            c = ins.cursor
        }
        return Applied(t, c, rejected)
    }

    /** Why [ref] cannot be added to [text], or null: a page holds a fixed amount. */
    fun insertProblem(text: String, ref: String): String? {
        val grown = insert(text, text.length, ref).text
        return if (ScratchpadRules.contentProblem(grown) != null)
            "the page is too full to hold the reference (at most ${ScratchpadRules.MAX_CONTENT} characters)"
        else null
    }
}

/**
 * The uploads a page's editor has in flight, and the references that landed.
 *
 * Platform-free: each shell hands [start] the work to do (transcode, stream, POST
 * to the same `/v1/uploads` route chat uses) and gets back the progress, the
 * failure line and the references to insert. Nothing is ever uploaded here that
 * a shell did not hand over, which is the whole of "a text paste stays a text
 * paste".
 *
 * @param openPad the page the editor shows RIGHT NOW. An upload that finishes
 *   after the person moved to another page is not written into that other page —
 *   the failure line says so instead.
 */
class NoteUploads(
    private val scope: CoroutineScope,
    private val openPad: () -> String?,
) {
    data class Pending(val id: String, val padId: String, val label: String)

    /** A finished upload, waiting for its editor to put it at the cursor. */
    data class Landed(val padId: String, val label: String, val reference: String)

    private val _pending = MutableStateFlow<List<Pending>>(emptyList())
    val pending: StateFlow<List<Pending>> = _pending.asStateFlow()

    private val _landed = MutableStateFlow<List<Landed>>(emptyList())
    val landed: StateFlow<List<Landed>> = _landed.asStateFlow()

    private val _failure = MutableStateFlow<String?>(null)

    /** What went wrong last, for one line under the editor; null when nothing did. */
    val failure: StateFlow<String?> = _failure.asStateFlow()

    private val jobs = HashMap<String, Job>()

    fun dismissFailure() { _failure.value = null }

    /**
     * Starts one upload for page [padId].
     *
     * @return false, with [failure] set, when ten are already in flight. A
     *   failure of [work] is not thrown; it ends up in [failure] and no reference
     *   is made.
     */
    fun start(padId: String, label: String, image: Boolean, work: suspend () -> UploadResult): Boolean {
        if (_pending.value.size >= AttachBatch.MAX_ITEMS) {
            _failure.value = AttachBatch.refusedNote(_pending.value.size, 1)
            return false
        }
        _failure.value = null
        val id = "n-" + Random.nextInt(0, 0x10000000).toString(16).padStart(7, '0')
        _pending.update { it + Pending(id, padId, label) }
        val job = scope.launch {
            val result = runCatching { work() }
            _pending.update { list -> list.filterNot { it.id == id } }
            jobs.remove(id)
            result.onSuccess { out ->
                if (openPad() != padId) {
                    _failure.value = "$label uploaded, but you had left that page, so it was not added to it"
                } else {
                    _landed.update { it + Landed(padId, label, NoteImages.reference(label, out.path, image, out.readable)) }
                }
            }.onFailure { t ->
                if (t is CancellationException) throw t
                _failure.value = "could not add $label: ${t.message?.takeIf { it.isNotBlank() } ?: "the upload failed"}"
            }
        }
        if (job.isActive) jobs[id] = job
        return true
    }

    /** Drops one upload; if it is still in flight it is cancelled and leaves no trace. */
    fun cancel(id: String) {
        jobs.remove(id)?.cancel()
        _pending.update { list -> list.filterNot { it.id == id } }
    }

    /** Cancels everything in flight (the editor is going away). */
    fun close() {
        jobs.values.toList().forEach { it.cancel() }
        jobs.clear()
        _pending.value = emptyList()
    }

    /** What landed for [padId], in order; each is handed over once. */
    fun take(padId: String): List<Landed> {
        var mine = emptyList<Landed>()
        _landed.update { all ->
            mine = all.filter { it.padId == padId }
            all.filterNot { it.padId == padId }
        }
        return mine
    }

    /** The editor could not place a landed reference; say so, with the reason. */
    fun reject(label: String, why: String) {
        _failure.value = "$label uploaded but was not added: $why"
    }
}
