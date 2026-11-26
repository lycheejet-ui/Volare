package com.kingzcheung.xime.clipboard.sync

/** Decode pairing protocol strings. Camera QR scanning is disabled in Volare. */
object PairingQrDecoder {
    sealed interface Result {
        data class PairingCode(val text: String) : Result
        data object OtherCode : Result
        data object InvalidPairingCode : Result
    }

    fun decode(source: Any?): String? = (scan(source) as? Result.PairingCode)?.text

    fun scan(source: Any?): Result? {
        val text = source as? String ?: return null
        if (!text.startsWith("cyime://pair") && !text.startsWith("volare://pair")) return Result.OtherCode
        return if (runCatching { WindowsPairingProtocol.offer(text) }.isSuccess) Result.PairingCode(text)
        else Result.InvalidPairingCode
    }
}
