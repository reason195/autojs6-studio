package com.autojs6.studio.ui.fields

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autojs6.studio.ui.Palette as P

/** 追踪当前是否有文本输入框获得焦点，供全局快捷键避让 Delete / Ctrl+Z。 */
class TextFocusTracker {
    private val active = mutableSetOf<Any>()
    val hasFocus: Boolean get() = active.isNotEmpty()
    fun setFocused(token: Any, focused: Boolean) {
        if (focused) active += token else active -= token
    }
}

val LocalTextFocusTracker = staticCompositionLocalOf<TextFocusTracker?> { null }

/** 将文本输入框的聚焦生命周期注册到 [LocalTextFocusTracker]，组件销毁时自动清理。 */
@Composable
fun Modifier.trackTextFocus(): Modifier {
    val tracker = LocalTextFocusTracker.current ?: return this
    val token = remember { Any() }
    DisposableEffect(tracker, token) {
        onDispose { tracker.setFocused(token, false) }
    }
    return this.onFocusChanged { tracker.setFocused(token, it.isFocused) }
}

/**
 * 紧凑输入框：柔和圆角 + 聚焦主题色描边 + 舒适留白。
 */
@Composable
fun InlineField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    mono: Boolean = false,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = Int.MAX_VALUE,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    onEditingFinished: (() -> Unit)? = null
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier
            .wrapContentHeight(Alignment.CenterVertically)
            .clip(shape)
            .background(if (focused) P.card else P.codeBg)
            .border(
                width = if (focused) 1.5.dp else 1.dp,
                color = if (focused) P.accent else P.border,
                shape = shape
            )
            .padding(horizontal = 9.dp, vertical = 6.dp)
    ) {
        if (value.isEmpty() && placeholder.isNotEmpty()) {
            Text(
                placeholder,
                fontSize = 12.sp,
                color = P.textDim.copy(alpha = 0.65f),
                maxLines = if (singleLine) 1 else 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = singleLine,
            minLines = minLines,
            maxLines = maxLines,
            visualTransformation = visualTransformation,
            textStyle = TextStyle(
                fontSize = 12.sp,
                color = P.text,
                fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default
            ),
            cursorBrush = SolidColor(P.accent),
            modifier = Modifier
                .fillMaxWidth()
                .trackTextFocus()
                .onFocusChanged { st ->
                    val wasFocused = focused
                    focused = st.isFocused
                    if (wasFocused && !st.isFocused) onEditingFinished?.invoke()
                }
        )
    }
}

/** 现代搜索框：矢量搜索图标 + 聚焦描边 + 一键清空按钮。 */
@Composable
fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(9.dp)
    Row(
        modifier
            .clip(shape)
            .background(if (focused) P.card else P.panelAlt)
            .border(
                width = if (focused) 1.5.dp else 1.dp,
                color = if (focused) P.accent else P.borderSoft,
                shape = shape
            )
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Filled.Search,
            contentDescription = null,
            tint = if (focused) P.accent else P.textDim,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(7.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) {
                Text(
                    placeholder,
                    fontSize = 12.sp,
                    color = P.textDim.copy(alpha = 0.7f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(fontSize = 12.sp, color = P.text),
                cursorBrush = SolidColor(P.accent),
                modifier = Modifier
                    .fillMaxWidth()
                    .trackTextFocus()
                    .onFocusChanged { focused = it.isFocused }
                    .let { if (focusRequester != null) it.focusRequester(focusRequester) else it }
            )
        }
        if (value.isNotEmpty()) {
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = "清空搜索",
                tint = P.textDim,
                modifier = Modifier
                    .size(16.dp)
                    .clip(CircleShape)
                    .clickable { onValueChange("") }
                    .padding(1.dp)
            )
        }
    }
}

/** 紧凑下拉选择框。 */
@Composable
fun DropdownField(
    value: String,
    onSelect: (String) -> Unit,
    items: List<String>,
    modifier: Modifier = Modifier,
    placeholder: String = "选择…",
    labelOf: (String) -> String = { it },
    searchable: Boolean = false,
    searchPlaceholder: String = "搜索…",
    groupOf: ((String) -> String?)? = null,
    groupLabelOf: (String) -> String = { it }
) {
    var expanded by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val visible = if (!searchable) items else {
        val q = query.trim().lowercase()
        if (q.isEmpty()) items else items.filter { labelOf(it).lowercase().contains(q) || it.lowercase().contains(q) }
    }
    val current = items.firstOrNull { it == value }
    val shape = RoundedCornerShape(8.dp)
    Box(modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(P.codeBg)
                .border(1.dp, P.border, shape)
                .clickable { if (items.isNotEmpty()) expanded = true }
                .padding(horizontal = 9.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                if (current != null) labelOf(current)
                else if (value.isNotEmpty()) labelOf(value)
                else placeholder,
                fontSize = 12.sp,
                color = if (current != null || value.isNotEmpty()) P.text else P.textDim.copy(alpha = 0.7f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = P.textDim,
                modifier = Modifier.size(16.dp)
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false; query = "" }
        ) {
            Column(Modifier.widthIn(min = 200.dp)) {
                if (searchable) {
                    InlineField(
                        query,
                        { query = it },
                        placeholder = searchPlaceholder,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                if (visible.isEmpty()) {
                    DropdownMenuItem(
                        text = { Text("无匹配项", fontSize = 12.sp, color = P.textDim) },
                        onClick = {}
                    )
                } else {
                    val grouped = LinkedHashMap<String, MutableList<String>>()
                    if (groupOf == null) {
                        grouped[""] = visible.toMutableList()
                    } else {
                        visible.forEach { item ->
                            grouped.getOrPut(groupOf(item) ?: "") { mutableListOf() }.add(item)
                        }
                    }
                    grouped.forEach { (g, members) ->
                        if (g.isNotEmpty()) {
                            Text(
                                groupLabelOf(g),
                                fontSize = 10.sp,
                                color = P.textDim.copy(alpha = 0.8f),
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
                            )
                        }
                        members.forEach { item ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        labelOf(item),
                                        fontSize = 12.sp,
                                        color = if (item == value) P.accent else P.text,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                onClick = {
                                    expanded = false
                                    query = ""
                                    onSelect(item)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 可编辑下拉：既能点开列表选预置项，也能直接手输自定义值。
 */
@Composable
fun EditableDropdownField(
    value: String,
    onValueChange: (String) -> Unit,
    items: List<String>,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    labelOf: (String) -> String = { it },
    mono: Boolean = false
) {
    var expanded by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(8.dp)
    Column(modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(if (focused) P.card else P.codeBg)
                .border(if (focused) 1.5.dp else 1.dp, if (focused) P.accent else P.border, shape)
                .padding(end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.weight(1f)) {
                if (value.isEmpty() && placeholder.isNotEmpty()) {
                    Text(
                        placeholder,
                        fontSize = 12.sp,
                        color = P.textDim.copy(alpha = 0.65f),
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        fontSize = 12.sp,
                        color = P.text,
                        fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default
                    ),
                    cursorBrush = SolidColor(P.accent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 9.dp, vertical = 6.dp)
                        .trackTextFocus()
                        .onFocusChanged { focused = it.isFocused }
                )
            }
            if (items.isNotEmpty()) {
                Row(
                    Modifier
                        .padding(3.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(P.panelAlt)
                        .clickable { expanded = !expanded }
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("预置", fontSize = 10.5.sp, color = P.accent, fontWeight = FontWeight.Medium)
                    Icon(
                        imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                        contentDescription = null,
                        tint = P.accent,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
        if (expanded) {
            Spacer(Modifier.height(4.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(P.card)
                    .border(1.dp, P.border, RoundedCornerShape(8.dp))
                    .padding(vertical = 4.dp)
            ) {
                items.forEach { item ->
                    Text(
                        labelOf(item).ifEmpty { "（空字符串）" },
                        fontSize = 12.sp,
                        color = if (item == value) P.accent else P.text,
                        fontWeight = if (item == value) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                expanded = false
                                onValueChange(item)
                            }
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                    )
                }
            }
        }
    }
}
