package com.example

import android.app.Application
import com.example.data.StartupDiagnostics
import com.example.source.network.GlobalNetworkPolicy
import com.example.source.network.NetworkSettingsStore

class ReaderApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        StartupDiagnostics.install(this)
        com.example.data.LibraryStorage.initialize(this)
        GlobalNetworkPolicy.initialize(this, NetworkSettingsStore.get(this))
        com.example.source.network.DirectCronetTransport.init(this)
    }
}
