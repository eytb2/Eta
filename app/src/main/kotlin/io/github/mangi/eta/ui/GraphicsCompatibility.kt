package io.github.mangi.eta.ui

import android.os.Build
import androidx.annotation.ChecksSdkIntAtLeast

/** Do not enter the optional API-33 blur implementation on Android 12/12L. */
@ChecksSdkIntAtLeast(api = 33)
internal fun isRuntimeShaderSupportedCompat(): Boolean =
    Build.VERSION.SDK_INT >= 33 && top.yukonga.miuix.kmp.blur.isRuntimeShaderSupported()
