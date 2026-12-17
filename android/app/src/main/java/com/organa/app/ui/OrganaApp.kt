package com.organa.app.ui

import androidx.compose.ui.draw.clip
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop

@Composable
fun OrganaApp() {
    OrganaTheme {
        val s: AppState = viewModel()
        if (s.scanning) {
            BackHandler { s.scanning = false }
            ScanScreen(s) { s.scanning = false }
            return@OrganaTheme
        }
        BackHandler(enabled = s.tab != Tab.Home) { s.tab = Tab.Home }
        val backdrop = rememberLayerBackdrop {
            drawRect(Ink.paper)
            drawContent()
        }
        Box(Modifier.fillMaxSize().background(Ink.paper)) {
            // everything on the page is recorded into the backdrop, so the glass bar can refract it
            Box(Modifier.fillMaxSize().layerBackdrop(backdrop)) {
                Crossfade(targetState = s.tab, label = "tab") { tab ->
                    when (tab) {
                        Tab.Home -> HomeScreen(s)
                        Tab.Report -> ReportScreen(s)
                        Tab.Talk -> TalkScreen(s)
                        Tab.Care -> CareScreen(s)
                    }
                }
            }
            CompositionLocalProvider(LocalBackdrop provides backdrop) {
                GlassBar(s, Modifier.align(Alignment.BottomCenter))
            }
        }
    }
}

@Composable
private fun GlassBar(s: AppState, modifier: Modifier) {
    val sevDot = s.eval.triage.sev.let { if (it == "emergency" || it == "urgent") Ink.roseDeep else null }
    Row(
        modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp).fillMaxWidth().height(68.dp)
            .glass(RoundedCornerShape(34.dp)).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        listOf(Tab.Home to "Home", Tab.Report to "Report", Tab.Talk to "Talk", Tab.Care to "Care").forEach { (tab, label) ->
            val on = s.tab == tab
            Box(Modifier.weight(1f).fillMaxHeight().padding(vertical = 8.dp, horizontal = 3.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(if (on) Ink.lavender.copy(alpha = 0.85f) else androidx.compose.ui.graphics.Color.Transparent)
                .clickable { s.tab = tab }, contentAlignment = Alignment.Center) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) Ink.ink else Ink.soft)
                    if (tab == Tab.Care && sevDot != null) { Spacer(Modifier.width(5.dp)); Box(Modifier.size(7.dp).background(sevDot, CircleShape)) }
                }
            }
        }
    }
}
