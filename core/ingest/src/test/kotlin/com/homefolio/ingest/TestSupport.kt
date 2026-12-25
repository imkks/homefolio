package com.homefolio.ingest

internal fun fixtureBytes(name: String): ByteArray =
    checkNotNull(object {}.javaClass.getResourceAsStream("/fixtures/$name")) {
        "Missing test fixture: $name"
    }.readBytes()

internal fun fixtureText(name: String): String = fixtureBytes(name).toString(Charsets.UTF_8)

/** Synthetic PAN used across fixtures; must never appear in any output. */
internal const val SYNTHETIC_PAN = "ABCDE1234F"
internal const val SYNTHETIC_PAN_MASKED = "XXXXX1234F"
