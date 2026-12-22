package io.github.majeunjaro.bridge

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

object HealthSyncHelper {
    const val PREFS_NAME = "mj_bridge_prefs"
    const val DEFAULT_URL = "https://majeunjaro-ai-proxy.myongkkoyariong.workers.dev/health-sync"

    const val PERM_HISTORY = "android.permission.health.READ_HEALTH_DATA_HISTORY"
    const val PERM_BACKGROUND = "android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND"

    val basePermissions = setOf(
        HealthPermission.getReadPermission(ExerciseSessionRecord::class),
        HealthPermission.getReadPermission(TotalCaloriesBurnedRecord::class),
        HealthPermission.getReadPermission(StepsRecord::class),
        HealthPermission.getReadPermission(WeightRecord::class)
    )

    val inbodyPermissions = setOf(
        HealthPermission.getReadPermission(BodyFatRecord::class),
        HealthPermission.getReadPermission(LeanBodyMassRecord::class),
        HealthPermission.getReadPermission(BasalMetabolicRateRecord::class)
    )

    suspend fun readPayload(
        context: Context,
        client: HealthConnectClient,
        rangeDays: Int,
        includeWeight: Boolean,
        includeInbody: Boolean,
        syncToken: String
    ): JSONObject = withContext(Dispatchers.IO) {
        val zone = ZoneId.systemDefault()
        val now = Instant.now()
        val granted = runCatching { client.permissionController.getGrantedPermissions() }.getOrDefault(emptySet())

        val canReadHistory = granted.contains(PERM_HISTORY)
        val effectiveDays = if (rangeDays > 30 && !canReadHistory) 30 else rangeDays
        val start = now.minus(effectiveDays.toLong(), ChronoUnit.DAYS)
        val todayStart = LocalDate.now(zone).atStartOfDay(zone).toInstant()
        val dateFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(zone)

        val sessions = runCatching {
            client.readRecords(
                ReadRecordsRequest(
                    recordType = ExerciseSessionRecord::class,
                    timeRangeFilter = TimeRangeFilter.between(start, now)
                )
            ).records
        }.getOrDefault(emptyList())

        val workoutsJson = JSONArray()
        for (session in sessions.sortedByDescending { it.startTime }) {
            val minutes = ChronoUnit.MINUTES.between(session.startTime, session.endTime).coerceAtLeast(1)
            val kcal = runCatching {
                val agg = client.aggregate(
                    AggregateRequest(
                        metrics = setOf(TotalCaloriesBurnedRecord.ENERGY_TOTAL),
                        timeRangeFilter = TimeRangeFilter.between(session.startTime, session.endTime)
                    )
                )
                agg[TotalCaloriesBurnedRecord.ENERGY_TOTAL]?.inKilocalories?.toInt() ?: 0
            }.getOrDefault(0)

            val name = session.title?.takeIf { it.isNotBlank() } ?: mapExerciseType(session.exerciseType)
            val obj = JSONObject().apply {
                put("externalId", session.metadata.id)
                put("date", dateFmt.format(session.startTime))
                put("startTime", session.startTime.toString())
                put("endTime", session.endTime.toString())
                put("typeCode", session.exerciseType)
                put("name", name)
                put("durationMin", minutes)
                put("calories", kcal)
                put("source", session.metadata.dataOrigin.packageName)
            }
            workoutsJson.put(obj)
        }

        val todaySteps = runCatching {
            val agg = client.aggregate(
                AggregateRequest(
                    metrics = setOf(StepsRecord.COUNT_TOTAL),
                    timeRangeFilter = TimeRangeFilter.between(todayStart, now)
                )
            )
            agg[StepsRecord.COUNT_TOTAL] ?: 0L
        }.getOrDefault(0L)

        val weightByDate = mutableMapOf<String, WeightRecord>()
        var latestWeightKg: Double? = null
        var latestWeightDate: String? = null
        if (includeWeight) {
            val weights = readAllWeights(client, start, now)
            for (rec in weights.sortedBy { it.time }) {
                weightByDate[dateFmt.format(rec.time)] = rec
            }
            val latest = weights.maxByOrNull { it.time }
            if (latest != null) {
                latestWeightKg = latest.weight.inKilograms
                latestWeightDate = dateFmt.format(latest.time)
            }
        }

        val bodyFatByDate = mutableMapOf<String, BodyFatRecord>()
        val leanByDate = mutableMapOf<String, LeanBodyMassRecord>()
        val bmrByDate = mutableMapOf<String, BasalMetabolicRateRecord>()
        var latestBodyFatPct: Double? = null
        var latestLeanMassKg: Double? = null
        var latestBmrKcal: Int? = null
        if (includeInbody) {
            if (granted.contains(HealthPermission.getReadPermission(BodyFatRecord::class))) {
                val recs = runCatching {
                    client.readRecords(
                        ReadRecordsRequest(BodyFatRecord::class, TimeRangeFilter.between(start, now), pageSize = 1000)
                    ).records
                }.getOrDefault(emptyList())
                for (r in recs.sortedBy { it.time }) bodyFatByDate[dateFmt.format(r.time)] = r
                latestBodyFatPct = recs.maxByOrNull { it.time }?.percentage?.value
            }
            if (granted.contains(HealthPermission.getReadPermission(LeanBodyMassRecord::class))) {
                val recs = runCatching {
                    client.readRecords(
                        ReadRecordsRequest(LeanBodyMassRecord::class, TimeRangeFilter.between(start, now), pageSize = 1000)
                    ).records
                }.getOrDefault(emptyList())
                for (r in recs.sortedBy { it.time }) leanByDate[dateFmt.format(r.time)] = r
                latestLeanMassKg = recs.maxByOrNull { it.time }?.mass?.inKilograms
            }
            if (granted.contains(HealthPermission.getReadPermission(BasalMetabolicRateRecord::class))) {
                val recs = runCatching {
                    client.readRecords(
                        ReadRecordsRequest(BasalMetabolicRateRecord::class, TimeRangeFilter.between(start, now), pageSize = 1000)
                    ).records
                }.getOrDefault(emptyList())
                for (r in recs.sortedBy { it.time }) bmrByDate[dateFmt.format(r.time)] = r
                latestBmrKcal = recs.maxByOrNull { it.time }?.basalMetabolicRate?.inKilocaloriesPerDay?.toInt()
            }
        }

        val weightHistoryJson = JSONArray()
        for (date in weightByDate.keys.sortedDescending()) {
            val wRec = weightByDate[date] ?: continue
            val obj = JSONObject().apply {
                put("date", date)
                put("weightKg", Math.round(wRec.weight.inKilograms * 10.0) / 10.0)
                bodyFatByDate[date]?.percentage?.value?.let {
                    put("bodyFatPct", Math.round(it * 10.0) / 10.0)
                }
                leanByDate[date]?.mass?.inKilograms?.let {
                    put("leanMassKg", Math.round(it * 10.0) / 10.0)
                }
                bmrByDate[date]?.basalMetabolicRate?.inKilocaloriesPerDay?.toInt()?.let {
                    put("bmrKcal", it)
                }
            }
            weightHistoryJson.put(obj)
        }

        JSONObject().apply {
            put("syncToken", syncToken.trim().uppercase())
            put("syncedAt", now.toString())
            put("device", "android_health_connect")
            put("rangeDaysRequested", rangeDays)
            put("rangeDaysEffective", effectiveDays)
            put("historyLimited", rangeDays > 30 && !canReadHistory)
            put("todaySteps", todaySteps)
            put("latestWeightKg", latestWeightKg ?: JSONObject.NULL)
            put("latestWeightDate", latestWeightDate ?: JSONObject.NULL)
            put("latestBodyFatPct", latestBodyFatPct ?: JSONObject.NULL)
            put("latestLeanMassKg", latestLeanMassKg ?: JSONObject.NULL)
            put("latestBmrKcal", latestBmrKcal ?: JSONObject.NULL)
            put("weightHistory", weightHistoryJson)
            put("workouts", workoutsJson)
        }
    }

    private suspend fun readAllWeights(
        client: HealthConnectClient,
        start: Instant,
        end: Instant
    ): List<WeightRecord> {
        val result = mutableListOf<WeightRecord>()
        var pageToken: String? = null
        var pages = 0
        do {
            val resp = runCatching {
                client.readRecords(
                    ReadRecordsRequest(
                        recordType = WeightRecord::class,
                        timeRangeFilter = TimeRangeFilter.between(start, end),
                        pageSize = 1000,
                        pageToken = pageToken
                    )
                )
            }.getOrNull() ?: break
            result.addAll(resp.records)
            pageToken = resp.pageToken
            pages++
        } while (!pageToken.isNullOrEmpty() && pages < 5)
        return result
    }

    suspend fun postJson(urlStr: String, jsonBody: String): Pair<Int, String> = withContext(Dispatchers.IO) {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10000
            readTimeout = 15000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }
        conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        conn.disconnect()
        code to text
    }

    fun mapExerciseType(type: Int): String = when (type) {
        ExerciseSessionRecord.EXERCISE_TYPE_WALKING -> "걷기"
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING -> "러닝"
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL -> "러닝머신"
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING -> "자전거"
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY -> "실내 자전거"
        ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING -> "웨이트 트레이닝"
        ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING -> "근력 운동"
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL,
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER -> "수영"
        ExerciseSessionRecord.EXERCISE_TYPE_HIKING -> "등산"
        ExerciseSessionRecord.EXERCISE_TYPE_PILATES -> "필라테스"
        ExerciseSessionRecord.EXERCISE_TYPE_YOGA -> "요가"
        ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL -> "일립티컬"
        ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING,
        ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING_MACHINE -> "천국의 계단"
        ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING -> "HIIT"
        ExerciseSessionRecord.EXERCISE_TYPE_BADMINTON -> "배드민턴"
        ExerciseSessionRecord.EXERCISE_TYPE_TENNIS -> "테니스"
        ExerciseSessionRecord.EXERCISE_TYPE_GOLF -> "골프"
        ExerciseSessionRecord.EXERCISE_TYPE_STRETCHING -> "스트레칭"
        else -> "기타 운동"
    }
}
