package com.sebasgl1.streamiocast.platform

/**
 * Codifica para URL igual que android.net.Uri.encode: deja letras, números y "_-!.~'()*" (más
 * [allow]) y el resto va como %XX en UTF-8 (el espacio es %20, no "+").
 */
fun urlEncode(text: String, allow: String = ""): String {
    val out = StringBuilder(text.length + 16)
    for (b in text.toByteArray(Charsets.UTF_8)) {
        val c = (b.toInt() and 0xFF)
        val ch = c.toChar()
        if (c < 0x80 && (ch.isLetterOrDigit() || ch in "_-!.~'()*" || ch in allow)) {
            out.append(ch)
        } else {
            out.append('%').append(HEX[c shr 4]).append(HEX[c and 0x0F])
        }
    }
    return out.toString()
}

private val HEX = "0123456789ABCDEF".toCharArray()
