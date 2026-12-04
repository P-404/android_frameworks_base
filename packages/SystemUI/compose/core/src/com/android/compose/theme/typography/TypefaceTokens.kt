/*
 * Copyright (C) 2022 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

@file:OptIn(ExperimentalTextApi::class)

package com.android.compose.theme.typography

import android.content.Context
import android.graphics.Typeface
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.AndroidFont
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontLoadingStrategy
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight

internal class TypefaceTokens(typefaceNames: TypefaceNames) {
    companion object {
        val WeightMedium = FontWeight.Medium
        val WeightRegular = FontWeight.Normal
    }

    val brand = systemFontFamily(typefaceNames.brand)
    val plain = systemFontFamily(typefaceNames.plain)

    val displayLargeEmphasized = systemFontFamily("variable-display-large-emphasized", 500)
    val displayMediumEmphasized = systemFontFamily("variable-display-medium-emphasized", 500)
    val displaySmallEmphasized = systemFontFamily("variable-display-small-emphasized", 500)
    val headlineLargeEmphasized = systemFontFamily("variable-headline-large-emphasized", 500)
    val headlineMediumEmphasized = systemFontFamily("variable-headline-medium-emphasized", 500)
    val headlineSmallEmphasized = systemFontFamily("variable-headline-small-emphasized", 500)
    val titleLargeEmphasized = systemFontFamily("variable-title-large-emphasized", 500)
    val titleMediumEmphasized = systemFontFamily("variable-title-medium-emphasized", 600)
    val titleSmallEmphasized = systemFontFamily("variable-title-small-emphasized", 600)
    val bodyLargeEmphasized = systemFontFamily("variable-body-large-emphasized", 500)
    val bodyMediumEmphasized = systemFontFamily("variable-body-medium-emphasized", 500)
    val bodySmallEmphasized = systemFontFamily("variable-body-small-emphasized", 500)
    val labelLargeEmphasized = systemFontFamily("variable-label-large-emphasized", 600)
    val labelMediumEmphasized = systemFontFamily("variable-label-medium-emphasized", 600)
    val labelSmallEmphasized = systemFontFamily("variable-label-small-emphasized", 600)
}

private fun systemFontFamily(name: String, minWeight: Int = 100): FontFamily {
    // Use the resolved typeface as part of the cache key so the same name can follow an overlay
    // change. A font list lets Compose resolve the requested weight, including Bold Text.
    val typeface = Typeface.create(name, Typeface.NORMAL)
    return FontFamily((minWeight..1000 step 100).map { SystemFont(typeface, FontWeight(it)) })
}

private data class SystemFont(val typeface: Typeface, override val weight: FontWeight) :
    AndroidFont(FontLoadingStrategy.Blocking, Loader, FontVariation.Settings()) {
    override val style = FontStyle.Normal

    private object Loader : TypefaceLoader {
        override fun loadBlocking(context: Context, font: AndroidFont): Typeface {
            val systemFont = font as SystemFont
            return Typeface.create(systemFont.typeface, systemFont.weight.weight, false)
        }

        override suspend fun awaitLoad(context: Context, font: AndroidFont): Typeface =
            error("System fonts are loaded synchronously")
    }
}

internal data class TypefaceNames
private constructor(
    val brand: String,
    val plain: String,
) {
    private enum class Config(val configName: String, val default: String) {
        Brand("config_headlineFontFamily", "sans-serif"),
        Plain("config_bodyFontFamily", "sans-serif"),
    }

    companion object {
        fun get(context: Context): TypefaceNames {
            return TypefaceNames(
                brand = getTypefaceName(context, Config.Brand),
                plain = getTypefaceName(context, Config.Plain),
            )
        }

        private fun getTypefaceName(context: Context, config: Config): String {
            return context
                .getString(context.resources.getIdentifier(config.configName, "string", "android"))
                .takeIf { it.isNotEmpty() }
                ?: config.default
        }
    }
}
