package com.todobom.opennotescanner

import com.todobom.opennotescanner.helpers.AppLocaleHelper
import com.todobom.opennotescanner.helpers.DocumentEnhanceEngine
import com.todobom.opennotescanner.helpers.PdfHelper
import com.todobom.opennotescanner.helpers.ScanFilterMode
import com.todobom.opennotescanner.helpers.StorageHelper
import com.todobom.opennotescanner.helpers.Utils
import com.todobom.opennotescanner.views.TagEditorFragment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OptimizationLogicTest {

    @Test
    fun primaryLanguageSelectionStrictlyFollowsFirstSubtag() {
        assertEquals("zh-CN", AppLocaleHelper.resolveTargetLanguageTag("zh"))
        assertEquals("zh-CN", AppLocaleHelper.resolveTargetLanguageTag("zh-CN"))
        assertEquals("zh-CN", AppLocaleHelper.resolveTargetLanguageTag("zh-SG"))
        assertEquals("zh-CN", AppLocaleHelper.resolveTargetLanguageTag("zh-TW"))
        assertEquals("zh-CN", AppLocaleHelper.resolveTargetLanguageTag("zh-HK"))
        assertEquals("zh-CN", AppLocaleHelper.resolveTargetLanguageTag("zh-MO"))
        assertEquals("zh-CN", AppLocaleHelper.resolveTargetLanguageTag("zh-Hans-CN"))
        assertEquals("zh-CN", AppLocaleHelper.resolveTargetLanguageTag("zh-Hant-TW"))
        assertEquals("zh-CN", AppLocaleHelper.resolveTargetLanguageTag("ZH_TW"))

        assertEquals("en", AppLocaleHelper.resolveTargetLanguageTag("en"))
        assertEquals("en", AppLocaleHelper.resolveTargetLanguageTag("en-US"))
        assertEquals("en", AppLocaleHelper.resolveTargetLanguageTag("en-GB"))
        assertEquals("en", AppLocaleHelper.resolveTargetLanguageTag("ja-JP"))
        assertEquals("en", AppLocaleHelper.resolveTargetLanguageTag("de-DE"))
        assertEquals("en", AppLocaleHelper.resolveTargetLanguageTag(""))
        assertEquals("en", AppLocaleHelper.resolveTargetLanguageTag(null))
    }

    @Test
    fun normalizeFolderAndGroupNamesSafely() {
        assertEquals("OpenNoteScanner", StorageHelper.normalizeFolderName(null))
        assertEquals("OpenNoteScanner", StorageHelper.normalizeFolderName("   "))
        assertEquals("OpenNoteScanner", StorageHelper.normalizeFolderName("Pictures/OpenNoteScanner"))
        assertEquals("MyScans", StorageHelper.normalizeFolderName("/Documents/MyScans/"))
        assertEquals("safe/sub", StorageHelper.normalizeFolderName("../../safe/../sub"))
        assertEquals("Notes_2026", StorageHelper.normalizeFolderName("Notes:2026"))

        assertNull(StorageHelper.sanitizeGroupName("   "))
        assertEquals("租房合同", StorageHelper.sanitizeGroupName("  租房合同  "))
        assertEquals("Contract_2026", StorageHelper.sanitizeGroupName("Contract/2026"))

        assertEquals("", StorageHelper.extractGroupName("Pictures/OpenNoteScanner/", "OpenNoteScanner"))
        assertEquals("租房合同", StorageHelper.extractGroupName("Pictures/OpenNoteScanner/租房合同/", "OpenNoteScanner"))
    }

    @Test
    fun sanitizeTopicAndPdfBaseName() {
        assertNull(StorageHelper.sanitizeTopicPrefix(null))
        assertNull(StorageHelper.sanitizeTopicPrefix("   "))
        assertEquals("Receipt_2026", StorageHelper.sanitizeTopicPrefix("Receipt / 2026"))
        assertEquals("课堂笔记", StorageHelper.sanitizeTopicPrefix("  课堂笔记  "))

        assertEquals("租房合同", PdfHelper.sanitizePdfBaseName("租房合同.pdf"))
        assertTrue(PdfHelper.sanitizePdfBaseName("   ").startsWith("PDF-"))
    }

    @Test
    fun filterModeAndCropCornersHelpersWork() {
        assertEquals(ScanFilterMode.SHADOW_FREE, ScanFilterMode.fromPrefValue("shadow_free"))
        assertEquals(ScanFilterMode.GRAYSCALE, ScanFilterMode.fromPrefValue("grayscale"))
        assertEquals(ScanFilterMode.SHADOW_FREE, ScanFilterMode.fromPrefValue("unknown"))

        assertTrue(DocumentEnhanceEngine.isFullFrame(DocumentEnhanceEngine.fullFrameCorners()))
        assertFalse(DocumentEnhanceEngine.isFullFrame(DocumentEnhanceEngine.defaultMarginCorners()))
    }

    @Test
    fun tagEditorAddsAndRemovesTagsWithoutNullCrash() {
        val tags = arrayOf("rocket", "gift", "tv")
        val added = TagEditorFragment.applyTagStates(null, tags, booleanArrayOf(true, false, true))
        assertEquals("<rocket><tv>", added)

        val removed = TagEditorFragment.applyTagStates(
            "Generated using Open Note Scanner<rocket><tv>",
            tags,
            booleanArrayOf(false, true, true)
        )
        assertEquals("Generated using Open Note Scanner<tv><gift>", removed)
    }

    @Test
    fun parsePositiveFloatHandlesMalformedInput() {
        assertEquals(0f, Utils.parsePositiveFloat(null), 0.0001f)
        assertEquals(0f, Utils.parsePositiveFloat(""), 0.0001f)
        assertEquals(0f, Utils.parsePositiveFloat("abc"), 0.0001f)
        assertEquals(0f, Utils.parsePositiveFloat("-5.2"), 0.0001f)
        assertEquals(1.4142f, Utils.parsePositiveFloat("1.4142"), 0.0001f)
    }
}
