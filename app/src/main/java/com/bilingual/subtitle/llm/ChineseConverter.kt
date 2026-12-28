package com.bilingual.subtitle.llm

import android.content.Context
import android.util.Log
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * 簡繁轉換器（OpenCC 詞庫，最長詞優先；與 iOS 版 `ChineseConverter.swift` 保持一致）。
 *
 * - 簡 → 繁（台灣標準，同 OpenCC `s2tw`）：依序套用
 *   `CJK_Compatibility_Ideographs` → `STPhrases + STCharacters` → `TWVariantsPhrases + TWVariants`，
 *   避免逐字替換造成詞義錯字（如「头发」→「頭髮」而非「頭發」）。
 * - 繁 → 簡（同 OpenCC `t2s`）：`CJK_Compatibility_Ideographs` → `TSPhrases + TSCharacters`。
 * - 若在單元測試或尚未呼叫 [init] 前使用，會自動退回內建高頻簡轉繁字表，絕不拋出例外。
 */
object ChineseConverter {

    private const val TAG = "ChineseConverter"
    private const val ASSET_DIR = "opencc"

    private data class Lexicon(
        val map: Map<String, String>,
        val maxKeyLength: Int
    )

    private enum class Script {
        TW_HANT,
        HANS
    }

    @Volatile
    private var appContext: Context? = null

    private val chains = ConcurrentHashMap<Script, List<List<Lexicon>>>()
    private val loadLock = Any()
    private val preloadExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "OpenCCPreload").apply { isDaemon = true }
    }

    /** 綁定 Application Context 並在背景預先載入 `s2tw` 詞庫，避免主執行緒卡頓。 */
    fun preload(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        preloadExecutor.execute {
            runCatching {
                ensureChain(Script.TW_HANT, ctx)
            }.onFailure { err ->
                Log.w(TAG, "Failed to preload OpenCC s2tw dictionaries", err)
            }
        }
    }

    /** 轉為台灣標準繁體中文（OpenCC `s2tw`）。 */
    fun toTraditionalTaiwan(text: String): String {
        if (text.isEmpty() || !containsHan(text)) return text
        val ctx = appContext ?: return fallbackConvertS2T(text)
        val chain = ensureChain(Script.TW_HANT, ctx)
        if (chain.isEmpty()) return fallbackConvertS2T(text)
        return applyChain(text, chain)
    }

    /** 轉為簡體中文（OpenCC `t2s`）。 */
    fun toSimplified(text: String): String {
        if (text.isEmpty() || !containsHan(text)) return text
        val ctx = appContext ?: return text
        val chain = ensureChain(Script.HANS, ctx)
        if (chain.isEmpty()) return text
        return applyChain(text, chain)
    }

    private fun ensureChain(script: Script, context: Context): List<List<Lexicon>> {
        chains[script]?.let { return it }
        synchronized(loadLock) {
            chains[script]?.let { return it }
            val normalize = listOfNotNull(loadLexicon(context, "CJK_Compatibility_Ideographs.txt"))
            val built = when (script) {
                Script.TW_HANT -> listOf(
                    normalize,
                    listOfNotNull(
                        loadLexicon(context, "STPhrases.txt"),
                        loadLexicon(context, "STCharacters.txt")
                    ),
                    listOfNotNull(
                        loadLexicon(context, "TWVariantsPhrases.txt"),
                        loadLexicon(context, "TWVariants.txt")
                    )
                ).filter { it.isNotEmpty() }

                Script.HANS -> listOf(
                    normalize,
                    listOfNotNull(
                        loadLexicon(context, "TSPhrases.txt"),
                        loadLexicon(context, "TSCharacters.txt")
                    )
                ).filter { it.isNotEmpty() }
            }
            if (built.isNotEmpty()) {
                chains[script] = built
            }
            return built
        }
    }

    private fun loadLexicon(context: Context, fileName: String): Lexicon? {
        return runCatching {
            val map = HashMap<String, String>(4096)
            var maxLen = 0
            context.assets.open("$ASSET_DIR/$fileName").use { stream ->
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).useLines { lines ->
                    lines.forEach { line ->
                        if (line.isEmpty() || line[0] == '#') return@forEach
                        val tab = line.indexOf('\t')
                        if (tab <= 0 || tab >= line.length - 1) return@forEach
                        val key = line.substring(0, tab)
                        val rest = line.substring(tab + 1)
                        val space = rest.indexOf(' ')
                        val firstVal = if (space > 0) rest.substring(0, space) else rest
                        if (firstVal.isNotEmpty() && !map.containsKey(key)) {
                            map[key] = firstVal
                            if (key.length > maxLen) {
                                maxLen = key.length
                            }
                        }
                    }
                }
            }
            Lexicon(map = map, maxKeyLength = maxLen)
        }.onFailure { err ->
            Log.w(TAG, "Missing OpenCC asset $ASSET_DIR/$fileName: ${err.message}")
        }.getOrNull()
    }

    private fun applyChain(text: String, chain: List<List<Lexicon>>): String {
        var current = text
        for (step in chain) {
            current = applyStep(current, step)
        }
        return current
    }

    private fun applyStep(input: String, step: List<Lexicon>): String {
        val len = input.length
        val out = StringBuilder(len)
        var i = 0
        while (i < len) {
            val ch = input[i]
            if (!isHanChar(ch)) {
                out.append(ch)
                i++
                continue
            }
            var matchedValue: String? = null
            var matchedLen = 0
            for (lex in step) {
                val maxTry = minOf(lex.maxKeyLength, len - i)
                var tryLen = maxTry
                while (tryLen > 0) {
                    val sub = input.substring(i, i + tryLen)
                    val v = lex.map[sub]
                    if (v != null) {
                        matchedValue = v
                        matchedLen = tryLen
                        break
                    }
                    tryLen--
                }
                if (matchedValue != null) break
            }
            if (matchedValue != null) {
                out.append(matchedValue)
                i += matchedLen
            } else {
                out.append(ch)
                i++
            }
        }
        return out.toString()
    }

    private fun isHanChar(ch: Char): Boolean {
        val code = ch.code
        return (code in 0x3400..0x4DBF) || (code in 0x4E00..0x9FFF) || (code in 0xF900..0xFAFF)
    }

    private fun containsHan(text: String): Boolean {
        for (i in 0 until text.length) {
            if (isHanChar(text[i])) return true
        }
        return false
    }

    // =========================================================================
    // 無 Context 時（例如純 JVM 單元測試）使用的零依賴簡轉繁備援表
    // =========================================================================

    private const val FALLBACK_SIMP =
        "这说们来个时为么吗还关请铁车电视机开欢谢对错觉应经现实连线听话语译简体" +
            "钱块贵热馆饭厅确计网软买卖远边刚给发样东间题虽兴认习医银场单饮鱼鸡饺" +
            "扫据队删图导风脑录载装设声试败继马钟气会产仅众优传伤伦伪儿党兰养兽冻净" +
            "凤凭划刘则创剑剧劝办务动励劲劳势勋卫压厌县参双变叙叠叹启员响唤问营" +
            "严园围国圆圣坚垒报涂备头奋奖妇学宁宝宪宽宾寿届岁岗岛岭峡帅师帐广庄庆" +
            "庙庞废弃张弥弯弹归当彻径忆忧怀态总恋恳恶恼悬惊惨惩惫惭愤愿慑戏战执扩" +
            "扬扰抢护拟拥拦拧拨择挚挥损捡换捣撑摊担挤搁攒没点帮带贴讯号际补课谁让" +
            "许谈调读谨讲评识词诗诚详诉诊证财货质贩贪贫购账贺费资赋赌赏赐赔赖赚赛" +
            "赠赢赶赵趋跃践踊轨轩转轮轰轻较辅辆辈辉输辞辩农进违迟迹适选逊递逻遗遥" +
            "邻郁郑邮酿释针钉钙钢钥钦钩钻铃铅铜铭铺链销锁锅锋锡锦键镜镇长门闪闭闰" +
            "闲闷闹闻阁阅阔阳阴阵阶陆陈险随隐隶难雾顺须顽顾顿颁颂预领颇频颗颜额颠" +
            "颤飘飞饥饰饱饲饼饵饶饿馁馏馒驭驮驯驰驱驳驴驶驻驼驾骂骄骆骇验骏骑骗骚" +
            "骤鲁鲜鲤鲸鸟鸣鸥鸦鸭鸽鸿鹅鹏鹤鹰麦齐齿龄龙龟过议妆"

    private const val FALLBACK_TRAD =
        "這說們來個時為麼嗎還關請鐵車電視機開歡謝對錯覺應經現實連線聽話語譯簡體" +
            "錢塊貴熱館飯廳確計網軟買賣遠邊剛給發樣東間題雖興認習醫銀場單飲魚雞餃" +
            "掃據隊刪圖導風腦錄載裝設聲試敗繼馬鐘氣會產僅眾優傳傷倫偽兒黨蘭養獸凍淨" +
            "鳳憑劃劉則創劍劇勸辦務動勵勁勞勢勳衛壓厭縣參雙變敘疊歎啟員響喚問營" +
            "嚴園圍國圓聖堅壘報塗備頭奮獎婦學寧寶憲寬賓壽屆歲崗島嶺峽帥師帳廣莊慶" +
            "廟龐廢棄張彌彎彈歸當徹徑憶憂懷態總戀懇惡惱懸驚慘懲憊慚憤願懾戲戰執擴" +
            "揚擾搶護擬擁攔擰撥擇摯揮損撿換搗撐攤擔擠擱攢沒點幫帶貼訊號際補課誰讓" +
            "許談調讀謹講評識詞詩誠詳訴診證財貨質販貪貧購賬賀費資賦賭賞賜賠賴賺賽" +
            "贈贏趕趙趨躍踐踴軌軒轉輪轟輕較輔輛輩輝輸辭辯農進違遲跡適選遜遞邏遺遙" +
            "鄰鬱鄭郵釀釋針釘鈣鋼鑰欽鉤鑽鈴鉛銅銘鋪鏈銷鎖鍋鋒錫錦鍵鏡鎮長門閃閉閏" +
            "閒悶鬧聞閣閱闊陽陰陣階陸陳險隨隱隸難霧順須頑顧頓頒頌預領頗頻顆顏額顛" +
            "顫飄飛饑飾飽飼餅餌饒餓餒餾饅馭馱馴馳驅駁驢駛駐駝駕罵驕駱駭驗駿騎騙騷" +
            "驟魯鮮鯉鯨鳥鳴鷗鴉鴨鴿鴻鵝鵬鶴鷹麥齊齒齡龍龜過議妝"

    private val fallbackMap: Map<Char, Char> by lazy {
        val m = HashMap<Char, Char>(FALLBACK_SIMP.length)
        val n = minOf(FALLBACK_SIMP.length, FALLBACK_TRAD.length)
        for (i in 0 until n) {
            m[FALLBACK_SIMP[i]] = FALLBACK_TRAD[i]
        }
        m
    }

    private fun fallbackConvertS2T(text: String): String {
        var s = text.replace("哪里", "哪裡").replace("这里", "這裡").replace("那里", "那裡")
        val sb = StringBuilder(s.length)
        for (ch in s) {
            sb.append(fallbackMap[ch] ?: ch)
        }
        return sb.toString()
    }
}
