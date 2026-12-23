package io.github.sudosz.azarakhsh

import io.ktor.client.HttpClient
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.*
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable class Account(val token: String, val bill: String)

@Serializable
internal enum class FetchIssue {
    PENDING,
    NETWORK,
    TIMEOUT,
    SESSION,
    BILL,
    REQUEST,
    DATE_RANGE,
    SERVER,
    FORMAT,
    PARTIAL,
    RATE_LIMIT,
}

internal data class FetchResult(val update: Update, val issue: FetchIssue? = null)

internal fun digits(s: String) =
    s.map { it.digitToIntOrNull()?.digitToChar() ?: it }.joinToString("")

private fun LocalDate.providerDate(): String =
    jalali(this).run {
        "$year/${month.toString().padStart(2, '0')}/${day.toString().padStart(2, '0')}"
    }

private fun parseMinute(raw: String): Int? {
    val fields = digits(raw.trim()).split(':')
    if (fields.size !in 2..3) return null
    if (fields.size == 3 && fields[2] != "00") return null
    val hour = fields[0].toIntOrNull() ?: return null
    val minute = fields[1].toIntOrNull() ?: return null
    if (hour !in 0..24 || minute !in 0..59 || (hour == 24 && minute != 0)) return null
    return hour * 60 + minute
}

private fun JsonObject.field(name: String) = getValue(name).jsonPrimitive.content

private fun JsonObject.text(name: String): String? =
    (this[name] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

private fun pickMinutes(row: JsonObject, vararg fields: String): Int? {
    for (field in fields) {
        val raw = row.text(field) ?: continue
        return parseMinute(raw) ?: -1
    }
    return null
}

private sealed interface ParsedRow {
    data class Planned(val outage: Outage) : ParsedRow

    data object UnplannedAmbiguous : ParsedRow

    data object Malformed : ParsedRow
}

private fun parseOutageRow(item: JsonElement, dates: List<LocalDate>): ParsedRow {
    val row = item as? JsonObject ?: return ParsedRow.Malformed
    val planned = row.text("is_planned")?.lowercase() ?: return ParsedRow.Malformed
    when (planned) {
        "false" -> return ParsedRow.UnplannedAmbiguous
        "true" -> Unit
        else -> return ParsedRow.Malformed
    }
    val dateText = row.text("outage_date") ?: return ParsedRow.Malformed
    val dateParts =
        runCatching { digits(dateText).split('/', '-').map(String::toInt) }.getOrNull()
            ?: return ParsedRow.Malformed
    if (dateParts.size != 3) return ParsedRow.Malformed
    val match =
        dates.firstOrNull { date ->
            runCatching { jalali(date).run { listOf(year, month, day) == dateParts } }
                .getOrDefault(false)
        } ?: return ParsedRow.Malformed
    val start =
        pickMinutes(row, "outage_start_time", "outage_time", "start_time")
            ?: return ParsedRow.Malformed
    if (start !in 0 until 1440) return ParsedRow.Malformed
    val end =
        pickMinutes(row, "outage_stop_time", "outage_end_time", "end_time")
            ?: return ParsedRow.Malformed
    if (end !in 0..1440 || end == start) return ParsedRow.Malformed
    val number =
        row.text("outage_number")?.let { digits(it).toLongOrNull() } ?: return ParsedRow.Malformed
    val midnight = dayStart(match)
    val endMinute = if (end < start) end + 1440 else end
    return ParsedRow.Planned(
        Outage("$match-$number", midnight + start * 60000L, midnight + endMinute * 60000L),
    )
}

private fun hasEnvelopeError(error: JsonElement?): Boolean =
    when (error) {
        null,
        is JsonNull -> false
        is JsonArray -> error.isNotEmpty()
        is JsonObject -> true
        is JsonPrimitive -> error.contentOrNull !in setOf(null, "false", "")
    }

// Keep free-form provider messages local to this classifier. They may contain subscriber data.
private fun rejection(root: JsonObject, status: Int): FetchIssue {
    val error = root["error"]
    val errors = if (error is JsonArray) error else listOf(error)
    val codes =
        errors.mapNotNull { item ->
            val code = if (item is JsonObject) item["ErrorCode"] else item
            (code as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
        } + listOfNotNull(status, root.text("status")?.toIntOrNull())
    val issues = codes.map(::issueForStatus)
    if (FetchIssue.SESSION in issues) return FetchIssue.SESSION
    if (FetchIssue.RATE_LIMIT in issues) return FetchIssue.RATE_LIMIT
    if (FetchIssue.TIMEOUT in issues) return FetchIssue.TIMEOUT
    if (FetchIssue.REQUEST !in issues) return FetchIssue.SERVER
    val messages =
        errors.mapNotNull {
            when (it) {
                is JsonObject -> it.text("ErrorMsg")
                is JsonPrimitive -> it.contentOrNull
                else -> null
            }
        } + listOfNotNull(root.text("message"))
    for (raw in messages) {
        val message = raw.lowercase().replace('ي', 'ی').replace('‌', ' ')
        if ("from_date" in message || "to_date" in message || "تاریخ" in message)
            return FetchIssue.DATE_RANGE
        if ("bill_id" in message || "شناسه قبض" in message) return FetchIssue.BILL
    }
    return FetchIssue.REQUEST
}

private fun issueForStatus(status: Int): FetchIssue =
    when (status) {
        401,
        403,
        561 -> FetchIssue.SESSION
        429 -> FetchIssue.RATE_LIMIT
        400,
        422 -> FetchIssue.REQUEST
        408,
        504 -> FetchIssue.TIMEOUT
        else -> FetchIssue.SERVER
    }

private fun isPartialFlag(value: JsonElement?): Boolean =
    when (value) {
        null,
        is JsonNull -> false
        is JsonPrimitive -> value.booleanOrNull != false
        else -> true
    }

private fun failure(issue: FetchIssue): FetchResult =
    FetchResult(if (issue == FetchIssue.SESSION) Update.Expired else Update.Failed, issue)

internal fun transportCategory(error: Throwable): String {
    var cause: Throwable? = error
    repeat(5) {
        val current = cause ?: return "OTHER"
        when (current::class.simpleName) {
            "UnknownHostException" -> return "DNS"
            "SSLHandshakeException",
            "SSLPeerUnverifiedException",
            "SSLException" -> return "TLS"
            "ConnectException",
            "NoRouteToHostException" -> return "CONNECT"
            "EOFException",
            "SocketException",
            "ProtocolException" -> return "CONNECTION"
            "SocketTimeoutException",
            "HttpRequestTimeoutException",
            "ConnectTimeoutException" -> return "TIMEOUT"
        }
        cause = current.cause
    }
    return "OTHER"
}

private fun requestIssue(error: Exception): FetchIssue =
    when (error) {
        is HttpRequestTimeoutException,
        is SocketTimeoutException,
        is ConnectTimeoutException -> FetchIssue.TIMEOUT
        else -> FetchIssue.NETWORK
    }

private fun parseSchedule(
    body: String,
    day: LocalDate,
    dates: List<LocalDate>,
    now: Long,
    httpStatus: Int,
): FetchResult {
    val root =
        try {
            Json.parseToJsonElement(body).jsonObject
        } catch (_: Exception) {
            return failure(
                if (httpStatus in 200..299) FetchIssue.FORMAT else issueForStatus(httpStatus),
            )
        }
    if (httpStatus !in 200..299) return failure(rejection(root, httpStatus))
    val status =
        (root["status"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
            ?: return FetchResult(Update.Failed, FetchIssue.FORMAT)
    if ((status != 1 && status != 200) || hasEnvelopeError(root["error"])) {
        return failure(rejection(root, status))
    }
    val rows = root["data"] as? JsonArray ?: return FetchResult(Update.Failed, FetchIssue.FORMAT)
    val partial = isPartialFlag(root["partial"])
    val windows = mutableListOf<Outage>()
    var malformedRows = false
    var ambiguousRows = false
    for (item in rows) {
        when (val parsed = parseOutageRow(item, dates)) {
            is ParsedRow.Planned -> windows.add(parsed.outage)
            ParsedRow.UnplannedAmbiguous -> ambiguousRows = true
            ParsedRow.Malformed -> malformedRows = true
        }
    }
    val incomplete = partial || malformedRows || ambiguousRows
    val until = dayStart(dates.last().plus(1, DateTimeUnit.DAY))
    if (windows.isEmpty() && incomplete) {
        return failure(if (partial || ambiguousRows) FetchIssue.PARTIAL else FetchIssue.FORMAT)
    }
    val schedule =
        Schedule(
            now,
            now,
            dayStart(day),
            maxOf(until, windows.maxOfOrNull { it.end } ?: until),
            windows.distinct(),
        )
    return FetchResult(
        Update.Snapshot(schedule, complete = !incomplete),
        if (incomplete) FetchIssue.PARTIAL else null,
    )
}

internal class LinkedBill(val id: String, val title: String?)

internal val billPattern = Regex("[0-9]{13}")

private const val API = "https://uiapi.saapa.ir/api"

internal class ExpiredLogin : Exception()

// The community clients document a user-initiated SMS flow. Never follow a redirect with account
// data.
internal class Provider(private val client: HttpClient) {
    private suspend fun send(
        path: String,
        payload: JsonObject,
        account: Account? = null,
    ): JsonObject {
        val response =
            client.post("$API/$path") {
                contentType(ContentType.Application.Json)
                accept(ContentType.Application.Json)
                if (account != null) bearerAuth(account.token)
                setBody(payload.toString())
            }
        return checked(response)
    }

    private suspend fun checked(response: HttpResponse): JsonObject {
        if (response.status.value in setOf(401, 403)) throw ExpiredLogin()
        require(response.status.isSuccess())
        val result = Json.parseToJsonElement(response.bodyAsText()).jsonObject
        require(result.field("status").toInt() in setOf(1, 200))
        require(!hasEnvelopeError(result["error"]))
        return result
    }

    suspend fun sendCode(phone: String) {
        require(phone.matches(Regex("09[0-9]{9}")))
        send("otp/sendCode", buildJsonObject { put("mobile", phone) })
    }

    suspend fun verify(phone: String, code: String): String {
        require(phone.matches(Regex("09[0-9]{9}")) && code.matches(Regex("[0-9]{4,8}")))
        val result =
            send(
                "otp/verifyCode",
                buildJsonObject {
                    put("mobile", phone)
                    put("code", code)
                    put("request_source", 5)
                },
            )
        val token = result.getValue("data").jsonObject.getValue("Token").jsonPrimitive
        require(
            token.isString &&
                token.content.isNotBlank() &&
                token.content.none { it.isWhitespace() || it.isISOControl() },
        )
        return token.content
    }

    suspend fun linkedBills(token: String): List<LinkedBill> {
        val response =
            client.get("$API/ebills/GetBills") {
                accept(ContentType.Application.Json)
                bearerAuth(token)
            }
        val data = checked(response).getValue("data").jsonObject
        return data
            .getValue("bill_data")
            .jsonArray
            .mapNotNull { item ->
                val bill = item as? JsonObject ?: return@mapNotNull null
                val raw =
                    (bill["bill_identifier"] as? JsonPrimitive)?.contentOrNull
                        ?: return@mapNotNull null
                val id = digits(raw.trim())
                if (!billPattern.matches(id)) return@mapNotNull null
                val title =
                    (bill["bill_title"] as? JsonPrimitive)
                        ?.takeIf { it.isString }
                        ?.contentOrNull
                        ?.filterNot {
                            it.isISOControl() ||
                                it.category == CharCategory.FORMAT && it != '\u200c'
                        }
                        ?.trim()
                        ?.take(60)
                        ?.ifBlank { null }
                LinkedBill(id, title)
            }
            .distinctBy { it.id }
    }

    suspend fun fetch(account: Account, now: Long): Update = fetchDetailed(account, now).update

    suspend fun fetchDetailed(account: Account, now: Long): FetchResult =
        requestSchedule(account, now).also { result ->
            // Never log provider exceptions, identifiers or response bodies.
            result.issue?.let { println("Azarakhsh schedule: ${it.name}") }
        }

    private suspend fun requestSchedule(account: Account, now: Long): FetchResult {
        val day = tehranDate(now)
        val dates = (0..5).map { day.plus(it, DateTimeUnit.DAY) }
        val response =
            try {
                client.post("$API/ebills/PlannedBlackoutsReport") {
                    timeout {
                        requestTimeoutMillis = 35000
                        socketTimeoutMillis = 30000
                    }
                    contentType(ContentType.Application.Json)
                    accept(ContentType.Application.Json)
                    bearerAuth(account.token)
                    setBody(
                        buildJsonObject {
                            put("bill_id", account.bill)
                            put("from_date", day.providerDate())
                            put("to_date", dates.last().providerDate())
                        }
                            .toString(),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                println("Azarakhsh schedule request: ${transportCategory(e)}")
                return failure(requestIssue(e))
            }
        val status = response.status.value
        if (!response.status.isSuccess()) {
            println("Azarakhsh schedule HTTP: $status")
            if (status != 400 && status != 422) return failure(issueForStatus(status))
        }
        val body =
            try {
                response.bodyAsText()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                println("Azarakhsh schedule body: ${transportCategory(e)}")
                return failure(requestIssue(e))
            }
        return parseSchedule(body, day, dates, now, status)
    }
}

internal val provider by lazy {
    Provider(
        HttpClient {
            followRedirects = false
            install(HttpTimeout) {
                requestTimeoutMillis = 20000
                connectTimeoutMillis = 10000
            }
        },
    )
}
