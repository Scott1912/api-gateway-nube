package com.example.gatewayclient

import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Url
import java.util.concurrent.TimeUnit

interface GatewayApi {
    @GET
    suspend fun getHealth(@Url url: String): Response<ResponseBody>

    @GET
    suspend fun getResources(
        @Url url: String,
        @Header("X-API-Key") apiKey: String
    ): Response<ResponseBody>

    @GET
    suspend fun getMetrics(
        @Url url: String,
        @Header("X-API-Key") apiKey: String
    ): Response<ResponseBody>
}

object NetworkClient {
    private val okHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    val api: GatewayApi by lazy {
        Retrofit.Builder()
            .baseUrl("http://localhost:8080/")
            .client(okHttpClient)
            .build()
            .create(GatewayApi::class.java)
    }
}