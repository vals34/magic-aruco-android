package com.vals34.magic.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeliveryTrackerTest {
    @Test
    fun happyPath() {
        val t = DeliveryTracker()
        assertNull(t.onStatus("p", ReceiverStatus.Ready))
        assertEquals(Delivery.Sending("p"), t.onSend("p"))
        assertEquals(Delivery.Acked("p"), t.onAck("p", true))
        assertEquals(Delivery.Rendering("p", 0.1f), t.onStatus("p", ReceiverStatus.Rendering(0.1f)))
        assertEquals(Delivery.Rendering("p", 0.8f), t.onStatus("p", ReceiverStatus.Rendering(0.8f)))
        assertEquals(Delivery.Rendering("p", 0.8f), t.onStatus("p", ReceiverStatus.Rendering(0.5f))) // jamais en arrière
        assertEquals(Delivery.Ready("p"), t.onStatus("p", ReceiverStatus.Ready))
        assertEquals(Delivery.Ready("p"), t.onStatus("p", ReceiverStatus.Rendering(1f)))
        assertEquals(Delivery.Playing("p"), t.onStatus(null, ReceiverStatus.Playing))
    }

    @Test
    fun statusBeforeAckCountsAsAck() {
        val t = DeliveryTracker()
        t.onSend("p")
        assertEquals(Delivery.Rendering("p", 0.3f), t.onStatus("p", ReceiverStatus.Rendering(0.3f)))
        assertEquals(Delivery.Rendering("p", 0.3f), t.onAck("p", true)) // ack tardif : pas de retour en arrière
    }

    @Test
    fun otherPredictionIgnoredAndErrorsTerminal() {
        val t = DeliveryTracker()
        t.onSend("p")
        assertEquals(Delivery.Sending("p"), t.onStatus("old", ReceiverStatus.Ready))
        assertEquals(Delivery.Sending("p"), t.onAck("old", true))
        assertEquals(Delivery.Failed("p", "disque plein"), t.onStatus("p", ReceiverStatus.Error("disque plein")))
        assertEquals(Delivery.Failed("p", "disque plein"), t.onStatus("p", ReceiverStatus.Ready))
    }

    @Test
    fun nackAndGiveUp() {
        val t = DeliveryTracker()
        t.onSend("a")
        assertEquals(Delivery.Failed("a", "code carte invalide"), t.onAck("a", false, "code carte invalide"))
        t.onSend("b")
        assertEquals(Delivery.Failed("b", "délai"), t.onGiveUp("b", "délai"))
        t.onSend("c")
        t.onAck("c", true)
        assertEquals(Delivery.Acked("c"), t.onGiveUp("c", "délai")) // déjà reçu : pas d'échec
    }

    @Test
    fun networkPicksWifiOverMobile() {
        assertEquals(0, NetworkAddresses.rank("wlan0"))
        assertEquals(0, NetworkAddresses.rank("swlan0"))
        assertEquals(0, NetworkAddresses.rank("ap0"))
        assertEquals(1, NetworkAddresses.rank("p2p-wlan0-0"))
        assertEquals(9, NetworkAddresses.rank("rmnet_data0"))
        val wifi = NetworkAddresses.Candidate("wlan0", java.net.InetAddress.getByName("192.168.1.20") as java.net.Inet4Address, null)
        val mobile = NetworkAddresses.Candidate("rmnet0", java.net.InetAddress.getByName("10.20.30.40") as java.net.Inet4Address, null)
        assertEquals(wifi.address, NetworkAddresses.pickBest(listOf(mobile, wifi)))
    }
}
