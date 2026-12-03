package com.silencelen.huginn.desktop.attach

import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.ui.NoteUploads
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.image.BufferedImage
import java.io.File

/**
 * What a page note's editor hands a paste, a drop or the file dialog to.
 *
 * The same intake ladder as a chat composer ([AwtTransfer] decides what the
 * clipboard holds), the same transcode ([ImageTranscode]) and the same route and
 * limits ([HuginnClient.upload] / [HuginnClient.uploadStream], which is
 * `POST /v1/uploads`) — only the outcome differs: instead of a chip waiting for a
 * send, a finished upload becomes a reference line in the note ([NoteUploads]).
 *
 * Nothing is uploaded unless it is handed in here, and [AwtTransfer.consumeClipboard]
 * hands in nothing for a plain text clipboard, so a text paste stays a text paste.
 *
 * @param padId the page that is open when the thing arrives; read per call.
 */
class NoteImageSink(
    private val client: HuginnClient,
    private val uploads: NoteUploads,
    private val padId: () -> String?,
) : AttachSink {

    override fun attachFiles(files: List<File>) {
        val pad = padId() ?: return
        files.filter { it.isFile }.forEach { file ->
            val name = file.name
            val image = FileKind.looksLikeImage(name) && ImageTranscode.canDecode(file)
            uploads.start(pad, if (image) ImageScale.jpegName(name) else name, image) {
                if (image) {
                    val jpeg = withContext(Dispatchers.Default) { ImageTranscode.fromFile(file) }
                        ?: error("could not read that image")
                    client.upload(jpeg, ImageTranscode.MIME, ImageScale.jpegName(name))
                } else {
                    client.uploadStream(FileKind.mime(file), name, FileByteStream(file))
                }
            }
        }
    }

    override fun attachImage(image: BufferedImage, name: String) {
        val pad = padId() ?: return
        val label = ImageScale.jpegName(name)
        uploads.start(pad, label, image = true) {
            val jpeg = withContext(Dispatchers.Default) { ImageTranscode.fromImage(image) }
                ?: error("could not encode that image")
            client.upload(jpeg, ImageTranscode.MIME, label)
        }
    }

    override fun attachImageBytes(bytes: ByteArray, name: String) {
        val pad = padId() ?: return
        val label = ImageScale.jpegName(name)
        uploads.start(pad, label, image = true) {
            val jpeg = withContext(Dispatchers.Default) { ImageTranscode.fromBytes(bytes) }
                ?: error("could not read that image")
            client.upload(jpeg, ImageTranscode.MIME, label)
        }
    }

    /** Ctrl/Cmd+V: true when the clipboard held an image or file and it is now uploading. */
    fun paste(): Boolean = AwtTransfer.consumeClipboard(this)
}
