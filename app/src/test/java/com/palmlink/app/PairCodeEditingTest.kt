package com.palmlink.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.AnnotatedString
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** These are synthetic codes, not live credentials. The actual PairForm is under test. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[34],qualifiers="w360dp-h800dp")
class PairCodeEditingTest {
    @get:Rule val rule=createAndroidComposeRule<ComponentActivity>()
    private val expected="a9d04f2b7c15e8b36f04a2dc9e571bc8"
    private val device=DeviceEntry("测试","100.64.0.7")
    private val submitted=mutableListOf<Pair<String,String>>()
    private val field get()=rule.onNode(hasSetTextAction() and hasText("当次配对码"))
    private fun setup(scan:PairQr?=null) {
        assertEquals(32,expected.length)
        rule.setContent {
            PalmTheme("light") {
                Column(Modifier.fillMaxSize()) {
                    PairForm(device,scan,onConnect={address,code->submitted.add(address to code)})
                }
            }
        }
        field.performClick()
    }
    private fun displayed()=field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text
    // Compose 1.7.6 reports original (not transformed) selection offsets here.
    private fun cursor()=field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
    private fun selectDisplayed(start:Int,end:Int=start) {
        field.performSemanticsAction(SemanticsActions.SetSelection){it(start,end,false)}
        rule.waitForIdle()
    }
    private fun submit(expectedCode:String) {
        rule.onNodeWithText("请求连接").assertIsEnabled().performClick()
        rule.runOnIdle { assertEquals(device.address to expectedCode,submitted.last()) }
    }

    @Test fun renderingOffsetMappingRoundTripsEveryBoundary() {
        for(length in 0..64) {
            val raw=(expected+expected).take(length)
            val visual=PairCodeVisualTransformation.filter(AnnotatedString(raw))
            assertEquals(formatPairCode(raw),visual.text.text)
            for(index in 0..length) {
                val rendered=visual.offsetMapping.originalToTransformed(index)
                assertTrue(rendered in 0..visual.text.length)
                assertEquals(index,visual.offsetMapping.transformedToOriginal(rendered))
            }
            for(index in 0..visual.text.length) {
                val original=visual.offsetMapping.transformedToOriginal(index)
                assertEquals(normalizePairCode(visual.text.text.take(index)).length,original)
            }
        }
        // Already grouped or invalid text is displayed without inserting a second separator.
        for(raw in listOf("ABCD EFGH","abcd-ef12","abcg","a".repeat(65))) {
            val visual=PairCodeVisualTransformation.filter(AnnotatedString(raw))
            assertEquals(raw,visual.text.text)
            for(index in 0..raw.length) {
                assertEquals(index,visual.offsetMapping.originalToTransformed(index))
                assertEquals(index,visual.offsetMapping.transformedToOriginal(index))
            }
        }
    }

    @Test fun individualCharactersRetainOrderAndFinalCursor() {
        setup()
        val snapshots=mutableListOf<Pair<String,TextRange>>()
        for(ch in expected) {
            field.performTextInput(ch.toString())
            rule.waitForIdle()
            snapshots.add(normalizePairCode(displayed()) to cursor())
        }
        // Complete all 32 individual edits before checking the actual submitted payload.
        rule.onNodeWithText("请求连接").assertIsEnabled().performClick()
        rule.runOnIdle {
            assertEquals("exact 32-character input passed to onConnect",device.address to expected,submitted.single())
        }
        snapshots.forEachIndexed { index,(text,selection)->
            assertEquals("prefix after character ${index+1}",expected.take(index+1),text)
            assertEquals("original cursor after character ${index+1}",TextRange(index+1),selection)
        }
    }

    @Test @Config(sdk=[35],qualifiers="w360dp-h800dp")
    fun android15KeyEventsPreserveExactPairingPayload() {
        setup()
        val keys=listOf(Key.Zero,Key.One,Key.Two,Key.Three,Key.Four,Key.Five,Key.Six,Key.Seven,Key.Eight,Key.Nine,
            Key.A,Key.B,Key.C,Key.D,Key.E,Key.F)
        for(ch in expected) {
            field.performKeyInput { pressKey(keys[ch.digitToInt(16)]) }
            rule.waitForIdle()
        }
        submit(expected)
        assertEquals(expected,normalizePairCode(displayed()))
        assertEquals(TextRange(32),cursor())
    }

    @Test fun backspaceAtVisualGroupBoundaryDeletesPreviousDigitAndKeepsCursor() {
        setup(PairQr.parse("palmlink:v1:${device.address}:$expected")!!)
        // Visually the cursor after the first inserted separator is at 5; logically at 4.
        selectDisplayed(5)
        field.performKeyInput { pressKey(Key.Backspace) }
        rule.waitForIdle()
        val removed=expected.removeRange(3,4)
        assertEquals("Backspace across visual separator deletes preceding hex digit",removed,normalizePairCode(displayed()))
        assertEquals(TextRange(3),cursor())
        field.performTextInput("E")
        rule.waitForIdle()
        val edited=expected.replaceRange(3,4,"e")
        assertEquals(edited,normalizePairCode(displayed()))
        assertEquals(TextRange(4),cursor())
        submit(edited)
    }

    @Test fun middleSelectionReplacesOnlySelectedDigitsAcrossGroup() {
        setup(PairQr.parse("palmlink:v1:${device.address}:$expected")!!)
        // Visually select offsets 8..12 spanning the second separator (raw digits 7..10).
        selectDisplayed(8,12)
        field.performTextInput("F")
        field.performTextInput("1")
        field.performTextInput("B")
        rule.waitForIdle()
        val edited=expected.replaceRange(7,10,"f1b")
        assertEquals(edited,normalizePairCode(displayed()))
        assertEquals(TextRange(10),cursor())
        submit(edited)
    }
    @Test fun groupedClipboardButtonFillsCodeWithCursorAtEndAndDoesNotConnect() {
        setup()
        rule.runOnIdle {
            val clipboard=rule.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("fixture",expected.uppercase().chunked(4).joinToString(" - ")))
        }
        rule.onNodeWithText("粘贴配对码").performClick()
        rule.waitForIdle()
        assertEquals(expected,normalizePairCode(displayed()))
        assertEquals(TextRange(32),cursor())
        rule.runOnIdle { assertTrue(submitted.isEmpty()) }
        submit(expected)
    }

    @Test fun pastedGroupingAndMixedCaseStillSubmitExactLowercaseCode() {
        setup()
        field.performTextInput(expected.uppercase().chunked(4).joinToString(" - "))
        assertEquals(expected,normalizePairCode(displayed()))
        submit(expected)
    }

    @Test fun invalidOrOverlongInputDoesNotCallConnect() {
        setup()
        val invalid=expected.replaceRange(13,14,"g")
        invalid.forEach { field.performTextInput(it.toString()) }
        rule.onNodeWithText("请求连接").assertIsNotEnabled()
        rule.runOnIdle { assertTrue(submitted.isEmpty()) }
        field.performTextReplacement(expected+"0")
        rule.onNodeWithText("请求连接").assertIsNotEnabled()
        rule.runOnIdle { assertTrue(submitted.isEmpty()) }
    }

}
