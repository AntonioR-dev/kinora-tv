package it.homecinema.tv.data.smb

import java.io.ByteArrayOutputStream

/** Writes DNS responses for the tests, without compression unless given as raw bytes. */
class DnsBytes(private val id: Int, private val flags: Int = 0x8400) {
    private val body = ByteArrayOutputStream()
    private var questions = 0
    private var answers = 0
    private var additionals = 0
    private var inAdditional = false

    private fun ByteArrayOutputStream.word(value: Int) {
        write(value shr 8)
        write(value)
    }

    private fun encode(name: List<String>): ByteArray {
        val out = ByteArrayOutputStream()
        name.forEach {
            val bytes = it.toByteArray(Charsets.UTF_8)
            out.write(bytes.size)
            out.write(bytes)
        }
        out.write(0)
        return out.toByteArray()
    }

    fun question(name: List<String>, type: Int) = apply {
        body.write(encode(name))
        body.word(type)
        body.word(1)
        questions++
    }

    /** The records that follow go in the additional section. */
    fun additional() = apply { inAdditional = true }

    fun raw(name: ByteArray, type: Int, data: ByteArray, recordClass: Int = 1, ttl: Int = 10) = apply {
        body.write(name)
        body.word(type)
        body.word(recordClass)
        body.word(0)
        body.word(ttl)
        body.word(data.size)
        body.write(data)
        if (inAdditional) additionals++ else answers++
    }

    fun record(name: List<String>, type: Int, data: ByteArray, recordClass: Int = 1, ttl: Int = 10) =
        raw(encode(name), type, data, recordClass, ttl)

    fun pointer(name: List<String>, target: List<String>) = record(name, MdnsMessage.TYPE_PTR, encode(target))

    fun service(name: List<String>, port: Int, target: List<String>) = record(
        name,
        MdnsMessage.TYPE_SRV,
        byteArrayOf(0, 0, 0, 0, (port shr 8).toByte(), port.toByte()) + encode(target),
    )

    fun address(name: List<String>, address: String, recordClass: Int = 1, ttl: Int = 10) = record(
        name,
        MdnsMessage.TYPE_A,
        address.split('.').map { it.toInt().toByte() }.toByteArray(),
        recordClass,
        ttl,
    )

    fun bytes(): ByteArray {
        val out = ByteArrayOutputStream()
        listOf(id, flags, questions, answers, 0, additionals).forEach { out.word(it) }
        out.write(body.toByteArray())
        return out.toByteArray()
    }
}
