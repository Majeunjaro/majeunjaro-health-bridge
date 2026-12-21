package io.github.majeunjaro.bridge

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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

class MainActivity : AppCompatActivity() {

    private val prefs by lazy { getSharedPreferences("mj_bridge_prefs", MODE_PRIVATE) }
    private val defaultUrl = "https://majeunjaro-ai-proxy.myongkkoyariong.workers.dev/health-sync"

    private val requiredPermissions = setOf(
        HealthPermission.getReadPermission(ExerciseSessionRecord::class),
        HealthPermission.getReadPermission(TotalCaloriesBurnedRecord::class),
        HealthPermission.getReadPermission(StepsRecord::class),
        HealthPermission.getReadPermission(WeightRecord::class)
    )

    private lateinit var etServerUrl: EditText
    private lateinit var etSyncToken: EditText
    private lateinit var tvStatus: TextView
    private lateinit var tvPreview: TextView

    private val requestPermissions =
        registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
            if (granted.containsAll(requiredPermissions)) {
                tvStatus.text = "모든 헬스 커넥트 권한이 허용되었습니다! 이제 2번을 눌러 테스트해 보세요."
            } else {
                tvStatus.text = "일부 권한만 허용됨 (${granted.size}/${requiredPermissions.size}). 설정에서 운동·칼로리·걸음수·체중을 켜주세요."
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        etServerUrl = findViewById(R.id.etServerUrl)
        etSyncToken = findViewById(R.id.etSyncToken)
        tvStatus = findViewById(R.id.tvStatus)
        tvPreview = findViewById(R.id.tvPreview)

        etServerUrl.setText(prefs.getString("server_url", defaultUrl))
        etSyncToken.setText(prefs.getString("sync_token", ""))

        findViewById<Button>(R.id.btnPermission).setOnClickListener {
            savePrefs()
            val client = getHealthConnectClientOrNotify() ?: return@setOnClickListener
            lifecycleScope.launch {
                val granted = client.permissionController.getGrantedPermissions()
                if (granted.containsAll(requiredPermissions)) {
                    tvStatus.text = "이미 모든 권한이 허용되어 있습니다."
                } else {
                    requestPermissions.launch(requiredPermissions)
                }
            }
        }

        findViewById<Button>(R.id.btnPreview).setOnClickListener {
            savePrefs()
            val client = getHealthConnectClientOrNotify() ?: return@setOnClickListener
            lifecycleScope.launch {
                tvStatus.text = "최근 7일 기록을 읽는 중..."
                try {
                    val payload = readHealthData(client)
                    tvPreview.text = formatPreview(payload)
                    val count = payload.getJSONArray("workouts").length()
                    tvStatus.text = "읽기 완료! 운동 ${count}건 확인됨."
                } catch (e: Exception) {
                    tvStatus.text = "읽기 실패: ${e.message}"
                }
            }
        }

        findViewById<Button>(R.id.btnSync).setOnClickListener {
            savePrefs()
            val client = getHealthConnectClientOrNotify() ?: return@setOnClickListener
            val urlStr = etServerUrl.text.toString().trim()
            if (urlStr.isEmpty()) {
                tvStatus.text = "전송 서버 주소를 입력해 주세요."
                return@setOnClickListener
            }
            lifecycleScope.launch {
                tvStatus.text = "데이터 읽는 중..."
                try {
                    val payload = readHealthData(client)
                    tvPreview.text = formatPreview(payload)
                    tvStatus.text = "서버로 전송 중..."
                    val (code, body) = postJson(urlStr, payload.toString())
                    if (code in 200..299) {
                        tvStatus.text = "전송 성공 (HTTP $code)!\n$body"
                    } else {
                        tvStatus.text = "전송 응답 (HTTP $code): 아직 서버 /health-sync 엔드포인트 연결 전일 수 있습니다.\n$body"
                    }
                } catch (e: Exception) {
                    tvStatus.text = "전송 실패: ${e.message}"
                }
            }
        }
    }

    private fun savePrefs() {
        prefs.edit()
            .putString("server_url", etServerUrl.text.toString().trim())
            .putString("sync_token", etSyncToken.text.toString().trim())
            .apply()
    }

    private fun getHealthConnectClientOrNotify(): HealthConnectClient? {
        val status = HealthConnectClient.getSdkStatus(this, "com.google.android.apps.healthdata")
        return when (status) {
            HealthConnectClient.SDK_AVAILABLE -> HealthConnectClient.getOrCreate(this)
            HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> {
                tvStatus.text = "헬스 커넥트 앱 설치 또는 업데이트가 필요합니다."
                val uri = Uri.parse("market://details?id=com.google.android.apps.healthdata")
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                null
            }
            else -> {
                tvStatus.text = "이 기기에서는 헬스 커넥트를 사용할 수 없습니다."
                null
            }
        }
    }

    private suspend fun readHealthData(client: HealthConnectClient): JSONObject = withContext(Dispatchers.IO) {
        val zone = ZoneId.systemDefault()
        val now = Instant.now()
        val sevenDaysAgo = now.minus(7, ChronoUnit.DAYS)
        val todayStart = LocalDate.now(zone).atStartOfDay(zone).toInstant()

        val sessions = client.readRecords(
            ReadRecordsRequest(
                recordType = ExerciseSessionRecord::class,
                timeRangeFilter = TimeRangeFilter.between(sevenDaysAgo, now)
            )
        ).records

        val dateFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(zone)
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

            val obj = JSONObject().apply {
                put("externalId", session.metadata.id)
                put("date", dateFmt.format(session.startTime))
                put("startTime", session.startTime.toString())
                put("endTime", session.endTime.toString())
                put("typeCode", session.exerciseType)
                put("name", session.title?.takeIf { it.isNotBlank() } ?: mapExerciseType(session.exerciseType))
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

        val latestWeightKg = runCatching {
            val weights = client.readRecords(
                ReadRecordsRequest(
                    recordType = WeightRecord::class,
                    timeRangeFilter = TimeRangeFilter.between(now.minus(30, ChronoUnit.DAYS), now)
                )
            ).records
            weights.maxByOrNull { it.time }?.weight?.inKilograms
        }.getOrNull()

        JSONObject().apply {
            put("syncToken", etSyncToken.text.toString().trim())
            put("syncedAt", now.toString())
            put("device", "android_health_connect")
            put("todaySteps", todaySteps)
            put("latestWeightKg", latestWeightKg ?: JSONObject.NULL)
            put("workouts", workoutsJson)
        }
    }

    private suspend fun postJson(urlStr: String, jsonBody: String): Pair<Int, String> = withContext(Dispatchers.IO) {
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

    private fun formatPreview(payload: JSONObject): String {
        val sb = StringBuilder()
        sb.appendLine("오늘 걸음 수: ${payload.optLong("todaySteps", 0)}보")
        if (!payload.isNull("latestWeightKg")) {
            sb.appendLine("최근 체중: ${"%.1f".format(payload.optDouble("latestWeightKg"))} kg")
        }
        val workouts = payload.getJSONArray("workouts")
        sb.appendLine("최근 7일 운동: ${workouts.length()}건")
        sb.appendLine("------------------------------")
        for (i in 0 until workouts.length()) {
            val w = workouts.getJSONObject(i)
            sb.appendLine("${w.getString("date")} | ${w.getString("name")} | ${w.getInt("durationMin")}분 | ${w.getInt("calories")} kcal")
        }
        return sb.toString()
    }

    private fun mapExerciseType(type: Int): String = when (type) {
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
        ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING_MACHINE -> "천국의 계단(스텝밀)"
        ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING -> "고강도 인터벌(HIIT)"
        ExerciseSessionRecord.EXERCISE_TYPE_BADMINTON -> "배드민턴"
        ExerciseSessionRecord.EXERCISE_TYPE_TENNIS -> "테니스"
        ExerciseSessionRecord.EXERCISE_TYPE_GOLF -> "골프"
        ExerciseSessionRecord.EXERCISE_TYPE_STRETCHING -> "스트레칭"
        else -> "기타 운동"
    }
}
