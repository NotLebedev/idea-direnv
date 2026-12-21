package com.notlebedev.direnv.core

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import java.io.IOException

internal object Json {
    private val mapper = ObjectMapper()
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)

    fun parse(text: String): JsonNode {
        if (text.isBlank()) throw IOException("empty JSON")
        return mapper.readTree(text) ?: throw IOException("empty JSON")
    }
}
