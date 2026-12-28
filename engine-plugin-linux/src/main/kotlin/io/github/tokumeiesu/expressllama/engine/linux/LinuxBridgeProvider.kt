/*
 * ExpressLlama Linux Engine Plugin
 * Copyright (C) 2026 DroidDeck contributors
 * Modified 2026-12-28 for ExpressLlama headless Linux agent IPC, automatic Ubuntu rootfs setup,
 * DroidDeck desktop handoff, and MCP bridge support.
 *
 * Adapted from DroidDeck's AgentBridgeProvider.kt (GPL-3.0-or-later).
 * Licensed under GPL-3.0-or-later. See LICENSE and PROVENANCE.md.
 */
package io.github.tokumeiesu.expressllama.engine.linux

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle

class LinuxBridgeProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    private fun isAuthorizedCaller(): Boolean {
        val ctx = context ?: return false
        val uid = Binder.getCallingUid()
        if (uid == android.os.Process.myUid()) return true
        val pkgs = ctx.packageManager.getPackagesForUid(uid).orEmpty()
        return ALLOWED_CALLERS.any { it in pkgs }
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val ctx = context ?: return Bundle().apply { putString("detail", "no context") }
        if (!isAuthorizedCaller()) {
            return Bundle().apply {
                putInt("exitCode", 126)
                putString("output", "Unauthorized caller")
            }
        }
        return when (method) {
            "status" -> {
                val proot = DroidDeckGuestRunner.isProotReady(ctx)
                val rootfs = DroidDeckGuestRunner.isRootfsInstalled(ctx)
                val droidDeckApp = runCatching {
                    ctx.packageManager.getPackageInfo("com.droiddeck.launcher", 0)
                    true
                }.getOrDefault(false)
                val detail = when {
                    RootfsInstaller.isInstalling -> RootfsInstaller.statusMessage
                    proot && rootfs -> "Ubuntu rootfs + DroidDeck proot 準備完了"
                    !proot -> "PRoot バイナリ未同梱"
                    else -> RootfsInstaller.statusMessage.ifBlank {
                        "Ubuntu rootfs 未展開 (${DroidDeckGuestRunner.rootDir(ctx).absolutePath})"
                    }
                }
                Bundle().apply {
                    putBoolean("prootReady", proot)
                    putBoolean("rootfsInstalled", rootfs)
                    putBoolean("installing", RootfsInstaller.isInstalling)
                    putBoolean("droidDeckDesktopApp", droidDeckApp)
                    putString("detail", detail)
                }
            }
            "install_rootfs" -> {
                val started = RootfsInstaller.startInstallAsync(ctx)
                Bundle().apply {
                    putBoolean("started", started)
                    putString("detail", RootfsInstaller.statusMessage)
                }
            }
            "launch_desktop" -> {
                val launch = ctx.packageManager.getLaunchIntentForPackage("com.droiddeck.launcher")
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    ctx.startActivity(launch)
                    Bundle().apply { putBoolean("ok", true); putString("output", "DroidDeck デスクトップを起動しました") }
                } else {
                    Bundle().apply {
                        putBoolean("ok", false)
                        putString("output", "DroidDeck デスクトップアプリ本体 (com.droiddeck.launcher) が未インストールです。https://github.com/Droid-Deck/DroidDeck/releases から導入すると完全な Linux デスクトップと連携できます。")
                    }
                }
            }
            "exec" -> {
                val cmd = extras?.getString("command").orEmpty()
                val cwd = extras?.getString("cwd") ?: "/root"
                val timeout = extras?.getInt("timeoutSeconds", 90) ?: 90
                val res = DroidDeckGuestRunner.exec(ctx, cmd, cwd, timeout)
                Bundle().apply {
                    putInt("exitCode", res.exitCode)
                    putString("output", res.output)
                    putBoolean("timedOut", res.timedOut)
                }
            }
            else -> Bundle().apply {
                putInt("exitCode", 2)
                putString("output", "Unknown method: $method")
            }
        }
    }

    override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        private val ALLOWED_CALLERS = setOf(
            "io.github.tokumeiesu.expressllama",
        )
    }
}
