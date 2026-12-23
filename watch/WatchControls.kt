// SPDX-License-Identifier: GPL-3.0-only
package do_.linux.lindo

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import do_.linux.lindo.ui.LocalPalette
import do_.linux.lindo.ui.components.LinDoIcons as Icons
import lindo.composeapp.generated.resources.Res
import lindo.composeapp.generated.resources.lindo_linuxdo_mark
import org.jetbrains.compose.resources.painterResource

internal val Gold = Color(0xffffb003)
internal val Ink @Composable get() = if (LocalPalette.current.isDark) Color(0xfff0f0f0) else Color(0xff222222)
internal val Grey @Composable get() = if (LocalPalette.current.isDark) Color(0xffb6b6b9) else Color(0xff646464)
internal val Accent @Composable get() = if (LocalPalette.current.isDark) Gold else Color(0xff955700)
internal val Blue @Composable get() = if (LocalPalette.current.isDark) Color(0xff68baf0) else Color(0xff0074b1)
internal val Red @Composable get() = if (LocalPalette.current.isDark) Color(0xffff8587) else Color(0xffc02033)
internal val Surface @Composable get() = if (LocalPalette.current.isDark) Color(0xff1c1c1e) else Color(0xfff0f1f3)
internal val Background @Composable get() = if (LocalPalette.current.isDark) Color.Black else Color.White

@Composable internal fun Brand() {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically) {
        Image(painterResource(Res.drawable.lindo_linuxdo_mark), null, Modifier.size(19.dp))
        Spacer(Modifier.width(3.dp))
        Text("LINUX", color = Ink, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
        Text(" DO", color = Accent, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
    }
}

@Composable internal fun Label(text: String, color: Color = Grey, size: Int = 12, bold: Boolean = false) {
    Text(text, Modifier.fillMaxWidth().padding(horizontal = 2.dp), color = color,
        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal, fontSize = size.sp,
        lineHeight = (size + 5).sp, textAlign = TextAlign.Center)
}

@Composable internal fun Rule() {
    Box(Modifier.fillMaxWidth().height(0.5.dp).background(Ink.copy(alpha = 0.22f)))
}

@Composable internal fun Button(
    text: String, icon: ImageVector? = null, primary: Boolean = false, color: Color = Ink,
    enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit
) {
    val tint = when { !enabled -> Grey; primary -> Color(0xff171717); else -> color }
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
        .background(if (primary && enabled) Gold else Surface).clickable(enabled = enabled, onClick = onClick)
        .heightIn(min = 38.dp).padding(horizontal = 7.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp), tint = tint)
            Spacer(Modifier.width(5.dp))
        }
        Text(text, color = tint, fontSize = 14.sp, lineHeight = 18.sp,
            fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
    }
}

@Composable internal fun Tool(
    icon: ImageVector, description: String, color: Color = Ink, caption: String = "",
    modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit
) {
    val tint = if (enabled) color else Grey.copy(alpha = .55f)
    Row(modifier.clip(CircleShape).clickable(enabled = enabled, onClick = onClick)
        .heightIn(min = 38.dp).widthIn(min = 38.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, description, Modifier.size(18.dp), tint)
        if (caption.isNotEmpty()) Text(caption, Modifier.padding(start = 3.dp),
            color = tint, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable internal fun PairButtons(
    left: String, right: String, first: () -> Unit, second: () -> Unit
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Button(left, modifier = Modifier.weight(1f), onClick = first)
        Button(right, modifier = Modifier.weight(1f), onClick = second)
    }
}

@Composable internal fun Field(
    hint: String, value: String, multiline: Boolean = false, number: Boolean = false,
    onDone: (() -> Unit)? = null, onChange: (String) -> Unit
) {
    val focus = LocalFocusManager.current
    val keyboardAction = { focus.clearFocus(); onDone?.invoke() }
    BasicTextField(value, onValueChange = onChange, singleLine = !multiline,
        minLines = if (multiline) 3 else 1, maxLines = if (multiline) 6 else 1,
        textStyle = TextStyle(fontSize = 15.sp, lineHeight = 21.sp, color = Ink),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(Surface).border(1.dp, Grey.copy(alpha = .45f), RoundedCornerShape(14.dp))
            .heightIn(min = 43.dp).padding(horizontal = 12.dp, vertical = 10.dp),
        cursorBrush = SolidColor(Accent),
        keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Number else KeyboardType.Text,
            imeAction = if (multiline) ImeAction.Default else ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { keyboardAction() }),
        decorationBox = { input ->
            Box {
                if (value.isEmpty()) Text(hint, color = Grey, fontSize = 14.sp, maxLines = 2)
                input()
            }
        })
}

@Composable internal fun WatchWebScaffold(
    host: String, loading: Boolean, error: String?, reloadEnabled: Boolean, onReload: () -> Unit,
    onDismiss: () -> Unit, topBarAction: (@Composable RowScope.() -> Unit)?,
    headerExtraContent: @Composable ColumnScope.() -> Unit, content: @Composable () -> Unit
) {
    BackHandler(onBack = onDismiss)
    // Inscribed rectangle keeps both corners of the real login form reachable.
    Box(Modifier.fillMaxSize().background(Background), contentAlignment = Alignment.Center) {
        CompositionLocalProvider(LocalDensity provides Density(1.42f, 1f)) {
            Row(Modifier.align(Alignment.TopCenter).padding(top = 10.dp).fillMaxWidth(.55f),
                horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                Tool(Icons.Close, "关闭登录页", onClick = onDismiss)
                Text(host, Modifier.weight(1f), fontSize = 12.sp, color = if (loading) Accent else Ink,
                    maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
                Tool(Icons.Refresh, "重载网页", enabled = reloadEnabled, onClick = onReload)
            }
            Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp).height(40.dp),
                verticalAlignment = Alignment.CenterVertically) {
                topBarAction?.invoke(this)
            }
        }
        Column(Modifier.fillMaxWidth(.70f).fillMaxHeight(.70f).clip(RoundedCornerShape(9.dp))) {
            Column(Modifier.heightIn(max = 58.dp).verticalScroll(rememberScrollState())) {
                headerExtraContent()
                if (!error.isNullOrBlank()) Label(error, Red)
            }
            Box(Modifier.fillMaxWidth().weight(1f)) { content() }
        }
    }
}
