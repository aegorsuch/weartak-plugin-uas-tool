package com.weartak.plugin.template.service

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Binder
import android.os.Bundle
import android.os.Process
import android.view.View
import com.weartak.plugin.sdk.mapoverlay.v1.IPluginMapOverlay
import com.weartak.plugin.sdk.mapoverlay.v1.IPluginMapOverlayHost
import com.weartak.plugin.sdk.lifecycle.PluginLifecycleEvent
import com.weartak.plugin.sdk.lifecycle.PluginLifecycleMachine
import com.weartak.plugin.sdk.model.PluginInitParcel
import com.weartak.plugin.sdk.nearbyimport.aidl.IWearTakPkcs12ImportControlV1
import com.weartak.plugin.sdk.nearbyimport.model.Pkcs12ImportCapabilityParcel
import com.weartak.plugin.sdk.serverpackage.aidl.IWearTakServerPackageControlV1
import com.weartak.plugin.sdk.serverpackage.model.ServerPackageCapabilityParcel
import com.weartak.plugin.sdk.v3.aidl.IWearTakPcmCallback
import com.weartak.plugin.sdk.v3.aidl.IWearTakPluginHostControlV3
import com.weartak.plugin.sdk.v3.model.HostCapabilitiesV3Parcel
import com.weartak.plugin.sdk.v3.model.PcmSubscriptionRequestParcel
import com.weartak.plugin.sdk.v3.model.PcmSubscriptionResultParcel
import org.junit.After
import org.junit.Before
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBinder
import kotlin.math.hypot
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UasMapOverlayTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val callback = object : IPluginMapOverlayHost.Stub() {
        override fun requestPointSelection() = fail("Unexpected point selection callback")
    }

    @Before fun signPluginPackage() {
        val plugin = context.packageManager.getPackageInfo(context.packageName, 0).apply {
            signatures = arrayOf(Signature("aa"))
        }
        shadowOf(context.packageManager).installPackage(plugin)
    }

    @After fun resetCaller() = ShadowBinder.reset()

    @Test fun layoutPreservesFiveIconArcAndExactDescriptorKeys() {
        val overlay = overlay()
        val layout = overlay.layout
        assertEquals(setOf("controls"), layout.keySet())
        val controls = layout.getParcelableArrayList("controls", Bundle::class.java)!!
        assertEquals(listOf("go", "pause", "home", "flyto", "follow"), controls.map { it.getString("id") })
        controls.forEach {
            assertEquals(setOf("id", "x", "y", "sizeDp"), it.keySet())
            assertEquals(32, it.getInt("sizeDp"))
            assertTrue(it.getFloat("x") in 0f..1f)
            assertTrue(it.getFloat("y") in 0f..1f)
            assertEquals(0.40625, hypot(it.getFloat("x") - 0.5, it.getFloat("y") - 0.5), 0.000001)
        }
        assertEquals(0.5f, controls[2].getFloat("x"), 0.000001f)
        assertEquals(0.09375f, controls[2].getFloat("y"), 0.000001f)
        assertTrue(controls.first().getFloat("x") < controls.last().getFloat("x"))
        overlay.close()
    }

    @Test fun onlyQuickFlyCanRequestPointSelectionAndAllControlsHaveLabels() {
        var requests = 0
        UasOverlayControls.controls.forEach { control ->
            val button = UasMapOverlay.createControlView(context, control) { requests++ }
            assertFalse(button.contentDescription.isNullOrBlank())
            assertEquals(control.id == "flyto", button.isEnabled)
            assertEquals(control.id == "flyto", button.isClickable)
            button.performClick()
        }
        assertEquals(1, requests)
    }

    @Test fun nativeButtonsPreserveBlackBackingIconSizeAndDisabledIconOpacityAcrossDensities() {
        listOf(160, 320, 480).forEach { dpi ->
            val configuration = Configuration(context.resources.configuration).apply { densityDpi = dpi }
            val displayContext = context.createConfigurationContext(configuration)
            val density = displayContext.resources.displayMetrics.density
            val size = (32 * density).roundToInt()
            val iconSize = (25 * density).roundToInt()
            UasOverlayControls.controls.forEach { control ->
                val button = UasMapOverlay.createControlView(displayContext, control) {}
                val spec = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
                button.measure(spec, spec)
                button.layout(0, 0, size, size)
                val backing = button.background as GradientDrawable
                assertEquals(GradientDrawable.OVAL, backing.shape)
                assertEquals(Color.BLACK, backing.color!!.defaultColor)
                assertEquals(size, backing.intrinsicWidth)
                assertEquals(size, backing.intrinsicHeight)
                assertEquals(iconSize, button.width - button.paddingLeft - button.paddingRight)
                assertEquals(iconSize, button.height - button.paddingTop - button.paddingBottom)
                assertEquals(if (control.enabled) 255 else 153, button.imageAlpha)
                assertEquals(1f, button.alpha, 0f)
            }
        }
    }

    @Test fun invalidSurfaceArgumentsFailExplicitlyAndNeverRequestSelection() {
        val overlay = overlay()
        assertThrows(IllegalArgumentException::class.java) {
            overlay.createSurface("unknown", Binder(), 0, 32, 32, callback)
        }
        listOf(-1 to 32, 0 to 32, 513 to 32, 32 to 0, 32 to 513).forEach { (width, height) ->
            assertThrows(IllegalArgumentException::class.java) {
                overlay.createSurface("flyto", Binder(), 0, width, height, callback)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            overlay.createSurface("flyto", Binder(), -1, 32, 32, callback)
        }
        assertThrows(IllegalArgumentException::class.java) {
            overlay.createSurface("flyto", null, 0, 32, 32, callback)
        }
        assertThrows(IllegalArgumentException::class.java) {
            overlay.createSurface("flyto", Binder(), 0, 32, 32, null)
        }
        assertThrows(IllegalArgumentException::class.java) {
            overlay.createSurface("flyto", Binder(), Int.MAX_VALUE, 32, 32, callback)
        }
        assertThrows(IllegalArgumentException::class.java) { overlay.releaseSurface("unknown") }
        overlay.close()
    }

    @Test fun selectedPointIsLocalOnlyAndInvalidCoordinatesDoNotChangePreview() {
        val overlay = overlay()
        overlay.pointSelected(90.0, -180.0)
        assertEquals(90.0 to -180.0, overlay.previewPoint)
        listOf(
            Double.NaN to 0.0, Double.POSITIVE_INFINITY to 0.0, 90.01 to 0.0,
            -90.01 to 0.0, 0.0 to Double.NaN, 0.0 to Double.NEGATIVE_INFINITY,
            0.0 to 180.01, 0.0 to -180.01,
        ).forEach { (latitude, longitude) ->
            assertThrows(IllegalArgumentException::class.java) { overlay.pointSelected(latitude, longitude) }
        }
        assertEquals(90.0 to -180.0, overlay.previewPoint)
        overlay.close()
        assertNull(overlay.previewPoint)
    }

    @Test fun everyOverlayMethodChecksCallerBeforeInputsOrLifecycle() {
        var caller = Process.myUid()
        val overlay = UasMapOverlay(context, caller, { true }, { caller })
        caller++
        listOf<() -> Unit>(
            { overlay.layout },
            { overlay.createSurface("bad", null, -1, 0, 0, null) },
            { overlay.releaseSurface("bad") },
            { overlay.pointSelected(Double.NaN, Double.NaN) },
            { overlay.close() },
        ).forEach { action -> assertThrows(SecurityException::class.java) { action() } }
        caller--
        overlay.close()
    }

    @Test fun stoppedConnectionRejectsAllOverlayMethods() {
        var live = true
        val overlay = UasMapOverlay(context, Process.myUid(), { live })
        live = false
        assertRevoked(overlay)
        overlay.dispose()
    }

    @Test fun closeReopensWithFreshBinderButNeverRevivesStaleBinder() {
        val plugin = initializedPlugin()
        val first = IPluginMapOverlay.Stub.asInterface(plugin.mainUiState.getBinder(UasMapOverlay.STATE_KEY))
        first.pointSelected(1.0, 2.0)
        first.close()
        assertRevoked(first)
        val second = IPluginMapOverlay.Stub.asInterface(plugin.mainUiState.getBinder(UasMapOverlay.STATE_KEY))
        assertNotSame(first.asBinder(), second.asBinder())
        assertEquals(5, second.layout.getParcelableArrayList("controls", Bundle::class.java)!!.size)
        plugin.stopPlugin()
        assertTrue(plugin.mainUiState.isEmpty)
        assertRevoked(second)
        plugin.startPlugin()
        val third = IPluginMapOverlay.Stub.asInterface(plugin.mainUiState.getBinder(UasMapOverlay.STATE_KEY))
        assertNotSame(second.asBinder(), third.asBinder())
        plugin.shutdownPlugin()
        assertTrue(plugin.mainUiState.isEmpty)
        assertRevoked(third)
    }

    @Test fun serviceDestructionRevokesAndClearsOverlayCapability() {
        val plugin = initializedPlugin()
        val old = IPluginMapOverlay.Stub.asInterface(plugin.mainUiState.getBinder(UasMapOverlay.STATE_KEY))
        plugin.onServiceDestroyed()
        assertTrue(plugin.mainUiState.isEmpty)
        assertRevoked(old)
        assertThrows(IllegalStateException::class.java) {
            plugin.initializePluginV2(validInit(), null, null)
        }
    }

    @Test fun forgedInitializationAndTransferredCapabilityAreRejected() {
        val lifecycle = PluginLifecycleMachine().apply { dispatch(PluginLifecycleEvent.BIND_ATTACHED) }
        val plugin = TemplatePluginBinder(lifecycle, context)
        assertTrue(plugin.mainUiState.isEmpty)
        assertThrows(SecurityException::class.java) {
            plugin.initializePluginV2(validInit().copy(hostUid = Process.myUid() + 1), null, null)
        }
        assertTrue(plugin.mainUiState.isEmpty)
        assertThrows(SecurityException::class.java) {
            plugin.initializePluginV2(validInit().copy(hostPackageName = "missing.host"), null, null)
        }
        plugin.initializePluginV2(validInit(), null, null)
        val overlay = IPluginMapOverlay.Stub.asInterface(plugin.mainUiState.getBinder(UasMapOverlay.STATE_KEY))
        ShadowBinder.setCallingUid(Process.myUid() + 1)
        assertThrows(SecurityException::class.java) { plugin.mainUiState }
        assertThrows(SecurityException::class.java) { overlay.layout }
        ShadowBinder.reset()
        plugin.shutdownPlugin()
    }

    @Test fun v3InitializationKeepsOverlayLifecycleWithoutUsingPcmControl() {
        val plugin = newPlugin()
        assertEquals(3, plugin.apiVersion)
        plugin.initializePluginV3(validInit(), null, null, unusedPcmControl())
        plugin.startPlugin()

        val overlay = IPluginMapOverlay.Stub.asInterface(
            plugin.mainUiState.getBinder(UasMapOverlay.STATE_KEY),
        )
        assertEquals(5, overlay.layout.getParcelableArrayList("controls", Bundle::class.java)!!.size)

        plugin.shutdownPlugin()
        assertTrue(plugin.mainUiState.isEmpty)
        assertRevoked(overlay)
    }

    @Test fun matchingClaimedUidCannotBypassSignatureAuthorization() {
        val foreignUid = Process.myUid() + 100
        val host = PackageInfo().apply {
            packageName = "com.example.unsignedhost"
            applicationInfo = ApplicationInfo().apply {
                packageName = "com.example.unsignedhost"
                uid = foreignUid
            }
            signatures = arrayOf(Signature("aabb"))
        }
        shadowOf(context.packageManager).installPackage(host)
        val lifecycle = PluginLifecycleMachine().apply { dispatch(PluginLifecycleEvent.BIND_ATTACHED) }
        val plugin = TemplatePluginBinder(lifecycle, context)
        ShadowBinder.setCallingUid(foreignUid)
        assertThrows(SecurityException::class.java) {
            plugin.initializePluginV2(
                validInit().copy(hostPackageName = host.packageName, hostUid = foreignUid), null, null,
            )
        }
        assertTrue(plugin.mainUiState.isEmpty)
    }

    private fun overlay() = UasMapOverlay(context, Process.myUid(), { true })

    private fun validInit() = PluginInitParcel(
        hostPackageName = context.packageName,
        hostUid = Process.myUid(),
        pluginIdExpected = TemplatePluginBinder.DECLARED_PLUGIN_ID,
    )

    private fun initializedPlugin(): TemplatePluginBinder {
        val lifecycle = PluginLifecycleMachine().apply { dispatch(PluginLifecycleEvent.BIND_ATTACHED) }
        return TemplatePluginBinder(lifecycle, context).apply {
            initializePluginV2(validInit(), null, null)
            startPlugin()
            assertEquals(setOf(UasMapOverlay.STATE_KEY), mainUiState.keySet())
        }
    }

    private fun newPlugin() = PluginLifecycleMachine()
        .apply { dispatch(PluginLifecycleEvent.BIND_ATTACHED) }
        .let { TemplatePluginBinder(it, context) }

    private fun unusedPcmControl() = object : IWearTakPluginHostControlV3.Stub() {
        override fun subscribePcm(
            request: PcmSubscriptionRequestParcel?,
            callback: IWearTakPcmCallback?,
        ): PcmSubscriptionResultParcel = error("UAS Tool does not consume PCM")

        override fun unsubscribePcm(subscriptionId: String?): PcmSubscriptionResultParcel =
            error("UAS Tool does not consume PCM")

        override fun getHostCapabilities(): HostCapabilitiesV3Parcel =
            error("UAS Tool does not consume PCM")

        override fun getPkcs12ImportCapability(): Pkcs12ImportCapabilityParcel =
            error("UAS Tool does not consume PCM")

        override fun getPkcs12ImportControlV1(): IWearTakPkcs12ImportControlV1? =
            error("UAS Tool does not consume PCM")

        override fun getServerPackageCapability(): ServerPackageCapabilityParcel =
            error("UAS Tool does not consume PCM")

        override fun getServerPackageControlV1(): IWearTakServerPackageControlV1? =
            error("UAS Tool does not consume PCM")
    }

    private fun assertRevoked(overlay: IPluginMapOverlay) {
        listOf<() -> Unit>(
            { overlay.layout },
            { overlay.createSurface("flyto", Binder(), 0, 32, 32, callback) },
            { overlay.releaseSurface("flyto") },
            { overlay.pointSelected(0.0, 0.0) },
            { overlay.close() },
        ).forEach { action -> assertThrows(IllegalStateException::class.java) { action() } }
    }
}
