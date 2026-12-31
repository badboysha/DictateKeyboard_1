/*
 * Copyright (C) 2026 DevEmperor (Dictate)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.dictate.translate

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.patrickgold.florisboard.FlorisImeService
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.dictate.DictateController
import dev.patrickgold.florisboard.dictate.ui.dictatePanelScrollbar
import dev.patrickgold.florisboard.ime.ImeUiMode
import dev.patrickgold.florisboard.ime.input.LocalInputFeedbackController
import dev.patrickgold.florisboard.ime.keyboard.FlorisImeSizing
import dev.patrickgold.florisboard.ime.keyboard.PanelHeaderButton
import dev.patrickgold.florisboard.ime.text.keyboard.TextKeyData
import dev.patrickgold.florisboard.ime.theme.FlorisImeUi
import dev.patrickgold.florisboard.keyboardManager
import dev.patrickgold.jetpref.datastore.model.collectAsState
import org.florisboard.lib.android.showShortToastSync
import org.florisboard.lib.kotlin.curlyFormat
import org.florisboard.lib.compose.stringRes
import org.florisboard.lib.snygg.ui.SnyggBox
import org.florisboard.lib.snygg.ui.SnyggColumn
import org.florisboard.lib.snygg.ui.SnyggIcon
import org.florisboard.lib.snygg.ui.SnyggRow
import org.florisboard.lib.snygg.ui.SnyggText
import org.florisboard.lib.snygg.ui.rememberSnyggThemeQuery

/** Where the panel sends someone whose Hindi pack is not downloaded yet. */
private const val SETTINGS_PATH = "settings/translation"

/**
 * The Translation panel, in place of the keys at the AI prompts panel's height: the field's text
 * (selected, or whole) translated into the tapped language, in place, then back to the keyboard.
 *
 * Basic Hindi/English runs on the phone; every other card is one AI prompt on the user's own key
 * (see [DictateController.translatePanelText]) — no credit, no premium, no server of ours. The old
 * type-to-translate bar keeps its route as the row under Basic, so live typing translation is not
 * lost to the panel.
 */
@Composable
fun TranslationPanel(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val keyboardManager by context.keyboardManager()
    val prefs by FlorisPreferenceStore
    val accent by prefs.theme.accentColor.collectAsState()
    val scrollState = rememberScrollState()
    // The card whose translation is running: it alone shows the spinner, and the whole panel
    // (back included) waits — a half-finished replace must not race a second tap.
    var busyCode by remember { mutableStateOf<String?>(null) }
    var indianOpen by remember { mutableStateOf(true) }
    var internationalOpen by remember { mutableStateOf(true) }

    fun backToKeyboard() {
        keyboardManager.activeState.imeUiMode = ImeUiMode.TEXT
    }

    fun onPick(language: TranslationPanelLanguages.PanelLanguage) {
        if (busyCode != null) return
        busyCode = language.code
        DictateController.translatePanelText(context, language) { outcome, message ->
            busyCode = null
            when (outcome) {
                DictateController.TranslationPanelOutcome.DONE -> backToKeyboard()
                DictateController.TranslationPanelOutcome.EMPTY ->
                    context.showShortToastSync(R.string.translate__panel_empty)
                DictateController.TranslationPanelOutcome.SAME_LANGUAGE ->
                    context.showShortToastSync(
                        context.getString(R.string.translate__panel_same)
                            .curlyFormat("language" to language.name),
                    )
                DictateController.TranslationPanelOutcome.NEEDS_SETUP -> {
                    context.showShortToastSync(R.string.translate__panel_needs_key)
                    DictateController.openRewordingSetup(context)
                }
                DictateController.TranslationPanelOutcome.PACK_MISSING -> {
                    context.showShortToastSync(
                        context.getString(R.string.translate__missing)
                            .curlyFormat("language" to TranslationLanguageNames.of("hi")),
                    )
                    FlorisImeService.launchSettings(SETTINGS_PATH)
                }
                DictateController.TranslationPanelOutcome.FAILED ->
                    context.showShortToastSync(message ?: context.getString(R.string.translate__failed))
                DictateController.TranslationPanelOutcome.BUSY -> Unit
            }
        }
    }

    SnyggColumn(
        elementName = FlorisImeUi.Media.elementName,
        modifier = modifier
            .fillMaxWidth()
            .height(FlorisImeSizing.panelUiHeight()),
    ) {
        SnyggRow(
            elementName = FlorisImeUi.ClipboardHeader.elementName,
            modifier = Modifier
                .fillMaxWidth()
                .height(FlorisImeSizing.smartbarHeight),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PanelHeaderButton(
                onClick = { if (busyCode == null) backToKeyboard() },
                modifier = Modifier.size(FlorisImeSizing.smartbarHeight),
            ) {
                SnyggIcon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringRes(R.string.action__back),
                    modifier = Modifier.size(FlorisImeSizing.mediaHeaderIconSize),
                )
            }
            SnyggText(
                elementName = FlorisImeUi.ClipboardHeaderText.elementName,
                modifier = Modifier.weight(1f),
                text = stringRes(R.string.translate__panel_title),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(scrollState)
                .dictatePanelScrollbar(scrollState, accent)
                .padding(8.dp),
        ) {
            SectionHeading(
                text = stringRes(R.string.translate__panel_basic),
                expanded = null,
                onToggle = null,
            )
            LanguageGrid(
                languages = TranslationPanelLanguages.byCategory(
                    TranslationPanelLanguages.Category.BASIC,
                ),
                busyCode = busyCode,
                onPick = ::onPick,
            )
            Spacer(modifier = Modifier.height(8.dp))
            TypeToTranslateRow(enabled = busyCode == null) { keyboardManager.openTranslateBar() }

            Spacer(modifier = Modifier.height(10.dp))
            SectionHeading(
                text = stringRes(R.string.translate__panel_indian),
                expanded = indianOpen,
                onToggle = { indianOpen = !indianOpen },
            )
            if (indianOpen) {
                LanguageGrid(
                    languages = TranslationPanelLanguages.byCategory(
                        TranslationPanelLanguages.Category.INDIAN,
                    ),
                    busyCode = busyCode,
                    onPick = ::onPick,
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            SectionHeading(
                text = stringRes(R.string.translate__panel_international),
                expanded = internationalOpen,
                onToggle = { internationalOpen = !internationalOpen },
            )
            if (internationalOpen) {
                LanguageGrid(
                    languages = TranslationPanelLanguages.byCategory(
                        TranslationPanelLanguages.Category.INTERNATIONAL,
                    ),
                    busyCode = busyCode,
                    onPick = ::onPick,
                )
            }
        }
    }
}

/** A section name in the AI prompts panel's heading style; [expanded] adds the fold chevron. */
@Composable
private fun SectionHeading(text: String, expanded: Boolean?, onToggle: (() -> Unit)?) {
    val inputFeedbackController = LocalInputFeedbackController.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onToggle != null) {
                    Modifier.clickable {
                        inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
                        onToggle()
                    }
                } else {
                    Modifier
                },
            )
            .padding(start = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SnyggText(
            elementName = FlorisImeUi.ClipboardHeaderText.elementName,
            modifier = Modifier.weight(1f),
            text = text.uppercase(),
        )
        if (expanded != null) {
            SnyggIcon(
                imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = null,
                modifier = Modifier.size(FlorisImeSizing.mediaHeaderIconSize),
            )
        }
    }
}

/** Two big cards a row, the SendRight grid in this keyboard's own tile theme. */
@Composable
private fun LanguageGrid(
    languages: List<TranslationPanelLanguages.PanelLanguage>,
    busyCode: String?,
    onPick: (TranslationPanelLanguages.PanelLanguage) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        languages.chunked(2).forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                pair.forEach { language ->
                    LanguageCard(
                        language = language,
                        busy = busyCode == language.code,
                        modifier = Modifier.weight(1f),
                        onClick = { onPick(language) },
                    )
                }
                if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun LanguageCard(
    language: TranslationPanelLanguages.PanelLanguage,
    busy: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val style = rememberSnyggThemeQuery(FlorisImeUi.SmartbarActionTile.elementName)
    val prefs by FlorisPreferenceStore
    val accent by prefs.theme.accentColor.collectAsState()
    val inputFeedbackController = LocalInputFeedbackController.current
    SnyggBox(
        elementName = FlorisImeUi.SmartbarActionTile.elementName,
        modifier = modifier.height(52.dp),
        clickAndSemanticsModifier = Modifier.clickable {
            inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
            onClick()
        },
    ) {
        Box(modifier = Modifier.align(Alignment.Center), contentAlignment = Alignment.Center) {
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                    color = style.foreground(),
                )
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = language.name,
                        color = style.foreground(),
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (language.offline) {
                        Text(
                            text = stringRes(R.string.translate__panel_offline),
                            color = accent,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/** The old live bar's route, kept whole under Basic: type, and the translation stands in the field. */
@Composable
private fun TypeToTranslateRow(enabled: Boolean, onClick: () -> Unit) {
    val style = rememberSnyggThemeQuery(FlorisImeUi.SmartbarActionTile.elementName)
    val inputFeedbackController = LocalInputFeedbackController.current
    SnyggBox(
        elementName = FlorisImeUi.SmartbarActionTile.elementName,
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp),
        clickAndSemanticsModifier = Modifier.clickable(enabled = enabled) {
            inputFeedbackController.keyPress(TextKeyData.UNSPECIFIED)
            onClick()
        },
    ) {
        Row(
            modifier = Modifier.align(Alignment.Center),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SnyggIcon(
                imageVector = Icons.Outlined.Translate,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = stringRes(R.string.translate__panel_type),
                color = style.foreground(),
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
