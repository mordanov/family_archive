package com.familyarchive.tv.browse

import com.familyarchive.core.api.FileDto

/** [baseUrl] is the stored `.../api/v1/`; the server only renders the 256 px size. */
fun thumbnailUrl(baseUrl: String, fileId: Long) = "${baseUrl}files/$fileId/thumbnail?size=256"

/** Full-size video frame when the server made one, otherwise the thumbnail. */
fun posterUrl(baseUrl: String, file: FileDto) =
    if (file.hasPoster) "${baseUrl}files/${file.id}/poster" else thumbnailUrl(baseUrl, file.id)
