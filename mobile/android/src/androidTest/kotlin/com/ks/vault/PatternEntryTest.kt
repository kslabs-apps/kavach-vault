package com.ks.vault

import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ks.vault.auth.SecretEntry
import com.ks.vault.crypto.SecretKind
import com.ks.vault.version146.PatternChars
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

/** The shared pattern pad in Kavach Vault: the characters a vault's pattern has always had, and its texts. */
@RunWith(AndroidJUnit4::class)
class PatternEntryTest {
    @get:Rule val rule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private var entered: String? = null

    private fun show(language: String): Context {
        val config = Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
        val local = context.createConfigurationContext(config)
        rule.setContent {
            CompositionLocalProvider(LocalContext provides local, LocalResources provides local.resources) {
                SecretEntry(SecretKind.PATTERN, buttonText = "", enabled = true, onSubmit = { entered = String(it) })
            }
        }
        return local
    }

    private fun TouchInjectionScope.dot(i: Int) = Offset(width / 6f * (2 * (i % 3) + 1), height / 6f * (2 * (i / 3) + 1))

    @Test fun aDrawnPatternGivesTheSameCharactersAsBefore() {
        val local = show("en")
        rule.onNodeWithContentDescription(local.getString(R.string.lock_pattern_pad)).performTouchInput {
            down(dot(0)); moveTo(dot(3)); moveTo(dot(6)); moveTo(dot(8)); up()
        }
        rule.runOnIdle { assertEquals("14789", entered) } // 8 (bottom middle) is passed over
    }

    /** Forty drawings of 4 to 9 dots, through any dots in any order: the characters are those that version 1.4.6 made of them. */
    @Test fun manyDrawnPatternsGiveTheCharactersTheyAlwaysHad() {
        val local = show("en")
        repeat(40) { round ->
            val order = (0..8).shuffled(kotlin.random.Random(round)).take(4 + round % 6)
            entered = null
            rule.onNodeWithContentDescription(local.getString(R.string.lock_pattern_pad)).performTouchInput {
                down(dot(order[0]))
                order.drop(1).forEach { moveTo(dot(it)) }
                up()
            }
            rule.runOnIdle { assertEquals("drawn through $order", String(PatternChars.of(PatternChars.drawn(order))), entered) }
        }
    }

    @Test fun thePadIsDescribedInHindi() {
        val local = show("hi")
        rule.onNodeWithContentDescription(local.getString(R.string.lock_pattern_pad)).assertExists()
    }
}
