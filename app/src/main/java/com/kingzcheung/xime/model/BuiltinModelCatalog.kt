package com.kingzcheung.xime.model

/** Versioned local catalog: downloads go directly to model publishers, without a market request. */
object BuiltinModelCatalog {
    /** CyIME 自己 Release 里的原样转存（许可见该 Release 的 NOTICE-models.txt），海外线路优先。 */
    private const val RELEASE = "https://github.com/Cyletix/CyIME/releases/download/models/"
    const val OCR_MODEL = "ocr-ppocr-v5"
    const val OCR_ENGINE = "ocr-engine"
    const val JAPANESE_DICTIONARY = "japanese-dictionary"
    const val JAPANESE_ENGINE = "japanese-engine"

    val models = CandidateModelCatalog.models + listOf(
        // 拍照识别：PP-OCRv5 mobile 检测和识别模型（PaddlePaddle，RapidAI/RapidOCR v3.9.2 的 ONNX，Apache-2.0，未改动）；
        // 字符表从识别模型元数据原样取出。国内走魔搭（RapidAI 原仓库、CyIME 仓库），海外走 CyIME Release 转存。
        ModelInfo(OCR_MODEL, "拍照识别模型", "拍照识字用。轻量版第一次用时下载，完整版已内置。", ModelCategory.OTHER,
            versions = listOf(ModelVersion(version = "v5-mobile", size = "20.5 MB",
                files = listOf(
                    ModelFile("ch_PP-OCRv5_det_mobile.onnx", "https://www.modelscope.cn/models/RapidAI/RapidOCR/resolve/v3.9.2/onnx/PP-OCRv5/det/ch_PP-OCRv5_det_mobile.onnx", "4d97c44a20d30a81aad087d6a396b08f786c4635742afc391f6621f5c6ae78ae", 4819576L,
                        mirrors = listOf(RELEASE + "ocr-ppocr-v5-det-mobile.onnx", DownloadMirrors.CYIME_MODELSCOPE + "ocr-ppocr-v5-det-mobile.onnx")),
                    ModelFile("ch_PP-OCRv5_rec_mobile.onnx", "https://www.modelscope.cn/models/RapidAI/RapidOCR/resolve/v3.9.2/onnx/PP-OCRv5/rec/ch_PP-OCRv5_rec_mobile.onnx", "5825fc7ebf84ae7a412be049820b4d86d77620f204a041697b0494669b1742c5", 16631306L,
                        mirrors = listOf(RELEASE + "ocr-ppocr-v5-rec-mobile.onnx", DownloadMirrors.CYIME_MODELSCOPE + "ocr-ppocr-v5-rec-mobile.onnx")),
                    // 识别模型自带的字符表，RapidAI 同一版本里有原样的一份 (2026-11-03 核对哈希一致)。
                    ModelFile("ppocrv5-characters.txt", "https://www.modelscope.cn/models/RapidAI/RapidOCR/resolve/v3.9.2/paddle/PP-OCRv5/rec/ch_PP-OCRv5_rec_mobile/ppocrv5_dict.txt", "d1979e9f794c464c0d2e0b70a7fe14dd978e9dc644c0e71f14158cdf8342af1b", 74012L,
                        mirrors = listOf(RELEASE + "ocr-ppocr-v5-characters.txt", DownloadMirrors.CYIME_MODELSCOPE + "ocr-ppocr-v5-characters.txt")),
                )))),
        // 拍照识别引擎：OpenCV 4.12.0 的 libopencv_java4.so，原样取自 Maven 上 org.opencv:opencv:4.12.0 的 AAR（Apache-2.0），
        // 每个 ABI 打成一个 tar.bz2 传到 Release `models` 和魔搭。轻量版不带，第一次拍照识别时和识别模型一起下载；
        // 完整版、离线包仍在安装包里（app/build.gradle.kts）。按这台手机跑的 ABI 选一份（[NativeAbi]）。
        ModelInfo(OCR_ENGINE, "拍照识别引擎", "拍照识字时处理图片（OpenCV）。轻量版第一次用时下载，完整版已内置。", ModelCategory.OTHER,
            versions = listOf(when (NativeAbi.current) {
                "armeabi-v7a" -> ModelVersion(version = "4.12.0", size = "7.4 MB",
                    archiveUrl = RELEASE + "ocr-engine-opencv-4.12.0-armeabi-v7a.tar.bz2", sha256 = "004ac5715c05070d44c3878cedc4b66cc1c32a783eb338c3bb4fbf7e0e1bd3f2",
                    archiveMirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "ocr-engine-opencv-4.12.0-armeabi-v7a.tar.bz2"),
                    files = listOf(ModelFile("libopencv_java4.so", "", "933fe7879c07fe603ce5e0f6a04298fa4b07e553c6dc83744a2779161d47e773", 15622192L)))
                "x86_64" -> ModelVersion(version = "4.12.0", size = "19.7 MB",
                    archiveUrl = RELEASE + "ocr-engine-opencv-4.12.0-x86_64.tar.bz2", sha256 = "e197526bf6b11fa273f2e2c729b46813cb816c76c436fb89e35093e4cf658e3c",
                    archiveMirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "ocr-engine-opencv-4.12.0-x86_64.tar.bz2"),
                    files = listOf(ModelFile("libopencv_java4.so", "", "373e5a25a92bf6a683fecf4d9c73adaf478c04efad10171d865dcf78b242709a", 55830920L)))
                "x86" -> ModelVersion(version = "4.12.0", size = "14.0 MB",
                    archiveUrl = RELEASE + "ocr-engine-opencv-4.12.0-x86.tar.bz2", sha256 = "2d1699a1f7ea8f56e5f9b8602b2cf8fa0f0929bc3058a26aaf73a41c4248fb3c",
                    archiveMirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "ocr-engine-opencv-4.12.0-x86.tar.bz2"),
                    files = listOf(ModelFile("libopencv_java4.so", "", "d906a2c418230a79689922000e962a6c1cea95925f430183abf331ab3669bfcc", 41727236L)))
                else -> ModelVersion(version = "4.12.0", size = "8.5 MB",
                    archiveUrl = RELEASE + "ocr-engine-opencv-4.12.0-arm64-v8a.tar.bz2", sha256 = "6a9571b82d6f7fae849a230a0db44e009e8681b611791e00ef3d0c2975ac9eb1",
                    archiveMirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "ocr-engine-opencv-4.12.0-arm64-v8a.tar.bz2"),
                    files = listOf(ModelFile("libopencv_java4.so", "", "144bbc9ad0b0bac4ba58f7d53198aead64379e5314f68200968c703d2c1c14ab", 23465088L)))
            })),
        ModelInfo(JAPANESE_DICTIONARY, "日语词库", "日语转换用的 azooKey 词库（含 Mozc 的人名地名）。", ModelCategory.OTHER,
            versions = listOf(ModelVersion(version = "7776faa0", size = "18.3 MB",
                files = listOf(
                    ModelFile("dictionary.zip", RELEASE + "japanese-dictionary-7776faa0.zip", "0fd3bb8689ee4fde6519d0d12ad4fbc7e000d112be566ddae80499c6cbc7c486", 19213569L,
                        mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "japanese-dictionary-7776faa0.zip")),
                )))),
        // 离线翻译（翻译插件没填 API 时用，translate/OfflineTranslation.kt；引擎 libcytranslate.so 在安装包里）。
        // Mozilla Firefox 翻译模型，取自 storage.googleapis.com/moz-fx-translations-data--303e-prod-translations-data
        // 的 db/models.json（2026-11-08），解压后原样转存到 Release `models` 和魔搭，文件名前加 translate-<方向>-v1-。
        // 中译英：Firefox「Release Android」版 models/zh-en/cjk_retrain_base-memory_cNY_yaJCStGwnTeXgW8A5w，两边共用一个词表。
        ModelInfo("translate-zh-en", "离线翻译 · 中译英", "不联网把中文翻成英文。Mozilla Firefox 的翻译模型。", ModelCategory.OTHER,
            versions = listOf(ModelVersion(version = "v1", size = "52.0 MB",
                files = listOf(
                    ModelFile("model.zhen.intgemm.alphas.bin", RELEASE + "translate-zh-en-v1-model.zhen.intgemm.alphas.bin", "5cd149601802fc8a18124a1c1306144dbbedc058630c4ddb2d53aa76fa9c7c06", 43977787L,
                        mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "translate-zh-en-v1-model.zhen.intgemm.alphas.bin")),
                    ModelFile("vocab.zhen.spm", RELEASE + "translate-zh-en-v1-vocab.zhen.spm", "dff594318ab7d8b7b60b844ab98ebe6b932ae8045fab15235404c787715965b3", 1359697L,
                        mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "translate-zh-en-v1-vocab.zhen.spm")),
                    ModelFile("lex.50.50.zhen.s2t.bin", RELEASE + "translate-zh-en-v1-lex.50.50.zhen.s2t.bin", "8524dd4c93ffd7f0ae7be32f77a7c14fea7cdbbebe34ea6ad0ec368d5ddd8b13", 9219192L,
                        mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "translate-zh-en-v1-lex.50.50.zhen.s2t.bin")),
                )))),
        // 英译中：Firefox「Release」版 models/en-zh/llmaat_finetune10M_qe8_f2_ByQcSxGXQRqGi-UTxYE43g，源、目标各一个词表。
        ModelInfo("translate-en-zh", "离线翻译 · 英译中", "不联网把英文翻成中文。Mozilla Firefox 的翻译模型。", ModelCategory.OTHER,
            versions = listOf(ModelVersion(version = "v1", size = "48.7 MB",
                files = listOf(
                    ModelFile("model.enzh.intgemm.alphas.bin", RELEASE + "translate-en-zh-v1-model.enzh.intgemm.alphas.bin", "ce4486f728641a36269a245248dcb53405e76d96d9eba68dcb4172f29521e092", 42992955L,
                        mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "translate-en-zh-v1-model.enzh.intgemm.alphas.bin")),
                    ModelFile("srcvocab.enzh.spm", RELEASE + "translate-en-zh-v1-srcvocab.enzh.spm", "bd9b65504acc6d9726dd281f7defc2adb7c2c22d0688fe2f84697de25197c8c5", 806952L,
                        mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "translate-en-zh-v1-srcvocab.enzh.spm")),
                    ModelFile("trgvocab.enzh.spm", RELEASE + "translate-en-zh-v1-trgvocab.enzh.spm", "aded6993c36e440284d11cec3f6b8aef9c0e43188a772d80be342a713adf223d", 772004L,
                        mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "translate-en-zh-v1-trgvocab.enzh.spm")),
                    ModelFile("lex.50.50.enzh.s2t.bin", RELEASE + "translate-en-zh-v1-lex.50.50.enzh.s2t.bin", "4a5e5827788060f1d718a8132b69440929387514a045796e9b77f935db68c055", 6506248L,
                        mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "translate-en-zh-v1-lex.50.50.enzh.s2t.bin")),
                )))),
        // 字母逐字上屏的语言（LetterLanguage）的补全词表：不进安装包，开启语言时下载。
        // 源文件在 tools/wordlists（build_words.py 生成，来源见 NOTICE），原样传到 Release `models` 和魔搭。
        ModelInfo("words-es", "西班牙语补全词表", "西班牙语键盘的单词补全，约 4 万个常用词。不打重音也能补全：cancion → canción、ano → año。", ModelCategory.OTHER,
            versions = listOf(ModelVersion(version = "v1", size = "0.34 MB",
                files = listOf(ModelFile("cyime-words-es-v1.txt", RELEASE + "cyime-words-es-v1.txt", "883f448de2eb617dd1e8269d8b3ce6c63a253c08c2b4e7ec9df27cfc606be9cf", 351490L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "cyime-words-es-v1.txt")))))),
        ModelInfo("words-de", "德语补全词表", "德语键盘的单词补全，约 4 万个常用词。不打变音也能补全：uber → über、strasse → Straße。", ModelCategory.OTHER,
            versions = listOf(ModelVersion(version = "v1", size = "0.35 MB",
                files = listOf(ModelFile("cyime-words-de-v1.txt", RELEASE + "cyime-words-de-v1.txt", "0b72230518bd82fe1e19b28f54154b2fdf91d4513c4c87cdec700ed051b2203a", 365973L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "cyime-words-de-v1.txt")))))),
        ModelInfo("words-fr", "法语补全词表", "法语键盘的单词补全，约 4 万个常用词。不打重音也能补全：tres → très、francais → français。", ModelCategory.OTHER,
            versions = listOf(ModelVersion(version = "v1", size = "0.32 MB",
                files = listOf(ModelFile("cyime-words-fr-v1.txt", RELEASE + "cyime-words-fr-v1.txt", "5ed4378b44aecce3afba69f312bbb802f53ede4b8f8c3a941370a9a791b95a19", 339957L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "cyime-words-fr-v1.txt")))))),
        ModelInfo("words-it", "意大利语补全词表", "意大利语键盘的单词补全，约 4 万个常用词。不打重音也能补全：perche → perché、citta → città。", ModelCategory.OTHER,
            versions = listOf(ModelVersion(version = "v1", size = "0.34 MB",
                files = listOf(ModelFile("cyime-words-it-v1.txt", RELEASE + "cyime-words-it-v1.txt", "a746aaaea5d3142fe22dc940cf8f390709242bddbc7a71d4dca67124cfc1d5a2", 356137L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "cyime-words-it-v1.txt")))))),
        ModelInfo("words-ru", "俄语补全词表", "俄语键盘的单词补全，约 4 万个常用词。不打 ё 也能补全：еще → ещё。", ModelCategory.OTHER,
            versions = listOf(ModelVersion(version = "v1", size = "0.62 MB",
                files = listOf(ModelFile("cyime-words-ru-v1.txt", RELEASE + "cyime-words-ru-v1.txt", "7a818abbe5e85670b76cdac369453848c664540122cf33112365eae749728177", 654612L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "cyime-words-ru-v1.txt")))))),
        ModelInfo("words-vi", "越南语补全词表", "越南语键盘的音节补全，约 6 千个常用音节。不打声调也能补全：nguoi → người、duoc → được。", ModelCategory.OTHER,
            versions = listOf(ModelVersion(version = "v1", size = "0.03 MB",
                files = listOf(ModelFile("cyime-words-vi-v1.txt", RELEASE + "cyime-words-vi-v1.txt", "ba0b904e941d1f60826b54a36b8b272aa866bfeec97cd1b2b836636a36b0aa22", 35000L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "cyime-words-vi-v1.txt")))))),
        ModelInfo("words-ms", "马来语补全词表", "马来语键盘的单词补全，约 2 万个常用词。叠词打 kanak- 就补 kanak-kanak，马来语词不够时补英文词。", ModelCategory.OTHER,
            versions = listOf(ModelVersion(version = "v1", size = "0.20 MB",
                files = listOf(ModelFile("cyime-words-ms-v1.txt", RELEASE + "cyime-words-ms-v1.txt", "df3794541aa76d58bdd9bf5cd3e1534b355c6c9eb091bb63879ceb09ed510e64", 199430L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "cyime-words-ms-v1.txt")))))),
        // 日语转换引擎：tools/azookey/build-android.sh 编译的 libCyAzooKey.so（和 tasks-japanese.gradle.kts 登记的哈希相同），
        // 每个 ABI 一个 tar.bz2。Swift 不支持 32 位 x86，那里没有这一项（日语照旧只显示罗马字）。
        // 日语翻译器（jni/cyime_azookey）先找安装包里的，再找这里下载的 files/models/japanese-engine。
    ) + listOfNotNull(if (NativeAbi.current == "x86") null else
        ModelInfo(JAPANESE_ENGINE, "日语转换引擎", "把假名转换成汉字（azooKey）。轻量版装「日语」插件时下载，完整版已内置。", ModelCategory.OTHER,
            versions = listOf(when (NativeAbi.current) {
                "armeabi-v7a" -> ModelVersion(version = "01f5b76a", size = "5.8 MB",
                    archiveUrl = RELEASE + "japanese-engine-azookey-01f5b76a-armeabi-v7a.tar.bz2", sha256 = "67508e978a5f5344fd2df0f729342aa0b364b06ab765052a38ebcf55a53af4c7",
                    archiveMirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "japanese-engine-azookey-01f5b76a-armeabi-v7a.tar.bz2"),
                    files = listOf(ModelFile("libCyAzooKey.so", "", "01f5b76a443b22993de965aa3c4d0eeca67afb1b087451ca9b7bc585cd318f19", 15919728L)))
                "x86_64" -> ModelVersion(version = "6589da41", size = "5.6 MB",
                    archiveUrl = RELEASE + "japanese-engine-azookey-6589da41-x86_64.tar.bz2", sha256 = "ca4dce56918c5b9dfaa289b7a21c8bc71adefc642e7f3b5323a9993ad4b46b6d",
                    archiveMirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "japanese-engine-azookey-6589da41-x86_64.tar.bz2"),
                    files = listOf(ModelFile("libCyAzooKey.so", "", "6589da4104294f49b430b1a65000b6e6a064841298bad6ef9303ebc3518287dc", 17043248L)))
                else -> ModelVersion(version = "16907c1a", size = "5.3 MB",
                    archiveUrl = RELEASE + "japanese-engine-azookey-16907c1a-arm64-v8a.tar.bz2", sha256 = "344037fa37a2cd65cc3005201bcf7e2ca23a51c039f3c7cfc1232590c16180d0",
                    archiveMirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "japanese-engine-azookey-16907c1a-arm64-v8a.tar.bz2"),
                    files = listOf(ModelFile("libCyAzooKey.so", "", "16907c1acf748d8b0b731106fcc65c07d70f72eb04d6a5430718b39604b53b50", 15978288L)))
            })),
    )
}
