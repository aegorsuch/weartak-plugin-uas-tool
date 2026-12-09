package com.weartak.plugin.template.service

import android.content.Context
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Bundle
import android.util.Log
import com.weartak.plugin.sdk.WearTakPluginContract
import com.weartak.plugin.sdk.aidl.IWearTakHostCallback
import com.weartak.plugin.sdk.aidl.IWearTakPlugin
import com.weartak.plugin.sdk.aidl.IWearTakPluginControl
import com.weartak.plugin.sdk.v2.aidl.IWearTakPluginHostControlV2
import com.weartak.plugin.sdk.v3.WearTakPluginV3Contract
import com.weartak.plugin.sdk.v3.aidl.IWearTakPluginHostControlV3
import com.weartak.plugin.sdk.binder.PluginBinderErrorReporter
import com.weartak.plugin.sdk.binder.PluginBinderGuard
import com.weartak.plugin.sdk.lifecycle.PluginLifecycleEvent
import com.weartak.plugin.sdk.lifecycle.PluginLifecycleMachine
import com.weartak.plugin.sdk.lifecycle.PluginLifecycleTransition
import com.weartak.plugin.sdk.model.PluginCapabilitiesParcel
import com.weartak.plugin.sdk.model.MainUiCardParcel
import com.weartak.plugin.sdk.model.MainUiCardTypes
import com.weartak.plugin.sdk.model.PluginErrorCodes
import com.weartak.plugin.sdk.model.PluginInfoParcel
import com.weartak.plugin.sdk.model.PluginInitParcel
import com.weartak.plugin.sdk.model.PluginLifecycleState
import com.weartak.plugin.sdk.model.PluginMainUiSchemaParcel
import com.weartak.plugin.sdk.model.PluginErrorParcel
import com.weartak.plugin.sdk.model.PluginStatusParcel
import com.weartak.plugin.sdk.model.SettingsSchemaParcel
import com.weartak.plugin.sdk.model.SettingsApplyResultParcel
import com.weartak.plugin.sdk.model.SettingsValidationErrorParcel
import com.weartak.plugin.sdk.validation.ContractValidationResult
import com.weartak.plugin.sdk.validation.PluginMetadataValidator
import com.weartak.plugin.sdk.validation.SettingsApplyValidator
import com.weartak.plugin.appteamplate.BuildConfig

/**
 * Canonical plugin binder reference: contract-first, validation-aware, minimal behavior.
 * Host startup uses [initializePluginV2] only; [initializePlugin] is a legacy no-op stub.
 */
class TemplatePluginBinder(
    private val lifecycle: PluginLifecycleMachine,
    context: Context? = null,
) : IWearTakPlugin.Stub() {

    private val pluginDisplayName = BuildConfig.PLUGIN_DISPLAY_NAME
    private val appContext = context?.applicationContext
    private val overlayLock = Any()
    private class HostSession(val uid: Int, @Volatile var active: Boolean = true)
    private var authenticatedHost: HostSession? = null
    private var mapOverlay: UasMapOverlay? = null
    @Volatile private var destroyed = false

    private var hostCallback: IWearTakHostCallback? = null
    private var control: IWearTakPluginControl? = null
    private var controlV2: IWearTakPluginHostControlV2? = null
    private val guard by lazy { PluginBinderGuard(TAG, lifecycle) }

    init {
        TemplatePluginRuntime.configurePlugin(DECLARED_PLUGIN_ID, pluginDisplayName)
    }

    override fun getPluginInfo(): PluginInfoParcel {
        log("getPluginInfo")
        return TemplatePluginRuntime.getPluginInfo(pluginDisplayName, BuildConfig.VERSION_NAME, BuildConfig.APPLICATION_ID)
    }

    override fun getCapabilities(): PluginCapabilitiesParcel {
        log("getCapabilities")
        return PluginCapabilitiesParcel(
            hostedSettingsUi = false,
            hostedMainUi = true,
            externalSettingsActivity = false,
            externalMainActivity = false,
            cotReadyEvents = false,
            mapLayers = false,
            deviceIntegration = false,
            sharedMemory = false,
        )
    }

    override fun getApiVersion(): Int {
        log("getApiVersion")
        return WearTakPluginV3Contract.CONTRACT_API_VERSION
    }

    override fun getStatus(): PluginStatusParcel {
        log("getStatus")
        return guard.query(
            operation = "getStatus",
            fallback = PluginStatusParcel(lifecycle.snapshot(), message = "shutdown"),
        ) { PluginStatusParcel(lifecycle.snapshot(), message = "Aircraft connection unavailable") }
    }

    override fun initializePlugin(init: PluginInitParcel?, pluginControl: IWearTakPluginControl?) {
        // Legacy compatibility only — host uses initializePluginV2; see IWearTakPlugin.aidl.
    }

    @Synchronized override fun initializePluginV2(
        init: PluginInitParcel?,
        pluginControl: IWearTakPluginControl?,
        pluginControlV2: IWearTakPluginHostControlV2?,
    ) {
        initializePluginCommon(init, pluginControl, pluginControlV2, "initializePluginV2")
    }

    @Synchronized override fun initializePluginV3(
        init: PluginInitParcel?,
        pluginControl: IWearTakPluginControl?,
        pluginControlV2: IWearTakPluginHostControlV2?,
        hostControlV3: IWearTakPluginHostControlV3?,
    ) {
        // V3 adds host-to-plugin PCM control; UAS Tool has no PCM consumer.
        initializePluginCommon(init, pluginControl, pluginControlV2, "initializePluginV3")
    }

    private fun initializePluginCommon(
        init: PluginInitParcel?,
        pluginControl: IWearTakPluginControl?,
        pluginControlV2: IWearTakPluginHostControlV2?,
        operation: String,
    ) {
        log("$operation host=${init?.hostPackageName} uid=${init?.hostUid}")
        guard.command(
            operation = operation,
            onShutdown = { emitIllegalState(operation) },
        ) {
            check(!destroyed) { "Plugin service was destroyed" }
            val authenticatedUid = init?.let { authenticateHost(it) }
            if (init != null) {
                when (
                    val v = PluginMetadataValidator.validateInitAgainstPlugin(
                        init,
                        declaredPluginId = DECLARED_PLUGIN_ID,
                    )
                ) {
                    is ContractValidationResult.Err -> throw IllegalArgumentException("Invalid host initialization: ${v.issues}")
                    is ContractValidationResult.Ok -> Unit
                }
            }
            control = pluginControl
            controlV2 = pluginControlV2
            TemplatePluginRuntime.attachHost(init, pluginControl, pluginControlV2, hostCallback)
            logTransition(lifecycle.dispatch(PluginLifecycleEvent.INITIALIZED))
            TemplatePluginRuntime.updateLifecycle(lifecycle.snapshot())
            revokeOverlay(clearHost = true)
            synchronized(overlayLock) {
                if (authenticatedUid != null && lifecycle.snapshot() in
                    setOf(PluginLifecycleState.READY, PluginLifecycleState.RUNNING)
                ) authenticatedHost = HostSession(authenticatedUid)
            }
        }
    }

    @Synchronized override fun startPlugin() {
        log("startPlugin")
        guard.command(
            operation = "startPlugin",
            onShutdown = { emitIllegalState("startPlugin") },
        ) {
            logTransition(lifecycle.dispatch(PluginLifecycleEvent.HOST_STARTED))
            TemplatePluginRuntime.updateLifecycle(lifecycle.snapshot())
            synchronized(overlayLock) {
                if (lifecycle.snapshot() == PluginLifecycleState.RUNNING) {
                    authenticatedHost?.let {
                        if (!it.active) authenticatedHost = HostSession(it.uid)
                    }
                }
            }
        }
    }

    @Synchronized override fun stopPlugin() {
        log("stopPlugin")
        guard.command(
            operation = "stopPlugin",
            onShutdown = { emitIllegalState("stopPlugin") },
        ) {
            revokeOverlay(clearHost = false)
            logTransition(lifecycle.dispatch(PluginLifecycleEvent.HOST_STOPPED))
            TemplatePluginRuntime.updateLifecycle(lifecycle.snapshot())
        }
    }

    @Synchronized override fun shutdownPlugin() {
        log("shutdownPlugin")
        guard.command(
            operation = "shutdownPlugin",
            onShutdown = { emitIllegalState("shutdownPlugin") },
        ) {
            revokeOverlay(clearHost = true)
            logTransition(lifecycle.dispatch(PluginLifecycleEvent.HOST_SHUTDOWN))
            hostCallback = null
            control = null
            controlV2 = null
            TemplatePluginRuntime.detachHost()
            TemplatePluginRuntime.updateLifecycle(lifecycle.snapshot())
        }
    }

    override fun registerHostCallback(callback: IWearTakHostCallback?) {
        log("registerHostCallback")
        guard.command(
            operation = "registerHostCallback",
            onShutdown = { emitIllegalState("registerHostCallback") },
        ) {
            hostCallback = callback
            TemplatePluginRuntime.setHostCallback(callback)
            logTransition(lifecycle.dispatch(PluginLifecycleEvent.HOST_CALLBACK_REGISTERED))
        }
    }

    override fun unregisterHostCallback(callback: IWearTakHostCallback?) {
        log("unregisterHostCallback")
        guard.command(
            operation = "unregisterHostCallback",
            onShutdown = { emitIllegalState("unregisterHostCallback") },
        ) {
            if (hostCallback === callback) {
                hostCallback = null
                TemplatePluginRuntime.setHostCallback(null)
            }
        }
    }

    override fun getSettingsSchema(): SettingsSchemaParcel {
        log("getSettingsSchema")
        return SettingsSchemaParcel()
    }

    override fun getSettingsValues(): Bundle = Bundle()

    override fun onHostSettingsChanged(hostSettings: com.weartak.plugin.sdk.model.HostSettingsParcel?) {
        TemplatePluginRuntime.onHostSettingsChanged(hostSettings)
    }

    override fun applySettingsWithResult(
        values: Bundle?,
        applyMode: Int,
    ): com.weartak.plugin.sdk.model.SettingsApplyResultParcel {
        return SettingsApplyResultParcel(
            success = false,
            errors = listOf(SettingsValidationErrorParcel(
                code = "settings.unavailable",
                message = "Aircraft settings are not implemented",
            )),
        )
    }

    override fun applySettings(values: Bundle?) {
        Log.w(TAG, "Aircraft settings are not implemented")
    }

    override fun getMainUiSchema(): PluginMainUiSchemaParcel {
        log("getMainUiSchema")
        return PluginMainUiSchemaParcel(cards = listOf(
            statusCard(pluginDisplayName, "Tap map to select a point; aircraft controls unavailable"),
        ))
    }

    override fun getMainUiState(): Bundle = synchronized(overlayLock) {
        val host = authenticatedHost ?: return@synchronized Bundle()
        if (Binder.getCallingUid() != host.uid) {
            throw SecurityException("Overlay caller is not the authenticated host")
        }
        if (!host.active) return@synchronized Bundle()
        val context = checkNotNull(appContext) { "Plugin context unavailable" }
        val overlay = mapOverlay?.takeUnless { it.isClosed } ?: UasMapOverlay(
            context, host.uid, connectionIsLive = { host.active },
        ).also { mapOverlay = it }
        Bundle().apply { putBinder(UasMapOverlay.STATE_KEY, overlay) }
    }

    private fun authenticateHost(init: PluginInitParcel): Int {
        val context = checkNotNull(appContext) { "Plugin context unavailable" }
        val caller = Binder.getCallingUid()
        val actualUid = try {
            context.packageManager.getApplicationInfo(init.hostPackageName, 0).uid
        } catch (failure: PackageManager.NameNotFoundException) {
            throw SecurityException("Host package is unavailable", failure)
        }
        if (caller != actualUid || init.hostUid != actualUid ||
            context.packageManager.checkSignatures(context.packageName, init.hostPackageName) != PackageManager.SIGNATURE_MATCH
        ) throw SecurityException("Host initialization does not match the signature-authorized Binder caller")
        return actualUid
    }

    private fun revokeOverlay(clearHost: Boolean) {
        val old = synchronized(overlayLock) {
            authenticatedHost?.active = false
            if (clearHost) authenticatedHost = null
            mapOverlay.also { mapOverlay = null }
        }
        old?.dispose()
    }

    @Synchronized internal fun onServiceDestroyed() {
        destroyed = true
        revokeOverlay(clearHost = true)
        hostCallback = null
        control = null
        controlV2 = null
        TemplatePluginRuntime.detachHost()
    }

    override fun invokeMainUiAction(actionId: String?, args: Bundle?) {
        log("invokeMainUiAction id=$actionId")
        guard.command(
            operation = "invokeMainUiAction",
            onShutdown = { emitIllegalState("invokeMainUiAction") },
        ) {
            Log.w(TAG, "Rejected unavailable aircraft action")
        }
    }

    private fun statusCard(title: String, subtitle: String) = MainUiCardParcel(
        cardType = MainUiCardTypes.STATUS,
        cardId = "host.map.overlay.v1",
        title = title,
        subtitle = subtitle,
    )

    private fun logTransition(t: PluginLifecycleTransition) {
        when (t) {
            is PluginLifecycleTransition.Moved -> Log.d(TAG, "lifecycle ${t.previous} -> ${t.state}")
            is PluginLifecycleTransition.Rejected -> Log.w(TAG, "lifecycle rejected: ${t.reason}")
            is PluginLifecycleTransition.Unchanged -> Unit
        }
    }

    private fun log(msg: String) {
        Log.d(TAG, msg)
    }

    private fun emitIllegalState(operation: String) {
        PluginBinderErrorReporter.report(
            tag = TAG,
            operation = operation,
            error = PluginErrorParcel(
                code = PluginErrorCodes.ILLEGAL_STATE,
                message = "$operation ignored after shutdown",
                fatal = false,
            ),
            callback = hostCallback,
        )
    }

    companion object {
        private const val TAG = "WearTakTemplatePlugin"
        val DECLARED_PLUGIN_ID: String = BuildConfig.APPLICATION_ID
    }
}
