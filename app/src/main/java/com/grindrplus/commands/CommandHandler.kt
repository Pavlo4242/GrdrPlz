package com.grindrplus.commands

import android.app.AlertDialog
import com.grindrplus.GrindrPlus
import com.grindrplus.ui.Utils.copyToClipboard

class CommandHandler(
    recipient: String,
    sender: String = ""
) {
    private val commandModules: MutableList<CommandModule> = mutableListOf()

    init {
        commandModules.add(Location(recipient, sender))
        commandModules.add(Profile(recipient, sender))
        commandModules.add(Utils(recipient, sender))
        commandModules.add(Database(recipient, sender))
        commandModules.add(Scammer(recipient, sender))
        commandModules.add(MediaManager(recipient, sender))
    }

    fun handle(input: String) {
        val args = input.trim().split("\\s+".toRegex()).filter { it.isNotEmpty() }
        val command = args.firstOrNull() ?: return

        if (command == "help") {
            // 1. Store the help message in a variable
            val helpText = commandModules.joinToString("\n\n") { it.getHelp() }

            GrindrPlus.runOnMainThreadWithCurrentActivity { activity ->
                AlertDialog.Builder(activity)
                    .setTitle("Help")
                    // 2. Use the variable for the message
                    .setMessage(helpText)
                    // 3. Add a "Copy" button that uses the variable
                    .setNegativeButton("Copy") { _, _ -> copyToClipboard("Help", helpText) }
                    .setPositiveButton("OK") { dialog, _ -> dialog.dismiss() }
                    .create()
                    .show()
            }
        }



        for (module in commandModules) {
            if (module.handle(command, args.drop(1))) break
        }
    }
}