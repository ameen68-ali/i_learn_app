package com.ilearn.app.net

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Single shared OkHttp connection pool and dispatcher reused via [OkHttpClient.newBuilder]
 * across YouTube API calls, caption/chapter scraping, and LLM provider streaming requests.
 */
object NetworkClient {
    val sharedOkHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}
