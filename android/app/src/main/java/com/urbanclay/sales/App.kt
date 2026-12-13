package com.urbanclay.sales

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Notifier.createChannel(this)
        Jobs.schedule(this)
    }
}
