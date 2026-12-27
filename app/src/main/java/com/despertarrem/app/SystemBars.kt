package com.despertarrem.app

import android.os.Build
import android.view.View
import android.view.WindowInsets

/** Afasta o conteudo das barras do sistema (o Android 15 desenha o app de ponta a ponta). */
fun View.padForSystemBars(extraPx: Int = 0) {
    setOnApplyWindowInsetsListener { v, insets ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = insets.getInsets(WindowInsets.Type.systemBars())
            v.setPadding(b.left + extraPx, b.top + extraPx, b.right + extraPx, b.bottom + extraPx)
        } else {
            @Suppress("DEPRECATION")
            v.setPadding(
                insets.systemWindowInsetLeft + extraPx,
                insets.systemWindowInsetTop + extraPx,
                insets.systemWindowInsetRight + extraPx,
                insets.systemWindowInsetBottom + extraPx
            )
        }
        insets
    }
}
