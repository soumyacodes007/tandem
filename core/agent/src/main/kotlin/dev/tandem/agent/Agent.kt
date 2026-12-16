package dev.tandem.agent

import dev.tandem.actions.Action
import dev.tandem.actions.ActionParser
import dev.tandem.actions.LineAssembler
import dev.tandem.actions.ParseResult
import dev.tandem.actions.isShortcut
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select

/**
 * The agent: hears requests, reads the screen, asks the model and runs its action lines as
 * they stream in.
 *
 * - Short requests ("go back", "open Chrome", "stop") run locally without a model.
 * - The screen is read while the user is still talking, so the first model call starts sooner.
 * - Each action runs as soon as its line is complete.
 * - Speaking during a task redirects it: the current reply is abandoned and the model is asked
 *   again with what the user added.
 */
class Agent(
    private val phone: Phone,
    private val model: ActionModel,
    private val surface: Surface,
    private val scope: CoroutineScope,
    private val config: AgentConfig = AgentConfig(),
    private val listener: AgentListener = AgentListener.None,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val _running = MutableStateFlow(false)

    /** True while a task (or a local command) is running. */
    val running: StateFlow<Boolean> = _running

    private var job: Job? = null
    private var steering = Channel<String>(Channel.UNLIMITED)
    private var prefetch: Deferred<Read?>? = null
    private var prefetchAt = 0L

    /** Speech, partial or final. Typed requests come in as final. */
    fun hear(text: String, final: Boolean) {
        val t = text.trim()
        if (t.isEmpty()) return
        if (LocalCommands.isStop(t)) return stop("Stopped")
        if (!final) {
            if (job == null) surface.status(Status.Listening(t))
            if (job == null && prefetch == null && t.split(' ').size >= 2) prefetchScreen()
            return
        }
        listener.onEvent(AgentEvent.Heard(t))
        if (_running.value) {
            listener.onEvent(AgentEvent.Steered(t))
            steering.trySend(t)
            return
        }
        when (val local = LocalCommands.match(t)) {
            is LocalCommand.Act -> launch {
                // A shortcut this phone cannot do falls back to doing it through the app.
                if (!runLocal(local.action) && local.action.isShortcut) runTask(t)
            }
            LocalCommand.Stop -> stop("Stopped")
            null -> launch { runTask(t) }
        }
    }

    /** A typed request. */
    fun submit(text: String) = hear(text, final = true)

    fun stop(reason: String) {
        val current = job ?: return
        job = null
        current.cancel(CancellationException(reason))
        _running.value = false
        clearPrefetch()
        listener.onEvent(AgentEvent.Stopped(reason))
        surface.status(Status.Stopped(reason))
    }

    private fun launch(block: suspend () -> Unit) {
        steering = Channel(Channel.UNLIMITED)
        _running.value = true
        // Lazy, so `job` is set before the body can run and clear it.
        val started = scope.launch(start = CoroutineStart.LAZY) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = e.message ?: e::class.simpleName ?: "error"
                listener.onEvent(AgentEvent.Failed(message))
                surface.status(Status.Failed(message))
            } finally {
                if (job == coroutineContext[Job]) {
                    job = null
                    _running.value = false
                }
            }
        }
        job = started
        started.start()
    }

    private fun prefetchScreen() {
        prefetchAt = now()
        // A failed early read must not fail the caller's scope; the task just reads again.
        prefetch = scope.async { runCatching { readScreen(settled = null, wantImage = false) }.getOrNull() }
    }

    private fun clearPrefetch() {
        prefetch?.cancel()
        prefetch = null
    }

    private suspend fun firstScreen(): Read {
        val early = prefetch
        prefetch = null
        if (early != null && now() - prefetchAt <= config.prefetchFreshMs) {
            early.await()?.let { return it }
        }
        early?.cancel()
        return readScreen(settled = null, wantImage = false)
    }

    /** A read of the screen and what it cost. */
    private class Read(val screen: Screen, val readMs: Long, val imageMs: Long?)

    /**
     * Reads the screen, or reuses the one [settled] returned, and adds a screenshot only when the
     * policy calls for it: always, or (AUTO) when asked for, after a failure, or when the element
     * list alone is too thin.
     */
    private suspend fun readScreen(settled: Screen?, wantImage: Boolean): Read {
        val t0 = now()
        val text = settled ?: phone.observe(withImage = false)
        val readMs = if (settled != null) 0 else now() - t0
        val needed = when (config.screenshots) {
            ScreenshotPolicy.ALWAYS -> true
            ScreenshotPolicy.NEVER -> false
            ScreenshotPolicy.AUTO -> wantImage || text.needsImage()
        }
        if (!needed) return Read(text, readMs, null)
        val t1 = now()
        val image = phone.screenshot()
        return Read(text.withImage(image), readMs, now() - t1)
    }

    /** Runs a local command; false if it failed. */
    private suspend fun runLocal(action: Action): Boolean {
        clearPrefetch()
        surface.status(Status.Acting(action.describe()))
        val screen = phone.observe(withImage = false)
        val result = Executor(phone, surface, screen, config.confirmSeconds, config.askLevel).run(action)
        val ok = result is ExecResult.Ok
        listener.onEvent(AgentEvent.Line(action.describe(), describe(result), ok))
        when (result) {
            is ExecResult.Ok -> surface.status(Status.Finished(result.detail.replaceFirstChar { it.uppercase() }.takeIf { result.detail != "ok" } ?: "Done"))
            is ExecResult.Finished -> surface.status(Status.Finished(action.describe()))
            is ExecResult.Failed -> if (!action.isShortcut) surface.status(Status.Failed(result.reason))
            ExecResult.Cancelled -> surface.status(Status.Stopped("Cancelled"))
        }
        return result !is ExecResult.Failed
    }

    private suspend fun runTask(task: String) {
        listener.onEvent(AgentEvent.TaskStarted(task))
        val history = ArrayDeque<Turn>()
        var feedback = emptyList<String>()
        val notes = mutableListOf<String>()
        var emptyReplies = 0
        var settled: Screen? = null
        var settleMs = 0L
        var wantImage = false

        for (step in 1..config.maxSteps) {
            while (true) notes += steering.tryReceive().getOrNull() ?: break
            surface.status(Status.Thinking)
            val read = if (step == 1) firstScreen() else readScreen(settled, wantImage)
            val screen = read.screen
            val onDemand = config.screenshots == ScreenshotPolicy.AUTO
            val text = Prompt.step(task, step, config.maxSteps, feedback, notes, screen, config.maxElements, onDemand)
            notes.clear()
            val request = ModelRequest(Prompt.system(config.askLevel), history.toList() + Turn(Role.USER, text, screen.image))

            val record = ReplyRecord()
            val outcome = askWithRetry(request, screen, step, record)
            listener.onEvent(AgentEvent.StepTiming(step, settleMs, read.readMs, read.imageMs, record.firstWordMs, record.firstActionMs))
            wantImage = record.wantsImage || record.failed

            history += Turn(Role.USER, "[step $step] app: ${screen.app ?: "unknown"}")
            history += Turn(Role.ASSISTANT, record.lines.joinToString("\n").ifEmpty { "(no actions)" })
            while (history.size > config.historyTurns) history.removeFirst()
            feedback = record.results.toList()

            when (outcome) {
                is ReplyOutcome.Finished -> {
                    val summary = outcome.summary.ifBlank { "Done" }
                    surface.say(summary)
                    surface.status(Status.Finished(summary))
                    listener.onEvent(AgentEvent.Finished(summary, step))
                    return
                }
                ReplyOutcome.Cancelled -> {
                    surface.status(Status.Stopped("Cancelled"))
                    listener.onEvent(AgentEvent.Stopped("Cancelled at the countdown"))
                    return
                }
                is ReplyOutcome.Interrupted -> {
                    notes += outcome.message
                    feedback = feedback + "(interrupted: the user spoke)"
                }
                ReplyOutcome.Continue -> {
                    if (record.acted) {
                        emptyReplies = 0
                    } else if (++emptyReplies > config.maxEmptyReplies) {
                        throw IllegalStateException("The model is not replying with actions")
                    } else {
                        feedback = feedback + Prompt.NO_ACTIONS
                    }
                }
            }
            val t = now()
            settled = settle(phone, config)
            settleMs = now() - t
        }
        throw IllegalStateException("Stopped after ${config.maxSteps} steps without finishing")
    }

    private suspend fun askWithRetry(request: ModelRequest, screen: Screen, step: Int, record: ReplyRecord): ReplyOutcome {
        var attempt = 0
        while (true) {
            try {
                return ask(request, screen, step, record)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Retry only when nothing has happened yet; otherwise the next step continues.
                if (attempt++ >= config.modelRetries || record.lines.isNotEmpty()) {
                    if (record.lines.isNotEmpty()) return ReplyOutcome.Continue
                    throw e
                }
                delay(1_000L * attempt)
            }
        }
    }

    /** Streams one reply, running each line as it completes; a new utterance interrupts it. */
    private suspend fun ask(request: ModelRequest, screen: Screen, step: Int, record: ReplyRecord): ReplyOutcome = coroutineScope {
        val reply = async { read(request, screen, step, record) }
        select {
            reply.onAwait { it }
            steering.onReceive { message ->
                reply.cancel()
                ReplyOutcome.Interrupted(message)
            }
        }
    }

    private suspend fun read(request: ModelRequest, screen: Screen, step: Int, record: ReplyRecord): ReplyOutcome {
        val executor = Executor(phone, surface, screen, config.confirmSeconds, config.askLevel)
        val assembler = LineAssembler()
        val asked = now()
        var outcome: ReplyOutcome = ReplyOutcome.Continue

        suspend fun handle(line: String): Boolean {
            val action = when (val parsed = ActionParser.parse(line)) {
                ParseResult.Skip -> return true
                is ParseResult.Invalid -> {
                    record.failed = true
                    record.add(line, "not understood: ${parsed.reason}", ok = false, listener, counts = false)
                    return false
                }
                is ParseResult.Parsed -> parsed.action
            }
            if (record.firstActionMs == null && action !is Action.Say) {
                record.firstActionMs = now() - asked
                listener.onEvent(AgentEvent.FirstAction(step, now() - asked))
            }
            if (action is Action.Look) record.wantsImage = true
            if (action !is Action.Say && action !is Action.Done && action !is Action.Confirm) {
                surface.status(Status.Acting(action.describe()))
            }
            val result = executor.run(action)
            record.add(line, describe(result), ok = result !is ExecResult.Failed, listener, counts = action !is Action.Say)
            return when (result) {
                is ExecResult.Ok -> true
                is ExecResult.Failed -> {
                    record.failed = true
                    false
                }
                is ExecResult.Finished -> {
                    outcome = ReplyOutcome.Finished(result.summary)
                    false
                }
                ExecResult.Cancelled -> {
                    outcome = ReplyOutcome.Cancelled
                    false
                }
            }
        }

        try {
            model.stream(request).collect { chunk ->
                if (record.firstWordMs == null && chunk.isNotBlank()) record.firstWordMs = now() - asked
                for (line in assembler.feed(chunk)) if (!handle(line)) throw StopReading()
            }
            assembler.finish()?.let { handle(it) }
        } catch (_: StopReading) {
            // The rest of the reply is skipped after a failure, a cancel or `done`.
        }
        return outcome
    }

    private fun describe(result: ExecResult): String = when (result) {
        is ExecResult.Ok -> result.detail
        is ExecResult.Failed -> "failed: ${result.reason}"
        is ExecResult.Finished -> "finished"
        ExecResult.Cancelled -> "cancelled by the user"
    }

    private class StopReading : RuntimeException() {
        override fun fillInStackTrace(): Throwable = this
    }

    private class ReplyRecord {
        val lines = mutableListOf<String>()
        val results = mutableListOf<String>()
        var acted = false
        var firstWordMs: Long? = null
        var firstActionMs: Long? = null
        var wantsImage = false
        var failed = false

        fun add(line: String, result: String, ok: Boolean, listener: AgentListener, counts: Boolean = true) {
            lines += line
            results += "$line -> $result"
            if (counts) acted = true
            listener.onEvent(AgentEvent.Line(line, result, ok))
        }
    }

    private sealed interface ReplyOutcome {
        data object Continue : ReplyOutcome
        data class Finished(val summary: String) : ReplyOutcome
        data object Cancelled : ReplyOutcome
        data class Interrupted(val message: String) : ReplyOutcome
    }
}
