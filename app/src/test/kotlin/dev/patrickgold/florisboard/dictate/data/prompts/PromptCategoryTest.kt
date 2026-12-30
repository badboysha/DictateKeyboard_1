/*
 * Copyright (C) 2026 DevEmperor (Dictate)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.dictate.data.prompts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json

/** Panel sections: a prompt written before categories existed is the user's own. */
class PromptCategoryTest {

    @Test
    fun `an uncategorised prompt sits in My Prompts`() {
        val prompt = PromptModel(1, 0, "TG POST", "Write a post.", requiresSelection = true, autoApply = false)
        assertEquals(PromptCategory.MINE, prompt.effectiveCategory)
    }

    @Test
    fun `a categorised prompt keeps its section`() {
        val prompt = PromptModel(
            2, 1, "Fix Grammar", "Fix it.", requiresSelection = true, autoApply = false,
            category = PromptCategory.WRITING,
        )
        assertEquals(PromptCategory.WRITING, prompt.effectiveCategory)
    }

    @Test
    fun `an old backup without a category still reads`() {
        val old = """[{"id":1,"pos":0,"name":"TG NEW","prompt":"News.",""" +
            """"requiresSelection":true,"autoApply":false}]"""
        val prompts = Json.decodeFromString<List<PromptModel>>(old)
        assertEquals(PromptCategory.MINE, prompts.single().effectiveCategory)
    }
}
