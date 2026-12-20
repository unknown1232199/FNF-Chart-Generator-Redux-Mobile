package com.unknown.fnfchartgenerator

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray

class LearningMemory(context: Context) : SQLiteOpenHelper(context, "chart_learning.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE lessons (id INTEGER PRIMARY KEY AUTOINCREMENT, source TEXT NOT NULL, lesson TEXT NOT NULL, created_at INTEGER NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    @Synchronized fun addLessons(source: String, lessons: List<String>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            lessons.map { it.trim() }.filter { it.isNotEmpty() }.distinct().forEach {
                db.execSQL("INSERT INTO lessons(source, lesson, created_at) VALUES(?, ?, ?)", arrayOf(source, it.take(500), System.currentTimeMillis()))
            }
            db.execSQL("DELETE FROM lessons WHERE id NOT IN (SELECT id FROM lessons ORDER BY id DESC LIMIT 200)")
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    @Synchronized fun recentLessons(limit: Int = 40): JSONArray {
        val result = JSONArray()
        readableDatabase.rawQuery("SELECT lesson FROM lessons ORDER BY id DESC LIMIT ?", arrayOf(limit.coerceIn(1, 100).toString())).use {
            while (it.moveToNext()) result.put(it.getString(0))
        }
        return result
    }

    @Synchronized fun count(): Int = readableDatabase.rawQuery("SELECT COUNT(*) FROM lessons", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
}
