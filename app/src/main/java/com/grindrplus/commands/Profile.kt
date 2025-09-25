package com.grindrplus.commands

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.graphics.Color
import android.widget.LinearLayout
import android.widget.Toast
import android.os.Environment
import androidx.appcompat.widget.AppCompatTextView
import com.grindrplus.GrindrPlus
import com.grindrplus.core.Constants.NEWLINE
import com.grindrplus.core.Utils.openChat
import com.grindrplus.core.Utils.openProfile
import com.grindrplus.ui.Utils.copyToClipboard
import com.grindrplus.ui.Utils.formatEpochSeconds
import java.io.File
import java.text.SimpleDateFormat
import kotlinx.coroutines.*
import java.util.*

class Profile(recipient: String, sender: String) : CommandModule("Profile", recipient, sender) {

    @Command("open", help = "Open a user's profile")
    fun open(args: List<String>) {
        if (args.isEmpty()) {
            GrindrPlus.showToast(Toast.LENGTH_LONG, "Please provide valid ID")
            return
        }
        openProfile(args[0])
    }

    @Command("block", help = "Block a user")
    fun block(args: List<String>) {
        GrindrPlus.httpClient.blockUser(
            args.firstOrNull() ?: sender,
            silent = args.contains("silent"),
            reflectInDb = !args.contains("no-reflect")
        )
    }

    @Command("clear", aliases = ["reset"], help = "Reset chat with a user")
    fun reset(args: List<String>) {
        val profileId = args.firstOrNull() ?: sender
        GrindrPlus.shouldTriggerAntiblock = false

        listOf(::block, ::unblock).forEach { command ->
            command(listOf(profileId, "silent", "no-reflect"))
            Thread.sleep(200)
        }

        openChat("$recipient:$profileId")
        Thread.sleep(200)
        GrindrPlus.shouldTriggerAntiblock = true
    }

    @Command("unblock", help = "Unblock a user")
    fun unblock(args: List<String>) {
        GrindrPlus.httpClient.unblockUser(
            args.firstOrNull() ?: sender,
            silent = args.contains("silent"),
            reflectInDb = !args.contains("no-reflect")
        )
    }

    @Command("chat", help = "Open chat with a user")
    fun chat(args: List<String>) {
        if (args.isEmpty()) {
            GrindrPlus.showToast(Toast.LENGTH_LONG, "Please provide valid ID")
            return
        }
        openChat("$recipient:${args[0]}")
    }

    @Command("favorites", aliases = ["favourites", "favs"], help = "Get a list of favorited users")
    fun favorites(args: List<String>) {
        GrindrPlus.executeAsync {
            try {
                val favorites = withContext(Dispatchers.IO) {
                    GrindrPlus.httpClient.getFavorites()
                }
                val content = favorites.joinToString("\n") {
                    "${it.first}|||${it.second.replaceLineEndings(NEWLINE)}|||${it.third.replaceLineEndings(NEWLINE)}"
                }
                GrindrPlus.runOnMainThreadWithCurrentActivity { activity ->
                    createListDialog(activity, "Favorited users", content, "favorites")
                }
            } catch (e: Exception) {
                GrindrPlus.showToast(Toast.LENGTH_LONG, "Error getting favorites: ${e.message}")
            }
        }
    }

    @Command("unfavorite", aliases = ["unfav", "unfavourite"], help = "Unfavorite a user")
    fun unfavorite(args: List<String>) {
        if (args.firstOrNull() == "all") {
            GrindrPlus.executeAsync {
                try {
                    val favorites = withContext(Dispatchers.IO) {
                        GrindrPlus.httpClient.getFavorites()
                    }
                    favorites.forEach {
                        GrindrPlus.httpClient.unfavorite(it.first, silent = true)
                    }
                } catch (e: Exception) {
                    // Handle error if needed
                }
            }
            return
        }
        GrindrPlus.httpClient.unfavorite(args.firstOrNull() ?: sender, silent = false)
    }

    @Command("blocks", help = "Get a list of blocked users")
    fun blocks(args: List<String>) {
        GrindrPlus.executeAsync {
            try {
                val blocks = withContext(Dispatchers.IO) {
                    GrindrPlus.httpClient.getBlocks()
                }
                val content = blocks.joinToString("\n")
                GrindrPlus.runOnMainThreadWithCurrentActivity { activity ->
                    createListDialog(activity, "Blocked users", content, "blocks")
                }
            } catch (e: Exception) {
                GrindrPlus.showToast(Toast.LENGTH_LONG, "Error getting blocks: ${e.message}")
            }
        }
    }


    @Command("report", help = "Report a user")
    fun report(args: List<String>) {
        GrindrPlus.httpClient.reportUser(
            args.firstOrNull() ?: sender,
            args.getOrNull(1) ?: "SPAM"
        )
    }

    @SuppressLint("SetTextI18n")
    @Command("id", help = "Get and copy profile IDs")
    fun id(args: List<String>) {
        val creationTime = formatEpochSeconds(GrindrPlus.spline.invert(sender.toDouble()).toLong())

        GrindrPlus.runOnMainThreadWithCurrentActivity { activity ->
            AlertDialog.Builder(activity)
                .setTitle("Profile IDs")
                .setMessage("• Your ID: $recipient\n• Profile ID: $sender\n• Estimated creation: $creationTime")
                .setPositiveButton("Copy my ID") { _, _ -> copyToClipboard("Your ID", recipient) }
                .setNegativeButton("Copy profile ID") { _, _ -> copyToClipboard("Profile ID", sender) }
                .setNeutralButton("Close", null)
                .create()
                .apply {
                    show()
                    setupLongClickCopy(getButton(AlertDialog.BUTTON_POSITIVE), recipient)
                    setupLongClickCopy(getButton(AlertDialog.BUTTON_NEGATIVE), sender)
                }
        }
    }

    private fun showListDialog(title: String, filePrefix: String, contentProvider: () -> String) {
        GrindrPlus.executeAsync {
            val content = contentProvider()
            GrindrPlus.runOnMainThreadWithCurrentActivity { activity ->
                createListDialog(activity, title, content, filePrefix)
            }
        }
    }

    private fun createListDialog(activity: android.app.Activity, title: String, content: String, filePrefix: String) {
        val displayContent = if (filePrefix == "favorites") {
            content.split("\n").joinToString("\n") { line ->
                val parts = line.split("|||")
                "• ${parts.getOrElse(0) { line }}"
            }
        } else {
            content.split("\n").joinToString("\n") { "• $it" }
        }

        val textView = AppCompatTextView(activity).apply {
            text = displayContent
            textSize = 14f
            setTextColor(Color.WHITE)
            setPadding(50, 30, 50, 30) // Use consistent padding
        }

        AlertDialog.Builder(activity)
            .setTitle(title)
            .setView(textView)
            .setPositiveButton("Copy") { _, _ -> copyToClipboard(title, content) }
            .setNegativeButton("Close", null)
            .setNeutralButton("Export") { _, _ -> exportToFile(filePrefix, content) }
            .show()
    }

    private fun exportToFile(prefix: String, content: String) {
        try {
            val file = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "GrindrPlus/${prefix}_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.txt"
            ).apply { parentFile?.mkdirs() }

            file.writeText(content)
            GrindrPlus.showToast(Toast.LENGTH_LONG, "Exported to Downloads/GrindrPlus/")
        } catch (e: Exception) {
            GrindrPlus.showToast(Toast.LENGTH_LONG, "Export failed: ${e.message}")
        }
    }

    private fun setupLongClickCopy(button: android.widget.Button, text: String) {
        button.setOnLongClickListener {
            copyToClipboard("Profile ID", text)
            true
        }
    }
}

private fun String.replaceLineEndings(replacement: String) =
    replace("\r\n", replacement).replace("\r", replacement).replace("\n", replacement)