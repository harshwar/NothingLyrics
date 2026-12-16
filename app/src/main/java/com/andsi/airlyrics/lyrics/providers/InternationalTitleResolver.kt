package com.andsi.airlyrics.lyrics.providers

import com.andsi.airlyrics.lyrics.LyricsLookupRequest

internal object InternationalTitleResolver {
    fun resolve(request: LyricsLookupRequest): LyricsLookupRequest {
        request.cancellationToken?.throwIfCancellationRequested()
        return request
    }
}
