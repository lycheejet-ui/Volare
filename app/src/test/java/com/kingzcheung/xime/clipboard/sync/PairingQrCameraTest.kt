package com.kingzcheung.xime.clipboard.sync

import org.junit.Assert.assertNull
import org.junit.Test

/** Volare 已移除相机与 ZXing 扫码依赖；仅保留 URI 字符串协议校验。 */
class PairingQrCameraTest {
    @Test fun nonStringCameraSourceReturnsNullWithoutCrash() {
        assertNull(PairingQrDecoder.scan(ByteArray(0)))
    }
}
