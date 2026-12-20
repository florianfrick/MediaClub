package com.flo.mediaclub

/**
 * Lets [MediaClubMessagingService] hand a rotated FCM token to the active
 * signed-in UI immediately; otherwise the cached token is registered on the
 * next app launch.
 */
object PushRegistrationBridge {
    @Volatile
    private var handler: ((String) -> Unit)? = null

    fun attach(handler: (String) -> Unit) {
        this.handler = handler
    }

    fun detach(handler: (String) -> Unit) {
        if (this.handler === handler) {
            this.handler = null
        }
    }

    fun notifyTokenChanged(token: String) {
        val clean = token.trim().takeIf { it.isNotEmpty() } ?: return
        handler?.invoke(clean)
    }
}
