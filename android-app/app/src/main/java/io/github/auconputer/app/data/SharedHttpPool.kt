package io.github.auconputer.app.data

import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * 全局共享 HTTP 底座：所有客户端与 Coil 均通过 newBuilder() 派生，
 * 复用同一套 TCP Keep-Alive 连接池与线程池，消灭重复建连握手与多余后台线程。
 */
object SharedHttpPool {
    private val sharedDispatcher = Dispatcher().apply {
        maxRequests = 48
        maxRequestsPerHost = 16
    }

    private val sharedConnectionPool = ConnectionPool(16, 5, TimeUnit.MINUTES)

    val baseClient: OkHttpClient = OkHttpClient.Builder()
        .dispatcher(sharedDispatcher)
        .connectionPool(sharedConnectionPool)
        .retryOnConnectionFailure(true)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    fun newClient(
        connectSec: Long = 8,
        readSec: Long = 20,
        writeSec: Long = 30
    ): OkHttpClient = baseClient.newBuilder()
        .connectTimeout(connectSec, TimeUnit.SECONDS)
        .readTimeout(readSec, TimeUnit.SECONDS)
        .writeTimeout(writeSec, TimeUnit.SECONDS)
        .build()
}
