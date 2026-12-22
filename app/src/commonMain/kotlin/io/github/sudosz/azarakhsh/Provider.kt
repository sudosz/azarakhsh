package io.github.sudosz.azarakhsh

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.*
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable class Account(val token: String, val bill: String)

internal fun digits(s: String) =
    s.map { it.digitToIntOrNull()?.digitToChar() ?: it }.joinToString("")

private fun LocalDate.providerDate(): String =
    jalali(this).run {
        "$year/${month.toString().padStart(2, '0')}/${day.toString().padStart(2, '0')}"
    }

private fun String.minute(): Int {
    val fields = digits(trim()).split(':')
    require(fields.size in 2..3 && (fields.size == 2 || fields[2] == "00"))
    val hour = fields[0].toInt()
    val minute = fields[1].toInt()
    require(hour in 0..24 && minute in 0..59 && (hour != 24 || minute == 0))
    return hour * 60 + minute
}

private fun JsonObject.field(name: String) = getValue(name).jsonPrimitive.content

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
        when (val error = result["error"]) {
            is JsonArray -> require(error.isEmpty())
            else -> require(error?.jsonPrimitive?.contentOrNull in setOf(null, "false", ""))
        }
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

    suspend fun fetch(account: Account, now: Long): Update =
        try {
            val day = tehranDate(now)
            val dates = (0..5).map { day.plus(it, DateTimeUnit.DAY) }
            val response =
                send(
                    "ebills/PlannedBlackoutsReport",
                    buildJsonObject {
                        put("bill_id", account.bill)
                        put("from_date", day.providerDate())
                        put("to_date", dates.last().providerDate())
                    },
                    account,
                )
            require(response["partial"]?.jsonPrimitive?.boolean != true)
            val rows = response.getValue("data").jsonArray
            val windows = rows.mapNotNull { item ->
                val row = item.jsonObject
                if (!row.field("is_planned").toBooleanStrict()) return@mapNotNull null
                val date = digits(row.field("outage_date")).split('/').map(String::toInt)
                val match = dates.first { jalali(it).run { listOf(year, month, this.day) == date } }
                val start = row.field("outage_start_time").minute()
                val end = row.field("outage_stop_time").minute()
                require(start < 1440 && start != end)
                val midnight = dayStart(match)
                val id = row.field("outage_number").toLong()
                Outage(
                    "$match-$id",
                    midnight + start * 60000L,
                    midnight + (if (end < start) end + 1440 else end) * 60000L,
                )
            }
            val until = dayStart(dates.last().plus(1, DateTimeUnit.DAY))
            val coveredEnd = maxOf(until, windows.maxOfOrNull { it.end } ?: until)
            Update.Snapshot(Schedule(now, now, dayStart(day), coveredEnd, windows.distinct()))
        } catch (e: CancellationException) {
            throw e
        } catch (_: ExpiredLogin) {
            Update.Expired
        } catch (_: Exception) {
            // An unavailable or malformed response cannot authorize removal of cached outages.
            Update.Failed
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
