package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.example.security.ClipboardHelper
import com.example.ui.theme.JetBrainsMonoFontFamily

internal sealed interface MarkdownBlock {
    data class Thinking(val text: String) : MarkdownBlock
    data class CodeBlock(val language: String, val code: String) : MarkdownBlock
    data class Prose(val text: String) : MarkdownBlock
}

@Composable
fun RichMarkdownMessage(
    rawText: String,
    textColor: Color,
    onCodeCopied: () -> Unit = {},
    onCodeCopyFailed: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val blocks = remember(rawText) { parseMarkdownBlocks(rawText) }
    val context = LocalContext.current

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        blocks.forEach { block ->
            when (block) {
                is MarkdownBlock.Thinking -> {
                    ThinkingCollapsibleCard(thinkingText = block.text)
                }
                is MarkdownBlock.CodeBlock -> {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainerLowest
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 10.dp, end = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = block.language.ifBlank { "code" },
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMonoFontFamily
                                    ),
                                    color = MaterialTheme.colorScheme.primary
                                )
                                IconButton(
                                    onClick = {
                                        ClipboardHelper.copyText(
                                            context = context,
                                            label = "NexusRelay Code",
                                            text = block.code,
                                            isSensitive = false
                                        ).fold(
                                            onSuccess = { onCodeCopied() },
                                            onFailure = { onCodeCopyFailed(it.message ?: "Code zu groß für Zwischenablage.") }
                                        )
                                    },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ContentCopy,
                                        contentDescription = "Codeblock kopieren",
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Text(
                                text = block.code,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = JetBrainsMonoFontFamily
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(10.dp)
                            )
                        }
                    }
                }
                is MarkdownBlock.Prose -> {
                    ProseMarkdownSection(
                        markdown = block.text,
                        textColor = textColor
                    )
                }
            }
        }
    }
}

@Composable
private fun ThinkingCollapsibleCard(thinkingText: String) {
    var expanded by remember { mutableStateOf(false) }

    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Psychology,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (expanded) "Gedankengang ausblenden" else "Gedankengang anzeigen",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            }
            AnimatedVisibility(visible = expanded) {
                Text(
                    text = thinkingText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.88f),
                    modifier = Modifier.padding(start = 10.dp, end = 10.dp, bottom = 10.dp)
                )
            }
        }
    }
}

@Composable
private fun ProseMarkdownSection(
    markdown: String,
    textColor: Color
) {
    val lines = remember(markdown) { markdown.lines() }
    val linkColor = MaterialTheme.colorScheme.primary
    val codeBg = MaterialTheme.colorScheme.surfaceContainerLowest

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        lines.forEach { rawLine ->
            val line = rawLine.trimEnd()
            when {
                line.isBlank() -> {
                    Spacer(Modifier.size(2.dp))
                }
                line.startsWith("### ") -> {
                    Text(
                        text = buildInlineMarkdown(line.removePrefix("### "), linkColor, codeBg),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = textColor
                    )
                }
                line.startsWith("## ") -> {
                    Text(
                        text = buildInlineMarkdown(line.removePrefix("## "), linkColor, codeBg),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = textColor
                    )
                }
                line.startsWith("# ") -> {
                    Text(
                        text = buildInlineMarkdown(line.removePrefix("# "), linkColor, codeBg),
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = textColor
                    )
                }
                line.trimStart().startsWith("- ") || line.trimStart().startsWith("* ") -> {
                    val body = line.trimStart().drop(2)
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "• ",
                            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                            color = textColor
                        )
                        Text(
                            text = buildInlineMarkdown(body, linkColor, codeBg),
                            style = MaterialTheme.typography.bodyLarge,
                            color = textColor,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                line.trimStart().startsWith("> ") -> {
                    val quoteBody = line.trimStart().removePrefix("> ")
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = MaterialTheme.shapes.extraSmall
                    ) {
                        Text(
                            text = buildInlineMarkdown(quoteBody, linkColor, codeBg),
                            style = MaterialTheme.typography.bodyMedium.copy(fontStyle = FontStyle.Italic),
                            color = textColor.copy(alpha = 0.88f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
                else -> {
                    Text(
                        text = buildInlineMarkdown(line, linkColor, codeBg),
                        style = MaterialTheme.typography.bodyLarge,
                        color = textColor
                    )
                }
            }
        }
    }
}

private fun buildInlineMarkdown(
    text: String,
    linkColor: Color,
    inlineCodeBg: Color
): AnnotatedString {
    val tokenRegex = Regex("""(\[([^\]]+)\]\((https?://[^)\s]+)\)|`([^`]+)`|\*\*([^*]+)\*\*|\*([^*]+)\*|(https?://[^\s<>]+))""")
    return buildAnnotatedString {
        var cursor = 0
        for (match in tokenRegex.findAll(text)) {
            if (match.range.first > cursor) {
                append(text.substring(cursor, match.range.first))
            }
            val linkText = match.groups[2]?.value
            val linkUrl = match.groups[3]?.value
            val inlineCode = match.groups[4]?.value
            val boldText = match.groups[5]?.value
            val italicText = match.groups[6]?.value
            val bareUrl = match.groups[7]?.value

            when {
                linkText != null && linkUrl != null -> {
                    withLink(
                        LinkAnnotation.Url(
                            url = linkUrl,
                            styles = TextLinkStyles(
                                style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)
                            )
                        )
                    ) {
                        append(linkText)
                    }
                }
                inlineCode != null -> {
                    withStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            background = inlineCodeBg
                        )
                    ) {
                        append(" $inlineCode ")
                    }
                }
                boldText != null -> {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                        append(boldText)
                    }
                }
                italicText != null -> {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                        append(italicText)
                    }
                }
                bareUrl != null -> {
                    withLink(
                        LinkAnnotation.Url(
                            url = bareUrl,
                            styles = TextLinkStyles(
                                style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)
                            )
                        )
                    ) {
                        append(bareUrl)
                    }
                }
            }
            cursor = match.range.last + 1
        }
        if (cursor < text.length) {
            append(text.substring(cursor))
        }
    }
}

internal fun parseMarkdownBlocks(rawText: String): List<MarkdownBlock> {
    val result = mutableListOf<MarkdownBlock>()
    val thinkRegex = Regex("""<think>(.*?)</think>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))

    var cursor = 0
    for (match in thinkRegex.findAll(rawText)) {
        if (match.range.first > cursor) {
            result += parseCodeBlocks(rawText.substring(cursor, match.range.first))
        }
        val thought = match.groupValues[1].trim()
        if (thought.isNotEmpty()) {
            result += MarkdownBlock.Thinking(thought)
        }
        cursor = match.range.last + 1
    }
    if (cursor < rawText.length) {
        val remaining = rawText.substring(cursor)
        val openThinkIdx = remaining.indexOf("<think>", ignoreCase = true)
        if (openThinkIdx >= 0) {
            if (openThinkIdx > 0) {
                result += parseCodeBlocks(remaining.substring(0, openThinkIdx))
            }
            val partialThought = remaining.substring(openThinkIdx + "<think>".length).trim()
            result += MarkdownBlock.Thinking(partialThought.ifEmpty { "Denkt nach…" })
        } else {
            result += parseCodeBlocks(remaining)
        }
    }
    return result
}

private fun parseCodeBlocks(text: String): List<MarkdownBlock> {
    val result = mutableListOf<MarkdownBlock>()
    val lines = text.lines()
    val proseBuf = StringBuilder()
    val codeBuf = StringBuilder()
    var inCode = false
    var currentLang = ""

    fun flushProse() {
        val prose = proseBuf.toString().trim()
        if (prose.isNotEmpty()) {
            result += MarkdownBlock.Prose(prose)
        }
        proseBuf.clear()
    }

    fun flushCode() {
        val code = codeBuf.toString().trimEnd()
        if (code.isNotEmpty() || currentLang.isNotEmpty()) {
            result += MarkdownBlock.CodeBlock(language = currentLang, code = code)
        }
        codeBuf.clear()
    }

    for (line in lines) {
        val trimmed = line.trim()
        if (!inCode && trimmed.startsWith("```")) {
            val langToken = trimmed.removePrefix("```").trim()
            if (!langToken.contains("```") && langToken.length <= 24 && !langToken.contains(' ')) {
                flushProse()
                inCode = true
                currentLang = langToken
                continue
            }
        } else if (inCode && trimmed == "```") {
            flushCode()
            inCode = false
            currentLang = ""
            continue
        }

        if (inCode) {
            if (codeBuf.isNotEmpty()) codeBuf.append('\n')
            codeBuf.append(line)
        } else {
            if (proseBuf.isNotEmpty()) proseBuf.append('\n')
            proseBuf.append(line)
        }
    }

    if (inCode) {
        flushCode()
    } else {
        flushProse()
    }
    return result
}
