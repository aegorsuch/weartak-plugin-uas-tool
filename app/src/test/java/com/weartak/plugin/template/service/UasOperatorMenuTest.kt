package com.weartak.plugin.template.service

import android.os.Bundle
import com.weartak.plugin.sdk.lifecycle.PluginLifecycleEvent
import com.weartak.plugin.sdk.lifecycle.PluginLifecycleMachine
import com.weartak.plugin.sdk.validation.ContractValidationResult
import com.weartak.plugin.sdk.validation.MainUiSchemaContractValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UasOperatorMenuTest {
    @Test
    fun operatorActionsRemainUnavailableWithoutAircraftIntegration() {
        val lifecycle = PluginLifecycleMachine()
        lifecycle.dispatch(PluginLifecycleEvent.BIND_ATTACHED)
        val plugin = TemplatePluginBinder(lifecycle)
        plugin.initializePluginV2(null, null, null)
        plugin.startPlugin()

        assertEquals("com.weartak.plugin.uastool", plugin.pluginInfo.pluginId)
        assertEquals("UAS Tool", plugin.pluginInfo.displayName)
        assertEquals(3, plugin.apiVersion)
        assertTrue(plugin.capabilities.hostedMainUi)
        val cards = plugin.mainUiSchema.cards
        assertTrue(MainUiSchemaContractValidator.validate(plugin.mainUiSchema) is ContractValidationResult.Ok)
        assertEquals(1, cards.size)
        assertEquals("STATUS", cards.single().cardType)
        assertEquals("host.map.overlay.v1", cards.single().cardId)
        val unavailable = "Tap map to select a point; aircraft controls unavailable"
        assertEquals(unavailable, cards.single().subtitle)
        listOf("operator.go", "operator.pause", "operator.home", "map.preview.destination", "operator.follow")
            .forEach { plugin.invokeMainUiAction(it, Bundle()) }
        assertEquals(unavailable, plugin.mainUiSchema.cards.single().subtitle)
        assertTrue(plugin.mainUiState.isEmpty)
        assertFalse(plugin.applySettingsWithResult(Bundle(), 0).success)
    }
}
