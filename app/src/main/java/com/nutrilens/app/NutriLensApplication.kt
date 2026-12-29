package com.nutrilens.app

import android.app.Application
import com.nutrilens.app.bg.AnalysisScheduler
import com.nutrilens.app.bg.BackupWorker
import com.nutrilens.app.bg.ReminderSync
import com.nutrilens.app.notifications.NotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class NutriLensApplication : Application() {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        com.nutrilens.app.net.AppNetwork.observe(this)
        NotificationHelper.ensureChannels(this)
        BackupWorker.schedule(this)
        appScope.launch(Dispatchers.IO) {
            AnalysisScheduler.recoverPending(this@NutriLensApplication)
        }
        appScope.launch(Dispatchers.IO) {
            ReminderSync.sync(this@NutriLensApplication)
        }
    }
}