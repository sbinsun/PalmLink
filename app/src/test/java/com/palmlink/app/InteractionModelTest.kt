package com.palmlink.app
import org.junit.Assert.*
import org.junit.Test
class InteractionModelTest {
 @Test fun firstFrameSavesOnlyOptedInDevicesAndKeepsNames() {
  val ip="100.64.0.1"
  val empty=DeviceBook()
  assertEquals(empty,empty.successfulConnection(ip,1L,false))
  val first=empty.successfulConnection(ip,2L,true)
  assertEquals(ip,first.devices.single().address)
  val second=first.rename(ip,"三星").successfulConnection(ip,3L,true)
  assertEquals("三星",second.devices.single().alias)
  assertEquals(listOf(3L,2L),second.history.map{it.time})
 }

 @Test fun pairingPastesAndGroups() {
  val raw="0123 4567-89AB CDEF 0123 4567 89ab cdef"
  assertEquals("0123456789abcdef0123456789abcdef",normalizePairCode(raw))
  assertEquals("0123 4567 89AB CDEF 0123 4567 89AB CDEF",formatPairCode(normalizePairCode(raw)))
  assertFalse(validCode(normalizePairCode("0123zzz")))
 }
 @Test fun fitRejectsBlackBarsPortraitAndLandscape() {
  assertNull(fitPoint(180f,5f,360,800,720,1280,720,1280))
  val mid=fitPoint(180f,400f,360,800,720,1280,720,1280)!!
  assertEquals(.5f,mid.first,.001f);assertEquals(.5f,mid.second,.001f)
  assertNull(fitPoint(5f,180f,800,360,720,1280,720,1280))
  val b=fitPoint(400f,180f,800,360,720,1280,720,1280)!!
  assertEquals(.5f,b.first,.001f);assertEquals(.5f,b.second,.001f)
  assertNull(fitPoint(400f,180f,800,360,1280,720,720,1280))
  assertNull(fitPoint(Float.NaN,180f,800,360,720,1280,720,1280))
 }
 @Test fun onlySelectedDeviceHasHistory() {
  var book=DeviceBook()
  book=book.connected("100.64.0.1",1L)
  assertTrue(book.history.isEmpty())
  book=book.add("一号","100.64.0.1","").add("二号","100.64.0.2","")
  book=book.pin("100.64.0.2").connected("100.64.0.2",12L)
  assertEquals("100.64.0.2",book.devices.first().address)
  assertEquals(12L,book.devices.first().lastConnected)
  assertEquals(1,book.history.size)
  book=book.rename("100.64.0.2","常用").remove("100.64.0.2")
  assertEquals(1,book.devices.size);assertTrue(book.history.isEmpty())
  assertTrue(book.clearHistory().history.isEmpty())
 }
}
