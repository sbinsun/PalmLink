package com.palmlink.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** Synthetic Android ConnectivityManager network table, not an actual Tailscale tunnel. */
@Suppress("DEPRECATION")
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class VpnPathSelectionTest {
    private val context:Context get()=RuntimeEnvironment.getApplication()
    private val manager get()=context.getSystemService(ConnectivityManager::class.java)
    private fun add(id:Int, ip:String, vpn:Boolean):Network {
        val network=ShadowNetwork.newInstance(id)
        val info=ShadowNetworkInfo.newInstance(NetworkInfo.DetailedState.CONNECTED,if(vpn)ConnectivityManager.TYPE_VPN else ConnectivityManager.TYPE_MOBILE,0,true,true)
        val shadow=shadowOf(manager)
        shadow.addNetwork(network,info)
        val capabilities=ShadowNetworkCapabilities.newInstance()
        shadowOf(capabilities).addTransportType(if(vpn)NetworkCapabilities.TRANSPORT_VPN else NetworkCapabilities.TRANSPORT_CELLULAR)
        shadow.setNetworkCapabilities(network,capabilities)
        val link=LinkProperties()
        val address=ReflectionHelpers.callConstructor(LinkAddress::class.java,ClassParameter.from(String::class.java,"$ip/32"))
        ReflectionHelpers.callInstanceMethod<Boolean>(link,"addLinkAddress",ClassParameter.from(LinkAddress::class.java,address))
        shadow.setLinkProperties(network,link)
        return network
    }
    @Test fun onlyActiveVpnAddressIsEligible() {
        add(101,"100.64.0.2",false)
        assertNull(TailnetPath.resolve(context,"100.64.0.2"))
        val vpn=add(102,"100.64.0.3",true)
        val path=TailnetPath.resolve(context)!!
        assertEquals("100.64.0.3",path.localIp)
        assertTrue(path.stillPresent(context))
        assertNull(TailnetPath.resolve(context,"100.64.0.2"))
        shadowOf(manager).removeNetwork(vpn)
        assertFalse(path.stillPresent(context))
    }
    @Test fun noVpnFailsBeforeStartingController() {
        val controller=Controller(context)
        assertFalse(controller.connect("100.64.0.9","0123456789abcdef0123456789abcdef"))
        assertFalse(controller.active.value)
        assertFalse(controller.connected.value)
        assertFalse(controller.allowed.value)
        assertTrue(controller.status.value.contains("Tailscale"))
    }
    @Test fun ambiguityRequiresExplicitLocalVpnAddress() {
        add(110,"100.64.0.4",true);add(111,"100.64.0.5",true)
        assertNull(TailnetPath.resolve(context))
        assertEquals("100.64.0.5",TailnetPath.resolve(context,"100.64.0.5")?.localIp)
    }
}
