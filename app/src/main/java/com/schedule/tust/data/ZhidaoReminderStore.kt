package com.schedule.tust.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class ZhidaoReminder(val id: String, val title: String, val timeMillis: Long)

class ZhidaoReminderStore(context: Context) {
    private val prefs = context.getSharedPreferences("zhidao_reminders", Context.MODE_PRIVATE)

    fun all(): List<ZhidaoReminder> = runCatching {
        val arr = JSONArray(prefs.getString("items", "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            ZhidaoReminder(o.getString("id"), o.getString("title"), o.getLong("time"))
        }.sortedBy { it.timeMillis }
    }.getOrDefault(emptyList())

    fun add(title: String, timeMillis: Long): ZhidaoReminder {
        val item = ZhidaoReminder(System.currentTimeMillis().toString(), title.trim(), timeMillis)
        save(all() + item)
        return item
    }

    fun remove(id: String) = save(all().filterNot { it.id == id })

    private fun save(items: List<ZhidaoReminder>) {
        val arr = JSONArray()
        items.forEach { arr.put(JSONObject().put("id", it.id).put("title", it.title).put("time", it.timeMillis)) }
        prefs.edit().putString("items", arr.toString()).apply()
    }
}
