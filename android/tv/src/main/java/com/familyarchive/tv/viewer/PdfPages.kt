package com.familyarchive.tv.viewer

import com.familyarchive.core.api.ArchiveApi
import kotlinx.coroutines.CancellationException

/** Position in a PDF of [count] pages; ◀ ▶ do not wrap around. */
data class PdfPages(val count: Int, val index: Int = 0, val showInfo: Boolean = true) {
    val label: String get() = "${index + 1} / $count"

    fun next() = if (index < count - 1) copy(index = index + 1) else this
    fun previous() = if (index > 0) copy(index = index - 1) else this
    fun toggleInfo() = copy(showInfo = !showInfo)
}

/** The page count, or a failure (request error, or a PDF with no pages). */
suspend fun loadPdfPageCount(api: ArchiveApi, fileId: Long): Result<Int> = try {
    val count = api.pdfInfo(fileId).pageCount
    if (count >= 1) Result.success(count) else Result.failure(IllegalStateException("PDF has no pages"))
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}
