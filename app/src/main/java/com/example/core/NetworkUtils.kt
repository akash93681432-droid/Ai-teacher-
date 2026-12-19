package com.example.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

object NetworkUtils {
    private val DNS_MARKERS = listOf(
        "eai_nodata",
        "eai_again",
        "no address associated with hostname",
        "unable to resolve host",
        "unknownhostexception"
    )

    private val CONNECTIVITY_MARKERS = listOf(
        "network is unreachable",
        "enetunreach",
        "failed to connect",
        "connection refused",
        "software caused connection abort",
        "connection reset"
    )

    const val OFFLINE_MESSAGE_HI =
        "इंटरनेट कनेक्शन उपलब्ध नहीं है। कृपया Wi‑Fi या मोबाइल डेटा चालू करके फिर से कोशिश करें।"

    const val DNS_ERROR_MESSAGE_HI =
        "इंटरनेट या सर्वर का पता (DNS) नहीं मिल सका। कृपया नेटवर्क जाँचकर 'जोड़ें' दबाएँ।"

    const val NETWORK_UNREACHABLE_MESSAGE_HI =
        "सर्वर से संपर्क नहीं हो सका। कृपया इंटरनेट कनेक्शन जाँचकर फिर से कोशिश करें।"

    fun isInternetAvailable(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            val network = cm.activeNetwork ?: return false
            val capabilities = cm.getNetworkCapabilities(network) ?: return false
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            true
        }
    }

    fun isDnsResolutionError(error: Throwable): Boolean {
        return generateSequence(error) { it.cause }.any { cause ->
            if (cause is UnknownHostException || cause::class.java.simpleName == "GaiException") {
                return@any true
            }
            val msg = cause.message.orEmpty().lowercase()
            DNS_MARKERS.any { it in msg }
        }
    }

    fun isNetworkOrDnsError(error: Throwable): Boolean {
        if (isDnsResolutionError(error)) return true
        return generateSequence(error) { it.cause }.any { cause ->
            if (cause is ConnectException ||
                cause is NoRouteToHostException ||
                cause is SocketTimeoutException
            ) {
                return@any true
            }
            val msg = cause.message.orEmpty().lowercase()
            CONNECTIVITY_MARKERS.any { it in msg }
        }
    }

    fun isAuthOrAppCheckError(error: Throwable): Boolean {
        return generateSequence(error) { it.cause }.any { cause ->
            val msg = cause.message.orEmpty().lowercase()
            "app check" in msg ||
                "403" in msg ||
                "401" in msg ||
                "permission_denied" in msg ||
                "permission denied" in msg
        }
    }

    fun userFacingNetworkMessage(error: Throwable): String? {
        return when {
            isDnsResolutionError(error) -> DNS_ERROR_MESSAGE_HI
            isNetworkOrDnsError(error) -> NETWORK_UNREACHABLE_MESSAGE_HI
            else -> null
        }
    }
}
