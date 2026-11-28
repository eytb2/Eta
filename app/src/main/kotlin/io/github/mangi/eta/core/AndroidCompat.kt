package io.github.mangi.eta.core

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import androidx.core.os.BundleCompat

/** Keep framework overloads introduced in API 33 behind one checked boundary. */
@Suppress("DEPRECATION")
internal fun PackageManager.getApplicationInfoCompat(name: String, flags: Int = 0): ApplicationInfo =
    if (Build.VERSION.SDK_INT >= 33) getApplicationInfo(name, PackageManager.ApplicationInfoFlags.of(flags.toLong()))
    else getApplicationInfo(name, flags)

@Suppress("DEPRECATION")
internal fun PackageManager.getPackageInfoCompat(name: String, flags: Int = 0): PackageInfo =
    if (Build.VERSION.SDK_INT >= 33) getPackageInfo(name, PackageManager.PackageInfoFlags.of(flags.toLong()))
    else getPackageInfo(name, flags)

@Suppress("DEPRECATION")
internal fun PackageManager.queryIntentServicesCompat(intent: Intent, flags: Int = 0): List<ResolveInfo> =
    if (Build.VERSION.SDK_INT >= 33) queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(flags.toLong()))
    else queryIntentServices(intent, flags)

@Suppress("DEPRECATION")
internal fun PackageManager.queryIntentActivitiesCompat(intent: Intent, flags: Int = 0): List<ResolveInfo> =
    if (Build.VERSION.SDK_INT >= 33) queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(flags.toLong()))
    else queryIntentActivities(intent, flags)

internal fun <T : Parcelable> Bundle.getParcelableCompat(key: String, type: Class<T>): T? =
    BundleCompat.getParcelable(this, key, type)

internal fun <T : Parcelable> Bundle.getParcelableArrayListCompat(key: String, type: Class<out T>): ArrayList<T>? =
    BundleCompat.getParcelableArrayList(this, key, type)

internal val android.view.accessibility.AccessibilityNodeInfo.uniqueIdCompat: String?
    get() = if (Build.VERSION.SDK_INT >= 33) uniqueId else null

@Suppress("DEPRECATION")
internal fun PackageManager.getServiceInfoCompat(name: android.content.ComponentName, flags: Int = 0): android.content.pm.ServiceInfo =
    if (Build.VERSION.SDK_INT >= 33) getServiceInfo(name, PackageManager.ComponentInfoFlags.of(flags.toLong()))
    else getServiceInfo(name, flags)

internal fun <T : Parcelable> Intent.getParcelableExtraCompat(key: String, type: Class<T>): T? =
    androidx.core.content.IntentCompat.getParcelableExtra(this, key, type)
