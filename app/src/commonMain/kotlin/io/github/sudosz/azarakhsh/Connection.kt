package io.github.sudosz.azarakhsh

/** Kept only while the sign-in screen is open. Never persist a partially connected home. */
internal class Connection(private val service: Provider) {
    enum class Stage {
        PHONE,
        CODE,
        SCHEDULE,
    }

    private var mobile: String? = null
    private var verified: Account? = null

    val stage: Stage
        get() =
            when {
                verified != null -> Stage.SCHEDULE
                mobile != null -> Stage.CODE
                else -> Stage.PHONE
            }

    fun reset() {
        mobile = null
        verified = null
    }

    suspend fun request(phone: String) {
        reset()
        service.sendCode(phone)
        mobile = phone
    }

    suspend fun connect(code: String, bill: String): Place? {
        val account =
            verified
                ?: service.verify(checkNotNull(mobile), code, bill).also {
                    verified = it
                    mobile = null
                }
        val feed = reconcile(Feed(), service.fetch(account, nowMs()))
        if (feed.status == SyncStatus.EXPIRED) reset()
        if (feed.status != SyncStatus.FRESH) return null
        reset()
        return Place(feed, account = account)
    }
}
