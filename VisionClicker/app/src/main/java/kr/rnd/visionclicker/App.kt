package kr.rnd.visionclicker

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kr.rnd.visionclicker.data.AppDb
import kr.rnd.visionclicker.data.Repository
import kr.rnd.visionclicker.data.Settings
import org.opencv.android.OpenCVLoader

class App : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var repo: Repository
        private set
    lateinit var settings: Settings
        private set
    var openCvReady = false
        private set

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        repo = Repository(this, AppDb.create(this), appScope)
        openCvReady = OpenCVLoader.initLocal()
    }
}
