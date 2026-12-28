package cn.wutmate.domain

import org.junit.Test
import org.junit.Assert.*

class EndpointTest {
    @Test fun noNetworkUnlessAuthorized() {
        for(op in Operation.entries) assertEquals(Mode.LOCAL,Intelligence().route(op))
        val mixed=Intelligence(mode=Mode.MIXED,granted=setOf(Operation.CHAT,Operation.EXTRACT))
        assertEquals(Mode.REMOTE,mixed.route(Operation.CHAT))
        assertEquals(Mode.LOCAL,mixed.route(Operation.EXTRACT))
        assertEquals(Mode.LOCAL,mixed.route(Operation.CHAT,true))
        assertEquals(Mode.LOCAL,mixed.route(Operation.PLAN))
        assertThrows(IllegalArgumentException::class.java){mixed.copy(mode=Mode.REMOTE).route(Operation.BRIEF)}
    }

    @Test fun credentialBoundToServiceAndAddress() {
        val a=Api()
        assertNotEquals(a.keyId(),a.copy(url="https://other.example/v1").keyId())
        assertNotEquals(a.keyId(),a.copy(provider=COMPATIBLE).keyId())
        assertEquals(a.keyId(),a.copy(url=a.url+"/").keyId())
        for(bad in listOf("http://a.org","https://127.0.0.1/v1","https://u:s@test.org","https://a.org/?key=a",
            "https://a.org/#a","https://a.org/../x","file:///test","https://a.org:65537/")) {
            assertThrows(IllegalArgumentException::class.java) { a.copy(url=bad).endpoint() }
        }
    }

    @Test fun ollamaLimitedToNumericPrivateNetworks() {
        val lan=Api(provider=OLLAMA,url="http://192.168.2.9:11434")
        assertEquals("http://192.168.2.9:11434/v1",lan.endpoint())
        for(host in listOf("google.org","192.167.1.1","172.15.0.1","172.32.0.1","0177.0.0.1","192.168.2.1.example.org","10.0.0.256"))
            assertThrows(IllegalArgumentException::class.java) {lan.copy(url="http://$host:11434").endpoint()}
        assertTrue(Data().allowed(lan,500L,500L))
    }

    @Test fun noUnpricedOrExcessCalls() {
        val day=parseDay("2026-01-12")!!
        val a=Api(inPrice=1.0,outPrice=5.0,dayBudget=.01,monthBudget=.02)
        val d=Data().count(day-1){copy(cost=.014)}.count(day){copy(cost=.002)}
        assertEquals(.016,d.monthSpend(day),.000001)
        assertEquals(.006,a.cost(1000,1000),.000001)
        assertTrue(d.allowed(a,2000,300,day))
        assertFalse(d.allowed(a,1000,1000,day))
        assertFalse(d.allowed(a.copy(dayBudget=.002),1,1,day))
        assertFalse(d.allowed(Api(),1,1,day))
        assertFalse(d.allowed(a.copy(inPrice=Double.NaN),1,1,day))
        assertEquals(0.0,d.monthSpend(parseDay("2027-01-05")!!),0.0)
    }
}
