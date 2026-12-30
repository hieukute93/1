package com.ez.zalopet.shared

import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject

data class Mascot(
    val id: String,
    val name: String,
    val nameEn: String,
    val accent: String,
    val sparkle: String
) {
    val accentColor: Int
        get() = try {
            Color.parseColor(accent)
        } catch (t: Throwable) {
            0xFF22C55E.toInt()
        }
}

object MascotCatalog {
    private fun fallback(): List<Mascot> = listOf(
        Mascot("code-cat", "Mèo Code dạo", "Hacker Code Cat", "#22c55e", "</>")
    )

    fun load(json: String?): List<Mascot> {
        if (json.isNullOrEmpty()) return fallback()
        return try {
            val arr = JSONArray(json)
            val list = ArrayList<Mascot>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.optString("id")
                if (id.isNotEmpty()) {
                    list.add(
                        Mascot(
                            id = id,
                            name = o.optString("name", id),
                            nameEn = o.optString("nameEn", id),
                            accent = o.optString("accent", "#22c55e"),
                            sparkle = o.optString("sparkle", "")
                        )
                    )
                }
            }
            if (list.isEmpty()) fallback() else list
        } catch (t: Throwable) {
            fallback()
        }
    }

    fun find(list: List<Mascot>, id: String?): Mascot =
        list.firstOrNull { it.id == id } ?: list.firstOrNull() ?: fallback().first()

    fun indexOf(list: List<Mascot>, id: String?): Int =
        list.indexOfFirst { it.id == id }.let { if (it < 0) 0 else it }

    fun next(list: List<Mascot>, id: String?): Mascot {
        if (list.isEmpty()) return fallback().first()
        val i = indexOf(list, id)
        return list[(i + 1) % list.size]
    }

    fun prev(list: List<Mascot>, id: String?): Mascot {
        if (list.isEmpty()) return fallback().first()
        val i = indexOf(list, id)
        return list[(i - 1 + list.size) % list.size]
    }

    fun toJson(list: List<Mascot>): String {
        val arr = JSONArray()
        for (m in list) {
            arr.put(
                JSONObject()
                    .put("id", m.id)
                    .put("name", m.name)
                    .put("nameEn", m.nameEn)
                    .put("accent", m.accent)
                    .put("sparkle", m.sparkle)
            )
        }
        return arr.toString()
    }
}
