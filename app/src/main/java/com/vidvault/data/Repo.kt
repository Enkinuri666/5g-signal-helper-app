package com.vidvault.data

import android.content.Context
import com.vidvault.grok.CapturedVideo

class Repo(ctx: Context) {
    val dao = AppDb.get(ctx).dao()

    suspend fun ingest(items: List<CapturedVideo>): Int {
        var added = 0
        for (c in items) {
            val v = Video(c.id, c.url, c.thumb, c.prompt, c.createdAt)
            if (dao.insertNew(v) != -1L) {
                added++
                dao.addTags(Tagger.tags(c.prompt).map { VideoTag(c.id, it) })
            }
        }
        return added
    }
}
