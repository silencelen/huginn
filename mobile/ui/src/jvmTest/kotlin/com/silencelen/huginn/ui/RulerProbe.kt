package com.silencelen.huginn.ui

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag

/** The messages before the ruler's stretch, counted whole; 0 while it shows none. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.earlier(): Int = onNodeWithTag(RULER_TAG).fetchSemanticsNode().config.getOrElse(RulerEarlierKey) { 0 }

/** The messages after the ruler's stretch, counted whole; 0 while it shows none. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.newer(): Int = onNodeWithTag(RULER_TAG).fetchSemanticsNode().config.getOrElse(RulerNewerKey) { 0 }

/** The band as drawn, its top and height in pixels; null while it is not drawn. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.band(): Pair<Float, Float>? =
    onNodeWithTag(RULER_TAG).fetchSemanticsNode().config.getOrElseNullable(RulerBandKey) { null }
