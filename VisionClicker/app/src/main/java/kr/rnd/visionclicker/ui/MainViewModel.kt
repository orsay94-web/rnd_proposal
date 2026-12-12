package kr.rnd.visionclicker.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kr.rnd.visionclicker.App
import kr.rnd.visionclicker.data.LogEntity
import kr.rnd.visionclicker.data.TemplateEntity
import kr.rnd.visionclicker.engine.AutomationHub
import kr.rnd.visionclicker.engine.EngineConfig

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = (app as App).repo
    private val settings = (app as App).settings

    val status = AutomationHub.status
    val running = AutomationHub.running
    val accessibilityOn = AutomationHub.accessibilityConnected

    val templates: StateFlow<List<TemplateEntity>> =
        repo.templates.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val logs: StateFlow<List<LogEntity>> =
        repo.logs(300).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val config = MutableStateFlow(settings.load())
    val consent = MutableStateFlow(settings.consentAccepted)

    fun acceptConsent() {
        settings.consentAccepted = true
        consent.value = true
    }

    fun updateConfig(c: EngineConfig) {
        settings.save(c)
        config.value = settings.load()
    }

    fun addImage(name: String, bitmap: Bitmap, sourceShortSide: Int) =
        viewModelScope.launch { repo.addImage(name, bitmap, sourceShortSide) }

    fun addText(name: String, keyword: String) = viewModelScope.launch { repo.addText(name, keyword) }
    fun update(t: TemplateEntity) = viewModelScope.launch { repo.update(t) }
    fun delete(t: TemplateEntity) = viewModelScope.launch { repo.delete(t) }
    fun move(t: TemplateEntity, up: Boolean) = viewModelScope.launch { repo.move(templates.value, t, up) }
    fun clearLogs() = repo.clearLogs()
}
