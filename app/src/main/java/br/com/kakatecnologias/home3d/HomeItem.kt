package br.com.kakatecnologias.home3d

import android.graphics.drawable.Drawable

/** One installed or built-in action displayed by the Home3D TV launcher. */
data class HomeItem(
    val id: String,
    val title: String,
    val icon: Drawable?,
    /** Accent color in Android ARGB format. */
    val accent: Int,
)
