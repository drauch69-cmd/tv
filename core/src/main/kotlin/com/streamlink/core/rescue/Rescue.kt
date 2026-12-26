package com.streamlink.core.rescue

/**
 * The player's recovery, as one written ladder (StreamLink Next, Phase 1).
 *
 * Ported from the Sports/Lab app's step 1b design (Failure + Rescue.order), with two changes the user accepted on
 * 2026-12-16: there is no clean browser player, and the site's own player is never opened by itself (the ladder ends
 * in [RescueStep.GIVE_UP], which shows "No working stream" with a "Use the site's player" button).
 *
 * Pure: the player tells the ladder what it knows ([Facts]) and runs the step the ladder names. Nothing here touches
 * Android, the network or the clock (times are passed in).
 */
enum class Failure(val label: String) {
    BEHIND_LIVE("fell behind live"),
    TUNNEL_AUDIO("tunneled audio problem"),
    BROKEN_SECURE("broken secure connection"),
    EXPIRED_LINK("link expired"),
    REFUSED("server refused"),
    GONE("stream gone"),
    SERVER_ERROR("server error"),
    NETWORK("network trouble"),
    BAD_DATA("unreadable stream data"),
    DECODER("decoder problem"),
    STALLED("stalled"),
    STALL_STORM("keeps stalling"),
    NO_VIDEO("no video from the server"),
    PIECES_FAILING("video pieces failing"),
    PIECES_REFUSED("video pieces refused"),
    OTHER("other");

    /** Failures a dead internet connection also produces: the player checks the connection before the ladder runs. */
    val checksNetwork: Boolean get() = this == NETWORK || this == STALLED || this == OTHER || this == SERVER_ERROR

    companion object {
        /**
         * Names a player error. [errorGroup] is the player error's group, not a library constant, so this stays pure:
         * the Android side maps Media3's codes onto [ErrorGroup].
         */
        fun of(
            errorGroup: ErrorGroup, http: Int?, brokenSecure: Boolean, tunnelSuspect: Boolean,
            playing: Boolean, signedAddress: Boolean,
        ): Failure = when {
            errorGroup == ErrorGroup.BEHIND_LIVE -> BEHIND_LIVE
            tunnelSuspect -> TUNNEL_AUDIO
            brokenSecure -> BROKEN_SECURE
            (http == 401 || http == 403) && playing && signedAddress -> EXPIRED_LINK
            http == 401 || http == 403 || http == 451 -> REFUSED
            http == 404 || http == 410 -> GONE
            http != null && http >= 500 -> SERVER_ERROR
            errorGroup == ErrorGroup.NETWORK -> NETWORK
            errorGroup == ErrorGroup.PARSING -> BAD_DATA
            // Audio/decoder errors with tunneling not to blame: the normal order, not "play without tunneling" again.
            errorGroup == ErrorGroup.DECODING || errorGroup == ErrorGroup.AUDIO -> DECODER
            else -> OTHER
        }
    }
}

/** The groups of player errors the ladder cares about (Media3: 1xxx/2xxx IO, 3xxx parsing, 4xxx decoding, 5xxx audio). */
enum class ErrorGroup { BEHIND_LIVE, NETWORK, IO_OTHER, PARSING, DECODING, AUDIO, OTHER }

/** One rescue the player can run. [text] is the report wording ("Rescue: <text>"). */
enum class RescueStep(val text: String) {
    JUMP_TO_LIVE("jump back to live"),
    /** What a viewer does by hand: the same address, from scratch. Once per source in a while ([FreshStarts]). */
    START_AGAIN("start this source again"),
    /** Never in an order: [PlayerBrain] runs it when the replacement for a stream that was playing shows no picture. */
    GO_BACK("go back to the source that was playing"),
    NO_TUNNEL("play again without tunneling"),
    REASK_MAIN("ask the main playlist for another server"),
    PIECE_ENGINE("use Chrome's network engine for that server's pieces"),
    CHROME_ENGINE("go back to Chrome's network engine"),
    RENEW_LINK("get a fresh link without leaving the player"),
    NEXT_REFERER("try the next referer"),
    ENGINE_RESTART("restart Chrome's network engine"),
    PIECE_FIX("fix the failing video pieces"),
    NEXT_SOURCE("next source on this page"),
    READY_BACKUP("switch to a ready backup"),
    /** One of the page's own numbered pages ("Source 2") not yet tried this watch (Sports does this before other sites). */
    SITE_PAGE("this site's other page"),
    RELOAD_PAGE("reload the page"),
    RELOAD_ONCE("reload the page once"),
    OTHER_SITE("another site's stream of this game"),
    /** Only for a stream that keeps stalling but still plays: a choppy picture beats none (as Sports). */
    KEEP_PLAYING("nothing else to switch to; staying on this stream"),
    GIVE_UP("show \"No working stream\""),
}

/**
 * What the player knows right now, for deciding whether a step applies. Every field is a plain fact the player
 * already has; the defaults describe "nothing known".
 */
data class Facts(
    val playing: Boolean = false,
    /** The stream that had the problem is still loaded and showing its picture (no switch has replaced it). */
    val stillOn: Boolean = false,
    val http: Int? = null,
    /** The failing request was for a video piece on a host other than the playlist's own. */
    val pieceHostDiffers: Boolean = false,
    val tunnelingInUse: Boolean = false,
    val tunnelingAlreadyOff: Boolean = false,
    val brokenSecureOnPieceHost: Boolean = false,
    val mainReasksLeft: Boolean = false,
    val usingStandardNetworking: Boolean = false,
    val pieceHostOnStandard: Boolean = false,
    val signedAddress: Boolean = false,
    val canRenew: Boolean = false,
    val moreReferers: Boolean = false,
    /** The finder already saw this piece host refuse every referer. */
    val hostKnownRefused: Boolean = false,
    val playlistSilent: Boolean = false,
    val pieceOnlyProblem: Boolean = false,
    val hasNextSource: Boolean = false,
    val hasReadyBackup: Boolean = false,
    val hasOtherSite: Boolean = false,
    /** The page lists another numbered page of this site not yet tried this watch. */
    val hasSitePage: Boolean = false,
    val reloadsLeft: Boolean = true,
    /** A network block (several broken secure connections) is known: reloading hands back the same blocked server. */
    val networkBlocked: Boolean = false,
    /** This source had no fresh start lately ([FreshStarts]). */
    val canStartAgain: Boolean = false,
    /** The player still knows the source that was playing when the trouble began. */
    val canGoBack: Boolean = false,
)

object Ladder {
    /** What every failure falls through to, in this order. */
    val TAIL = listOf(
        RescueStep.ENGINE_RESTART, RescueStep.PIECE_FIX,
        RescueStep.NEXT_SOURCE, RescueStep.READY_BACKUP, RescueStep.SITE_PAGE, RescueStep.RELOAD_PAGE, RescueStep.OTHER_SITE,
        RescueStep.GIVE_UP,
    )

    /** Steps that put another stream in the place of the one that was playing. */
    val SWITCHES = setOf(RescueStep.NEXT_SOURCE, RescueStep.READY_BACKUP, RescueStep.SITE_PAGE, RescueStep.OTHER_SITE)

    /** A stall, a stopped live stream or a gone playlist (no player error to look at). */
    val AFTER_STALL = listOf(RescueStep.START_AGAIN) + TAIL.drop(2)

    /** Pieces keep failing while the playlist is fine: a reload would hand back the same piece server. */
    val PIECES_FAILING = listOf(
        RescueStep.START_AGAIN, RescueStep.READY_BACKUP, RescueStep.SITE_PAGE, RescueStep.OTHER_SITE, RescueStep.NEXT_SOURCE, RescueStep.RELOAD_PAGE,
        RescueStep.GIVE_UP,
    )

    /** The order for [f]. [behindLiveAgain]: the 2nd fall behind live within 2 minutes while playing. */
    fun order(f: Failure, behindLiveAgain: Boolean = false, corroboratedRefusal: Boolean = false): List<RescueStep> = when (f) {
        Failure.BEHIND_LIVE ->
            if (behindLiveAgain) listOf(RescueStep.START_AGAIN, RescueStep.READY_BACKUP, RescueStep.SITE_PAGE, RescueStep.OTHER_SITE, RescueStep.JUMP_TO_LIVE,
                RescueStep.RELOAD_PAGE, RescueStep.GIVE_UP)
            else listOf(RescueStep.JUMP_TO_LIVE) + AFTER_STALL
        Failure.TUNNEL_AUDIO -> listOf(RescueStep.NO_TUNNEL) + TAIL
        Failure.BROKEN_SECURE -> listOf(RescueStep.REASK_MAIN, RescueStep.START_AGAIN) + TAIL
        Failure.REFUSED, Failure.EXPIRED_LINK -> listOf(
            RescueStep.PIECE_ENGINE, RescueStep.CHROME_ENGINE, RescueStep.RENEW_LINK, RescueStep.NEXT_REFERER,
        ) + TAIL
        Failure.PIECES_REFUSED ->
            listOf(RescueStep.NEXT_SOURCE, RescueStep.SITE_PAGE, RescueStep.OTHER_SITE) +
                (if (corroboratedRefusal) emptyList() else listOf(RescueStep.RELOAD_ONCE)) + RescueStep.GIVE_UP
        Failure.PIECES_FAILING, Failure.NO_VIDEO -> PIECES_FAILING
        Failure.STALL_STORM -> listOf(RescueStep.START_AGAIN, RescueStep.READY_BACKUP, RescueStep.SITE_PAGE, RescueStep.OTHER_SITE, RescueStep.KEEP_PLAYING, RescueStep.GIVE_UP)
        Failure.STALLED, Failure.GONE -> AFTER_STALL
        else -> listOf(RescueStep.START_AGAIN) + TAIL
    }

    /** Does [step] apply now? A step that doesn't apply is skipped without a report line. Pure, mirrors Sports' runStep. */
    fun applies(step: RescueStep, f: Facts): Boolean = when (step) {
        RescueStep.JUMP_TO_LIVE -> true
        RescueStep.START_AGAIN -> f.playing && f.canStartAgain
        RescueStep.GO_BACK -> false
        // Only when tunneling was really in use: otherwise "without it" is the same play (an endless loop).
        RescueStep.NO_TUNNEL -> f.tunnelingInUse && !f.tunnelingAlreadyOff
        RescueStep.REASK_MAIN -> f.brokenSecureOnPieceHost && f.mainReasksLeft && !f.networkBlocked
        RescueStep.PIECE_ENGINE -> f.http == 403 && f.pieceHostDiffers && f.pieceHostOnStandard
        RescueStep.CHROME_ENGINE -> f.http == 403 && f.usingStandardNetworking
        RescueStep.RENEW_LINK -> f.http == 403 && f.playing && f.signedAddress && f.canRenew
        RescueStep.NEXT_REFERER -> (f.http == 401 || f.http == 403) && !f.playing && f.moreReferers && !f.hostKnownRefused
        RescueStep.ENGINE_RESTART -> !f.playing && f.playlistSilent
        RescueStep.PIECE_FIX -> !f.playing && f.pieceOnlyProblem
        RescueStep.NEXT_SOURCE -> !f.playing && f.hasNextSource
        RescueStep.READY_BACKUP -> f.hasReadyBackup
        RescueStep.RELOAD_PAGE -> f.reloadsLeft && !f.networkBlocked
        RescueStep.RELOAD_ONCE -> f.reloadsLeft && !f.networkBlocked
        RescueStep.SITE_PAGE -> f.hasSitePage
        RescueStep.OTHER_SITE -> f.hasOtherSite
        RescueStep.KEEP_PLAYING -> f.stillOn
        RescueStep.GIVE_UP -> true
    }

    /** The first step of [steps] at or after [from] that applies, with its index; null = nothing left. */
    fun next(steps: List<RescueStep>, from: Int, facts: Facts): Pair<Int, RescueStep>? {
        for (i in from until steps.size) if (applies(steps[i], facts)) return i to steps[i]
        return null
    }
}
