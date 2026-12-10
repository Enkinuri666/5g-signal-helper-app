package com.vidvault

import android.app.Application
import com.vidvault.data.Repo

class VidVaultApp : Application() {
    lateinit var repo: Repo
    override fun onCreate() { super.onCreate(); repo = Repo(this) }
}
