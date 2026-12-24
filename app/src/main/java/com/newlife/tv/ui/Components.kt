package com.newlife.tv.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardOptions
import coil.compose.AsyncImage

/** Colour themes: name, background, surface, surface 2, accent. */
object Themes {
    data class T(val ar: String, val en: String, val bg: Color, val surface: Color, val surface2: Color, val accent: Color, val gold: Color)
    val all = listOf(
        T("ليلي فيروزي", "Night teal", Color(0xFF070B16), Color(0xFF101828), Color(0xFF1C2638), Color(0xFF00D1B2), Color(0xFFFFB547)),
        T("أحمر سينمائي", "Cinema red", Color(0xFF0B0B0D), Color(0xFF17171B), Color(0xFF24242A), Color(0xFFE50914), Color(0xFFFFC14D)),
        T("أزرق ملكي", "Royal blue", Color(0xFF060B1A), Color(0xFF0E1630), Color(0xFF1A2448), Color(0xFF3D8BFF), Color(0xFFFFC857)),
        T("بنفسجي", "Purple", Color(0xFF0C0716), Color(0xFF181028), Color(0xFF261A3D), Color(0xFFB26BFF), Color(0xFFFFB547)),
        T("ذهبي فاخر", "Luxury gold", Color(0xFF0A0906), Color(0xFF17140D), Color(0xFF262016), Color(0xFFE6B54A), Color(0xFFFFD37A)),
        T("أخضر طبيعي", "Nature green", Color(0xFF06100B), Color(0xFF0E1C15), Color(0xFF182C22), Color(0xFF34D27B), Color(0xFFFFC857)),
        T("وردي", "Pink", Color(0xFF12070E), Color(0xFF20101A), Color(0xFF301A28), Color(0xFFFF5FA2), Color(0xFFFFC857)),
        T("رمادي داكن (AMOLED)", "AMOLED black", Color(0xFF000000), Color(0xFF0D0D0D), Color(0xFF1A1A1A), Color(0xFFFFFFFF), Color(0xFFFFB547)),
    )
    val current: T get() = all[com.newlife.tv.data.ProfileStore.settings.value.theme.coerceIn(0, all.size - 1)]
}

object Palette {
    val Bg: Color get() = Themes.current.bg
    val Surface: Color get() = Themes.current.surface
    val Surface2: Color get() = Themes.current.surface2
    val Accent: Color get() = Themes.current.accent
    val Gold: Color get() = Themes.current.gold
    val Text2 = Color(0xFF9AA4B8)
    val Danger = Color(0xFFFF5A5F)
    val Rec = Color(0xFFFF3B3B)
    /** The chosen item (green); the yellow frame [Gold] only shows where the remote is now. */
    val Sel = Color(0xFF2ECC71)
}

@Composable
fun NewLifeTheme(content: @Composable () -> Unit) {
    // rebuild everything when the colour theme changes
    val theme = com.newlife.tv.data.ProfileStore.settings.collectAsState().value.theme
    androidx.compose.runtime.key(theme) { ThemeBody(content) }
}

@Composable
private fun ThemeBody(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Palette.Accent, onPrimary = Color.Black,
            secondary = Palette.Gold, onSecondary = Color.Black,
            background = Palette.Bg, onBackground = Color.White,
            surface = Palette.Surface, onSurface = Color.White,
            surfaceVariant = Palette.Surface2, onSurfaceVariant = Color.White,
            secondaryContainer = Palette.Surface2, onSecondaryContainer = Color.White,
            error = Palette.Danger,
        ),
        content = content,
    )
}

/** Gold ring around the focused element: essential for remote-control (D-pad) navigation. */
@Composable
fun Modifier.focusRing(shape: Shape = RoundedCornerShape(50)): Modifier {
    var focused by remember { mutableStateOf(false) }
    return this
        .onFocusChanged { focused = it.isFocused || it.hasFocus }
        .border(2.dp, if (focused) Palette.Gold else Color.Transparent, shape)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.tvClick(
    onLongClick: (() -> Unit)? = null,
    onFocus: (() -> Unit)? = null,
    selected: Boolean = false,
    onClick: () -> Unit,
): Modifier {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    return this
        .onFocusChanged {
            val f = it.isFocused || it.hasFocus
            if (f && !focused) onFocus?.invoke()
            focused = f
        }
        .clip(shape)
        .background(if (selected) Palette.Sel.copy(alpha = if (focused) 0.30f else 0.18f) else if (focused) Palette.Surface2 else Color.Transparent)
        // yellow = where the remote is, green = the chosen item
        .border(if (focused) 3.dp else 2.dp, if (focused) Palette.Gold else if (selected) Palette.Sel else Color.Transparent, shape)
        .combinedClickable(onClick = onClick, onLongClick = onLongClick)
}

@Composable
fun NButton(
    text: String,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    danger: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = when {
        danger -> ButtonDefaults.buttonColors(containerColor = Palette.Danger, contentColor = Color.White)
        primary -> ButtonDefaults.buttonColors()
        else -> ButtonDefaults.buttonColors(containerColor = Palette.Surface2, contentColor = Color.White)
    }
    Button(
        onClick = onClick,
        modifier = modifier.focusRing(),
        enabled = enabled,
        colors = colors,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text, maxLines = 1, fontSize = 14.sp)
    }
}

@Composable
fun Logo(url: String, size: Dp, modifier: Modifier = Modifier, fallback: ImageVector = Icons.Filled.Tv) {
    Box(
        modifier.size(size).clip(RoundedCornerShape(8.dp)).background(Palette.Surface2),
        contentAlignment = Alignment.Center,
    ) {
        Icon(fallback, contentDescription = null, tint = Palette.Text2, modifier = Modifier.size(size * 0.5f))
        if (url.isNotBlank()) {
            AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(2.dp))
        }
    }
}

@Composable
fun Field(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    password: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text,
    singleLine: Boolean = true,
    isError: Boolean = false,
    placeholder: String = "",
    onChange: (String) -> Unit,
) {
    // password boxes have an eye button to show / hide what was typed
    var shown by remember { mutableStateOf(false) }
    if (password) {
        Column(modifier) {
            PasswordBox(label, value, Modifier.fillMaxWidth(), shown, keyboard, isError, placeholder, onChange) { shown = !shown }
            // a clear button under the box as well (easy to reach with the TV remote)
            TextButton(onClick = { shown = !shown }, modifier = Modifier.focusRing(RoundedCornerShape(8.dp))) {
                Text(if (shown) "🙈  " + com.newlife.tv.data.L.t("إخفاء كلمة المرور", "Hide password")
                    else "👁  " + com.newlife.tv.data.L.t("إظهار كلمة المرور", "Show password"), color = Palette.Accent, fontSize = 13.sp)
            }
        }
        return
    }
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        placeholder = if (placeholder.isNotEmpty()) ({ Text(placeholder, color = Palette.Text2) }) else null,
        singleLine = singleLine,
        isError = isError,
        visualTransformation = if (password && !shown) PasswordVisualTransformation() else VisualTransformation.None,
        trailingIcon = if (password) ({
            androidx.compose.material3.IconButton(
                onClick = { shown = !shown },
                modifier = Modifier.focusRing(RoundedCornerShape(50)),
            ) {
                Icon(
                    if (shown) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = if (shown) com.newlife.tv.data.L.t("إخفاء كلمة المرور", "Hide password") else com.newlife.tv.data.L.t("إظهار كلمة المرور", "Show password"),
                    tint = if (shown) Palette.Accent else Palette.Text2,
                )
            }
        }) else null,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        modifier = modifier.focusRing(RoundedCornerShape(6.dp)),
    )
}

/** Dots for every character, except the last one while [showLast] (one second after typing it). */
private class LastCharVisible(private val showLast: Boolean) : VisualTransformation {
    override fun filter(text: androidx.compose.ui.text.AnnotatedString): androidx.compose.ui.text.input.TransformedText {
        val n = text.length
        val out = if (n == 0) "" else "•".repeat(n - 1) + (if (showLast) text.text.last().toString() else "•")
        return androidx.compose.ui.text.input.TransformedText(
            androidx.compose.ui.text.AnnotatedString(out), androidx.compose.ui.text.input.OffsetMapping.Identity,
        )
    }

    override fun equals(other: Any?) = other is LastCharVisible && other.showLast == showLast
    override fun hashCode() = showLast.hashCode()
}

@Composable
private fun PasswordBox(
    label: String, value: String, modifier: Modifier, shown: Boolean, keyboard: KeyboardType,
    isError: Boolean, placeholder: String, onChange: (String) -> Unit, onToggle: () -> Unit,
) {
    // the last typed character stays visible for one second, then becomes a dot (like Android)
    var peek by remember { mutableStateOf(false) }
    var lastLen by remember { mutableStateOf(value.length) }
    androidx.compose.runtime.LaunchedEffect(value) {
        val grew = value.length > lastLen
        lastLen = value.length
        if (grew) { peek = true; kotlinx.coroutines.delay(1000); peek = false } else peek = false
    }
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        placeholder = if (placeholder.isNotEmpty()) ({ Text(placeholder, color = Palette.Text2) }) else null,
        singleLine = true,
        isError = isError,
        visualTransformation = if (shown) VisualTransformation.None else LastCharVisible(peek),
        trailingIcon = {
            androidx.compose.material3.IconButton(onClick = onToggle, modifier = Modifier.focusRing(RoundedCornerShape(50))) {
                // the icon shows the current state: open eye = visible, crossed eye = hidden
                Icon(
                    if (shown) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                    contentDescription = null,
                    tint = if (shown) Palette.Accent else Palette.Text2,
                )
            }
        },
        keyboardOptions = KeyboardOptions(keyboardType = if (shown && keyboard == KeyboardType.Password) KeyboardType.Text else keyboard),
        modifier = modifier.focusRing(RoundedCornerShape(6.dp)),
    )
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier.padding(vertical = 8.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
}

@Composable
fun Badge(text: String, color: Color = Palette.Accent) {
    Text(
        text,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(color.copy(alpha = 0.18f)).padding(horizontal = 6.dp, vertical = 2.dp),
        color = color, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

@Composable
fun InfoRow(label: String, value: String) {
    Row(Modifier.padding(vertical = 4.dp)) {
        Text(label, color = Palette.Text2, modifier = Modifier.width(160.dp))
        Text(value, color = Color.White)
    }
}
