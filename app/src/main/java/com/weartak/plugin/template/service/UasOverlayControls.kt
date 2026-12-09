package com.weartak.plugin.template.service

import android.os.Bundle
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.weartak.plugin.appteamplate.R
import kotlin.math.cos
import kotlin.math.sin

internal data class UasOverlayControl(
    val id: String,
    @DrawableRes val icon: Int,
    @StringRes val label: Int,
    val enabled: Boolean = false,
)

internal object UasOverlayControls {
    val controls = listOf(
        UasOverlayControl("go", R.drawable.weartak_map_preview_go, R.string.uas_go),
        UasOverlayControl("pause", R.drawable.weartak_map_preview_pause, R.string.uas_pause),
        UasOverlayControl("home", R.drawable.weartak_map_preview_home, R.string.uas_home),
        UasOverlayControl("flyto", R.drawable.weartak_map_preview_flyto, R.string.uas_flyto, true),
        UasOverlayControl("follow", R.drawable.weartak_map_preview_follow, R.string.uas_follow),
    )

    fun requireControl(id: String?): UasOverlayControl =
        requireNotNull(controls.find { it.id == id }) { "Unknown overlay control: $id" }

    fun layout() = Bundle().apply {
        putParcelableArrayList("controls", ArrayList(controls.mapIndexed { index, control ->
            val angle = Math.toRadians(-145.0 + index * 27.5)
            Bundle().apply {
                putString("id", control.id)
                putFloat("x", (0.5 + cos(angle) * 0.40625).toFloat())
                putFloat("y", (0.5 + sin(angle) * 0.40625).toFloat())
                putInt("sizeDp", 32)
            }
        }))
    }

    fun validateDimensions(displayId: Int, width: Int, height: Int) {
        require(displayId >= 0) { "Invalid display ID" }
        require(width in 1..512 && height in 1..512) { "Surface dimensions must be 1..512 pixels" }
    }

    fun validatePoint(latitude: Double, longitude: Double) {
        require(latitude.isFinite() && latitude in -90.0..90.0) { "Invalid latitude" }
        require(longitude.isFinite() && longitude in -180.0..180.0) { "Invalid longitude" }
    }
}
