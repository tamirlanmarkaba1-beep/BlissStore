package com.tomatik.blissstore

import android.app.Application
import com.tomatik.blissstore.data.Api
import com.tomatik.blissstore.data.Prefs
import com.tomatik.blissstore.download.Downloads
import com.tomatik.blissstore.download.Notifications

class BlissApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        Api.init(this)
        Notifications.createChannels(this)
        Downloads.init(this)
    }

    companion object {
        /** true, пока MainActivity видна: только тогда можно открывать системный установщик */
        @Volatile var inForeground = false
    }
}
