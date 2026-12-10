package one.crinklecod.mochibun.ui.components

import androidx.compose.runtime.Immutable
import one.crinklecod.mochibun.pet.PetMood

/**
 * Mochibunny animation slots. [defaultRow] is the row in the built-in atlas (and in auto-inferred
 * custom atlases); a custom atlas that declares its slots uses its own rows.
 */
enum class MascotAnimSlot(val defaultRow: Int) {
    IDLE(0), TALK(1), HAPPY(2), HUNGRY(3), SULKY(4), SLEEPY(5), EAT(6), PET(7)
}

/** What she is reacting to, which bubble pool she speaks from, and which slot she plays. */
enum class MascotReactionKind(val slot: MascotAnimSlot) {
    /** Chat: a fresh mood-driven line. */
    CHAT(MascotAnimSlot.TALK),
    /** Feed succeeded. */
    FED(MascotAnimSlot.EAT),
    /** Feed refused because her tummy is already full. */
    ALREADY_FULL(MascotAnimSlot.TALK),
    /** Feed with no treats: she explains how to earn some. */
    NO_TREATS(MascotAnimSlot.TALK),
    /** Pet. */
    PETTED(MascotAnimSlot.PET),
    /** Returned to Home after earning treats (charging / clearing notifs / daily check-in). */
    TREATS_EARNED(MascotAnimSlot.HAPPY),
    /** Automatic system event reaction using an explicit [PetMood] pool and [MascotAnimSlot]. */
    SYSTEM_EVENT(MascotAnimSlot.TALK),
}

/**
 * A one-shot reaction request for the Home mascot. Each new request has a bigger [id];
 * [MochibunnyWithSpeechBubble] plays each id once (and never replays an old one on re-entry).
 */
@Immutable
data class MascotReaction(
    val id: Int = 0,
    val kind: MascotReactionKind = MascotReactionKind.CHAT,
    val earnedCount: Int = 0,
    val moodOverride: PetMood? = null,
    val slotOverride: MascotAnimSlot? = null,
    val systemEvent: MascotSystemEvent? = null,
    val reactionDurationMs: Long = MascotAtlasMath.REACTION_MS,
)
