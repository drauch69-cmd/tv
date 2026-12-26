package com.streamlink.core.rescue

/**
 * The player's state, as one state machine (StreamLink Next). The Android player feeds it [Event]s and runs the
 * [Effect]s it returns; it never decides recovery on its own. Every transition writes a report line, so the report
 * shows exactly what happened and why. Pure: times come in with the events.
 *
 * Rules carried over from the Sports app (each came from a TV report):
 * - one rescue at a time: a problem that arrives while a step runs is ignored (Sports: fastChecking / reaskPending);
 * - a rescue that hands off (a backup check, a reload) continues with the next step when it comes back empty;
 * - after 60 s of good play a new problem is a fresh one (counts reset);
 * - failures a dead connection also causes wait for the internet first (up to [NET_WAIT_MS]);
 * - the site's own player is never opened by itself: the ladder ends in "No working stream".
 *
 * Added 2026-12-25 (user: switches take long and the first source was fine): a source that was playing is started again
 * once before anything replaces it, and when its replacement shows no picture in time (or has no stream) the player goes
 * back to it. Going back happens at most once in [RETURN_AGAIN_MS], so a second round gives the replacement all its time.
 */
class PlayerBrain(private val maxSwitches: Int = MAX_SWITCHES) {

    sealed interface State {
        /** Waiting for the first picture. */
        data class Starting(val since: Long) : State
        data class Playing(val since: Long) : State
        /** Running [steps] from index [at]; [step] is the one in progress. */
        data class Rescuing(
            val failure: Failure, val steps: List<RescueStep>, val at: Int, val step: RescueStep,
            val since: Long, val wasPlaying: Boolean,
            /** While going back: the step to go on with if that shows no picture either. */
            val resume: Int = 0,
        ) : State
        /** The connection looked down: waiting for it before running [failure]'s ladder. */
        data class WaitingForNetwork(val failure: Failure, val steps: List<RescueStep>, val since: Long, val wasPlaying: Boolean) : State
        /** Everything failed; "No working stream" is showing. */
        data class Failed(val failure: Failure) : State
        object Left : State
    }

    sealed interface Event {
        data class Start(val now: Long) : Event
        data class Picture(val now: Long) : Event
        /** Something went wrong. [steps] defaults to [Ladder.order] for the failure. */
        data class Problem(
            val failure: Failure, val now: Long, val detail: String = "",
            val steps: List<RescueStep>? = null, val connectionUp: Boolean? = null,
        ) : Event
        /** The running step finished without a picture (a backup check failed, a reload found nothing). */
        data class StepEmpty(val now: Long, val detail: String = "") : Event
        /** The replacement for a stream that was playing has shown no picture for [waited] ms. */
        data class SwitchSlow(val now: Long, val waited: Long) : Event
        data class Connection(val up: Boolean, val now: Long) : Event
        /** The user picked a source or started something else: any rescue in progress ends. */
        data class UserTookOver(val now: Long) : Event
        object Leave : Event
    }

    sealed interface Effect {
        data class Run(val step: RescueStep) : Effect
        object CheckConnection : Effect
        object ShowNoWorkingStream : Effect
        /** The stream keeps stalling and there is nothing to switch to: leave it playing and tell the viewer. */
        object KeepPlaying : Effect
        data class Log(val line: String) : Effect
    }

    var state: State = State.Starting(0)
        private set

    /** Automatic moves to another source or site in this watch (Sports: AutoSwitch, max 3). */
    var switches = 0
        private set
    private var reloads = 0
    private var returnedAt: Long? = null

    /** Feed one event; returns what the player must do. [facts] are read only when a step is chosen. */
    fun on(event: Event, facts: Facts = Facts()): List<Effect> {
        val s = state
        return when (event) {
            is Event.Start -> { state = State.Starting(event.now); switches = 0; reloads = 0; returnedAt = null; emptyList() }
            is Event.Leave -> { state = State.Left; emptyList() }
            is Event.Picture -> {
                val log = when (s) {
                    is State.Rescuing -> listOf(Effect.Log("Rescue worked: ${s.step.text} (picture after ${secs(event.now - s.since)})"))
                    else -> emptyList()
                }
                state = State.Playing(event.now)
                log
            }
            is Event.UserTookOver -> {
                val log = if (s is State.Rescuing || s is State.WaitingForNetwork) listOf(Effect.Log("Rescue stopped: the viewer picked something")) else emptyList()
                state = State.Starting(event.now)
                log
            }
            is Event.Problem -> problem(s, event, facts)
            is Event.StepEmpty -> {
                if (s !is State.Rescuing) emptyList()
                else if (s.step == RescueStep.START_AGAIN) {
                    // The choice of what comes next is the one there was before the fresh start (it took the picture away).
                    // It may have ended a stream that still played badly, so the page is read again before giving up.
                    val steps = if (RescueStep.RELOAD_PAGE in s.steps) s.steps else s.steps - RescueStep.GIVE_UP + RescueStep.RELOAD_PAGE + RescueStep.GIVE_UP
                    listOf(Effect.Log("Rescue: ${s.step.text} did not work" + detail(event.detail))) +
                        runFrom(s.failure, steps, s.at + 1, event.now, s.wasPlaying, facts.copy(playing = true))
                } else if (s.step == RescueStep.GO_BACK) {
                    listOf(Effect.Log("Rescue: ${s.step.text} did not work" + detail(event.detail))) +
                        runFrom(s.failure, s.steps, s.resume, event.now, s.wasPlaying, facts)
                } else listOf(Effect.Log("Rescue: ${s.step.text} found nothing" + detail(event.detail))) +
                    runFrom(s.failure, s.steps, s.at + 1, event.now, s.wasPlaying, facts, replaced = s)
            }
            is Event.SwitchSlow -> {
                if (s !is State.Rescuing || !mayGoBack(s, event.now, facts)) emptyList()
                else {
                    switches-- // it gets its turn again if going back fails
                    listOf(Effect.Log("Rescue: ${s.step.text} has no picture after ${secs(event.waited)}")) + goBack(s, s.at, event.now)
                }
            }
            is Event.Connection -> {
                if (s !is State.WaitingForNetwork) emptyList()
                else if (event.up) {
                    listOf(Effect.Log("The internet is back after ${secs(event.now - s.since)}")) +
                        runFrom(s.failure, s.steps, 0, event.now, s.wasPlaying, facts)
                } else if (event.now - s.since >= NET_WAIT_MS) {
                    listOf(Effect.Log("Still no internet after ${secs(event.now - s.since)}; running the usual rescue anyway")) +
                        runFrom(s.failure, s.steps, 0, event.now, s.wasPlaying, facts)
                } else listOf(Effect.CheckConnection)
            }
        }
    }

    private fun problem(s: State, e: Event.Problem, facts: Facts): List<Effect> {
        // One rescue at a time; nothing after the viewer left or after giving up.
        if (s is State.Rescuing || s is State.WaitingForNetwork || s is State.Left || s is State.Failed) return emptyList()
        val playing = s is State.Playing
        if (s is State.Playing && e.now - s.since > FRESH_AFTER_MS) { reloads = 0 }
        val head = Effect.Log("Failure: ${e.failure.label} (" + (if (playing) "while playing" else "before the picture") + detail(e.detail, "; ") + ")")
        val steps = e.steps ?: Ladder.order(e.failure)
        if (e.failure.checksNetwork && e.connectionUp != true) {
            if (e.connectionUp == false) {
                state = State.WaitingForNetwork(e.failure, steps, e.now, playing)
                return listOf(head, Effect.Log("The internet looks down; waiting for it before trying anything"), Effect.CheckConnection)
            }
            state = State.WaitingForNetwork(e.failure, steps, e.now, playing)
            return listOf(head, Effect.CheckConnection)
        }
        return listOf(head) + runFrom(e.failure, steps, 0, e.now, playing, facts)
    }

    /** [s] is replacing a stream that was playing, and going back to it was not tried lately. */
    private fun mayGoBack(s: State.Rescuing, now: Long, facts: Facts): Boolean =
        s.wasPlaying && s.step in Ladder.SWITCHES && facts.canGoBack && returnedAt.let { it == null || now - it >= RETURN_AGAIN_MS }

    private fun goBack(s: State.Rescuing, resume: Int, now: Long): List<Effect> {
        returnedAt = now
        state = s.copy(step = RescueStep.GO_BACK, since = now, resume = resume)
        return listOf(Effect.Log("Rescue: ${RescueStep.GO_BACK.text}"), Effect.Run(RescueStep.GO_BACK))
    }

    /** [replaced]: the switch that just came back empty; when no other switch is left, the player goes back first. */
    private fun runFrom(
        f: Failure, steps: List<RescueStep>, from: Int, now: Long, wasPlaying: Boolean, facts: Facts, replaced: State.Rescuing? = null,
    ): List<Effect> {
        val limited = facts.copy(
            hasNextSource = facts.hasNextSource && switches < maxSwitches,
            hasReadyBackup = facts.hasReadyBackup && switches < maxSwitches,
            hasOtherSite = facts.hasOtherSite && switches < maxSwitches,
            hasSitePage = facts.hasSitePage && switches < maxSwitches,
            reloadsLeft = facts.reloadsLeft && reloads < MAX_RELOADS,
        )
        val (i, step) = Ladder.next(steps, from, limited) ?: (steps.size to RescueStep.GIVE_UP)
        if (replaced != null && step !in Ladder.SWITCHES && mayGoBack(replaced, now, facts)) return goBack(replaced, i, now)
        if (step == RescueStep.GIVE_UP) {
            state = State.Failed(f)
            return listOf(Effect.Log("Rescue: nothing left to try"), Effect.ShowNoWorkingStream)
        }
        if (step == RescueStep.KEEP_PLAYING) {
            state = State.Playing(now)
            return listOf(Effect.Log("Rescue: ${step.text}"), Effect.KeepPlaying)
        }
        when (step) {
            RescueStep.NEXT_SOURCE, RescueStep.READY_BACKUP, RescueStep.SITE_PAGE, RescueStep.OTHER_SITE -> switches++
            RescueStep.RELOAD_PAGE, RescueStep.RELOAD_ONCE -> reloads++
            else -> {}
        }
        state = State.Rescuing(f, steps, i, step, now, wasPlaying)
        return listOf(Effect.Log("Rescue: ${step.text}"), Effect.Run(step))
    }

    private fun detail(d: String, sep: String = ": ") = if (d.isBlank()) "" else "$sep$d"
    private fun secs(ms: Long) = String.format(java.util.Locale.US, "%.1f s", ms / 1000.0)

    companion object {
        const val MAX_SWITCHES = 3
        const val MAX_RELOADS = 2
        const val NET_WAIT_MS = 120_000L
        const val FRESH_AFTER_MS = 60_000L
        const val RETURN_AGAIN_MS = 300_000L
    }
}
