package org.byosreal.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import byosreal.LoginHistory
import byosreal.PreviousLogin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class AndroidLoginHistory(private val context: Context) : LoginHistory {
    private suspend fun <T> database(block: (SQLiteDatabase) -> T): T = withContext(Dispatchers.IO) {
        context.openOrCreateDatabase("logins.db", Context.MODE_PRIVATE, null).use { db ->
            db.execSQL("CREATE TABLE IF NOT EXISTS logins (address TEXT PRIMARY KEY, username TEXT NOT NULL)")
            block(db)
        }
    }

    override suspend fun remember(login: PreviousLogin) = database { db ->
        db.execSQL("INSERT OR REPLACE INTO logins(address, username) VALUES (?, ?)", arrayOf(login.address, login.username))
    }

    override suspend fun page(offset: Int, limit: Int) = database { db ->
        db.rawQuery(
            "SELECT address, username FROM logins ORDER BY rowid DESC LIMIT ? OFFSET ?",
            arrayOf(limit.toString(), offset.toString()),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(PreviousLogin(cursor.getString(0), cursor.getString(1)))
            }
        }
    }
}
