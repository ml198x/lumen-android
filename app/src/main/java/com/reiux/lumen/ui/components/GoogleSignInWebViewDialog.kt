package com.reiux.lumen.ui.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import java.net.URLDecoder

/** No embedded browser or password collection in the private edition. */
@Composable
fun GoogleSignInWebViewDialog(
    onDismiss: () -> Unit,
    onTokenCaptured: (String) -> Unit,
    disclaimerText: String? = null
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Встроенный вход отключён") },
        text = { Text("Lumen Private не принимает пароль Google. Безопасный внешний способ авторизации пока не реализован. Не вводите пароль или данные основного аккаунта в приложение.") },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } }
    )
}

private fun decodePercentEncodedToken(raw: String): String {
    val trimmed = raw.trim().removeSurrounding("\"")
    if (!trimmed.contains('%')) return trimmed
    return try {
        URLDecoder.decode(trimmed.replace("+", "%2B"), "UTF-8").trim()
    } catch (_: Exception) {
        trimmed
    }
}

fun extractOAuthTokenFromCookies(cookieString: String): String? {
    val cookies = cookieString.split(";")
    for (cookie in cookies) {
        val trimmed = cookie.trim()
        if (trimmed.startsWith("oauth_token=")) {
            val value = decodePercentEncodedToken(trimmed.removePrefix("oauth_token="))
            if (value.isNotEmpty()) return value
        }
    }
    return null
}

fun extractFromUrl(url: String): String? {
    val regex = Regex("[?&#](?:oauth_token|Token)=([^&#]+)")
    val match = regex.find(url)
    val raw = match?.groupValues?.get(1) ?: return null
    return decodePercentEncodedToken(raw).takeIf { it.isNotEmpty() }
}
