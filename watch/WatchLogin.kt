// SPDX-License-Identifier: GPL-3.0-only
package do_.linux.lindo

import android.content.ClipboardManager
import android.content.Context
import android.graphics.ImageDecoder
import android.net.Uri
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import do_.linux.lindo.core.network.QrLoginManager
import do_.linux.lindo.core.network.QrParseResult
import do_.linux.lindo.ui.components.LinDoIcons as Icons
import kotlinx.coroutines.*

@Composable internal fun KeepAwakeDuringInput() {
    val view = LocalView.current
    LaunchedEffect(view) {
        val previous = view.keepScreenOn
        try { view.keepScreenOn = true; delay(90_000) }
        finally { view.keepScreenOn = previous }
    }
}

// Use Android's one-file grant. Neither the image nor the credential is saved.
internal suspend fun decodeGrant(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
    if (uri.scheme != "content") return@withContext null
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val side = maxOf(info.size.width, info.size.height)
        if (side > 1280) decoder.setTargetSampleSize((side + 1279) / 1280)
    }
    try {
        val w = bitmap.width
        val h = bitmap.height
        if (w !in 1..1280 || h !in 1..1280) return@withContext null
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        try { QrLoginManager.decodeQrFromArgbPixels(w, h, pixels) }
        finally { pixels.fill(0) }
    } finally { bitmap.recycle() }
}

@Composable internal fun WatchLogin(s: WatchState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var raw by remember { mutableStateOf("") }
    var typed by remember { mutableStateOf(false) }
    var decoding by remember { mutableStateOf(false) }
    val parsed = remember(raw) { QrLoginManager.parsePayload(raw) }
    val grant = (parsed as? QrParseResult.Valid)?.payload
    DisposableEffect(context) {
        val window = (context as? MainActivity)?.window
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        val alreadySecure = ((window?.attributes?.flags ?: 0) and flag) != 0
        if (!alreadySecure) window?.addFlags(flag)
        onDispose { if (!alreadySecure) window?.clearFlags(flag) }
    }
    fun accept(value: String?) {
        raw = value.orEmpty().trim().take(4096)
        s.error = when {
            raw.isEmpty() -> "未读到口令，请选清晰的登录码原图"
            QrLoginManager.parsePayload(raw) !is QrParseResult.Valid -> "口令无效或已过期"
            else -> null
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            decoding = true
            try { accept(decodeGrant(context, uri)) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { s.error = "图片读取失败，请换用登录口令" }
            finally { decoding = false }
        }
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Brand()
        Label("登录手表", Ink, 16, true)
        when {
            s.writing || decoding -> Label(if (decoding) "正在识别…" else "正在确认账号…", Accent)
            grant != null -> {
                Label("请核对自己的账号", Grey)
                Label("@${grant.username}", Ink, 16, true)
                Button("确认登录", Icons.Check, true, enabled = !s.busy && grant.username.isNotBlank()) {
                    s.signIn(raw)
                    raw = ""
                    typed = false
                }
                Button("重新选择") { raw = ""; typed = false }
            }
            else -> {
                Button("导入登录码图片", Icons.Image, true) {
                    try { picker.launch("image/*") }
                    catch (_: Exception) { s.error = "文件选择器不可用，请使用登录口令" }
                }
                Button("粘贴登录口令", Icons.Copy) {
                    val clip = context.getSystemService(ClipboardManager::class.java).primaryClip
                    accept(if (clip != null && clip.itemCount > 0) clip.getItemAt(0).text?.toString() else null)
                    if (raw.isEmpty()) { typed = true; s.error = "剪贴板为空，可用输入法粘贴" }
                }
                if (typed) {
                    BasicTextField(raw, { raw = it.take(4096) }, singleLine = true,
                        modifier = Modifier.fillMaxWidth().background(Surface, RoundedCornerShape(15.dp)).padding(12.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = PasswordVisualTransformation(),
                        cursorBrush = SolidColor(Accent), textStyle = TextStyle(color = Ink, fontSize = 14.sp),
                        decorationBox = { input -> Box {
                            if (raw.isEmpty()) Text("粘贴 LinDo 口令", color = Grey, fontSize = 13.sp)
                            input()
                        } })
                    if (parsed is QrParseResult.Invalid && raw.isNotBlank()) Label(parsed.message, Red)
                } else Button("用输入法粘贴", Icons.Edit) { typed = true }
                Label("在已登录的 LinDo 打开「我的 → 登录二维码」。把登录码图片传至手表，或复制口令。仅使用自己的登录码。")
                Button("站点验证", Icons.ShieldCheck) { raw = ""; s.web = VERIFY }
                Label("本机浏览器较旧，网页可能无法登录。")
                Button("尝试网页登录", Icons.Globe) { raw = ""; s.web = LOGIN }
            }
        }
    }
}
