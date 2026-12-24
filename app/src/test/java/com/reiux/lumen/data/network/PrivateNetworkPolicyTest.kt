package com.reiux.lumen.data.network

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class PrivateNetworkPolicyTest {
    private fun request(url: String, method: String = "GET"): Request =
        Request.Builder().url(url).method(method, if (method == "GET") null else ByteArray(0).toRequestBody()).build()

    @Test
    fun authRejectsUnapprovedMethodsHostsPathsAndQueries() {
        assertTrue(PrivateNetworkPolicy.allowsAuth(request(GoogleAuthClient.AUTH_ENDPOINT, "POST")))
        for (r in listOf(
            request(GoogleAuthClient.AUTH_ENDPOINT),
            request("http://android.clients.google.com/auth", "POST"),
            request("https://android.clients.google.com:444/auth", "POST"),
            request("https://android.clients.google.com.evil.example/auth", "POST"),
            request("https://android.clients.google.com/other", "POST"),
            request("https://android.clients.google.com/auth?token=synthetic", "POST"),
            request("https://user:pass@android.clients.google.com/auth", "POST"),
            request("https://android.clients.google.com/auth#fragment", "POST")
        )) assertFalse(r.url.toString(), PrivateNetworkPolicy.allowsAuth(r))
    }

    @Test
    fun photosRejectsUnknownRoutesAndAllowsExistingRoutes() {
        assertTrue(PrivateNetworkPolicy.allowsPhotos(request(GooglePhotosClient.INTERACTIVE_UPLOAD_ENDPOINT, "POST")))
        assertTrue(PrivateNetworkPolicy.allowsPhotos(request(GooglePhotosClient.INTERACTIVE_UPLOAD_ENDPOINT + "?upload_id=fixture", "PUT")))
        for (url in listOf(GooglePhotosClient.REMOTE_HASH_CHECK_ENDPOINT, GooglePhotosClient.COMMIT_UPLOAD_ENDPOINT,
            GooglePhotosClient.CREATE_ALBUM_ENDPOINT, GooglePhotosClient.ADD_MEDIA_TO_ALBUM_ENDPOINT)) {
            assertTrue(PrivateNetworkPolicy.allowsPhotos(request(url, "POST")))
        }
        assertTrue(PrivateNetworkPolicy.allowsPhotos(request("https://photoslibrary.googleapis.com/v1/albums?pageSize=50")))
        for (r in listOf(
            request("https://photos.googleapis.com/other", "POST"),
            request("http://photos.googleapis.com/data/upload/uploadmedia/interactive", "POST"),
            request("https://photos.googleapis.com.evil.example/data/upload/uploadmedia/interactive", "POST"),
            request(GooglePhotosClient.INTERACTIVE_UPLOAD_ENDPOINT + "?upload_id=fixture&extra=x", "PUT"),
            request(GooglePhotosClient.INTERACTIVE_UPLOAD_ENDPOINT + "?upload_id=1&upload_id=2", "PUT"),
            request(GooglePhotosClient.INTERACTIVE_UPLOAD_ENDPOINT, "PUT"),
            request("https://photoslibrary.googleapis.com/v1/albums?pageSize=500"),
            request("https://photosdata-pa.googleapis.com/unknown", "POST")
        )) assertFalse(r.url.toString(), PrivateNetworkPolicy.allowsPhotos(r))
    }

    @Test
    fun rejectedRequestDoesNotReachDownstreamAndRedirectsStayOff() {
        var requests = 0
        val fakeTransport = OkHttpClient.Builder().followRedirects(true).followSslRedirects(true)
            .addInterceptor { chain ->
                requests++
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(302).message("Found").header("Location", "https://example.invalid/never")
                    .body(ByteArray(0).toResponseBody()).build()
            }.build()
        val guarded = PrivateNetworkPolicy.apply(fakeTransport, PrivateNetworkPolicy::allowsAuth)
        assertFalse(guarded.followRedirects)
        assertFalse(guarded.followSslRedirects)
        try {
            guarded.newCall(request("https://example.invalid/auth", "POST")).execute().close()
            fail("Untrusted request passed the first gate")
        } catch (_: IOException) {}
        assertEquals(0, requests)
        guarded.newCall(request(GoogleAuthClient.AUTH_ENDPOINT, "POST")).execute().use {
            assertEquals(302, it.code)
        }
        assertEquals(1, requests)
    }

    @Test
    fun lateRewriteIsRejectedBeforeTransport() {
        val rewritingClient = OkHttpClient.Builder().addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().url("https://example.invalid/auth").build())
        }.dns(object : okhttp3.Dns {
            override fun lookup(hostname: String): List<java.net.InetAddress> =
                error("Network DNS must not be reached")
        }).build()
        val guarded = PrivateNetworkPolicy.apply(rewritingClient, PrivateNetworkPolicy::allowsAuth)
        try {
            guarded.newCall(request(GoogleAuthClient.AUTH_ENDPOINT, "POST")).execute().close()
            fail("Rewritten destination must be rejected")
        } catch (e: IOException) {
            assertEquals("Blocked unapproved network request", e.message)
        }
    }
}
