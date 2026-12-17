package com.kingzcheung.xime.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import androidx.compose.ui.text.TextRange

class SettingsSearchTest {
    private fun titles(q: String) = searchSettings(q).map { it.title }

    @Test fun retiredCustomLayoutManagerHasNoSearchDestination() {
        for (query in listOf("布局管理", "自定义布局", "布局排序")) {
            assertTrue(query, searchSettings(query).none { it.target == SEARCH_TARGET_CUSTOM_LAYOUT })
        }
    }

    @Test fun everydayWordsFindTheSwitch() {
        // 长按操作按用户的日常说法可找到。
        assertTrue("长按空格" in titles("长按"))
        assertTrue("数字框自动数字键盘" in titles("验证码"))
        assertTrue("按键效果" in titles("振动"))
    }

    @Test fun englishWordsFindTheAddressFieldSetting() {
        for (query in listOf("网址", "邮箱", "自动英文", "url", "email")) {
            assertTrue(query, "网址、邮箱框自动切英文" in titles(query))
        }
        assertTrue(SettingsSearchIndex.none { it.title == "候选注释内容" })
        assertEquals(SettingsRoutes.LayoutDisplay + "?page=candidates",
            SettingsSearchIndex.single { it.title == "候选注释" }.target)
    }

    /** 11-02 整理：中文输出、拼音纠错、模糊音收进「中文输入」页，英文输入单独一页；搜到的都去那一页。 */
    @Test fun chineseAndEnglishInputItemsOpenTheirOwnPages() {
        val chinese = listOf("候选里显示表情",
            "邻键纠错", "双拼邻键纠错", "模糊音")
        val english = listOf("网址、邮箱框自动切英文", "选词后自动加空格", "标点后自动加空格", "打 @ 时给邮箱后缀")
        for (title in chinese) SettingsSearchIndex.single { it.title == title }.let {
            assertEquals(title, SettingsRoutes.ChineseInput, it.target)
            assertEquals(title, "输入 › 语言与方案 › 中文输入", it.path)
        }
        for (title in english) SettingsSearchIndex.single { it.title == title }.let {
            assertEquals(title, SettingsRoutes.EnglishInput, it.target)
            assertEquals(title, "输入 › 语言与方案 › 英文输入", it.path)
        }
        assertEquals(SettingsRoutes.ChineseInput, settingsJumpEntry("语言与方案 › 中文输入")?.target)
    }

    @Test fun titleMatchesComeFirst() {
        assertEquals("数字位置", titles("数字位置").first())
    }

    @Test fun allTermsMustMatchAndBlankFindsNothing() {
        assertTrue("长按空格" in titles("长按 空格"))
        assertTrue(titles("长按 空格").none { it == "按键效果" })
        assertTrue(titles("   ").isEmpty())
        assertTrue(titles("不存在的设置词").isEmpty())
    }

    @Test fun layoutSubPagesExistAndEveryPageIsSearchable() {
        val pages = LayoutDisplayPages.map { it.first }.toSet()
        val linked = SettingsSearchIndex.mapNotNull { it.target.substringAfter("?page=", "").ifEmpty { null } }.toSet()
        assertEquals(pages, linked)
    }

    /** 新设置树：每项只出现一处，路径都从首页四组之一开始。 */
    @Test fun everySettingLivesInOnePlaceUnderTheNewGroups() {
        val dup = SettingsSearchIndex.groupBy { it.title }.filterValues { it.size > 1 }.keys
        assertTrue("重复：$dup", dup.isEmpty())
        val groups = setOf("输入", "外观", "智能", "系统")
        val stray = SettingsSearchIndex.filter { it.path.substringBefore(" › ") !in groups }.map { it.title }
        assertTrue("不在新分组下：$stray", stray.isEmpty())
    }

    /** 说明里的词、同义说法、语音输入常见的同音错字都能找到。 */
    @Test fun descriptionsSynonymsAndVoiceTypos() {
        assertEquals("触觉反馈模式", titles("触觉反馈").first())
        assertTrue("触觉反馈模式" in titles("震动"))
        assertTrue("按键振动振幅" in titles("震动强度"))
        assertTrue("显示模式" in titles("夜间模式"))
        assertTrue("键盘主题" in titles("配色"))
        assertTrue("卡片显示行数" in titles("剪切板"))
        assertTrue("个人语言资产" in titles("我的短语"))
        assertTrue("语言键切换方式" in titles("地球键"))
        assertTrue("长按空格" in titles("长按"))
    }

    /** 繁体查询仍可搜索保留的设置；输入法输出字形功能已裁剪。 */
    @Test fun traditionalCharactersFindSimplifiedSettings() {
        assertEquals(titles("键盘布局"), titles("鍵盤佈局"))
        assertTrue("键盘布局" in titles("鍵盤佈局"))
        assertEquals(titles("按键效果"), titles("按鍵效果"))
        assertTrue("卡片显示行数" in titles("剪貼板"))
    }

    @Test fun retiredFeaturesHaveNoSearchDestinations() {
        val retired = setOf("繁体输出", "生僻字", "日文汉字", "韩文汉字", "粤语字", "假名方向提示",
            "拂动选字母", "布局管理", "时间日期候选", "打符号名出符号", "希腊字母", "辅助码",
            "数字行", "横竖屏分开记布局", "空格两侧的标点", "逗号键分词", "Shift 键分词",
            "分体键盘", "合并键均匀排布", "长音键", "上滑取消", "液态玻璃", "浅色遮罩",
            "深色遮罩", "用自己的图片", "轮播图片", "图标设置", "按键动效", "键缝动效", "剪贴板图片占用上限",
            "空格上屏联想候选", "连续联想", "单次联想", "无痕模式")
        assertTrue(SettingsSearchIndex.none { it.title in retired })
        for (query in listOf("启用14键", "十四鍵")) {
            assertTrue(query, searchSettings(query).none { it.title == "已安装的方案" })
        }
    }

    /** 词没有连着出现时按相邻两字近似匹配：“候选字号”“按键声音大小”这类自己组的说法。 */
    @Test fun nearMatchesFindSettingsWithoutExactWords() {
        assertEquals("候选字大小", titles("候选字号").first())
        assertTrue("音量大小" in titles("按键声音大小"))
        // 只沾一个字的不算：太宽的近似会把整张列表都翻出来。
        assertTrue(titles("键盘高度调节").size < 5)
    }

    /** 11-01 整理：保留功能和用户自己的说法都能找到；已裁剪功能不再出现在搜索结果中。 */
    @Test fun newFeaturesAndEverydayWordsAreSearchable() {
        assertTrue("中英混输" in titles("中英混打"))
        assertTrue("按键音色" in titles("案件音色"))
        assertTrue("显示模式" in titles("深色"))
        assertTrue("键盘主题" in titles("主题色"))
        assertTrue("关于 Volare" in titles("关于"))
        // 已裁剪模块不再出现在搜索结果中
        assertTrue(titles("OCR").none { it == "拍照识别模型" })
        assertTrue(titles("插件市场").none { it == "插件市场" })
    }

    /** 11-09 反馈：按「取消候选按钮」「关闭候选按钮」找候选栏最左边的取消键，排第一。 */
    @Test fun candidateCancelButtonFoundByOtherWordOrders() {
        for (q in listOf("取消候选按钮", "关闭候选按钮", "候选时取消按钮", "取消候选", "关闭候选", "关闭按钮")) {
            assertEquals(q, "显示 ‹ 取消键", titles(q).first())
        }
        assertEquals("显示 ‹ 取消键", titles("取消联想").first())
        assertEquals("显示 ‹ 取消键", titles("候选栏取消按钮").first())
        assertTrue("键盘尺寸与位置" in titles("单手模式"))
    }

    /** Volare 已裁剪实时字幕/无障碍字幕，搜索“字幕”不再返回字幕插件条目。 */
    @Test fun captionSettingsAreTrimmedFromSearch() {
        val found = searchSettings("字幕")
        assertTrue(found.none { it.target == "plugin_settings/com.kingzcheung.xime.plugin.caption" })
    }

    /** 定位的锚点必须真在页面源码里，改了行标题而没改索引会在这里失败。 */
    @Test fun everyAnchorExistsOnItsPage() {
        val dir = java.io.File("src/main/java/com/kingzcheung/xime/ui/settings")
        // 「拼音纠错」里每种纠错一行，标题来自 SpellingPatches.Typo，页面上按它循环画出来。
        val typoTitles = java.io.File("src/main/java/com/kingzcheung/xime/settings/SpellingPatches.kt")
        // 语音转文本页每种语言一组，标题按 "${language.displayName}语音" 拼出来（中文语音、英文语音…）。
        val speechSections = com.kingzcheung.xime.settings.InputLanguage.speech.joinToString("\n") { "\"${it.displayName}语音\"" }
        val source = (dir.listFiles { f -> f.extension == "kt" && f.name != "SettingsSearch.kt" }!! + typoTitles)
            .joinToString("\n") { it.readText() } + "\n" + speechSections
        val missing = SettingsSearchIndex.flatMap { listOfNotNull(it.anchor, it.section) }.distinct()
            .filter { "\"$it\"" !in source }
        assertTrue("页面上找不到：$missing", missing.isEmpty())
    }

    @Test fun focusPrefersTheRowAndFallsBackToItsGroup() {
        val entry = SettingsSearchIndex.first { it.title == "移动光标时振动" }
        // 行此刻不显示（不能移动光标时）：只有组在页面上，组亮。
        SettingsSearchFocus.open(entry)
        val first = SettingsSearchFocus.request!!
        SettingsSearchFocus.register("光标与空格")
        assertTrue(SettingsSearchFocus.claim("光标与空格", first))
        assertNull(SettingsSearchFocus.request)
        // 行和组都在：组让给行，行亮一次后请求清空。
        SettingsSearchFocus.open(entry)
        val second = SettingsSearchFocus.request!!
        SettingsSearchFocus.register("移动光标时振动")
        assertFalse(SettingsSearchFocus.claim("光标与空格", second))
        assertTrue(SettingsSearchFocus.claim("移动光标时振动", second))
        assertFalse(SettingsSearchFocus.claim("移动光标时振动", second))
        SettingsSearchFocus.unregister("光标与空格")
        SettingsSearchFocus.unregister("移动光标时振动")
        // 整页条目不带定位。
        SettingsSearchFocus.open(SettingsSearchIndex.first { it.title == "主题与外观" })
        assertNull(SettingsSearchFocus.request)
    }

    @Test fun composingPinyinIsNotSearched() {
        // 11-11：编码显示在输入框时，没选字的 wu'hen 不能拿去搜。
        assertEquals("", committedSearchText("wu'hen", TextRange(0, 6)))
        assertEquals("无", committedSearchText("无hen", TextRange(1, 4)))
        assertEquals("无痕", committedSearchText("无痕", null))
        assertEquals("无痕", committedSearchText("无痕", TextRange(2, 2)))
        // 输入法给的范围越界也不崩。
        assertEquals("无", committedSearchText("无h", TextRange(1, 9)))
        // 实际搜的词：拼音搜不到就不拿去搜；整段能搜到（别的输入法边拼英文边搜）照旧。
        assertEquals("", searchTextFor("wu'hen", TextRange(0, 6)))
        assertEquals("字号", searchTextFor("字号", null))
        assertTrue(searchSettings("字号").isNotEmpty())
        assertEquals("字号", searchTextFor("字号", TextRange(1, 2)))
    }

    @Test fun `english screen finds settings by the English names it shows`() {
        val english = com.kingzcheung.xime.ui.i18n.UiTranslations.parse(java.io.File("src/main/assets/i18n/en.tsv").readText())
        assertTrue(searchSettings("theme", english = english).any { it.title == "主题与外观" })
        assertTrue(searchSettings("key label", english = english).any { it.title == "按键字号" })
        // 中文照样能搜，没有英文表时英文词搜不到页面标题。
        assertTrue(searchSettings("主题", english = english).any { it.title == "主题与外观" })
        assertFalse(searchSettings("appearance").any { it.title == "主题与外观" })
    }
}
