package rikka.shizuku.server

import rikka.shizuku.server.util.ShellExecutor

/** Split screen through System UI's own shell command, which not every Android build includes. */
internal object SplitScreen {
    private val SHELL = arrayOf("dumpsys", "activity", "service", "SystemUIService", "WMShell")

    val supported: Boolean by lazy { helpListsIt(ShellExecutor.exec(*SHELL, "help")) }

    fun open(
        taskId: Int,
        side: Int,
    ): Boolean = supported && ShellExecutor.execBool(*SHELL, "splitscreen", "moveToSideStage", taskId.toString(), side.toString())

    fun helpListsIt(help: String) = help.lineSequence().any { it.trim().startsWith("moveToSideStage") }
}
