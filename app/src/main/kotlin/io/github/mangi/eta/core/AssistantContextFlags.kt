package io.github.mangi.eta.core

import android.service.voice.VoiceInteractionSession

internal object AssistantContextFlags {
    // Only copies the constant when the explicit, tested SDK argument supports the flag.
    @android.annotation.SuppressLint("InlinedApi")
    fun forSdk(sdk: Int): Int =
        VoiceInteractionSession.SHOW_WITH_ASSIST or
            VoiceInteractionSession.SHOW_WITH_SCREENSHOT or
            if (sdk >= 37) VoiceInteractionSession.SHOW_WITH_ASSIST_STRUCTURE_SCREEN_CONTENT else 0
}
