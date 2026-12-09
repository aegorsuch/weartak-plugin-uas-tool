package com.weartak.plugin.template.service

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.view.SurfaceControlViewHost
import android.widget.ImageButton
import com.weartak.plugin.sdk.mapoverlay.v1.IPluginMapOverlay
import com.weartak.plugin.sdk.mapoverlay.v1.IPluginMapOverlayHost
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * One map visit. Closing revokes this binder permanently; the service issues a new one next visit.
 * All native view/surface ownership is confined to the main looper.
 */
internal class UasMapOverlay(
    private val context: Context,
    private val hostUid: Int,
    private val connectionIsLive: () -> Boolean,
    private val callingUid: () -> Int = { Binder.getCallingUid() },
) : IPluginMapOverlay.Stub() {
    private val main = Handler(Looper.getMainLooper())
    private val closed = AtomicBoolean()
    private val surfaces = mutableMapOf<String, Entry>()
    @Volatile internal var previewPoint: Pair<Double, Double>? = null
        private set

    val isClosed: Boolean get() = closed.get()

    private class Entry(
        val viewHost: SurfaceControlViewHost,
        val host: IPluginMapOverlayHost,
        val token: IBinder,
        val death: IBinder.DeathRecipient,
        val current: AtomicBoolean = AtomicBoolean(true),
    ) {
        var hostLinked = false
        var tokenLinked = false
    }

    override fun getLayout(): Bundle {
        authorize()
        return UasOverlayControls.layout()
    }

    override fun createSurface(
        id: String?,
        hostToken: IBinder?,
        displayId: Int,
        width: Int,
        height: Int,
        host: IPluginMapOverlayHost?,
    ): Bundle {
        authorize()
        val control = UasOverlayControls.requireControl(id)
        UasOverlayControls.validateDimensions(displayId, width, height)
        requireNotNull(hostToken) { "Missing host token" }
        requireNotNull(host) { "Missing overlay host callback" }
        require(hostToken.isBinderAlive && host.asBinder().isBinderAlive) { "Host binder is dead" }
        return onMain {
            requireLive()
            val display = context.getSystemService(DisplayManager::class.java).getDisplay(displayId)
                ?: throw IllegalArgumentException("Display $displayId is unavailable")
            check(surfaces.size < UasOverlayControls.controls.size || surfaces.containsKey(control.id)) {
                "Overlay surface limit reached"
            }
            releaseEntry(control.id)
            val displayContext = context.createDisplayContext(display)
            val viewHost = SurfaceControlViewHost(displayContext, display, hostToken)
            lateinit var entry: Entry
            val death = IBinder.DeathRecipient {
                entry.current.set(false)
                check(main.post {
                    if (surfaces[control.id] === entry) dispose()
                }) { "Main looper unavailable after host death" }
            }
            entry = Entry(viewHost, host, hostToken, death)
            try {
                host.asBinder().linkToDeath(death, 0)
                entry.hostLinked = true
                hostToken.linkToDeath(death, 0)
                entry.tokenLinked = true
                val button = createControlView(displayContext, control) {
                    if (entry.current.get() && !closed.get() && connectionIsLive()) {
                        val request = PointSelectionRequest(entry)
                        try {
                            callbacks.execute(request)
                            if (!entry.current.get() || closed.get() || !connectionIsLive()) {
                                callbacks.remove(request)
                            }
                        } catch (failure: java.util.concurrent.RejectedExecutionException) {
                            Log.e(TAG, "Point selection callback unavailable", failure)
                            dispose()
                        }
                    }
                }
                viewHost.setView(button, width, height)
                requireLive()
                check(entry.current.get() && hostToken.isBinderAlive && host.asBinder().isBinderAlive) {
                    "Host binder died while creating native surface"
                }
                val surface = checkNotNull(viewHost.surfacePackage) { "Native surface package unavailable" }
                surfaces[control.id] = entry
                Bundle().apply { putParcelable("surface", surface) }
            } catch (failure: Throwable) {
                try {
                    release(entry)
                } catch (cleanupFailure: Throwable) {
                    failure.addSuppressed(cleanupFailure)
                }
                throw failure
            }
        }
    }

    override fun releaseSurface(id: String?) {
        authorize()
        val control = UasOverlayControls.requireControl(id)
        onMain {
            requireLive()
            releaseEntry(control.id)
        }
    }

    override fun pointSelected(latitude: Double, longitude: Double) {
        authorize()
        UasOverlayControls.validatePoint(latitude, longitude)
        onMain {
            requireLive()
            // Deliberately local state only. There is no aircraft transport or flight action.
            previewPoint = latitude to longitude
        }
    }

    override fun close() {
        authorize()
        closed.set(true)
        removePendingCallbacks()
        onMain { releaseAll() }
    }

    /** Revocation must be immediate even when the main looper is busy. */
    fun dispose() {
        closed.set(true)
        removePendingCallbacks()
        if (Looper.myLooper() == main.looper) {
            releaseAll()
        } else {
            check(main.post {
                try {
                    releaseAll()
                } catch (failure: Exception) {
                    Log.e(TAG, "Native overlay cleanup failed", failure)
                }
            }) { "Main looper unavailable for overlay cleanup" }
        }
    }

    private fun authorize() {
        if (callingUid() != hostUid) throw SecurityException("Overlay caller is not the authenticated host")
        requireLive()
    }

    private fun requireLive() {
        check(!closed.get() && connectionIsLive()) { "Overlay connection is closed or stopped" }
    }

    private fun releaseEntry(id: String) {
        val entry = surfaces.remove(id) ?: return
        release(entry)
    }

    private fun release(entry: Entry) {
        entry.current.set(false)
        callbacks.queue.removeIf { it is PointSelectionRequest && it.entry === entry }
        try {
            if (entry.hostLinked) entry.host.asBinder().unlinkToDeath(entry.death, 0)
        } finally {
            try {
                if (entry.tokenLinked) entry.token.unlinkToDeath(entry.death, 0)
            } finally {
                entry.viewHost.release()
            }
        }
    }

    private fun releaseAll() {
        previewPoint = null
        var failure: Throwable? = null
        surfaces.keys.toList().forEach { id ->
            try {
                releaseEntry(id)
            } catch (error: Throwable) {
                if (failure == null) failure = error else failure!!.addSuppressed(error)
            }
        }
        failure?.let { throw it }
    }

    private inner class PointSelectionRequest(val entry: Entry) : Runnable {
        val owner = this@UasMapOverlay

        override fun run() {
            if (!entry.current.get() || closed.get() || !connectionIsLive()) return
            try {
                entry.host.requestPointSelection()
            } catch (failure: Exception) {
                Log.e(TAG, "Point selection callback failed", failure)
                dispose()
            }
        }
    }

    private fun removePendingCallbacks() {
        callbacks.queue.removeIf { it is PointSelectionRequest && it.owner === this }
    }

    private fun <T> onMain(action: () -> T): T {
        if (Looper.myLooper() == main.looper) return action()
        val task = FutureTask(action)
        check(main.post(task)) { "Main looper unavailable" }
        try {
            return task.get(UI_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        } catch (failure: ExecutionException) {
            throw failure.cause ?: failure
        } catch (failure: TimeoutException) {
            task.cancel(false)
            dispose()
            throw IllegalStateException("Timed out creating or releasing native overlay", failure)
        } catch (failure: InterruptedException) {
            task.cancel(false)
            dispose()
            Thread.currentThread().interrupt()
            throw IllegalStateException("Interrupted native overlay operation", failure)
        }
    }

    companion object {
        const val STATE_KEY = "com.weartak.plugin.mapoverlay.v1"
        private const val TAG = "UasMapOverlay"
        private const val UI_TIMEOUT_SECONDS = 2L
        // A nonresponsive remote Binder must not create one blocked thread per map visit.
        private val callbacks = ThreadPoolExecutor(
            1, 1, 0, TimeUnit.MILLISECONDS, ArrayBlockingQueue(5),
            { runnable -> Thread(runnable, "UasOverlayCallback").apply { isDaemon = true } },
        )

        internal fun createControlView(
            context: Context,
            control: UasOverlayControl,
            onPointSelection: () -> Unit,
        ) = ImageButton(context).apply {
            val density = resources.displayMetrics.density
            val size = (32 * density).roundToInt()
            val iconSize = (25 * density).roundToInt()
            val leadingPadding = (size - iconSize) / 2
            val trailingPadding = size - iconSize - leadingPadding
            setImageResource(control.icon)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.BLACK)
                setSize(size, size)
            }
            setPadding(leadingPadding, leadingPadding, trailingPadding, trailingPadding)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            imageAlpha = if (control.enabled) 255 else 153
            contentDescription = context.getString(control.label)
            isEnabled = control.enabled
            isFocusable = control.enabled
            if (control.enabled) setOnClickListener { onPointSelection() }
            isClickable = control.enabled
        }
    }
}
