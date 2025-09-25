package com.grindrplus.commands

import android.app.AlertDialog
import android.app.ProgressDialog
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.graphics.Color
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.content.FileProvider
import com.grindrplus.GrindrPlus
import com.grindrplus.core.AdminDatabaseHelper
import com.grindrplus.core.DatabaseHelper
import com.grindrplus.core.Logger
import com.grindrplus.ui.Utils.copyToClipboard
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.*
class Database(recipient: String, sender: String) : CommandModule("Database", recipient, sender) {

    @Command("list_tables", aliases = ["lts"], help = "List all tables in the database")
    fun listTables(args: List<String>) = executeDatabaseOperation("Database Tables") {
        DatabaseHelper.query("SELECT name FROM sqlite_master WHERE type='table' ORDER BY name")
            .joinToString("\n") { it["name"].toString() }
    }

    @Command("list_table", aliases = ["lt"], help = "List all rows from a specific table")
    fun listTable(args: List<String>) {
        if (args.isEmpty()) {
            showToast("Please provide a table name.")
            return
        }
        executeDatabaseOperation("Table Content: ${args[0]}") {
            DatabaseHelper.query("SELECT * FROM ${args[0]}").joinToString("\n\n") { row ->
                row.entries.joinToString(", ") { "${it.key}: ${it.value}" }
            }
        }
    }

    @Command("copy_table", aliases = ["ct"], help = "Copy table from Grindr db to GrindrPlus db")
    fun copyTable(args: List<String>) {
        if (args.isEmpty()) {
            showToast("Usage: !copy_table table_name [new_table_name]")
            return
        }

        val sourceTable = args[0]
        val targetTable = args.getOrNull(1) ?: sourceTable

        try {
            val schema = DatabaseHelper.query("SELECT sql FROM sqlite_master WHERE type='table' AND name='$sourceTable'")
            if (schema.isEmpty()) {
                showToast("Table '$sourceTable' not found")
                return
            }

            getGrindrPlusDatabase().use { db ->
                db.execSQL((schema[0]["sql"] as String).replace(sourceTable, targetTable))
                val data = DatabaseHelper.query("SELECT * FROM $sourceTable")
                data.forEach { row -> db.insert(targetTable, null, createContentValues(row)) }
                showToast("✓ Table '$sourceTable' copied to '$targetTable' (${data.size} rows)")
            }
        } catch (e: Exception) {
            showToast("Error copying table: ${e.message}")
            Logger.e("Error copying table: ${e.message}")
        }
    }

    @Command("export_favorites", aliases = ["ef", "favs"], help = "Export favorites with photos and chats")
    fun exportFavorites(args: List<String>) {
        GrindrPlus.runOnMainThreadWithCurrentActivity { activity ->
            ProgressDialog(activity).apply {
                setTitle("Exporting Favorites")
                setMessage("Starting export...")
                setCancelable(false)
                show()
                Handler(Looper.getMainLooper()).postDelayed({
                    try { performFavoriteExport() } finally { dismiss() }
                }, 100)
            }
        }
    }

    @Command("find_archive", aliases = ["fa"], help = "Show archive location and status")
    fun findArchive(args: List<String>) {
        val context = GrindrPlus.context
        val archiveDir = File(context.getExternalFilesDir(null), "ProfileArchive")

        val message = if (archiveDir.exists()) {
            val dbFiles = archiveDir.listFiles { file -> file.extension == "db" }?.size ?: 0
            val exportFiles = File(archiveDir, "Exports").listFiles()?.size ?: 0

            """
            📁 Archive Location: ${archiveDir.absolutePath}
            
            📊 Current Status:
            • Main DB files: $dbFiles
            • Export copies: $exportFiles
            • Total size: ${getFolderSize(archiveDir)} MB
            
            Use !export_favorites to create a new archive
            """.trimIndent()
        } else {
            "Archive folder not created yet. Use !export_favorites first."
        }

        showAlertDialog("Archive Location", message) { dialog, _ ->
            openFolderInFileManager(archiveDir)
            dialog.dismiss()
        }
    }

    @Command("favorites_info", aliases = ["fi"], help = "Show favorites count before export")
    fun favoritesInfo(args: List<String>) {
        try {
            val favoritesInfo = DatabaseHelper.query(
                "SELECT COUNT(DISTINCT profile_id) as total_favorites FROM favorite_lite WHERE profile_id IS NOT NULL"
            )
            val count = favoritesInfo.firstOrNull()?.get("total_favorites") ?: 0

            showAlertDialog("Favorites Information", "Total Favorites: $count") { dialog, _ ->
                exportFavorites(emptyList())
                dialog.dismiss()
            }
        } catch (e: Exception) {
            showToast("Error getting favorites info: ${e.message}")
        }
    }

    @Command("list_databases", aliases = ["ldbs"], help = "List all database files")
    fun listDatabases(args: List<String>) = executeDatabaseOperation("Database Files") {
        GrindrPlus.context.databaseList().joinToString("\n")
    }

    @Command("backup_db", aliases = ["bdb"], help = "Backup database to Downloads")
    fun exportDatabase(args: List<String>) {
        try {
            val context = GrindrPlus.context
            val dbName = context.databaseList().firstOrNull { it.contains("grindr_user") }
                ?: throw Exception("Could not find Grindr database")

            val dbFile = context.getDatabasePath(dbName)
            val exportDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (!exportDir.exists()) exportDir.mkdirs()

            val exportFile = File(exportDir, "grindrplus_export_${System.currentTimeMillis()}.db")
            FileInputStream(dbFile).use { input ->
                FileOutputStream(exportFile).use { output -> input.copyTo(output) }
            }
            showToast("Database exported to ${exportFile.absolutePath}")
        } catch (e: Exception) {
            showToast("Failed to export database: ${e.message}")
            Logger.e("Failed to export database: ${e.message}")
        }
    }

    @Command("sql", aliases = ["exec"], help = "Execute SQL: !sql <main|plus|admin|archive> <query>")
    fun executeSql(args: List<String>) {
        if (args.size < 2) {
            showToast("Usage: !sql <db_name> <query>")
            return
        }

        val (dbName, query) = args[0] to args.drop(1).joinToString(" ")

        try {
            when (dbName.lowercase()) {
                "main" -> DatabaseHelper.execute(query)
                "admin" -> AdminDatabaseHelper.execute(query)
                "plus" -> getGrindrPlusDatabase().use { it.execSQL(query) }
                "archive" -> ProfileArchiveManager.getArchiveDatabase().use { it.execSQL(query) }
                else -> { showToast("Unknown database: '$dbName'"); return }
            }
            showToast("✅ Executed on '$dbName' DB")
        } catch (e: Exception) {
            showToast("❌ Error: ${e.message}")
        }
    }

    @Command("backup_dbs", aliases = ["cdbs"], help = "Copy key databases to Downloads")
    fun backupDatabases(args: List<String>) {
        val dbNames = listOf("grindr_assignments.db", "grindr_user_1.db", "grindrplus.db")
        val context = GrindrPlus.context
        val destinationDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        var successCount = 0
        var errorCount = 0

        if (!destinationDir.exists()) destinationDir.mkdirs()

        dbNames.forEach { dbName ->
            val sourceFile = context.getDatabasePath(dbName)
            if (sourceFile.exists()) {
                try {
                    sourceFile.copyTo(File(destinationDir, sourceFile.name), overwrite = true)
                    successCount++
                } catch (e: Exception) {
                    errorCount++
                    Logger.e("Failed to copy $dbName: ${e.message}")
                }
            } else {
                errorCount++
                Logger.w("Database not found, skipping: $dbName")
            }
        }
        showToast("✅ Copied $successCount databases. ❌ Failed: $errorCount.")
    }

    // --- HELPER FUNCTIONS (Preserving original DB.txt functionality) ---
    private fun performFavoriteExport() {
        try {
            val context = GrindrPlus.context
            val archiveFile = ProfileArchiveManager.initializeArchiveDatabase(context)

            val archiveDb = SQLiteDatabase.openOrCreateDatabase(archiveFile, null)
            ProfileArchiveManager.createArchiveTables(archiveDb)

            // Copy all relevant data from the main database
            copyProfileDataToArchive(archiveDb)
            copyProfilePhotosToArchive(archiveDb)
            copyProfileNotesToArchive(archiveDb)
            copyChatConversationsToArchive(archiveDb)
            copyChatMessagesToArchive(archiveDb)

            val favoriteCount = DatabaseHelper.query("SELECT COUNT(*) as count FROM favorite_lite")
            val count = favoriteCount.firstOrNull()?.get("count") as? Int ?: 0

            if (count == 0) {
                archiveDb.close()
                showToast("No favorites found")
                return
            }

            val favorites = DatabaseHelper.query("SELECT * FROM favorite_lite WHERE profile_id IS NOT NULL")
            var exportedCount = 0

            favorites.forEach { favorite ->
                val profileId = favorite["profile_id"]?.toString() ?: return@forEach
                val profileValues = ContentValues().apply {
                    put("profile_id", profileId)
                    put("archive_timestamp", System.currentTimeMillis())
                    put("favorite_order", favorite["order"]?.toString())
                    put("distance", favorite["distance"]?.toString())
                    put("last_seen", favorite["last_seen"]?.toString())
                    put("online_until", favorite["online_until"]?.toString())
                    put("has_album", favorite["has_album"]?.toString())
                    put("display_name", favorite["display_name"]?.toString())
                    put("photo_hash", favorite["photo_hash"]?.toString())
                    put("right_now_status", favorite["right_now"]?.toString())
                }
                archiveDb.insertWithOnConflict("archived_profiles", null, profileValues, SQLiteDatabase.CONFLICT_REPLACE)
                exportedCount++
            }

            archiveDb.close()
            ProfileArchiveManager.autoExportArchive(context, archiveFile)
            showToast("✅ Exported $exportedCount favorites with profiles, photos, notes, and chats!")
        } catch (e: Exception) {
            showToast("Export failed: ${e.message}")
            e.printStackTrace()
        }
    }

    private fun copyProfileDataToArchive(archiveDb: SQLiteDatabase) {
        try {
            // Create profiles table in archive (matching the actual Grindr schema)
            archiveDb.execSQL("""
                    CREATE TABLE IF NOT EXISTS profile (
                profile_id TEXT PRIMARY KEY,
                created INTEGER,
                last_updated_time INTEGER,
                seen INTEGER,
                is_secret_admirer INTEGER,
                is_favorite INTEGER,
                is_viewed_me_fresh_face INTEGER,
                display_name TEXT,
                media_hash TEXT,
                age INTEGER,
                show_distance INTEGER,
                approximate_distance REAL,
                show_age INTEGER,
                distance REAL,
                is_new INTEGER,
                about_me TEXT,
                profile_tags TEXT,
                ethnicity INTEGER,
                looking_for TEXT,
                relationship_status INTEGER,
                grindr_tribes TEXT,
                gender_category INTEGER,
                pronouns_category INTEGER,
                gender_display TEXT,
                pronouns_display TEXT,
                body_type INTEGER,
                sexual_position INTEGER,
                hiv_status INTEGER,
                last_tested_date INTEGER,
                weight REAL,
                height REAL,
                twitter_id TEXT,
                facebook_id TEXT,
                instagram_id TEXT,
                verified_instagram_id TEXT,
                local_updated_time INTEGER,
                last_viewed TEXT,
                accept_nsfw_pics INTEGER,
                meet_at TEXT,
                mark_delete INTEGER,
                last_message_timestamp INTEGER,
                genders TEXT,
                pronouns TEXT,
                vaccines TEXT,
                sexual_health TEXT,
                is_boosting INTEGER,
                found_via TEXT,
                is_roaming INTEGER,
                has_unread_throb INTEGER,
                last_throb_timestamp TEXT,
                right_now_status TEXT,
                right_now_post_text TEXT,
                right_now_post_distance REAL,
                right_now_thumbnail_url TEXT,
                right_now_full_image_url TEXT,
                right_now_post_created_time INTEGER,
                arrival_days TEXT,
                unread_count INTEGER,
                show_unlock_reward INTEGER,
                isBlockable INTEGER,
                viewedCountTotal INTEGER,
                viewedCountMax INTEGER,
                onlineUntil TEXT,
                visiting INTEGER,
                is_in_a_list INTEGER,
                archive_timestamp INTEGER
            )
                """)

            // Copy profile data for favorites
            val profiles = DatabaseHelper.query("""
            SELECT p.* FROM profile p 
            INNER JOIN favorite_lite f ON p.profile_id = f.profile_id 
            WHERE f.profile_id IS NOT NULL
        """)

            profiles.forEach { profile ->
                val values = ContentValues()
                profile.entries.forEach { (key, value) ->
                    when (value) {
                        null -> values.putNull(key)
                        is Int -> values.put(key, value)
                        is Long -> values.put(key, value)
                        is Float -> values.put(key, value)
                        is Double -> values.put(key, value)
                        is Boolean -> values.put(key, if (value) 1 else 0)
                        is String -> values.put(key, value)
                        else -> values.put(key, value.toString()) // This fixes the error
                    }
                }
                values.put("archive_timestamp", System.currentTimeMillis())
                archiveDb.insertWithOnConflict("profile", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }

            Logger.i("Copied ${profiles.size} profiles to archive")
        } catch (e: Exception) {
            Logger.e("Error copying profile data: ${e.message}")
        }
    }

    private fun copyProfilePhotosToArchive(archiveDb: SQLiteDatabase) {
        try {
            archiveDb.execSQL("""
            CREATE TABLE IF NOT EXISTS profile_photo (
                photo_id TEXT PRIMARY KEY,
                profile_id TEXT,
                photo_url TEXT,
                photo_width INTEGER,
                photo_height INTEGER,
                photo_order INTEGER,
                is_private INTEGER,
                last_updated INTEGER,
                archive_timestamp INTEGER
            )
        """)

            val photos = DatabaseHelper.query("""
            SELECT pp.* FROM profile_photo pp 
            INNER JOIN favorite_lite f ON pp.profile_id = f.profile_id 
            WHERE f.profile_id IS NOT NULL
        """)

            photos.forEach { photo ->
                val values = ContentValues()
                photo.entries.forEach { (key, value) ->
                    when (value) {
                        null -> values.putNull(key)
                        is Int -> values.put(key, value)
                        is Long -> values.put(key, value)
                        is Float -> values.put(key, value)
                        is Double -> values.put(key, value)
                        is Boolean -> values.put(key, if (value) 1 else 0)
                        else -> values.put(key, value.toString())
                    }
                }
                values.put("archive_timestamp", System.currentTimeMillis())
                archiveDb.insertWithOnConflict("profile_photo", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }

            Logger.i("Copied ${photos.size} profile photos to archive")
        } catch (e: Exception) {
            Logger.e("Error copying profile photos: ${e.message}")
        }
    }

    private fun copyProfileNotesToArchive(archiveDb: SQLiteDatabase) {
        try {
            archiveDb.execSQL("""
            CREATE TABLE IF NOT EXISTS profile_note (
                note_id TEXT PRIMARY KEY,
                profile_id TEXT,
                note_text TEXT,
                created_date INTEGER,
                last_updated INTEGER,
                archive_timestamp INTEGER
            )
        """)

            val notes = DatabaseHelper.query("""
            SELECT pn.* FROM profile_note pn 
            INNER JOIN favorite_lite f ON pn.profile_id = f.profile_id 
            WHERE f.profile_id IS NOT NULL
        """)

            notes.forEach { note ->
                val values = ContentValues()
                note.entries.forEach { (key, value) ->
                    when (value) {
                        null -> values.putNull(key)
                        is Int -> values.put(key, value)
                        is Long -> values.put(key, value)
                        is Float -> values.put(key, value)
                        is Double -> values.put(key, value)
                        is Boolean -> values.put(key, if (value) 1 else 0)
                        else -> values.put(key, value.toString())
                    }
                }
                values.put("archive_timestamp", System.currentTimeMillis())
                archiveDb.insertWithOnConflict("profile_note", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }

            Logger.i("Copied ${notes.size} profile notes to archive")
        } catch (e: Exception) {
            Logger.e("Error copying profile notes: ${e.message}")
        }
    }
    private fun copyChatConversationsToArchive(archiveDb: SQLiteDatabase) {
        try {
            archiveDb.execSQL("""
            CREATE TABLE IF NOT EXISTS chat_conversation (
                conversation_id TEXT PRIMARY KEY,
                name TEXT,
                type INTEGER,
                isPartial INTEGER,
                unread INTEGER,
                new_message INTEGER,
                last_message_id TEXT,
                last_message_timestamp INTEGER,
                pin INTEGER,
                mute INTEGER,
                translatable INTEGER,
                is_customer_online INTEGER,
                created INTEGER,
                updated INTEGER,
                is_local INTEGER,
                last_activity_timestamp INTEGER,
                right_now_status TEXT,
                has_unread_throb INTEGER,
                archive_timestamp INTEGER
            )
        """)

            val favoriteProfiles = DatabaseHelper.query("SELECT profile_id FROM favorite_lite WHERE profile_id IS NOT NULL")
            val favoriteIds = favoriteProfiles.map { it["profile_id"].toString() }

            if (favoriteIds.isEmpty()) return

            val conversations = DatabaseHelper.query("""
            SELECT cc.* FROM chat_conversation cc 
            WHERE EXISTS (
                SELECT 1 FROM favorite_lite f 
                WHERE cc.conversation_id LIKE '%' || f.profile_id || '%'
            )
        """)

            conversations.forEach { conversation ->
                val values = ContentValues()
                conversation.entries.forEach { (key, value) ->
                    when (value) {
                        null -> values.putNull(key)
                        is Int -> values.put(key, value)
                        is Long -> values.put(key, value)
                        is Float -> values.put(key, value)
                        is Double -> values.put(key, value)
                        is Boolean -> values.put(key, if (value) 1 else 0)
                        else -> values.put(key, value.toString())
                    }
                }
                values.put("archive_timestamp", System.currentTimeMillis())
                archiveDb.insertWithOnConflict("chat_conversation", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }

            Logger.i("Copied ${conversations.size} chat conversations to archive")
        } catch (e: Exception) {
            Logger.e("Error copying chat conversations: ${e.message}")
        }
    }

    private fun copyChatMessagesToArchive(archiveDb: SQLiteDatabase) {
        try {
            archiveDb.execSQL("""
            CREATE TABLE IF NOT EXISTS chat_conversation_preview (
                conversation_id TEXT,
                message_id TEXT,
                sender TEXT,
                type TEXT,
                timestamp INTEGER,
                status INTEGER,
                text TEXT,
                duration TEXT,
                created INTEGER,
                updated INTEGER,
                archive_timestamp INTEGER,
                PRIMARY KEY (conversation_id, message_id)
            )
        """)

            val favoriteProfiles = DatabaseHelper.query("SELECT profile_id FROM favorite_lite WHERE profile_id IS NOT NULL")
            val favoriteIds = favoriteProfiles.map { it["profile_id"].toString() }

            if (favoriteIds.isEmpty()) return

            val messages = DatabaseHelper.query("""
            SELECT ccp.* FROM chat_conversation_preview ccp 
            WHERE EXISTS (
                SELECT 1 FROM favorite_lite f 
                WHERE ccp.conversation_id LIKE '%' || f.profile_id || '%'
            )
        """)

            messages.forEach { message ->
                val values = ContentValues()
                message.entries.forEach { (key, value) ->
                    when (value) {
                        null -> values.putNull(key)
                        is Int -> values.put(key, value)
                        is Long -> values.put(key, value)
                        is Float -> values.put(key, value)
                        is Double -> values.put(key, value)
                        is Boolean -> values.put(key, if (value) 1 else 0)
                        else -> values.put(key, value.toString())
                    }
                }
                values.put("archive_timestamp", System.currentTimeMillis())
                archiveDb.insertWithOnConflict("chat_conversation_preview", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }

            Logger.i("Copied ${messages.size} chat messages to archive")
        } catch (e: Exception) {
            Logger.e("Error copying chat messages: ${e.message}")
        }
    }
    private fun executeDatabaseOperation(title: String, operation: () -> String) {
        try {
            val content = operation()
            showListDialog(title, if (content.isNotEmpty()) content else "No data found")
        } catch (e: Exception) {
            showToast("Error: ${e.message}")
        }
    }

    private fun showListDialog(title: String, content: String) {
        GrindrPlus.runOnMainThreadWithCurrentActivity { activity ->
            val textView = AppCompatTextView(activity).apply {
                text = content
                textSize = 14f
                setTextColor(Color.WHITE)
                setPadding(50, 30, 50, 30)
            }

            AlertDialog.Builder(activity)
                .setTitle(title)
                .setView(textView)
                .setPositiveButton("Close", null)
                .setNegativeButton("Copy") { _, _ -> copyToClipboard(title, content) }
                .show()
        }
    }

    private fun showAlertDialog(title: String, message: String, positiveAction: ((android.content.DialogInterface, Int) -> Unit)? = null) {
        GrindrPlus.runOnMainThreadWithCurrentActivity { activity ->
            AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("OK", positiveAction)
                .setNegativeButton("Close", null)
                .show()
        }
    }

    private fun showToast(message: String) {
        GrindrPlus.showToast(Toast.LENGTH_LONG, message)
    }

    private fun getGrindrPlusDatabase(): SQLiteDatabase =
        GrindrPlus.context.openOrCreateDatabase("grindrplus.db", Context.MODE_PRIVATE, null)

    private fun getFolderSize(file: File): String =
        if (file.exists()) "%.1f".format(file.walk().filter { it.isFile }.map { it.length() }.sum() / (1024.0 * 1024))
        else "0.0"

    private fun openFolderInFileManager(folder: File) {
        try {
            val uri = FileProvider.getUriForFile(GrindrPlus.context, "${GrindrPlus.context.packageName}.fileprovider", folder)
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "resource/folder")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                GrindrPlus.context.startActivity(this)
            }
        } catch (e: Exception) {
            showToast("Cannot open folder. Install a file manager.")
        }
    }
    private fun createContentValues(row: Map<String, Any?>): ContentValues = ContentValues().apply {
        row.entries.forEach { (key, value) ->
            when (value) {
                null -> putNull(key)
                is Int -> put(key, value)
                is Long -> put(key, value)
                is Float -> put(key, value)
                is Double -> put(key, value)
                is Boolean -> put(key, if (value) 1 else 0)
                is String -> put(key, value)
                else -> put(key, value.toString())
            }
        }
    }
}

// The ProfileArchiveManager class must be OUTSIDE the Database class.
class ProfileArchiveManager {
    companion object {
        private const val DATABASE_NAME = "GrindrProfileArchive.db"

        fun initializeArchiveDatabase(context: Context): File {
            val externalDir = context.getExternalFilesDir(null)
            val archiveDir = File(externalDir, "ProfileArchive")
            if (!archiveDir.exists()) archiveDir.mkdirs()
            return File(archiveDir, DATABASE_NAME)
        }

        fun createArchiveTables(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS archived_profiles (
                    archive_id INTEGER PRIMARY KEY AUTOINCREMENT,
                    profile_id TEXT UNIQUE,
                    archive_timestamp INTEGER,
                    favorite_order TEXT,
                    distance TEXT,
                    last_seen TEXT,
                    online_until TEXT,
                    has_album TEXT,
                    display_name TEXT,
                    photo_hash TEXT,
                    right_now_status TEXT
                )
            """
            )

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS chat_conversation (
                    conversation_id TEXT PRIMARY KEY,
                    name TEXT,
                    type INTEGER,
                    isPartial INTEGER,
                    unread INTEGER,
                    new_message INTEGER,
                    last_message_id TEXT,
                    last_message_timestamp INTEGER,
                    pin INTEGER,
                    mute INTEGER,
                    translatable INTEGER,
                    is_customer_online INTEGER,
                    created INTEGER,
                    updated INTEGER,
                    is_local INTEGER,
                    last_activity_timestamp INTEGER,
                    right_now_status TEXT,
                    has_unread_throb INTEGER,
                    archive_timestamp INTEGER
                )
            """
            )

            db.execSQL("""
                CREATE TABLE IF NOT EXISTS chat_conversation_preview (
                    conversation_id TEXT,
                    message_id TEXT,
                    sender TEXT,
                    type TEXT,
                    timestamp INTEGER,
                    status INTEGER,
                    text TEXT,
                    duration TEXT,
                    created INTEGER,
                    updated INTEGER,
                    archive_timestamp INTEGER,
                    PRIMARY KEY (conversation_id, message_id)
                )
            """)
        }

        fun autoExportArchive(context: Context, sourceDbFile: File? = null) {
            try {
                val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val exportDir = File(downloadsDir, "GrindrPlus/ProfileArchive")
                if (!exportDir.exists()) exportDir.mkdirs()

                val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val exportFile = File(exportDir, "profile_archive_$timestamp.db")

                val sourceFile = sourceDbFile ?: File(context.getExternalFilesDir(null), "ProfileArchive/GrindrProfileArchive.db")

                if (sourceFile.exists()) {
                    sourceFile.copyTo(exportFile, overwrite = true)
                    Logger.i("Auto-export completed: ${exportFile.absolutePath}")

                    GrindrPlus.showToast(Toast.LENGTH_LONG,
                        "Archive exported to Downloads/GrindrPlus/ProfileArchive/")
                } else {
                    Logger.e("Source database file not found: ${sourceFile.absolutePath}")
                    GrindrPlus.showToast(Toast.LENGTH_LONG, "Export failed: Archive file not found")
                }
            } catch (e: Exception) {
                e.printStackTrace()
                Logger.e("Auto-export failed: ${e.message}")
                GrindrPlus.showToast(Toast.LENGTH_LONG, "Export failed: ${e.message}")
            }
        }
        fun getArchiveDatabase(): SQLiteDatabase {
            val archiveFile = initializeArchiveDatabase(GrindrPlus.context)
            return SQLiteDatabase.openOrCreateDatabase(archiveFile, null)
        }
    }
    private inline fun <T : SQLiteDatabase, R> T.use(block: (T) -> R): R {
        try {
            return block(this)
        } finally {
            close()
        }
    }
}
