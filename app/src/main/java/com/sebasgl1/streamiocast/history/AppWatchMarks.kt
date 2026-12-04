package com.sebasgl1.streamiocast.history

import com.sebasgl1.streamiocast.StremioApp
import com.sebasgl1.streamiocast.data.MetaItem
import com.sebasgl1.streamiocast.data.Video

/** Ver [markWatched]. */
fun StremioApp.setWatched(meta: MetaItem, videos: List<Video>, watched: Boolean) =
    markWatched(history, sync, meta, videos, watched)
