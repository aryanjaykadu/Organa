package com.organa.app.ui

import androidx.compose.ui.draw.clip
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.graphicsLayer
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
                AnimatedContent(targetState = s.tab, label = "tab", transitionSpec = {
                    val dir = if (targetState.ordinal > initialState.ordinal) 1 else -1
                    (slideInHorizontally(spring(dampingRatio = 0.82f, stiffness = 340f)) { it / 5 * dir } + fadeIn(tween(220)) + scaleIn(spring(stiffness = 340f), initialScale = 0.97f)) togetherWith
                        (slideOutHorizontally(tween(200)) { -it / 8 * dir } + fadeOut(tween(160)))
                }) { tab ->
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
    val haptic = rememberHaptics()
    val sevDot = s.eval.triage.sev.let { if (it == "emergency" || it == "urgent") Ink.roseDeep else null }
    val tabs = listOf(Tab.Home to "Home", Tab.Report to "Report", Tab.Talk to "Talk", Tab.Care to "Care")
    // the lit pill slides between tabs on a spring and stretches a little while moving, like a drop of liquid
    val pos by animateFloatAsState(s.tab.ordinal.toFloat(), spring(dampingRatio = 0.68f, stiffness = 420f), label = "pill")
    val stretch = 1f + 0.35f * kotlin.math.abs(pos - kotlin.math.round(pos)) * 2f
    BoxWithConstraints(
        modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp).fillMaxWidth().height(68.dp)
            .glass(RoundedCornerShape(34.dp)).padding(horizontal = 8.dp),
    ) {
        val w = maxWidth / tabs.size
        Box(Modifier.offset(x = w * pos).width(w).fillMaxHeight().padding(vertical = 8.dp, horizontal = 3.dp)
            .graphicsLayer { scaleX = stretch; scaleY = 2f - stretch.coerceAtMost(1.15f) }
            .clip(RoundedCornerShape(24.dp)).background(Ink.lavender.copy(alpha = 0.9f)))
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            tabs.forEach { (tab, label) ->
                val on = s.tab == tab
                val c by animateColorAsState(if (on) Ink.ink else Ink.soft, label = "c")
                Box(Modifier.weight(1f).fillMaxHeight().padding(vertical = 8.dp, horizontal = 3.dp).pressScale(0.9f)
                    .clip(RoundedCornerShape(24.dp))
                    .clickable { if (s.tab != tab) { haptic.segment(); s.tab = tab } }, contentAlignment = Alignment.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(label, style = MaterialTheme.typography.labelLarge, color = c)
                        if (tab == Tab.Care && sevDot != null) { Spacer(Modifier.width(5.dp)); Box(Modifier.size(7.dp).background(sevDot, CircleShape)) }
                    }
                }
            }
        }
    }
}
