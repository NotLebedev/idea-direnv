package com.notlebedev.direnv.core

import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.JsonToken
import java.io.IOException

internal object Json {
    private val factory = JsonFactory()

    fun parse(text: String): Any? {
        factory.createParser(text).use { parser ->
            parser.nextToken() ?: throw IOException("empty JSON")
            val value = readValue(parser)
            if (parser.nextToken() != null) throw IOException("trailing JSON content")
            return value
        }
    }

    private fun readValue(parser: JsonParser): Any? = when (parser.currentToken) {
        JsonToken.START_OBJECT -> LinkedHashMap<String, Any?>().also { map ->
            while (true) {
                val token = parser.nextToken()
                if (token == JsonToken.END_OBJECT) break
                if (token != JsonToken.FIELD_NAME) throw IOException("expected field name")
                val name = parser.currentName
                parser.nextToken()
                map[name] = readValue(parser)
            }
        }

        JsonToken.START_ARRAY -> ArrayList<Any?>().also { list ->
            while (true) {
                val token = parser.nextToken()
                if (token == JsonToken.END_ARRAY) break
                list.add(readValue(parser))
            }
        }

        JsonToken.VALUE_STRING -> parser.text
        JsonToken.VALUE_NUMBER_INT -> parser.longValue
        JsonToken.VALUE_NUMBER_FLOAT -> parser.doubleValue
        JsonToken.VALUE_TRUE -> true
        JsonToken.VALUE_FALSE -> false
        JsonToken.VALUE_NULL -> null
        else -> throw IOException("unexpected JSON token ${parser.currentToken}")
    }
}
