package com.trvl.app.nebula

import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.JsonToken
import java.io.StringWriter

/** One catalog segment: rows of table [table] replacing the id range of segment [k]. */
class Segment(val table: Int, val k: Long, val rows: List<Array<Any?>>)

/**
 * Streaming parser for segment objects (`{"t":…,"k":…,"r":[[…],…]}`), the bulk of a sync. Building an org.json tree
 * for them was most of a first sync on the Streamer; this reads values straight into rows. Values come out as
 * Long, Double, String, Boolean or null; a nested array or object is kept as its compact JSON text (as org.json's
 * toString() did).
 */
object SegmentParser {
    private val factory = JsonFactory()

    fun parse(plain: ByteArray): Segment = try {
        factory.createParser(plain).use { p -> read(p) }
    } catch (e: NebulaException) {
        throw e
    } catch (e: Exception) {
        throw NebulaException(NebulaError.CORRUPT, "catalog segment is not valid JSON", e)
    }

    private fun read(p: JsonParser): Segment {
        if (p.nextToken() != JsonToken.START_OBJECT) corrupt()
        var t: Long? = null
        var k: Long? = null
        var rows: List<Array<Any?>> = emptyList()
        while (p.nextToken() == JsonToken.FIELD_NAME) {
            val name = p.currentName()
            val tok = p.nextToken()
            when (name) {
                "t" -> t = number(p, tok)
                "k" -> k = number(p, tok)
                "r" -> rows = if (tok == JsonToken.VALUE_NULL) emptyList() else readRows(p, tok)
                else -> p.skipChildren()
            }
        }
        return Segment((t ?: corrupt()).toInt(), k ?: corrupt(), rows)
    }

    private fun readRows(p: JsonParser, tok: JsonToken): List<Array<Any?>> {
        if (tok != JsonToken.START_ARRAY) corrupt()
        val out = ArrayList<Array<Any?>>()
        val row = ArrayList<Any?>(24)
        while (p.nextToken() != JsonToken.END_ARRAY) {
            if (p.currentToken() != JsonToken.START_ARRAY) corrupt()
            row.clear()
            while (true) {
                val v = p.nextToken()
                if (v == JsonToken.END_ARRAY) break
                row += value(p, v ?: corrupt())
            }
            out += row.toTypedArray()
        }
        return out
    }

    private fun value(p: JsonParser, tok: JsonToken): Any? = when (tok) {
        JsonToken.VALUE_NULL -> null
        JsonToken.VALUE_TRUE -> true
        JsonToken.VALUE_FALSE -> false
        JsonToken.VALUE_STRING -> p.text
        JsonToken.VALUE_NUMBER_INT -> if (p.numberType == JsonParser.NumberType.BIG_INTEGER) p.doubleValue else p.longValue
        JsonToken.VALUE_NUMBER_FLOAT -> p.doubleValue
        JsonToken.START_ARRAY, JsonToken.START_OBJECT -> StringWriter().also { w ->
            factory.createGenerator(w).use { g -> g.copyCurrentStructure(p) }
        }.toString()
        else -> corrupt()
    }

    private fun number(p: JsonParser, tok: JsonToken): Long = when (tok) {
        JsonToken.VALUE_NUMBER_INT -> p.longValue
        JsonToken.VALUE_NUMBER_FLOAT -> p.doubleValue.toLong()
        JsonToken.VALUE_STRING -> p.text.toLongOrNull() ?: corrupt()
        else -> corrupt()
    }

    private fun corrupt(): Nothing = throw NebulaException(NebulaError.CORRUPT, "malformed catalog segment")
}
