package com.chritter.healthvitals.data

import com.google.gson.annotations.SerializedName
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Response as RetrofitResponse
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.POST
import java.util.concurrent.TimeUnit

data class HealthLogBatchEntryDto(
    @SerializedName("type") val type: String? = null,
    @SerializedName("value") val value: Double,
    @SerializedName("startDate") val startDate: String,
    @SerializedName("endDate") val endDate: String,
    @SerializedName("measuredAt") val measuredAt: String = startDate,
    @SerializedName("unit") val unit: String? = null,
    @SerializedName("hkIdentifier") val hkIdentifier: String? = null,
    @SerializedName("clientEntryId") val clientEntryId: String? = null,
    @SerializedName("externalId") val externalId: String? = null,
    @SerializedName("uuid") val uuid: String? = null
)

typealias HealthLogEntryDto = HealthLogBatchEntryDto

data class HealthLogBatchRequest(
    @SerializedName("entries") val entries: List<HealthLogBatchEntryDto>
)

data class HealthLogBatchResponse(
    @SerializedName("success") val success: Boolean = true,
    @SerializedName("synced_ids") val syncedIds: List<String>? = null,
    @SerializedName("duplicate_ids") val duplicateIds: List<String>? = null,
    @SerializedName("message") val message: String? = null
)

interface HealthLogApiService {

    @POST("api/measurements")
    suspend fun probe(@Body body: Map<String, String> = emptyMap()): RetrofitResponse<ResponseBody>

    @POST("api/measurements")
    suspend fun postMeasurement(@Body entry: HealthLogBatchEntryDto): RetrofitResponse<ResponseBody>

    @POST("api/measurements/batch")
    suspend fun postBatch(@Body batch: HealthLogBatchRequest): RetrofitResponse<ResponseBody>
}

class HealthLogClientFactory private constructor() {

    companion object {
        @Volatile
        private var currentBaseUrl: String = "http://localhost/"

        @Volatile
        private var currentApiToken: String = ""

        fun setConfiguration(baseUrl: String, token: String) {
            val cleaned = cleanBaseUrl(baseUrl)
            if (cleaned.isNotEmpty()) {
                currentBaseUrl = cleaned
            }
            currentApiToken = token.trim()
        }

        fun cleanBaseUrl(rawUrl: String): String {
            var u = rawUrl.trim()
            val schemeIdx = u.indexOf("http://").takeIf { it != -1 }
                ?: u.indexOf("https://").takeIf { it != -1 }
            if (schemeIdx != null && schemeIdx > 0) {
                u = u.substring(schemeIdx)
            }
            while (u.endsWith("/")) {
                u = u.dropLast(1).trim()
            }
            if (u.isEmpty()) return ""
            if (!u.startsWith("http://") && !u.startsWith("https://")) {
                u = "https://$u"
            }
            return if (u.endsWith("/")) u else "$u/"
        }

        private val dynamicInterceptor = Interceptor { chain ->
            var request = chain.request()
            val targetUrlStr = currentBaseUrl
            val targetHttpUrl = targetUrlStr.toHttpUrlOrNull()

            if (targetHttpUrl != null) {
                val newUrl = request.url.newBuilder()
                    .scheme(targetHttpUrl.scheme)
                    .host(targetHttpUrl.host)
                    .port(targetHttpUrl.port)
                    .build()
                request = request.newBuilder().url(newUrl).build()
            }

            val token = currentApiToken.trim()
            val builder = request.newBuilder()
                .header("User-Agent", "HealthVitals-Android/1.0")
                .header("Content-Type", "application/json")

            if (token.isNotEmpty()) {
                builder.header("Authorization", "Bearer $token")
            }

            chain.proceed(builder.build())
        }

        private val okHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(20, TimeUnit.SECONDS)
                .addInterceptor(dynamicInterceptor)
                .addInterceptor(HttpLoggingInterceptor().apply {
                    level = HttpLoggingInterceptor.Level.BODY
                })
                .build()
        }

        fun createService(): HealthLogApiService {
            return Retrofit.Builder()
                .baseUrl("http://localhost/")
                .client(okHttpClient)
                .addConverterFactory(GsonConverterFactory.create())
                .build()
                .create(HealthLogApiService::class.java)
        }
    }
}

