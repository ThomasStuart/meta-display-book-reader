package com.lensdefine.reader

import android.app.Application
import com.lensdefine.reader.dat.WearablesSessionManager

class ReaderApplication : Application() {
    lateinit var sessionManager: WearablesSessionManager
        private set

    override fun onCreate() {
        super.onCreate()
        sessionManager = WearablesSessionManager(applicationContext)
        sessionManager.initialize()
    }
}
