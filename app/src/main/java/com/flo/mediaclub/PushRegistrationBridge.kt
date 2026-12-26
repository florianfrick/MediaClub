package com.flo.mediaclub

/**
 * Lets [MediaClubMessagingService] hand a registered or rotated Firebase
 * Installation ID (FID) to the active signed-in UI immediately; otherwise the
 * cached FID is registered on the next app launch.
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

    fun notifyRegistered(fid: String) {
        val clean = fid.trim().takeIf { it.isNotEmpty() } ?: return
        handler?.invoke(clean)
    }
}
