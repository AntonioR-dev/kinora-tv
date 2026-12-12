package it.homecinema.tv.data.smb

import com.hierynomus.security.Mac
import com.hierynomus.security.bc.BCSecurityProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class AesCmacTest {
    private fun hex(text: String) =
        text.filterNot { it.isWhitespace() }.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    // Test vectors from RFC 4493, section 4.
    private val key = hex("2b7e151628aed2a6abf7158809cf4f3c")
    private val message = hex(
        """
        6bc1bee22e409f96e93d7e117393172a ae2d8a571e03ac9c9eb76fac45af8e51
        30c81c46a35ce411e5fbc1191a0a52ef f69f2445df4f9b17ad2b417be66c3710
        """,
    )

    private fun mac(data: ByteArray, with: Mac = AesCmac(), secret: ByteArray = key): ByteArray {
        with.init(secret)
        with.update(data)
        return with.doFinal()
    }

    @Test
    fun `matches the RFC 4493 vectors`() {
        val expected = mapOf(
            0 to "bb1d6929e95937287fa37d129b756746",
            16 to "070a16b46b4d4144f79bdd9dd04a287c",
            40 to "dfa66747de9ae63030ca32611497c827",
            64 to "51f0bebf7e3b9d92fc49741779363cfe",
        )
        expected.forEach { (length, tag) ->
            assertArrayEquals("length $length", hex(tag), mac(message.copyOf(length)))
        }
    }

    @Test
    fun `matches BouncyCastle for any length and chunking`() {
        val random = Random(42)
        val lengths = (0..200).toList() + List(1800) { random.nextInt(0, 5000) } +
            listOf(65_535, 65_536, 65_537, 65_552, 131_072, 1_048_576 + 7)
        for (length in lengths) {
            val secret = random.nextBytes(16)
            val data = random.nextBytes(length + 32)
            val start = random.nextInt(0, 32)
            val reference = BCSecurityProvider().getMac("AESCMAC")
            reference.init(secret)
            reference.update(data, start, length)

            val ours = AesCmac()
            ours.init(secret)
            var position = start
            while (position < start + length) {
                val remaining = start + length - position
                if (random.nextInt(10) == 0) {
                    ours.update(data[position])
                    position++
                } else {
                    val bound = if (random.nextBoolean()) 40 else 100_000
                    val step = random.nextInt(0, minOf(remaining, bound) + 1)
                    ours.update(data, position, step)
                    position += step
                }
            }
            assertArrayEquals("length $length", reference.doFinal(), ours.doFinal())
        }
    }

    @Test
    fun `can be reused after doFinal`() {
        val cmac = AesCmac()
        cmac.init(key)
        cmac.update(message)
        val first = cmac.doFinal()
        cmac.update(message)
        assertArrayEquals(first, cmac.doFinal())
    }

    @Test
    fun `provider replaces only AES CMAC`() {
        val provider = PlatformSigningProvider()
        assertTrue(provider.getMac("AesCmac") is AesCmac)
        assertEquals(false, provider.getMac("HMACSHA256") is AesCmac)
    }
}
