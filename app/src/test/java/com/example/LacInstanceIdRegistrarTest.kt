package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.firebase.LacInstanceIdRegistrar
import com.example.notifications.MitrFirebaseMessagingService
import com.google.firebase.components.Qualified
import com.google.firebase.iid.FirebaseInstanceId
import com.google.firebase.iid.internal.FirebaseInstanceIdInternal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LacInstanceIdRegistrarTest {

    @Test
    fun registrar_providesLazyInstanceIdAndInternalWithoutEagerStartupOrDuplicates() {
        val components = LacInstanceIdRegistrar().components
        val fiidKey = Qualified.unqualified(FirebaseInstanceId::class.java)
        val internalKey = Qualified.unqualified(FirebaseInstanceIdInternal::class.java)

        val fiidComponents = components.filter { it.providedInterfaces.contains(fiidKey) }
        val internalComponents = components.filter { it.providedInterfaces.contains(internalKey) }

        assertEquals("Exactly one component must provide FirebaseInstanceId", 1, fiidComponents.size)
        assertEquals("Exactly one component must provide FirebaseInstanceIdInternal", 1, internalComponents.size)

        // Ensure no two value components provide the same interface (matches Firebase ComponentRuntime validation)
        val valueInterfaces = components.filter { it.isValue }.flatMap { it.providedInterfaces }
        assertEquals(
            "Duplicate component bindings detected: $valueInterfaces",
            valueInterfaces.toSet().size,
            valueInterfaces.size
        )

        val fiidComponent = fiidComponents.single()
        val internalComponent = internalComponents.single()
        assertNotNull("Expected lazy FirebaseInstanceId component", fiidComponent)
        assertNotNull("Expected FirebaseInstanceIdInternal component for FunctionsRegistrar", internalComponent)
        assertFalse("FirebaseInstanceId must not be alwaysEager", fiidComponent.isAlwaysEager)
        assertFalse("FirebaseInstanceIdInternal must not be alwaysEager", internalComponent.isAlwaysEager)
        assertFalse("FirebaseInstanceId must not be eagerInDefaultApp", fiidComponent.isEagerInDefaultApp)
        assertFalse("FirebaseInstanceIdInternal must not be eagerInDefaultApp", internalComponent.isEagerInDefaultApp)
    }

    @Test
    fun cachedFcmToken_roundTripsAndClearsCleanly() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        MitrFirebaseMessagingService.cacheFcmToken(app, null)
        assertNull(MitrFirebaseMessagingService.getCachedFcmToken(app))

        MitrFirebaseMessagingService.cacheFcmToken(app, "test-token-123")
        assertEquals("test-token-123", MitrFirebaseMessagingService.getCachedFcmToken(app))

        MitrFirebaseMessagingService.cacheFcmToken(app, null)
        assertNull(MitrFirebaseMessagingService.getCachedFcmToken(app))
    }
}
