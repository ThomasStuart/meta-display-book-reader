package com.lensdefine.reader.dictionary

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

data class DictionaryEntry(
    val word: String,
    val definition: String,
)

/**
 * Fast, fully offline English dictionary backed by a bundled SQLite database in assets/dictionary.db
 * (>100k words) with lightweight lemmatization for inflected book words.
 */
class OfflineDictionaryRepository(
    private val appContext: Context,
) {
    @Volatile
    private var database: SQLiteDatabase? = null
    private val initLock = Any()

    suspend fun lookup(rawToken: String): DictionaryEntry? = withContext(Dispatchers.IO) {
        val cleaned = normalizeToken(rawToken)
        if (cleaned.isBlank()) return@withContext null

        val db = getOrOpenDatabase() ?: return@withContext null

        for (candidate in generateCandidates(cleaned)) {
            queryExact(db, candidate)?.let { def ->
                return@withContext DictionaryEntry(word = candidate, definition = def)
            }
        }
        null
    }

    private fun queryExact(db: SQLiteDatabase, word: String): String? {
        db.rawQuery(
            "SELECT definition FROM entries WHERE word = ? LIMIT 1",
            arrayOf(word),
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                return cursor.getString(0)
            }
        }
        return null
    }

    private fun normalizeToken(raw: String): String {
        return raw.trim()
            .trim { !it.isLetter() }
            .lowercase()
    }

    private fun generateCandidates(word: String): List<String> {
        val candidates = LinkedHashSet<String>()
        candidates.add(word)

        if (word.endsWith("'s") && word.length > 3) {
            candidates.add(word.dropLast(2))
        }
        if (word.endsWith("ies") && word.length > 4) {
            candidates.add(word.dropLast(3) + "y")
        }
        if (word.endsWith("es") && word.length > 3) {
            candidates.add(word.dropLast(2))
        }
        if (word.endsWith("s") && !word.endsWith("ss") && word.length > 3) {
            candidates.add(word.dropLast(1))
        }
        if (word.endsWith("ied") && word.length > 4) {
            candidates.add(word.dropLast(3) + "y")
        }
        if (word.endsWith("ed") && word.length > 4) {
            val stem = word.dropLast(2)
            candidates.add(stem)
            candidates.add(stem + "e")
            if (stem.length >= 2 && stem.last() == stem[stem.length - 2]) {
                candidates.add(stem.dropLast(1))
            }
        }
        if (word.endsWith("ing") && word.length > 5) {
            val stem = word.dropLast(3)
            candidates.add(stem)
            candidates.add(stem + "e")
            if (stem.length >= 2 && stem.last() == stem[stem.length - 2]) {
                candidates.add(stem.dropLast(1))
            }
        }
        if (word.endsWith("ly") && word.length > 4) {
            candidates.add(word.dropLast(2))
        }
        if (word.endsWith("er") && word.length > 4) {
            candidates.add(word.dropLast(2))
            candidates.add(word.dropLast(1))
        }
        if (word.endsWith("est") && word.length > 5) {
            candidates.add(word.dropLast(3))
            candidates.add(word.dropLast(2))
        }
        return candidates.toList()
    }

    private fun getOrOpenDatabase(): SQLiteDatabase? {
        database?.let { if (it.isOpen) return it }
        synchronized(initLock) {
            database?.let { if (it.isOpen) return it }
            val dbFile = File(appContext.filesDir, DB_ASSET_NAME)
            if (!dbFile.exists() || dbFile.length() == 0L) {
                appContext.assets.open(DB_ASSET_NAME).use { input ->
                    FileOutputStream(dbFile).use { output ->
                        input.copyTo(output)
                    }
                }
            }
            val opened = SQLiteDatabase.openDatabase(
                dbFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY,
            )
            database = opened
            return opened
        }
    }

    companion object {
        private const val DB_ASSET_NAME = "dictionary.db"
    }
}
