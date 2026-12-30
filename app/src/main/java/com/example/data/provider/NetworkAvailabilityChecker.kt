package com.example.data.provider

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

interface NetworkAvailabilityChecker {
    fun isNetworkAvailable(): Boolean
}

class AndroidNetworkAvailabilityChecker(context: Context) : NetworkAvailabilityChecker {
    private val appContext = context.applicationContext

    override fun isNetworkAvailable(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val capabilities = cm.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN))
    }
}
