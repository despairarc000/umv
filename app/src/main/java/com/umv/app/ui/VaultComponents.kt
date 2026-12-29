package com.umv.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

internal enum class VaultDestination(val route: String, val label: String) {
    LIBRARY("library", "Library"), FOLLOWING("following", "Following"), STORAGE("storage", "Storage")
}

/** No icon-font dependency. Labels carry the accessible names; glyphs are decorative. */
@Composable
private fun SectionIcon(which: VaultDestination, color: Color) {
    Canvas(Modifier.size(24.dp)) {
        val u = size.width / 24f
        val pen = Stroke(width = 1.8f * u)
        when (which) {
            VaultDestination.LIBRARY -> {
                for (x in listOf(3f, 9f)) drawRoundRect(color, Offset(x*u, 5*u), Size(4*u,15*u), CornerRadius(u,u), style=pen)
                drawLine(color, Offset(16*u,5*u), Offset(20*u,19*u), 2.4f*u)
            }
            VaultDestination.FOLLOWING -> {
                drawCircle(color, 3.4f*u, Offset(9*u,8*u), style=pen)
                val p=Path().apply { moveTo(2*u,20*u); quadraticTo(2*u,13*u,9*u,13*u); quadraticTo(16*u,13*u,16*u,20*u) }
                drawPath(p,color,style=pen)
                drawLine(color,Offset(16*u,8*u),Offset(23*u,8*u),2*u)
                drawLine(color,Offset(19.5f*u,4.5f*u),Offset(19.5f*u,11.5f*u),2*u)
            }
            VaultDestination.STORAGE -> {
                val p=Path().apply { moveTo(2*u,7*u); lineTo(2*u,5*u); lineTo(10*u,5*u); lineTo(12*u,8*u); lineTo(22*u,8*u); lineTo(22*u,19*u); lineTo(2*u,19*u); close() }
                drawPath(p,color,style=pen)
                drawLine(color,Offset(5*u,12*u),Offset(19*u,12*u),1.6f*u)
            }
        }
    }
}

@Composable
internal fun VaultNavigation(route: String, rail: Boolean, onNavigate: (String) -> Unit) {
    val tones = MaterialTheme.colorScheme
    @Composable fun Item(dest: VaultDestination, modifier: Modifier) {
        val selected = route == dest.route
        Column(modifier.selectable(selected, role=Role.Tab, onClick={onNavigate(dest.route)})
            .testTag("umv_tab_${dest.route}").heightIn(min=56.dp).padding(horizontal=2.dp, vertical=5.dp),
            horizontalAlignment=Alignment.CenterHorizontally, verticalArrangement=Arrangement.spacedBy(2.dp)) {
            Box(Modifier.size(54.dp, 28.dp).clip(MaterialTheme.shapes.large)
                .background(if(selected) tones.primaryContainer else Color.Transparent), contentAlignment=Alignment.Center) {
                SectionIcon(dest, if(selected) tones.onPrimaryContainer else tones.onSurfaceVariant)
            }
            Text(dest.label,style=MaterialTheme.typography.labelMedium,
                textAlign=androidx.compose.ui.text.style.TextAlign.Center,
                color=if(selected) tones.onSurface else tones.onSurfaceVariant)
        }
    }
    Surface(color=tones.surfaceContainerLow) {
        if(rail) Column(Modifier.width(98.dp).fillMaxHeight().selectableGroup().padding(top=12.dp), verticalArrangement=Arrangement.spacedBy(8.dp)) {
            VaultDestination.entries.forEach { Item(it, Modifier.fillMaxWidth()) }
        } else Column {
            HorizontalDivider(color=tones.outlineVariant)
            Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .selectableGroup()) {
                VaultDestination.entries.forEach { Item(it, Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
internal fun VaultHeading(kicker: String, title: String, subtitle: String) {
    Column(verticalArrangement=Arrangement.spacedBy(3.dp)) {
        Text(kicker, style=MaterialTheme.typography.labelMedium, color=MaterialTheme.colorScheme.primary)
        Text(title, style=MaterialTheme.typography.headlineMedium, modifier=Modifier.semantics { heading() })
        Text(subtitle, style=MaterialTheme.typography.bodyMedium, color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Static geometry for an actual first read only; no delay, shimmer, animation or image request. */
@Composable
internal fun FirstReadSkeleton(label: String) {
    val tones=MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().testTag("umv_first_read").clearAndSetSemantics { contentDescription=label },
        verticalArrangement=Arrangement.spacedBy(8.dp)) {
        repeat(2) {
            Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(tones.surfaceContainerLow).padding(14.dp),
                verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                Spacer(Modifier.size(40.dp).clip(MaterialTheme.shapes.small).background(tones.surfaceVariant))
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(7.dp)) {
                    Spacer(Modifier.fillMaxWidth(.68f).height(10.dp).clip(MaterialTheme.shapes.small).background(tones.surfaceVariant))
                    Spacer(Modifier.fillMaxWidth(.43f).height(8.dp).clip(MaterialTheme.shapes.small).background(tones.surfaceVariant))
                }
            }
        }
    }
}

@Composable
internal fun StatePanel(title: String, description: String, action: (@Composable () -> Unit)? = null) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text(title,style=MaterialTheme.typography.titleMedium)
            Text(description,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
            action?.invoke()
        }
    }
}

@Composable
internal fun TextBadge(label: String, accent: Boolean = false) {
    val tones=MaterialTheme.colorScheme
    Surface(shape=MaterialTheme.shapes.small, color=if(accent) tones.primaryContainer else tones.surfaceVariant,
        contentColor=if(accent) tones.onPrimaryContainer else tones.onSurfaceVariant) {
        Text(label,Modifier.padding(horizontal=9.dp,vertical=4.dp),style=MaterialTheme.typography.labelMedium)
    }
}
