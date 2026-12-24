package com.reiux.lumen.data.network

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/** Permit only the existing client routes, not arbitrary URLs on the same hosts. */
internal object PrivateNetworkPolicy {
    private fun secure(request: Request): Boolean = request.url.run {
        isHttps && port == 443 && username.isEmpty() && password.isEmpty() && fragment == null
    }

    fun allowsAuth(request: Request): Boolean =
        secure(request) && request.method == "POST" && request.url.host == "android.clients.google.com" &&
            request.url.encodedPath == "/auth" && request.url.query == null

    fun allowsPhotos(request: Request): Boolean {
        if (!secure(request)) return false
        val url = request.url
        return when (url.host) {
            "photos.googleapis.com" -> url.encodedPath == "/data/upload/uploadmedia/interactive" &&
                ((request.method == "POST" && url.query == null) ||
                    (request.method == "PUT" && url.queryParameterNames == setOf("upload_id") &&
                        url.querySize == 1 && !url.queryParameter("upload_id").isNullOrBlank()))
            "photosdata-pa.googleapis.com" -> request.method == "POST" && url.query == null &&
                url.encodedPath in setOf(
                    GooglePhotosClient.REMOTE_HASH_CHECK_ENDPOINT.substringAfter("photosdata-pa.googleapis.com"),
                    GooglePhotosClient.COMMIT_UPLOAD_ENDPOINT.substringAfter("photosdata-pa.googleapis.com"),
                    GooglePhotosClient.CREATE_ALBUM_ENDPOINT.substringAfter("photosdata-pa.googleapis.com"),
                    GooglePhotosClient.ADD_MEDIA_TO_ALBUM_ENDPOINT.substringAfter("photosdata-pa.googleapis.com")
                )
            "photoslibrary.googleapis.com" -> request.method == "GET" && url.encodedPath == "/v1/albums" &&
                url.queryParameterNames == setOf("pageSize") && url.querySize == 1 &&
                url.queryParameter("pageSize") == "50"
            else -> false
        }
    }

    fun apply(client: OkHttpClient, allowed: (Request) -> Boolean): OkHttpClient {
        val gate = Interceptor { chain ->
            val request = chain.request()
            if (!allowed(request)) throw IOException("Blocked unapproved network request")
            chain.proceed(request)
        }
        return client.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .apply {
                // Check before other application interceptors and again before transport.
                interceptors().add(0, gate)
                addInterceptor(gate)
                addNetworkInterceptor(gate)
            }
            .build()
    }
}
