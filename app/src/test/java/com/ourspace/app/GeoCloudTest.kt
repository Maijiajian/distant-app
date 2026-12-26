package com.ourspace.app

import com.ourspace.app.core.Coord
import com.ourspace.app.sync.GitHubCloud
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoCloudTest {

    @Test
    fun gcj02OffsetAndRoundTrip() {
        // 北京：WGS-84 → GCJ-02 应有几百米偏移，再转回来要能还原
        val (glat, glon) = Coord.wgs84ToGcj02(39.9087, 116.3975)
        assertTrue("lat offset=${glat - 39.9087}", glat - 39.9087 in 0.0005..0.004)
        assertTrue("lon offset=${glon - 116.3975}", glon - 116.3975 in 0.003..0.009)
        val (wlat, wlon) = Coord.gcj02ToWgs84(glat, glon)
        assertEquals(39.9087, wlat, 1e-5)
        assertEquals(116.3975, wlon, 1e-5)
        // 国外坐标不偏移（高德海外用原始坐标）
        val (ulat, ulon) = Coord.wgs84ToGcj02(35.6762, 139.6503)
        assertEquals(35.6762, ulat, 1e-9)
        assertEquals(139.6503, ulon, 1e-9)
    }

    @Test
    fun versionComparison() {
        assertEquals(1, GitHubCloud.compareVersions("v1.3.0", "1.2.0"))
        assertEquals(0, GitHubCloud.compareVersions("1.2.0", "v1.2.0"))
        assertEquals(-1, GitHubCloud.compareVersions("1.2.0", "1.10.0"))
        assertEquals(1, GitHubCloud.compareVersions("2.0", "1.9.9"))
    }
}
