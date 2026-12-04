package com.example.genbrush.ui.tasks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.genbrush.data.local.PreferencesManager
import com.example.genbrush.data.local.db.GenerationTaskEntity
import com.example.genbrush.data.provider.ProviderRegistry
import com.example.genbrush.data.repository.GenerationTaskManager
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class GenerationTaskViewModel(
    private val taskManager: GenerationTaskManager,
    private val registry: ProviderRegistry,
    private val prefs: PreferencesManager
) : ViewModel() {
    val tasks = taskManager.observeTasks()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun refreshRecovery() {
        taskManager.resumeRecoverableTasks()
    }

    fun cancel(taskId: String) {
        viewModelScope.launch { taskManager.cancelTask(taskId) }
    }

    fun providerName(task: GenerationTaskEntity): String =
        registry.resolve(task.providerId).definition.displayName(prefs.language)

    companion object {
        fun factory(
            taskManager: GenerationTaskManager,
            registry: ProviderRegistry,
            prefs: PreferencesManager
        ) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return GenerationTaskViewModel(taskManager, registry, prefs) as T
            }
        }
    }
}
