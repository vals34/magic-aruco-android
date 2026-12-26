package com.vals34.magic.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch

/**
 * Retouche lot 2 : `SettingsStore.update` est appelé depuis le fil principal (réglages) et
 * depuis Dispatchers.IO (durée du rendu). Lecture + transformation + écriture + publication
 * doivent être exclusives, sinon un champ modifié par un fil est perdu par l'autre.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsStoreConcurrencyTest {
    private fun runConcurrent(store: SettingsStore) {
        val n = 300
        val start = CountDownLatch(1)
        val t1 = Thread {
            start.await()
            repeat(n) {
                store.update {
                    Thread.yield() // élargit la fenêtre de course sans le verrou
                    it.copy(lastRenderMs = (it.lastRenderMs ?: 0L) + 1)
                }
            }
        }
        val t2 = Thread {
            start.await()
            repeat(n) {
                store.update {
                    Thread.yield()
                    it.copy(smsAllowlist = it.smsAllowlist + "x")
                }
            }
        }
        t1.start(); t2.start()
        start.countDown()
        t1.join(); t2.join()
        assertEquals("aucune incrémentation perdue", n.toLong(), store.settings.value.lastRenderMs)
        assertEquals("aucun champ réglage perdu", n, store.settings.value.smsAllowlist.length)
    }

    @Test
    fun inMemoryStoreLosesNothingAcrossThreads() {
        runConcurrent(InMemorySettingsStore(AppSettings()))
    }

    @Test
    fun prefsStoreLosesNothingAcrossThreads() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences(PrefsSettingsStore.PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        runConcurrent(PrefsSettingsStore(ctx))
    }
}
