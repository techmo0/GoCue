package ru.gocue.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Night = Color(0xFF182C46)
private val Mint = Color(0xFF96E4CC)
private val LightColors = lightColorScheme(
    primary = Color(0xFF126453), onPrimary = Color.White,
    primaryContainer = Color(0xFFD8F3E9), onPrimaryContainer = Color(0xFF143D33),
    secondaryContainer = Color(0xFFDCEAE6), onSecondaryContainer = Color(0xFF173E34),
    background = Color(0xFFF4F6F4), onBackground = Color(0xFF192C35),
    surface = Color.White, onSurface = Color(0xFF192C35),
    onSurfaceVariant = Color(0xFF52645F), outlineVariant = Color(0xFFD8E1DC)
)
private val DarkColors = darkColorScheme(
    primary = Mint, onPrimary = Color(0xFF06372A),
    primaryContainer = Color(0xFF214C41), onPrimaryContainer = Color(0xFFCAEFDE),
    secondaryContainer = Color(0xFF244638), onSecondaryContainer = Color(0xFFBBEAD1),
    background = Color(0xFF121D20), onBackground = Color(0xFFE9F2ED),
    surface = Color(0xFF1F2C2E), onSurface = Color(0xFFE9F2ED),
    onSurfaceVariant = Color(0xFFBBCBC1), outlineVariant = Color(0xFF3D4D48)
)

@Composable
internal fun GoCueTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors, content = content)
}

@Composable
internal fun Wordmark() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        Box(Modifier.size(30.dp).background(Night, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.LocationOn, null, Modifier.size(21.dp), tint = Mint)
        }
        Text("GoCue", fontWeight = FontWeight.Bold, fontSize = 23.sp, letterSpacing = (-1).sp)
    }
}

@Composable
internal fun SummaryCard(count: Int) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Night)) {
        Canvas(Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            val unit = minOf(w * .43f, h * 1.28f)
            val origin = Offset(w - unit * .55f, h * .41f)
            val grid = Color(0xFF344A62)
            listOf(.28f, .52f, .80f).forEach {
                drawCircle(grid, unit * it, origin, style = Stroke(1.dp.toPx()))
            }
            val path = Path().apply {
                moveTo(w - unit * 1.30f, h * 1.02f)
                cubicTo(w - unit * .92f, h * .87f, w - unit * 1.36f, h * .58f, w - unit * .89f, h * .62f)
                cubicTo(w - unit * .53f, h * .66f, w - unit * .82f, h * .34f, origin.x, origin.y)
            }
            drawPath(path, Mint, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round))
            drawCircle(Mint.copy(alpha = .14f), 13.dp.toPx(), origin)
            drawCircle(Mint, 5.dp.toPx(), origin)
            drawCircle(Night, 2.dp.toPx(), origin)
        }
        Column(Modifier.padding(21.dp)) {
            Text("В планах", color = Color(0xFFC1D3D7), style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(5.dp))
            Text(count.toString(), color = Color.White, fontWeight = FontWeight.Bold,
                fontSize = 48.sp, lineHeight = 52.sp, letterSpacing = (-2).sp)
            Text(taskCountLabel(count), color = Mint, fontWeight = FontWeight.Medium)
        }
    }
}

internal fun taskCountLabel(count: Int): String = when {
    count % 100 in 11..14 -> "дел"
    count % 10 == 1 -> "дело"
    count % 10 in 2..4 -> "дела"
    else -> "дел"
}

@Composable
internal fun PageTitle(text: String) {
    Text(text, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, letterSpacing = (-.8).sp)
}

@Composable
internal fun IconTile(icon: ImageVector) {
    Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
    }
}

@Composable
internal fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
internal fun EmptyPanel(icon: ImageVector, title: String, description: String) {
    Panel {
        IconTile(icon)
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        SecondaryText(description)
    }
}

@Composable
internal fun SecondaryText(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
