package com.tarx.app.browser

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.net.Uri
import android.webkit.GeolocationPermissions

/** A web page asking for the location: the phone permission first, then the person's yes for any site but Google. */
internal object Geo {
    fun isGoogle(origin: String) = Uri.parse(origin).host.orEmpty().let { Regex("(^|\\.)google\\.(com|co\\.in)$").containsMatchIn(it) }

    fun ask(a: Activity, origin: String, callback: GeolocationPermissions.Callback) {
        if (a.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            a.requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 78)
            callback.invoke(origin, false, false)   // the page asks again on the next tap of its location button
            return
        }
        if (isGoogle(origin)) { callback.invoke(origin, true, true); return }
        AlertDialog.Builder(a).setMessage("Allow ${Uri.parse(origin).host} to use your location?")
            .setPositiveButton("Allow") { _, _ -> callback.invoke(origin, true, true) }
            .setNegativeButton("Block") { _, _ -> callback.invoke(origin, false, false) }
            .setOnCancelListener { callback.invoke(origin, false, false) }
            .show()
    }
}
