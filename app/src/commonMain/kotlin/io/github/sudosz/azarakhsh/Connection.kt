package io.github.sudosz.azarakhsh

/**
 * Kept only while the sign-in screen is open. Only verified linked bills can be saved before a
 * schedule arrives.
 */
internal class Connection(private val service: Provider, existing: Account? = null) {
    enum class Stage {
        PHONE,
        CODE,
        BILL,
    }

    private var linked = emptyList<LinkedBill>()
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
        linked = emptyList()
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
            linked = emptyList()
            service.linkedBills(checkNotNull(verified)).also { linked = it }
        } catch (expired: ExpiredLogin) {
            reset()
            throw expired
        }

    fun pendingHomes(selected: Set<String>): List<Place> {
        val token = verified ?: return emptyList()
        val matches = linked.filter { it.id in selected }
        if (matches.size != selected.size) return emptyList()
        return matches.map {
            Place(
                Feed(),
                account = Account(token, it.id),
                name = it.title.orEmpty(),
                issue = FetchIssue.PENDING,
            )
        }
    }

    suspend fun connectSelected(bills: Map<String, String>): BillBatch {
        require(bills.isNotEmpty() && bills.keys.all(billPattern::matches))
        val token = checkNotNull(verified)
        val homes = mutableListOf<Place>()
        val failures = mutableMapOf<String, FetchIssue>()
        for ((id, title) in bills) {
            val account = Account(token, id)
            val result = service.fetchDetailed(account, nowMs())
            if (result.update == Update.Expired) {
                reset()
                return BillBatch(emptyList(), bills.keys.associateWith { FetchIssue.SESSION })
            }
            val feed = reconcile(Feed(), result.update)
            if (feed.status == SyncStatus.FRESH && result.issue == null) {
                homes += Place(feed, account = account, name = title)
            } else {
                val issue = result.issue ?: FetchIssue.FORMAT
                failures[id] = issue
                if (issue == FetchIssue.RATE_LIMIT) {
                    bills.keys.drop(homes.size + failures.size).forEach { failures[it] = issue }
                    break
                }
            }
        }
        return BillBatch(homes, failures)
    }

    suspend fun connect(bill: String): Place? =
        connectSelected(mapOf(bill to "")).homes.singleOrNull()?.also { reset() }
}

internal class BillBatch(val homes: List<Place>, val failures: Map<String, FetchIssue>)

internal fun Household.withHomes(homes: List<Place>): Household {
    val merged = places.toMutableList()
    for (home in homes) {
        val id = requireNotNull(home.account).bill
        val index = merged.indexOfFirst { it.billId == id }
        if (index < 0) merged.add(home)
        else if (home.issue != FetchIssue.PENDING) {
            val old = merged[index]
            merged[index] =
                old.copy(
                    feed = home.feed,
                    account = home.account,
                    issue = home.issue,
                    billId = home.billId,
                    name = old.name.ifBlank { home.name },
                )
        }
    }
    return copy(places = merged, demo = false, offline = false)
}

internal fun Household.removeHome(index: Int): Household =
    if (places.size == 1) reset()
    else copy(places = places.toMutableList().apply { removeAt(index) })
