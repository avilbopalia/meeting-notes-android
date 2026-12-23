package com.meetingnotes.app.util

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Shared process-wide OkHttpClients so connection pools and dispatcher threads
 * are reused instead of leaking pools per request/download.
 */
object HttpClients {
    val api: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    val download: OkHttpClient by lazy {
        api.newBuilder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(300, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}
