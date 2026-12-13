package com.offlinelink.app

import android.text.format.DateUtils
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date

@Composable
internal fun AppIcon(
    @DrawableRes icon: Int,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current
) {
    Icon(painter = painterResource(icon), contentDescription = contentDescription, modifier = modifier, tint = tint)
}

/** Shared screen header: optional back arrow, a title, and trailing actions. */
@Composable
internal fun ScreenBar(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) {
            IconButton(onClick = onBack) { AppIcon(R.drawable.ic_back, "Back") }
        } else {
            Spacer(Modifier.width(12.dp))
        }
        Text(
            title,
            modifier = Modifier.weight(1f).padding(start = 4.dp),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Row(verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

/** Raised card with a soft shadow and a glass-like edge highlight. */
@Composable
internal fun Panel(
    modifier: Modifier = Modifier,
    inset: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    val c = olColors()
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .shadow(elevation = 6.dp, shape = shape, ambientColor = c.shadow, spotColor = c.shadow)
            .clip(shape)
            .background(c.surface)
            .border(width = 1.dp, brush = Brush.verticalGradient(listOf(c.glassEdge, Color.Transparent)), shape = shape)
            .padding(inset),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content
    )
}

/** A tappable row used for navigation lists such as Settings and Devices. */
@Composable
internal fun NavRow(@DrawableRes icon: Int, title: String, subtitle: String, onClick: () -> Unit) {
    val c = olColors()
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
        shape = RoundedCornerShape(20.dp),
        color = c.surface,
        border = BorderStroke(1.dp, c.divider)
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(c.accentSoft), contentAlignment = Alignment.Center) {
                AppIcon(icon, modifier = Modifier.size(20.dp), tint = c.onAccentSoft)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
            }
            AppIcon(R.drawable.ic_chevron, modifier = Modifier.size(20.dp), tint = c.textSecondary)
        }
    }
}

@Composable
internal fun Avatar(name: String, size: Dp = 44.dp, emphasized: Boolean = false) {
    val c = olColors()
    val fill = if (emphasized) c.accentFill else c.accentSoft
    val text = if (emphasized) c.onAccentFill else c.onAccentSoft
    Box(Modifier.size(size).clip(CircleShape).background(fill), contentAlignment = Alignment.Center) {
        Text(
            initials(name),
            color = text,
            fontWeight = FontWeight.SemiBold,
            style = if (size >= 56.dp) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium
        )
    }
}

/** Status is always shown as text next to the colored dot, never by color alone. */
@Composable
internal fun PresenceLabel(online: Boolean, text: String) {
    val c = olColors()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(if (online) c.success else c.outline))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
    }
}

@Composable
internal fun SectionLabel(text: String) {
    Text(
        text,
        modifier = Modifier.padding(top = 4.dp),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = olColors().textSecondary
    )
}

@Composable
internal fun EmptyState(
    @DrawableRes icon: Int,
    title: String,
    body: String,
    action: (@Composable () -> Unit)? = null
) {
    val c = olColors()
    Column(
        Modifier.fillMaxWidth().padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(Modifier.size(56.dp).clip(CircleShape).background(c.accentSoft), contentAlignment = Alignment.Center) {
            AppIcon(icon, modifier = Modifier.size(26.dp), tint = c.onAccentSoft)
        }
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, textAlign = TextAlign.Center)
        if (action != null) {
            Spacer(Modifier.height(4.dp))
            action()
        }
    }
}

@Composable
internal fun IconLine(@DrawableRes icon: Int, text: String) {
    val c = olColors()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AppIcon(icon, modifier = Modifier.size(20.dp), tint = c.textSecondary)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
    }
}

@Composable
internal fun RelayDiagram(people: List<String>) {
    val c = olColors()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        people.forEachIndexed { index, label ->
            if (index > 0) {
                Box(Modifier.width(24.dp).height(2.dp).background(c.accentText.copy(alpha = 0.6f)))
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(c.accentSoft), contentAlignment = Alignment.Center) {
                    AppIcon(
                        if (people.size == 3 && index == 1) R.drawable.ic_relay else R.drawable.ic_person,
                        modifier = Modifier.size(20.dp),
                        tint = c.onAccentSoft
                    )
                }
                Text(label, style = MaterialTheme.typography.labelSmall, color = c.textSecondary)
            }
        }
    }
}

internal fun initials(name: String): String =
    name.trim().split(" ").filter { it.isNotEmpty() }.take(2)
        .joinToString("") { it.first().uppercase() }
        .ifEmpty { "?" }

internal fun routeLabel(reachable: Reachable?): String = when (val hops = reachable?.route?.hops) {
    null -> "Offline"
    1 -> "Online via Bluetooth"
    else -> "Online via $hops hops"
}

/** Clock time for today, date otherwise. */
internal fun formatStamp(millis: Long): String =
    if (DateUtils.isToday(millis)) DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(millis))
    else DateFormat.getDateInstance(DateFormat.SHORT).format(Date(millis))
