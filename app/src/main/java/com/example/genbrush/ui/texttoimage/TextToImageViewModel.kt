package com.example.genbrush.ui.texttoimage

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.genbrush.data.local.ModelCapability
import com.example.genbrush.data.local.ModelCatalogRules
import com.example.genbrush.data.local.ModelSeed
import com.example.genbrush.data.local.PreferencesManager
import com.example.genbrush.data.local.db.GenerationTaskEntity
import com.example.genbrush.data.provider.ProviderRegistry
import com.example.genbrush.data.provider.SizeOption
import com.example.genbrush.data.repository.GenerationRepository
import com.example.genbrush.data.repository.GenerationTaskManager
import com.example.genbrush.ui.common.mapError
import com.example.genbrush.ui.localization.resolveAppStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class TextToImageState(
    val prompt: String = "",
    val negativePrompt: String = "",
    val selectedModel: String = PreferencesManager.DEFAULT_MODEL,
    val selectedSize: String = PreferencesManager.DEFAULT_SIZE,
    val providerName: String = "",
    val isGenerating: Boolean = false,
    val resultImageFile: File? = null,
    val resultImageId: String? = null,
    val resultImageUrl: String? = null,
    val resultPrompt: String = "",
    val resultModel: String = "",
    val error: String? = null,
    val availableModels: List<String> = emptyList(),
    val availableSizes: List<SizeOption> = emptyList(),
    val elapsedSeconds: Long = 0L
)

class TextToImageViewModel(
    private val repository: GenerationRepository,
    private val prefs: PreferencesManager,
    private val registry: ProviderRegistry,
    private val taskManager: GenerationTaskManager
) : ViewModel() {

    private val _state = MutableStateFlow(TextToImageState())
    val state: StateFlow<TextToImageState> = _state.asStateFlow()
    private var submitJob: Job? = null
    private var taskObserverJob: Job? = null
    private var timerJob: Job? = null
    private var activeTaskId: String? = null

    init {
        refreshModels(applyDefaults = true)
        viewModelScope.launch {
            prefs.configVersion.drop(1).collect { refreshModels(applyDefaults = false) }
        }
        viewModelScope.launch {
            taskManager.latestActiveTask(GenerationTaskEntity.TYPE_TEXT_TO_IMAGE)?.let { observeTask(it.id) }
        }
    }

    fun refreshModels(applyDefaults: Boolean = false) {
        val provider = registry.resolve(prefs.providerId)
        val definition = provider.definition
        val providerId = definition.id
        val catalog = prefs.modelCatalog(
            providerId,
            ModelSeed(
                generationModels = definition.presetGenerationModels,
                editModels = definition.presetEditModels,
                supportsImageEdit = definition.supportsImageEdit
            )
        )
        val models = ModelCatalogRules.visibleIds(catalog, ModelCapability.GENERATION)
        val previousModel = _state.value.selectedModel
        val defaultModel = prefs.defaultModel(providerId, definition.defaultModel)
        val selectedModel = when {
            !applyDefaults && previousModel in models -> previousModel
            defaultModel in models -> defaultModel
            previousModel in models -> previousModel
            definition.defaultModel in models -> definition.defaultModel
            else -> models.firstOrNull() ?: previousModel
        }
        val sizes = provider.supportedSizes(selectedModel)
        val safeSize = if (!applyDefaults && _state.value.selectedSize in sizes.map { it.value }) {
            _state.value.selectedSize
        } else {
            ensureSupportedSize(prefs.defaultSize(providerId), sizes)
        }
        _state.update {
            it.copy(
                providerName = definition.displayName(prefs.language),
                availableModels = models,
                selectedModel = selectedModel,
                availableSizes = sizes,
                selectedSize = safeSize
            )
        }
    }

    fun applyRegenerate(
        prompt: String,
        negativePrompt: String?,
        model: String,
        size: String?
    ) {
        val current = _state.value
        val provider = registry.resolve(prefs.providerId)
        val targetModel = if (model in current.availableModels) model else current.selectedModel
        val sizes = provider.supportedSizes(targetModel)
        val targetSize = if (!size.isNullOrBlank() && sizes.any { it.value == size }) {
            size
        } else {
            ensureSupportedSize(current.selectedSize, sizes)
        }
        _state.update {
            it.copy(
                prompt = prompt,
                negativePrompt = negativePrompt.orEmpty(),
                selectedModel = targetModel,
                availableSizes = sizes,
                selectedSize = targetSize,
                error = null
            )
        }
    }

    fun updatePrompt(value: String) {
        _state.update { it.copy(prompt = value) }
    }

    fun updateNegativePrompt(value: String) {
        _state.update { it.copy(negativePrompt = value) }
    }

    fun selectModel(model: String) {
        val provider = registry.resolve(prefs.providerId)
        val sizes = provider.supportedSizes(model)
        val safeSize = ensureSupportedSize(_state.value.selectedSize, sizes)
        _state.update { it.copy(selectedModel = model, availableSizes = sizes, selectedSize = safeSize) }
    }

    fun selectSize(size: String) {
        _state.update { it.copy(selectedSize = size) }
    }

    private fun ensureSupportedSize(currentSize: String, sizes: List<SizeOption>): String {
        if (sizes.isEmpty()) return currentSize
        return if (sizes.any { it.value == currentSize }) currentSize else sizes.first().value
    }

    fun generate() {
        val currentState = _state.value
        if (currentState.isGenerating) return
        val s = resolveAppStrings(prefs.language)
        if (currentState.prompt.isBlank()) {
            _state.update { it.copy(error = s.errEnterPrompt) }
            return
        }

        taskObserverJob?.cancel()
        _state.update {
            it.copy(
                isGenerating = true,
                error = null,
                resultImageFile = null,
                resultImageId = null,
                elapsedSeconds = 0L
            )
        }
        startTimer()
        submitJob = viewModelScope.launch {
            try {
                val taskId = taskManager.submitTextToImage(
                    prompt = currentState.prompt,
                    negativePrompt = currentState.negativePrompt,
                    model = currentState.selectedModel,
                    size = currentState.selectedSize
                )
                observeTask(taskId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(isGenerating = false, error = mapError(e, s)) }
                finishGeneration()
            }
        }
    }

    private fun observeTask(taskId: String) {
        activeTaskId = taskId
        taskObserverJob?.cancel()
        taskObserverJob = viewModelScope.launch {
            taskManager.observeTask(taskId).collect { latest ->
                if (latest == null) return@collect
                when {
                    latest.status == GenerationTaskEntity.STATUS_SUCCEEDED && latest.resultImageId != null -> {
                        val entry = repository.getEntryById(latest.resultImageId)
                        if (entry == null) {
                            _state.update { it.copy(error = taskFailedMessage()) }
                        } else {
                            _state.update {
                                it.copy(
                                    resultImageFile = repository.getLocalImagePath(entry),
                                    resultImageId = entry.id,
                                    resultPrompt = entry.prompt,
                                    resultModel = entry.model
                                )
                            }
                        }
                        finishGeneration()
                        taskObserverJob?.cancel()
                    }
                    !latest.isActive -> {
                        _state.update { it.copy(error = latest.errorMessage ?: taskFailedMessage()) }
                        finishGeneration()
                        taskObserverJob?.cancel()
                    }
                    else -> _state.update {
                        it.copy(
                            isGenerating = true,
                            resultPrompt = latest.prompt,
                            resultModel = latest.model,
                            error = null
                        )
                    }
                }
            }
        }
    }

    private fun taskFailedMessage() = resolveAppStrings(prefs.language).errGenerateFailed

    fun stopGeneration() {
        val id = activeTaskId
        if (id != null) {
            viewModelScope.launch { taskManager.cancelTask(id) }
        } else {
            submitJob?.cancel()
        }
        finishGeneration()
    }

    fun clearResult() {
        _state.update { it.copy(resultImageFile = null, resultImageUrl = null) }
    }

    fun dismissError() {
        _state.update { it.copy(error = null) }
    }

    override fun onCleared() {
        // 只取消页面观察，不取消应用级生成任务。
        submitJob?.cancel()
        taskObserverJob?.cancel()
        timerJob?.cancel()
        super.onCleared()
    }

    private fun startTimer() {
        timerJob?.cancel()
        timerJob = viewModelScope.launch {
            while (true) {
                delay(1000)
                _state.update { state ->
                    if (state.isGenerating) state.copy(elapsedSeconds = state.elapsedSeconds + 1) else state
                }
            }
        }
    }

    private fun finishGeneration() {
        timerJob?.cancel()
        timerJob = null
        submitJob = null
        _state.update { state ->
            if (state.isGenerating) state.copy(isGenerating = false) else state
        }
    }

    companion object {
        fun factory(
            repository: GenerationRepository,
            prefs: PreferencesManager,
            registry: ProviderRegistry,
            taskManager: GenerationTaskManager
        ) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return TextToImageViewModel(repository, prefs, registry, taskManager) as T
            }
        }
    }
}
