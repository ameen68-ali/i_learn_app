package com.ilearn.app

import android.app.Application
import com.ilearn.app.repository.CourseRepository
import com.ilearn.app.tutor.ProviderProfileStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Process-wide application container owning shared storage, repositories, and background tasks
 * so configuration changes or Activity recreation never orphan ongoing downloads or translations.
 */
class ILearnApp : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val providerProfiles: ProviderProfileStore by lazy {
        ProviderProfileStore(this)
    }

    val repository: CourseRepository by lazy {
        CourseRepository(this, providerProfiles)
    }

    override fun onCreate() {
        super.onCreate()
        // Warm encrypted profile storage and course snapshot on IO off the startup main thread.
        appScope.launch {
            providerProfiles.activeId
            repository.refreshData()
        }
    }
}
