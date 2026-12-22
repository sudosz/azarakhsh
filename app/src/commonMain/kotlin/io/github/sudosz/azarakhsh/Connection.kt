package io.github.sudosz.azarakhsh

/** Kept only while the sign-in screen is open. Never persist a partially connected home. */
internal class Connection(private val service: Provider, existing: Account? = null) {
    enum class Stage {
        PHONE,
        CODE,
        BILL,
    }

    private var mobile: String? = null
    private var verified: String? = existing?.token

    val stage: Stage
        get() =
            when {
                verified != null -> Stage.BILL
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

    suspend fun verify(code: String) {
        verified = service.verify(checkNotNull(mobile), code)
        mobile = null
    }

    suspend fun linkedBills() =
        try {
            service.linkedBills(checkNotNull(verified))
        } catch (expired: ExpiredLogin) {
            reset()
            throw expired
        }

    suspend fun connect(bill: String): Place? {
        require(billPattern.matches(bill))
        val account = Account(checkNotNull(verified), bill)
        val feed = reconcile(Feed(), service.fetch(account, nowMs()))
        if (feed.status == SyncStatus.EXPIRED) reset()
        if (feed.status != SyncStatus.FRESH) return null
        reset()
        return Place(feed, account = account)
    }
}
