package io.github.majeunjaro.bridge

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.lifecycleScope
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    private val prefs by lazy { getSharedPreferences(HealthSyncHelper.PREFS_NAME, MODE_PRIVATE) }
    private var selectedRangeDays = 7
    private var didAutoSyncThisSession = false

    private lateinit var tvStatusBadge: TextView
    private lateinit var cardPermissionBanner: LinearLayout
    private lateinit var tvPermissionDetail: TextView
    private lateinit var layoutCodeSaved: LinearLayout
    private lateinit var layoutCodeEdit: LinearLayout
    private lateinit var tvCodeSavedValue: TextView
    private lateinit var btnToggleCodeEdit: TextView
    private lateinit var etSyncToken: EditText
    private lateinit var etServerUrl: EditText
    private lateinit var swIncludeWeight: Switch
    private lateinit var swIncludeInbody: Switch
    private lateinit var swAutoOpenSync: Switch
    private lateinit var swBgSync: Switch
    private lateinit var btnSyncNow: TextView
    private lateinit var tvSyncFeedback: TextView
    private lateinit var tvKpiSteps: TextView
    private lateinit var tvKpiWeight: TextView
    private lateinit var tvKpiWorkouts: TextView
    private lateinit var tvInbodyLine: TextView
    private lateinit var layoutWorkoutList: LinearLayout
    private lateinit var tvServerStatus: TextView
    private lateinit var layoutAdvanced: LinearLayout
    private lateinit var btnToggleAdvanced: TextView

    private val rangeChips by lazy {
        listOf(
            1 to findViewById<TextView>(R.id.chipRange1),
            7 to findViewById<TextView>(R.id.chipRange7),
            14 to findViewById<TextView>(R.id.chipRange14),
            30 to findViewById<TextView>(R.id.chipRange30),
            90 to findViewById<TextView>(R.id.chipRange90),
            365 to findViewById<TextView>(R.id.chipRange365)
        )
    }

    private val requestPermissions =
        registerForActivityResult(PermissionController.createRequestPermissionResultContract()) {
            lifecycleScope.launch {
                refreshPermissionAndData(autoSync = false)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatusBadge = findViewById(R.id.tvStatusBadge)
        cardPermissionBanner = findViewById(R.id.cardPermissionBanner)
        tvPermissionDetail = findViewById(R.id.tvPermissionDetail)
        layoutCodeSaved = findViewById(R.id.layoutCodeSaved)
        layoutCodeEdit = findViewById(R.id.layoutCodeEdit)
        tvCodeSavedValue = findViewById(R.id.tvCodeSavedValue)
        btnToggleCodeEdit = findViewById(R.id.btnToggleCodeEdit)
        etSyncToken = findViewById(R.id.etSyncToken)
        etServerUrl = findViewById(R.id.etServerUrl)
        swIncludeWeight = findViewById(R.id.swIncludeWeight)
        swIncludeInbody = findViewById(R.id.swIncludeInbody)
        swAutoOpenSync = findViewById(R.id.swAutoOpenSync)
        swBgSync = findViewById(R.id.swBgSync)
        btnSyncNow = findViewById(R.id.btnSyncNow)
        tvSyncFeedback = findViewById(R.id.tvSyncFeedback)
        tvKpiSteps = findViewById(R.id.tvKpiSteps)
        tvKpiWeight = findViewById(R.id.tvKpiWeight)
        tvKpiWorkouts = findViewById(R.id.tvKpiWorkouts)
        tvInbodyLine = findViewById(R.id.tvInbodyLine)
        layoutWorkoutList = findViewById(R.id.layoutWorkoutList)
        tvServerStatus = findViewById(R.id.tvServerStatus)
        layoutAdvanced = findViewById(R.id.layoutAdvanced)
        btnToggleAdvanced = findViewById(R.id.btnToggleAdvanced)

        // Load saved preferences
        selectedRangeDays = prefs.getInt("range_days", 7)
        etServerUrl.setText(prefs.getString("server_url", HealthSyncHelper.DEFAULT_URL))
        val savedCode = prefs.getString("sync_token", "").orEmpty().trim().uppercase()
        etSyncToken.setText(savedCode)
        swIncludeWeight.isChecked = prefs.getBoolean("include_weight", true)
        swIncludeInbody.isChecked = prefs.getBoolean("include_inbody", true)
        swAutoOpenSync.isChecked = prefs.getBoolean("auto_open_sync", true)
        swBgSync.isChecked = prefs.getBoolean("bg_sync", false)

        updateCodeCardUI(savedCode, editing = savedCode.isEmpty())
        updateRangeChipsUI()
        updateLastSyncLabel()

        // Wire range chips
        rangeChips.forEach { (days, chip) ->
            chip.setOnClickListener {
                selectedRangeDays = days
                savePrefs()
                updateRangeChipsUI()
                lifecycleScope.launch { refreshPermissionAndData(autoSync = false) }
            }
        }

        // Wire code save / change
        findViewById<TextView>(R.id.btnSaveCode).setOnClickListener {
            val code = etSyncToken.text.toString().trim().uppercase()
            etSyncToken.setText(code)
            savePrefs()
            updateCodeCardUI(code, editing = code.isEmpty())
            tvSyncFeedback.text = if (code.isNotEmpty()) "연동 코드 저장됨: $code" else "연동 코드를 입력해 주세요."
        }
        btnToggleCodeEdit.setOnClickListener {
            updateCodeCardUI(prefs.getString("sync_token", "").orEmpty(), editing = true)
        }

        // Wire switches
        swIncludeWeight.setOnCheckedChangeListener { _, _ -> savePrefs(); refreshPreviewOnly() }
        swIncludeInbody.setOnCheckedChangeListener { _, _ -> savePrefs(); refreshPreviewOnly() }
        swAutoOpenSync.setOnCheckedChangeListener { _, _ -> savePrefs() }
        swBgSync.setOnCheckedChangeListener { _, checked ->
            savePrefs()
            scheduleBackgroundSync(checked)
            if (checked) {
                requestPermissions.launch(getDesiredPermissions())
            }
        }

        // Wire permission banner
        findViewById<TextView>(R.id.btnGrantPermission).setOnClickListener {
            val client = getHealthConnectClientOrNotify() ?: return@setOnClickListener
            lifecycleScope.launch {
                val desired = getDesiredPermissions()
                val granted = client.permissionController.getGrantedPermissions()
                if (!granted.containsAll(desired)) {
                    requestPermissions.launch(desired)
                } else {
                    refreshPermissionAndData(autoSync = false)
                }
            }
        }

        // Wire actions
        btnSyncNow.setOnClickListener {
            savePrefs()
            lifecycleScope.launch { syncNow() }
        }
        findViewById<TextView>(R.id.btnRefreshPreview).setOnClickListener {
            refreshPreviewOnly()
        }
        btnToggleAdvanced.setOnClickListener {
            val show = layoutAdvanced.visibility != View.VISIBLE
            layoutAdvanced.visibility = if (show) View.VISIBLE else View.GONE
            btnToggleAdvanced.text = if (show) "고급 설정 ▴" else "고급 설정 ▾"
        }

        lifecycleScope.launch {
            refreshPermissionAndData(autoSync = true)
        }
    }

    private fun getDesiredPermissions(): Set<String> {
        val set = mutableSetOf<String>()
        set.addAll(HealthSyncHelper.basePermissions)
        if (swIncludeInbody.isChecked) set.addAll(HealthSyncHelper.inbodyPermissions)
        if (selectedRangeDays > 30) set.add(HealthSyncHelper.PERM_HISTORY)
        if (swBgSync.isChecked) set.add(HealthSyncHelper.PERM_BACKGROUND)
        return set
    }

    private fun savePrefs() {
        prefs.edit()
            .putInt("range_days", selectedRangeDays)
            .putString("server_url", etServerUrl.text.toString().trim().ifEmpty { HealthSyncHelper.DEFAULT_URL })
            .putString("sync_token", etSyncToken.text.toString().trim().uppercase())
            .putBoolean("include_weight", swIncludeWeight.isChecked)
            .putBoolean("include_inbody", swIncludeInbody.isChecked)
            .putBoolean("auto_open_sync", swAutoOpenSync.isChecked)
            .putBoolean("bg_sync", swBgSync.isChecked)
            .apply()
    }

    private fun updateCodeCardUI(code: String, editing: Boolean) {
        if (code.isNotEmpty() && !editing) {
            layoutCodeSaved.visibility = View.VISIBLE
            layoutCodeEdit.visibility = View.GONE
            btnToggleCodeEdit.visibility = View.VISIBLE
            tvCodeSavedValue.text = code
        } else {
            layoutCodeSaved.visibility = View.GONE
            layoutCodeEdit.visibility = View.VISIBLE
            btnToggleCodeEdit.visibility = View.GONE
        }
    }

    private fun updateRangeChipsUI() {
        rangeChips.forEach { (days, chip) ->
            if (days == selectedRangeDays) {
                chip.setBackgroundResource(R.drawable.bg_chip_active)
                chip.setTextColor(Color.WHITE)
            } else {
                chip.setBackgroundResource(R.drawable.bg_chip_idle)
                chip.setTextColor(Color.parseColor("#64748B"))
            }
        }
    }

    private fun updateLastSyncLabel() {
        val last = prefs.getString("last_sync_at", null)
        val stored = prefs.getInt("last_server_stored", -1)
        tvSyncFeedback.text = if (last != null) "마지막 동기화: $last" else "마지막 동기화: 기록 없음"
        tvServerStatus.text = if (stored >= 0) {
            "서버 동기화 상태: 총 ${stored}건 저장됨 ($last)"
        } else {
            "서버 동기화 상태: 아직 전송된 기록 없음"
        }
    }

    private fun scheduleBackgroundSync(enabled: Boolean) {
        val wm = WorkManager.getInstance(this)
        if (!enabled) {
            wm.cancelUniqueWork("mj_daily_health_sync")
            return
        }
        val req = PeriodicWorkRequestBuilder<DailySyncWorker>(24, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        wm.enqueueUniquePeriodicWork("mj_daily_health_sync", ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    private fun getHealthConnectClientOrNotify(): HealthConnectClient? {
        val status = HealthConnectClient.getSdkStatus(this, "com.google.android.apps.healthdata")
        return when (status) {
            HealthConnectClient.SDK_AVAILABLE -> HealthConnectClient.getOrCreate(this)
            HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> {
                tvStatusBadge.text = "설치 필요"
                tvStatusBadge.setBackgroundResource(R.drawable.bg_badge_warn)
                tvStatusBadge.setTextColor(Color.parseColor("#B45309"))
                tvSyncFeedback.text = "헬스 커넥트 앱 설치 또는 업데이트가 필요합니다."
                runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.google.android.apps.healthdata")))
                }
                null
            }
            else -> {
                tvStatusBadge.text = "미지원"
                tvStatusBadge.setBackgroundResource(R.drawable.bg_badge_warn)
                tvStatusBadge.setTextColor(Color.parseColor("#B45309"))
                tvSyncFeedback.text = "이 기기에서는 헬스 커넥트를 사용할 수 없습니다."
                null
            }
        }
    }

    private fun refreshPreviewOnly() {
        lifecycleScope.launch { refreshPermissionAndData(autoSync = false) }
    }

    private suspend fun refreshPermissionAndData(autoSync: Boolean) {
        val client = getHealthConnectClientOrNotify() ?: return
        val granted = runCatching { client.permissionController.getGrantedPermissions() }.getOrDefault(emptySet())
        val hasBase = granted.containsAll(HealthSyncHelper.basePermissions)
        val missingHistory = selectedRangeDays > 30 && !granted.contains(HealthSyncHelper.PERM_HISTORY)

        if (!hasBase) {
            cardPermissionBanner.visibility = View.VISIBLE
            tvPermissionDetail.text = "운동·걸음 수·체중을 읽으려면 헬스 커넥트 권한을 허용해 주세요."
            tvStatusBadge.text = "권한 필요"
            tvStatusBadge.setBackgroundResource(R.drawable.bg_badge_warn)
            tvStatusBadge.setTextColor(Color.parseColor("#B45309"))
            return
        }

        if (missingHistory) {
            cardPermissionBanner.visibility = View.VISIBLE
            tvPermissionDetail.text = "3개월치 과거 기록을 읽으려면 과거 데이터 권한이 필요합니다. (미허용 시 최근 30일만 읽음)"
        } else {
            cardPermissionBanner.visibility = View.GONE
        }

        val token = prefs.getString("sync_token", "").orEmpty().trim()
        if (token.isNotEmpty()) {
            tvStatusBadge.text = "연결됨"
            tvStatusBadge.setBackgroundResource(R.drawable.bg_badge_ok)
            tvStatusBadge.setTextColor(Color.parseColor("#059669"))
        } else {
            tvStatusBadge.text = "코드 필요"
            tvStatusBadge.setBackgroundResource(R.drawable.bg_badge_idle)
            tvStatusBadge.setTextColor(Color.parseColor("#64748B"))
        }

        try {
            val payload = HealthSyncHelper.readPayload(
                this, client, selectedRangeDays, swIncludeWeight.isChecked, swIncludeInbody.isChecked, token
            )
            renderSummary(payload)

            if (autoSync && !didAutoSyncThisSession && swAutoOpenSync.isChecked && token.isNotEmpty()) {
                didAutoSyncThisSession = true
                syncNow(payload)
            }
        } catch (e: Exception) {
            tvSyncFeedback.text = "기록 읽기 오류: ${e.message}"
        }
    }

    private suspend fun syncNow(existingPayload: JSONObject? = null) {
        val token = prefs.getString("sync_token", "").orEmpty().trim()
        if (token.isEmpty()) {
            updateCodeCardUI("", editing = true)
            tvSyncFeedback.text = "먼저 마즌자로 운동 탭에서 발급받은 연동 코드를 입력·저장해 주세요."
            return
        }
        val client = getHealthConnectClientOrNotify() ?: return
        val url = prefs.getString("server_url", HealthSyncHelper.DEFAULT_URL).orEmpty().trim()

        btnSyncNow.isEnabled = false
        btnSyncNow.text = "동기화 중..."
        try {
            val payload = existingPayload ?: HealthSyncHelper.readPayload(
                this, client, selectedRangeDays, swIncludeWeight.isChecked, swIncludeInbody.isChecked, token
            )
            renderSummary(payload)
            val (code, body) = HealthSyncHelper.postJson(url, payload.toString())
            if (code in 200..299) {
                val stamp = SimpleDateFormat("M/d HH:mm", Locale.KOREA).format(Date())
                val json = runCatching { JSONObject(body) }.getOrNull()
                val stored = json?.optInt("totalStored", -1) ?: -1
                val sentCount = payload.getJSONArray("workouts").length()
                prefs.edit()
                    .putString("last_sync_at", stamp)
                    .putInt("last_server_stored", stored)
                    .apply()
                tvStatusBadge.text = "연결됨"
                tvStatusBadge.setBackgroundResource(R.drawable.bg_badge_ok)
                tvStatusBadge.setTextColor(Color.parseColor("#059669"))
                val limitNote = if (payload.optBoolean("historyLimited")) " (권한 미허용으로 30일까지만)" else ""
                tvSyncFeedback.text = "동기화 완료 ($stamp) · 운동 ${sentCount}건 전송$limitNote"
                tvServerStatus.text = if (stored >= 0) {
                    "서버 동기화 상태: 총 ${stored}건 저장됨 ($stamp)"
                } else {
                    "서버 동기화 상태: 전송 완료 ($stamp)"
                }
            } else {
                val msg = runCatching { JSONObject(body).optString("message", body) }.getOrDefault(body)
                tvSyncFeedback.text = "전송 실패 (HTTP $code): $msg"
            }
        } catch (e: Exception) {
            tvSyncFeedback.text = "전송 오류: ${e.message}"
        } finally {
            btnSyncNow.isEnabled = true
            btnSyncNow.text = "지금 동기화"
        }
    }

    private fun renderSummary(payload: JSONObject) {
        val nf = NumberFormat.getNumberInstance(Locale.KOREA)
        val steps = payload.optLong("todaySteps", 0)
        tvKpiSteps.text = "${nf.format(steps)}보"

        tvKpiWeight.text = if (!payload.isNull("latestWeightKg")) {
            "${"%.1f".format(payload.optDouble("latestWeightKg"))}kg"
        } else {
            "-"
        }

        val workouts = payload.getJSONArray("workouts")
        tvKpiWorkouts.text = "${workouts.length()}건"

        val infoParts = mutableListOf<String>()
        val weightHistoryLen = payload.optJSONArray("weightHistory")?.length() ?: 0
        if (weightHistoryLen > 0) {
            infoParts.add("체중 기록 ${weightHistoryLen}일치")
        }
        if (!payload.isNull("latestBodyFatPct")) {
            infoParts.add("체지방 ${"%.1f".format(payload.optDouble("latestBodyFatPct"))}%")
        }
        if (!payload.isNull("latestLeanMassKg")) {
            infoParts.add("제지방 ${"%.1f".format(payload.optDouble("latestLeanMassKg"))}kg")
        }
        if (!payload.isNull("latestBmrKcal")) {
            infoParts.add("BMR ${nf.format(payload.optInt("latestBmrKcal"))}kcal")
        }
        if (infoParts.isNotEmpty()) {
            tvInbodyLine.visibility = View.VISIBLE
            tvInbodyLine.text = infoParts.joinToString(" · ")
        } else {
            tvInbodyLine.visibility = View.GONE
        }

        // Group same date + same name into clean single rows
        data class GroupKey(val date: String, val name: String)
        data class GroupAgg(var count: Int = 0, var minutes: Int = 0, var kcal: Int = 0)
        val grouped = linkedMapOf<GroupKey, GroupAgg>()
        for (i in 0 until workouts.length()) {
            val w = workouts.getJSONObject(i)
            val key = GroupKey(w.getString("date"), w.getString("name"))
            val agg = grouped.getOrPut(key) { GroupAgg() }
            agg.count += 1
            agg.minutes += w.optInt("durationMin", 0)
            agg.kcal += w.optInt("calories", 0)
        }

        layoutWorkoutList.removeAllViews()
        if (grouped.isEmpty()) {
            val empty = TextView(this).apply {
                text = "선택한 기간에 헬스 커넥트 운동 기록이 없습니다."
                textSize = 12f
                setTextColor(Color.parseColor("#64748B"))
                gravity = Gravity.CENTER
                setPadding(16, 28, 16, 28)
            }
            layoutWorkoutList.addView(empty)
            return
        }

        grouped.entries.take(8).forEach { (key, agg) ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_row)
                setPadding(28, 22, 28, 22)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = 12 }
            }
            val left = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val titleTxt = if (agg.count >= 2) "${key.name} (${agg.count}회)" else key.name
            left.addView(TextView(this).apply {
                text = titleTxt
                textSize = 13f
                setTextColor(Color.parseColor("#0F172A"))
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            left.addView(TextView(this).apply {
                text = key.date
                textSize = 11f
                setTextColor(Color.parseColor("#64748B"))
            })
            val right = TextView(this).apply {
                text = "${agg.minutes}분 · ${nf.format(agg.kcal)}kcal"
                textSize = 12f
                setTextColor(Color.parseColor("#1D63ED"))
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            row.addView(left)
            row.addView(right)
            layoutWorkoutList.addView(row)
        }
    }
}
