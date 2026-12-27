package com.qwelsy.task

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Список изменений из assets/changelog.txt: один раз после каждого обновления. */
@Composable
fun WhatsNew(c: Context) {
    val prefs = remember { c.getSharedPreferences("q", 0) }
    val info = remember { c.packageManager.getPackageInfo(c.packageName, 0) }
    val version = info.versionName ?: ""
    // при первой установке не показываем
    var show by remember { mutableStateOf(info.lastUpdateTime != info.firstInstallTime && prefs.getString("seen", "") != version) }
    if (!show) return
    val text = remember { runCatching { c.assets.open("changelog.txt").bufferedReader().use { it.readText() } }.getOrDefault("Приложение обновлено.") }
    fun done() { show = false; prefs.edit().putString("seen", version).apply() }
    MaterialTheme(darkColorScheme(primary = Color(0xFF8B5CF6), onPrimary = Color.White)) {
        AlertDialog(onDismissRequest = { done() },
            title = { Text("Что нового в $version") },
            text = { Text(text, Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) },
            confirmButton = { Button({ done() }) { Text("Ок") } },
            dismissButton = {
                TextButton({
                    done()
                    runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/cujay"))) }
                }) { Text("Обратная связь") }
            })
    }
}
