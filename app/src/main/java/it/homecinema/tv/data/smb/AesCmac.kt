package it.homecinema.tv.data.smb

import com.hierynomus.security.Mac
import com.hierynomus.security.SecurityProvider
import com.hierynomus.security.bc.BCSecurityProvider
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-CMAC (RFC 4493) on top of the platform's AES.
 *
 * It is used to verify SMB 3 signatures without reducing security: the pure-Java
 * implementation used by smbj occupied an entire core of the stick and limited reading.
 * CMAC is a CBC-MAC in which the last block is combined with a subkey.
 */
class AesCmac : Mac {
    private val cbc = Cipher.getInstance("AES/CBC/NoPadding")
    private var key: SecretKeySpec? = null
    private var subkeyFull = ByteArray(BLOCK)
    private var subkeyPadded = ByteArray(BLOCK)

    // The last block (1 to 16 bytes) stays here until doFinal.
    private val pending = ByteArray(BLOCK)
    private var pendingLength = 0
    private var scratch = ByteArray(0)

    override fun init(key: ByteArray) {
        val spec = SecretKeySpec(key, "AES")
        this.key = spec
        val ecb = Cipher.getInstance("AES/ECB/NoPadding")
        ecb.init(Cipher.ENCRYPT_MODE, spec)
        subkeyFull = double(ecb.doFinal(ByteArray(BLOCK)))
        subkeyPadded = double(subkeyFull)
        reset()
    }

    override fun reset() {
        cbc.init(Cipher.ENCRYPT_MODE, checkNotNull(key), IvParameterSpec(ByteArray(BLOCK)))
        pendingLength = 0
    }

    override fun update(b: Byte) = update(byteArrayOf(b), 0, 1)

    override fun update(array: ByteArray) = update(array, 0, array.size)

    override fun update(array: ByteArray, offset: Int, length: Int) {
        if (pendingLength + length <= BLOCK) {
            array.copyInto(pending, pendingLength, offset, offset + length)
            pendingLength += length
            return
        }
        var position = offset
        var left = length
        if (pendingLength > 0) {
            val take = BLOCK - pendingLength
            array.copyInto(pending, pendingLength, position, position + take)
            position += take
            left -= take
            chain(pending, 0, BLOCK)
            pendingLength = 0
        }
        // All whole blocks except the last one.
        var bulk = (left - 1) / BLOCK * BLOCK
        while (bulk > 0) {
            val step = minOf(bulk, SCRATCH)
            chain(array, position, step)
            position += step
            left -= step
            bulk -= step
        }
        array.copyInto(pending, 0, position, position + left)
        pendingLength = left
    }

    override fun doFinal(): ByteArray {
        val last = ByteArray(BLOCK)
        pending.copyInto(last, 0, 0, pendingLength)
        val subkey = if (pendingLength == BLOCK) {
            subkeyFull
        } else {
            last[pendingLength] = 0x80.toByte()
            subkeyPadded
        }
        for (i in 0 until BLOCK) last[i] = (last[i].toInt() xor subkey[i].toInt()).toByte()
        val output = cbc.doFinal(last)
        reset()
        return output.copyOfRange(output.size - BLOCK, output.size)
    }

    /** Advances the CBC chain: only the internal state is needed, not the output. */
    private fun chain(data: ByteArray, offset: Int, length: Int) {
        val needed = length + BLOCK
        if (scratch.size < needed) scratch = ByteArray(needed)
        cbc.update(data, offset, length, scratch, 0)
    }

    /** Multiplication by x in GF(2^128), used to derive the subkeys. */
    private fun double(input: ByteArray): ByteArray {
        val output = ByteArray(BLOCK)
        var carry = 0
        for (i in BLOCK - 1 downTo 0) {
            val value = input[i].toInt() and 0xff
            output[i] = ((value shl 1) or carry).toByte()
            carry = value ushr 7
        }
        if (carry != 0) output[BLOCK - 1] = (output[BLOCK - 1].toInt() xor 0x87).toByte()
        return output
    }

    private companion object {
        const val BLOCK = 16
        const val SCRATCH = 64 * 1024
    }
}

/** Like smbj's default provider, but with accelerated AES-CMAC. */
class PlatformSigningProvider(
    private val delegate: SecurityProvider = BCSecurityProvider(),
) : SecurityProvider by delegate {
    override fun getMac(name: String): Mac =
        if (name.equals("AESCMAC", ignoreCase = true)) AesCmac() else delegate.getMac(name)
}
