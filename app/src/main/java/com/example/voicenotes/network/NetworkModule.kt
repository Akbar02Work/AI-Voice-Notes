package com.example.voicenotes.network

import com.example.voicenotes.BuildConfig
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor

object NetworkModule {
    internal fun createLoggingInterceptor(
        isDebug: Boolean = BuildConfig.DEBUG,
        logger: HttpLoggingInterceptor.Logger = HttpLoggingInterceptor.Logger.DEFAULT
    ) = HttpLoggingInterceptor(logger).apply {
        redactHeader("Authorization")
        level = if (isDebug) HttpLoggingInterceptor.Level.BASIC else HttpLoggingInterceptor.Level.NONE
    }

    internal val okHttpClient = OkHttpClient.Builder()
        .addInterceptor(createLoggingInterceptor())
        .connectTimeout(60, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()
}
