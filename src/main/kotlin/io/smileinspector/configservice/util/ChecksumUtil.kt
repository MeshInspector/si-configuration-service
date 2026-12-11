package io.smileinspector.configservice.util

import java.security.MessageDigest
import java.util.HexFormat

private val HEX = HexFormat.of()

fun ByteArray.sha256Hex(): String = HEX.formatHex(MessageDigest.getInstance("SHA-256").digest(this))

fun ByteArray.toHexString(): String = HEX.formatHex(this)
