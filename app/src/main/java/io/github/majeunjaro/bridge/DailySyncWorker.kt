package io.github.majeunjaro.bridge

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DailySyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences(HealthSyncHelper.PREFS_NAME, Context.MODE_PRIVATE)
        val token = prefs.getString("sync_token", "").orEmpty().trim()
        val url = prefs.getString("server_url", HealthSyncHelper.DEFAULT_URL).orEmpty().trim()
        if (token.isEmpty() || url.isEmpty()) return Result.success()

        val status = HealthConnectClient.getSdkStatus(applicationContext, "com.google.android.apps.healthdata")
        if (status != HealthConnectClient.SDK_AVAILABLE) return Result.success()

        return try {
            val client = HealthConnectClient.getOrCreate(applicationContext)
            val rangeDays = prefs.getInt("range_days", 7).coerceAtMost(30)
            val includeWeight = prefs.getBoolean("include_weight", true)
            val includeInbody = prefs.getBoolean("include_inbody", true)

            val payload = HealthSyncHelper.readPayload(
                applicationContext, client, rangeDays, includeWeight, includeInbody, token
            )
            val (code, body) = HealthSyncHelper.postJson(url, payload.toString())
            if (code in 200..299) {
                val stamp = SimpleDateFormat("M/d HH:mm", Locale.KOREA).format(Date())
                val stored = runCatching { JSONObject(body).optInt("totalStored", -1) }.getOrDefault(-1)
                prefs.edit()
                    .putString("last_sync_at", stamp)
                    .putInt("last_server_stored", stored)
                    .apply()
                Result.success()
            } else {
                Result.retry()
            }
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
