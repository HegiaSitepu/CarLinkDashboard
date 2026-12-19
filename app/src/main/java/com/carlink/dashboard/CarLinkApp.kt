package com.carlink.dashboard

import android.app.Application
import com.carlink.dashboard.util.LocalLogBuffer

class CarLinkApp : Application() {
    override fun onCreate() {
        super.onCreate()
        LocalLogBuffer.log("APP", "CarLink Dashboard initialized (Zero-Telemetry mode)")
    }
}
