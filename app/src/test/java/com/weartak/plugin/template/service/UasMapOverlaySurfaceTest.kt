package com.weartak.plugin.template.service

import android.content.Context
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.view.Display
import android.view.SurfaceControlViewHost
import android.view.View
import com.weartak.plugin.sdk.mapoverlay.v1.IPluginMapOverlayHost
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.LooperMode
import org.robolectric.shadow.api.Shadow
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [UasMapOverlaySurfaceTest.NativeSurface::class])
@LooperMode(LooperMode.Mode.PAUSED)
class UasMapOverlaySurfaceTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val callback = object : IPluginMapOverlayHost.Stub() {
        override fun requestPointSelection() = Unit
    }

    @Before fun resetSurfaces() {
        NativeSurface.instances.clear()
        NativeSurface.failCreation = false
    }

    @Test fun surfacesUseExactPackageTypeAndReplacementAndCloseReleaseOnMain() {
        val overlay = overlay()
        val firstPackage = create(overlay, "flyto")
        assertEquals(setOf("surface"), firstPackage.keySet())
        assertNotNull(firstPackage.getParcelable("surface", SurfaceControlViewHost.SurfacePackage::class.java))
        val first = NativeSurface.instances.single()
        create(overlay, "flyto")
        assertTrue(first.released)
        assertEquals(2, NativeSurface.instances.size)
        create(overlay, "go")
        overlay.releaseSurface("flyto")
        assertTrue(NativeSurface.instances[1].released)
        assertFalse(NativeSurface.instances[2].released)
        overlay.close()
        assertTrue(NativeSurface.instances.all { it.released })
    }

    @Test fun failedCreationPropagatesAndReleasesPartiallyCreatedNativeHost() {
        val overlay = overlay()
        NativeSurface.failCreation = true
        assertThrows(IllegalStateException::class.java) { create(overlay, "flyto") }
        assertTrue(NativeSurface.instances.single().released)
        NativeSurface.failCreation = false
        create(overlay, "flyto")
        overlay.close()
        assertTrue(NativeSurface.instances.all { it.released })
    }

    @Test fun workerDispatchesToMainAndPropagatesNativeFailure() {
        val overlay = overlay()
        NativeSurface.failCreation = true
        val error = AtomicReference<Throwable>()
        val worker = Thread {
            try {
                create(overlay, "flyto")
            } catch (failure: Throwable) {
                error.set(failure)
            }
        }
        worker.start()
        // Wait until the worker has posted its bounded main-thread task, then run that task.
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1)
        while (worker.state != Thread.State.TIMED_WAITING && worker.isAlive && System.nanoTime() < deadline) {
            Thread.yield()
        }
        shadowOf(Looper.getMainLooper()).idle()
        worker.join(1000)
        assertFalse(worker.isAlive)
        assertTrue(error.get() is IllegalStateException)
        assertEquals("Native creation failed", error.get().message)
        assertTrue(NativeSurface.instances.single().released)
        overlay.close()
    }

    @Test fun workerTimeoutRevokesBinderAndCanceledTaskCannotCreateLateSurface() {
        val overlay = overlay()
        val error = AtomicReference<Throwable>()
        val worker = Thread {
            try {
                create(overlay, "flyto")
            } catch (failure: Throwable) {
                error.set(failure)
            }
        }
        worker.start()
        worker.join(3500)
        assertFalse(worker.isAlive)
        assertTrue(error.get() is IllegalStateException)
        assertTrue(error.get().message!!.startsWith("Timed out"))
        assertTrue(overlay.isClosed)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(NativeSurface.instances.isEmpty())
    }

    @Test fun disposalReleasesSurfacesAndOldViewCannotCallHost() {
        val overlay = overlay()
        create(overlay, "flyto")
        val oldButton = NativeSurface.instances.single().button!!
        overlay.dispose()
        assertTrue(NativeSurface.instances.single().released)
        assertNull(overlay.previewPoint)
        oldButton.performClick()
        assertTrue(overlay.isClosed)
    }

    @Test fun queuedCallbacksFromReplacedViewAreDroppedWithoutBlockingMain() {
        val overlay = overlay()
        val entered = CountDownLatch(1)
        val unblock = CountDownLatch(1)
        val oldRequests = AtomicInteger()
        val oldCallback = object : IPluginMapOverlayHost.Stub() {
            override fun requestPointSelection() {
                oldRequests.incrementAndGet()
                entered.countDown()
                check(unblock.await(3, TimeUnit.SECONDS))
            }
        }
        overlay.createSurface("flyto", Binder(), 0, 32, 32, oldCallback)
        val oldButton = NativeSurface.instances.single().button!!
        try {
            oldButton.performClick()
            assertTrue(entered.await(1, TimeUnit.SECONDS))
            oldButton.performClick()
            val newCalled = CountDownLatch(1)
            val newCallback = object : IPluginMapOverlayHost.Stub() {
                override fun requestPointSelection() { newCalled.countDown() }
            }
            overlay.createSurface("flyto", Binder(), 0, 32, 32, newCallback)
            oldButton.performClick()
            NativeSurface.instances.last().button!!.performClick()
            unblock.countDown()
            assertTrue(newCalled.await(1, TimeUnit.SECONDS))
            assertEquals(1, oldRequests.get())
        } finally {
            unblock.countDown()
            overlay.close()
        }
    }

    @Test fun hostDeathReleasesCurrentSurfaceButStaleDeathDoesNotCloseReplacement() {
        val overlay = overlay()
        val token = DeathToken()
        overlay.createSurface("flyto", token, 0, 32, 32, callback)
        val oldDeath = token.recipient!!
        create(overlay, "flyto")
        oldDeath.binderDied()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(overlay.isClosed)
        val currentToken = DeathToken()
        overlay.createSurface("go", currentToken, 0, 32, 32, callback)
        currentToken.recipient!!.binderDied()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(overlay.isClosed)
        assertTrue(NativeSurface.instances.all { it.released })
    }

    private fun overlay() = UasMapOverlay(context, Process.myUid(), { true })
    private fun create(overlay: UasMapOverlay, id: String): Bundle =
        overlay.createSurface(id, Binder(), 0, 32, 32, callback)

    private class DeathToken : Binder() {
        var recipient: IBinder.DeathRecipient? = null
        override fun linkToDeath(recipient: IBinder.DeathRecipient, flags: Int) {
            this.recipient = recipient
        }
        override fun unlinkToDeath(recipient: IBinder.DeathRecipient, flags: Int): Boolean {
            this.recipient = null
            return true
        }
    }

    @Implements(SurfaceControlViewHost::class)
    class NativeSurface {
        var released = false
        var button: View? = null

        @Implementation
        fun __constructor__(context: Context, display: Display, hostToken: IBinder) {
            check(Looper.myLooper() == Looper.getMainLooper())
            instances.add(this)
        }

        @Implementation
        fun setView(view: View, width: Int, height: Int) {
            check(Looper.myLooper() == Looper.getMainLooper())
            if (failCreation) throw IllegalStateException("Native creation failed")
            button = view
        }

        @Implementation
        fun getSurfacePackage(): SurfaceControlViewHost.SurfacePackage =
            Shadow.newInstanceOf(SurfaceControlViewHost.SurfacePackage::class.java)

        @Implementation
        fun release() {
            check(Looper.myLooper() == Looper.getMainLooper())
            check(!released) { "Native surface released twice" }
            released = true
        }

        companion object {
            val instances = mutableListOf<NativeSurface>()
            var failCreation = false
        }
    }
}
