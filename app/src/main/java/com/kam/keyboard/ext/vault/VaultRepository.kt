package com.kam.keyboard.ext.vault

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.core.content.ContextCompat
import java.util.UUID

data class VaultItem(
    val id: String,
    val title: String,
    val category: String, // "email" | "link" | "note"
    val content: String,
    val updatedAt: Long
)

/**
 * Isolated SQLite database (`kam_ext.db`) for Permanent Vault items.
 * Completely separated from HeliBoard's `heliboard.db` and immune to 80-item FIFO eviction.
 */
class VaultDatabase private constructor(context: Context) :
    SQLiteOpenHelper(ContextCompat.createDeviceProtectedStorageContext(context) ?: context, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_VAULT (
                id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                category TEXT NOT NULL,
                content TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
    }

    companion object {
        private const val DB_NAME = "kam_ext.db"
        private const val DB_VERSION = 1
        const val TABLE_VAULT = "vault_items"

        @Volatile
        private var instance: VaultDatabase? = null

        fun getInstance(context: Context): VaultDatabase {
            return instance ?: synchronized(this) {
                instance ?: VaultDatabase(context.applicationContext).also { instance = it }
            }
        }
    }
}

object VaultRepository {
    private val EMAIL_REGEX = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")
    private val LINK_REGEX = Regex("^https?://\\S+$", RegexOption.IGNORE_CASE)

    var onVaultChangedListener: (() -> Unit)? = null

    fun detectCategory(text: String): String {
        val trimmed = text.trim()
        return when {
            EMAIL_REGEX.matches(trimmed) -> "email"
            LINK_REGEX.matches(trimmed) -> "link"
            else -> "note"
        }
    }

    fun getAll(context: Context, categoryFilter: String? = null): List<VaultItem> {
        val db = VaultDatabase.getInstance(context).readableDatabase
        val selection = if (!categoryFilter.isNullOrBlank() && categoryFilter != "all") "category = ?" else null
        val args = if (selection != null) arrayOf(categoryFilter) else null
        val result = mutableListOf<VaultItem>()
        db.query(
            VaultDatabase.TABLE_VAULT,
            arrayOf("id", "title", "category", "content", "updated_at"),
            selection,
            args,
            null,
            null,
            "updated_at DESC"
        ).use { c ->
            while (c.moveToNext()) {
                result.add(
                    VaultItem(
                        id = c.getString(0),
                        title = c.getString(1) ?: "",
                        category = c.getString(2) ?: "note",
                        content = c.getString(3) ?: "",
                        updatedAt = c.getLong(4)
                    )
                )
            }
        }
        return result
    }

    fun saveItem(
        context: Context,
        content: String,
        title: String = "",
        category: String? = null,
        id: String? = null,
        updatedAt: Long = System.currentTimeMillis(),
        notify: Boolean = true
    ): VaultItem? {
        val cleaned = content.trim()
        if (cleaned.isEmpty()) return null
        val item = VaultItem(
            id = id?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
            title = title.trim(),
            category = category?.takeIf { it.isNotBlank() } ?: detectCategory(cleaned),
            content = cleaned,
            updatedAt = updatedAt
        )
        val cv = ContentValues(5).apply {
            put("id", item.id)
            put("title", item.title)
            put("category", item.category)
            put("content", item.content)
            put("updated_at", item.updatedAt)
        }
        val db = VaultDatabase.getInstance(context).writableDatabase
        db.insertWithOnConflict(VaultDatabase.TABLE_VAULT, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        if (notify) onVaultChangedListener?.invoke()
        return item
    }

    fun deleteItem(context: Context, id: String, notify: Boolean = true) {
        val db = VaultDatabase.getInstance(context).writableDatabase
        db.delete(VaultDatabase.TABLE_VAULT, "id = ?", arrayOf(id))
        if (notify) onVaultChangedListener?.invoke()
    }

    /**
     * Merges remote `vault_sync` items from KamSync Desktop using Last-Write-Wins on `updatedAt`.
     */
    fun mergeRemoteSync(
        context: Context,
        remoteItems: List<VaultItem>,
        shouldBlock: (String) -> Boolean
    ): List<VaultItem> {
        val localMap = getAll(context).associateBy { it.id }
        var changed = false
        for (remote in remoteItems) {
            if (remote.content.isBlank() || shouldBlock(remote.content)) continue
            val local = localMap[remote.id]
            if (local == null || remote.updatedAt > local.updatedAt) {
                saveItem(
                    context = context,
                    content = remote.content,
                    title = remote.title,
                    category = remote.category.ifBlank { detectCategory(remote.content) },
                    id = remote.id,
                    updatedAt = remote.updatedAt,
                    notify = false
                )
                changed = true
            }
        }
        if (changed) onVaultChangedListener?.invoke()
        return getAll(context)
    }
}
