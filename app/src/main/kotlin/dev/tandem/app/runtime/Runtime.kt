package dev.tandem.app.runtime

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import dev.tandem.agent.Agent
import dev.tandem.agent.AgentConfig
import dev.tandem.agent.Status
import dev.tandem.app.device.AccessibilityPhone
import dev.tandem.app.device.OverlayControl
import dev.tandem.app.device.TandemService
import dev.tandem.app.overlay.Overlay
import dev.tandem.app.overlay.OverlayActions
import dev.tandem.app.overlay.OverlayState
import dev.tandem.app.overlay.OverlaySurface
import dev.tandem.app.settings.AppSettings
import dev.tandem.app.settings.SettingsStore
import dev.tandem.app.voice.ListenService
import dev.tandem.app.voice.Speaker
import dev.tandem.app.voice.Voice
import dev.tandem.llm.ChatCompletionsModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Ties the pieces together for the life of the app process: settings, the accessibility
 * service, the overlay, voice in and out, and the agent. Main thread only.
 */
class Runtime(private val app: Application) : OverlayActions {

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val settingsStore = SettingsStore(app)
    val overlay = OverlayState()
    val log = ActivityLog()

    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    /** Problems worth showing in the app (missing permission, refused microphone, …). */
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    private val speaker = Speaker(app) { speaking -> voice.pause(speaking) }
    private val voice: Voice = Voice(
        context = app,
        onText = ::heard,
        onLevel = { overlay.level.value = it },
        onProblem = { problem ->
            _notice.value = problem
            stopListening()
        },
    )

    private var windows: Overlay? = null
    private var agent: Agent? = null
    private var agentService: TandemService? = null
    private var agentSettings: AppSettings? = null
    private var lastModel: dev.tandem.agent.ActionModel? = null

    init {
        scope.launch { settingsStore.flow.collect { _settings.value = it } }
        scope.launch { TandemService.running.collect(::serviceChanged) }
        // Finished, stopped and failed messages fade after a while.
        scope.launch {
            overlay.status.collectLatest { status ->
                if (status is Status.Finished || status is Status.Stopped || status is Status.Failed) {
                    delay(if (status is Status.Failed) 12_000 else 7_000)
                    overlay.status.value = Status.Idle
                    overlay.message.value = null
                }
            }
        }
    }

    val serviceOn: Boolean get() = TandemService.running.value != null

    private var live: LiveSession? = null
    private val _conversation = MutableStateFlow(false)

    /** True while a realtime voice conversation is open. */
    val conversation: StateFlow<Boolean> = _conversation.asStateFlow()

    /** Runs a typed request. Returns a problem to show, or null when it started. */
    fun submit(text: String): String? {
        live?.let {
            it.say(text)
            return null
        }
        val a = agent() ?: return SERVICE_OFF
        overlay.message.value = null
        a.submit(text)
        return null
    }

    override fun stop() {
        live?.stop()
        agent?.stop("Stopped")
        speaker.silence()
    }

    override fun dismiss() {
        overlay.status.value = Status.Idle
        overlay.message.value = null
    }

    override fun toggleListening() {
        if (overlay.listening.value || live != null) stopListening() else startListening()
    }

    /** Starts the microphone. Returns a problem to show, or null when listening. */
    fun startListening(): String? {
        val problem = when {
            app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED -> "Allow the microphone in Tandem first"
            !voice.available -> "This phone has no speech recognizer"
            !serviceOn -> SERVICE_OFF
            !ListenService.start(app) -> "Open Tandem to start listening (Android needs the app in front for that)"
            else -> null
        }
        if (problem != null) {
            _notice.value = problem
            return problem
        }
        overlay.listening.value = true
        if (_settings.value.liveEnabled) startConversation() else voice.start()
        return null
    }

    private fun startConversation() {
        val service = TandemService.running.value ?: return
        val current = _settings.value
        val phone = AccessibilityPhone(service, windows ?: OverlayControl.None) { _settings.value.screenshots != dev.tandem.agent.ScreenshotPolicy.NEVER }
        // The model speaks for itself in a conversation; no text-to-speech.
        val surface = OverlaySurface(overlay) { }
        val driver = dev.tandem.agent.LiveDriver(phone, surface, AgentConfig(maxSteps = current.maxSteps, confirmSeconds = current.confirmSeconds, askLevel = current.askLevel, screenshots = current.screenshots))
        val session = LiveSession(
            config = current.realtime(dev.tandem.agent.LivePrompt.instructions(talkBack = current.talkBack, level = current.askLevel), dev.tandem.llm.LiveTools.all, inputRate = dev.tandem.llm.LiveChannel.inputRate(current.liveUrl, dev.tandem.app.voice.LiveAudio.supportedInputRate())),
            driver = driver,
            overlay = overlay,
            scope = scope,
            log = log,
            talkBack = current.talkBack,
        ) { problem ->
            live = null
            _conversation.value = false
            overlay.listening.value = false
            ListenService.stop(app)
            if (problem != null) {
                _notice.value = problem
                overlay.status.value = Status.Failed(problem)
            } else {
                overlay.status.value = Status.Stopped("Conversation ended")
            }
        }
        live = session
        _conversation.value = true
        session.start()
    }

    fun stopListening() {
        live?.stop()
        voice.stop()
        overlay.listening.value = false
        overlay.heard.value = ""
        ListenService.stop(app)
    }

    /** The foreground service could not take the microphone. */
    fun onListenServiceRefused() {
        _notice.value = "Android did not allow the microphone in the background. Start listening from the Tandem app."
        voice.stop()
        overlay.listening.value = false
    }

    fun clearNotice() {
        _notice.value = null
    }

    fun update(change: (AppSettings) -> AppSettings) {
        scope.launch { settingsStore.update(change) }
    }

    /** Opens the model connection early (app opened, user started talking or typing). */
    fun warmUp() {
        agent()
        lastModel?.warmUp()
    }

    private fun heard(text: String, final: Boolean) {
        if (!final && overlay.heard.value.isEmpty()) warmUp()
        overlay.heard.value = if (final) "" else text
        agent()?.hear(text, final)
    }

    private fun serviceChanged(service: TandemService?) {
        android.util.Log.i("Tandem", "service " + if (service == null) "off" else "on")
        windows?.destroy()
        windows = null
        agent?.stop("Accessibility access changed")
        agent = null
        if (service == null) {
            stopListening()
            return
        }
        val created = Overlay(service, overlay, this)
        windows = created
        if (!created.show()) {
            scope.launch {
                repeat(5) {
                    delay(400)
                    if (windows !== created) return@launch
                    if (created.show()) return@launch
                }
                _notice.value = "Tandem could not show its overlay; tasks still run without it."
            }
        }
        service.onAccessibilityButton = ::toggleListening
    }

    /** The agent for the current service and settings, rebuilt when either changed (between tasks). */
    private fun agent(): Agent? {
        val service = TandemService.running.value ?: return null
        val current = _settings.value
        val existing = agent
        if (existing != null && agentService === service && (agentSettings == current || existing.running.value)) return existing
        val phone = AccessibilityPhone(service, windows ?: OverlayControl.None) { _settings.value.screenshots != dev.tandem.agent.ScreenshotPolicy.NEVER }
        val model = if (current.ready) ChatCompletionsModel(current.endpoint(), notes = { note -> scope.launch { log.add(Entry.Kind.NOTE, note) } }) else MissingKeyModel(MISSING_MODEL)
        lastModel = model
        android.util.Log.i("TandemSpeed", "model ${current.model} via ${current.provider}, fast=${current.fastReplies}, extra=${current.endpoint().optionalBody}, screenshots=${current.screenshots}")
        val surface = OverlaySurface(overlay) { if (_settings.value.talkBack) speaker.say(it) }
        val config = AgentConfig(maxSteps = current.maxSteps, confirmSeconds = current.confirmSeconds, askLevel = current.askLevel, screenshots = current.screenshots)
        model.warmUp()
        return Agent(phone, model, surface, scope, config, log::record).also {
            agent = it
            agentService = service
            agentSettings = current
        }
    }

    companion object {
        const val SERVICE_OFF = "Turn on Tandem in Settings → Accessibility first"
        const val MISSING_MODEL = "Add your API key and model in Tandem → Model (short commands like “open Chrome” work without one)"
    }
}
