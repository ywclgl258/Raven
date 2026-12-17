package com.raven.app.core.common

/**
 * Lightweight Traditional -> Simplified Chinese character normalizer for tag matching,
 * blocked-term filtering, and dictionary lookups. Pure JVM and API 24-safe.
 */
object ChineseScriptNormalizer {
    // High-frequency Traditional -> Simplified character pairs common in ACG / site tags.
    private val TRAD_TO_SIMP: Map<Char, Char> = mapOf(
        '觸' to '触', '絲' to '丝', '襪' to '袜', '純' to '纯', '愛' to '爱',
        '後' to '后', '宮' to '宫', '無' to '无', '亂' to '乱', '倫' to '伦',
        '調' to '调', '裏' to '里', '漢' to '汉', '畫' to '画', '獸' to '兽',
        '蘿' to '萝', '偽' to '伪', '雙' to '双', '學' to '学', '體' to '体',
        '陰' to '阴', '莖' to '茎', '壓' to '压', '強' to '强', '奪' to '夺',
        '縛' to '缚', '噴' to '喷', '騎' to '骑', '國' to '国', '頭' to '头',
        '獵' to '猎', '醜' to '丑', '壞' to '坏', '惡' to '恶', '墮' to '堕',
        '襲' to '袭', '癡' to '痴', '脅' to '胁', '貞' to '贞', '馬' to '马',
        '賽' to '赛', '內' to '内', '顏' to '颜', '陽' to '阳', '氣' to '气',
        '華' to '华', '語' to '语', '譯' to '译', '圖' to '图', '錄' to '录',
        '視' to '视', '頻' to '频', '動' to '动', '連' to '连', '載' to '载',
        '結' to '结', '單' to '单', '獨' to '独', '師' to '师', '姊' to '姐',
        '繼' to '继', '婦' to '妇', '媽' to '妈', '護' to '护', '裝' to '装',
        '褲' to '裤', '腳' to '脚', '豐' to '丰', '滿' to '满', '纖' to '纤',
        '細' to '细', '懷' to '怀', '紅' to '红', '髮' to '发', '藍' to '蓝',
        '鏡' to '镜', '輪' to '轮', '姦' to '奸', '場' to '场', '腸' to '肠',
        '龍' to '龙', '靈' to '灵', '殭' to '僵', '屍' to '尸', '維' to '维',
        '風' to '风', '寫' to '写', '實' to '实', '繪' to '绘', '稱' to '称',
        '豎' to '竖', '聲' to '声', '幀' to '帧', '輯' to '辑', '環' to '环',
        '灘' to '滩', '辦' to '办', '禮' to '礼', '萬' to '万', '聖' to '圣',
        '節' to '节', '誕' to '诞', '變' to '变', '轉' to '转', '換' to '换',
        '種' to '种', '類' to '类', '頁' to '页', '冊' to '册', '話' to '话',
        '異' to '异', '戀' to '恋', '熱' to '热', '懸' to '悬', '劇' to '剧',
        '戰' to '战', '鬥' to '斗', '機' to '机', '園' to '园', '刪' to '删',
        '減' to '减', '碼' to '码', '長' to '长', '網' to '网', '開' to '开',
        '檔' to '档', '繩' to '绳', '鎖' to '锁', '鏈' to '链', '寢' to '寝',
        '軌' to '轨', '嬌' to '娇', '恥' to '耻', '藥' to '药', '蟲' to '虫',
        '產' to '产', '腦' to '脑', '處' to '处', '喪' to '丧', '貓' to '猫',
        '豬' to '猪', '鳥' to '鸟', '魚' to '鱼', '鳳' to '凤', '極' to '极',
        '樂' to '乐', '悅' to '悦', '歡' to '欢', '劑' to '剂', '誘' to '诱',
        '飛' to '飞', '眾' to '众', '總' to '总', '編' to '编', '選' to '选',
        '製' to '制', '權' to '权', '點' to '点', '評' to '评', '價' to '价',
        '數' to '数', '據' to '据', '驗' to '验', '覺' to '觉', '聽' to '听',
        '響' to '响', '簡' to '简', '組' to '组', '掃' to '扫', '縮' to '缩',
        '錯' to '错', '誤' to '误', '確' to '确', '際' to '际', '臉' to '脸',
        '膚' to '肤', '醫' to '医', '軍' to '军', '艦' to '舰', '櫻' to '樱',
        '對' to '对', '與' to '与', '從' to '从', '關' to '关', '門' to '门',
        '間' to '间', '時' to '时', '電' to '电', '車' to '车', '書' to '书',
        '經' to '经', '優' to '优', '質' to '质', '發' to '发', '歷' to '历',
        '傳' to '传', '說' to '说', '記' to '记', '憶' to '忆', '夢' to '梦',
        '魘' to '魇', '淚' to '泪', '濕' to '湿', '潤' to '润', '軟' to '软',
        '緊' to '紧', '鬆' to '松', '擴' to '扩', '張' to '张', '閉' to '闭',
        '監' to '监', '籠' to '笼', '鐵' to '铁', '銀' to '银', '銅' to '铜',
        '寶' to '宝', '貝' to '贝', '財' to '财', '貴' to '贵', '賤' to '贱',
        '貧' to '贫', '窮' to '穷', '麗' to '丽', '艷' to '艳', '豔' to '艳',
        '嫵' to '妩', '騷' to '骚', '蕩' to '荡', '慾' to '欲', '纏' to '缠',
        '綿' to '绵', '溫' to '温', '順' to '顺', '歸' to '归', '屬' to '属',
        '專' to '专', '佔' to '占', '搶' to '抢', '竊' to '窃', '窺' to '窥',
        '攝' to '摄', '戲' to '戏', '設' to '设', '雜' to '杂', '誌' to '志',
        '線' to '线', '塗' to '涂', '鴉' to '鸦', '灣' to '湾', '韓' to '韩',
        '歐' to '欧', '亞' to '亚',
    )

    /**
     * Converts common Traditional Chinese characters in [text] to Simplified Chinese.
     * Fast-paths ASCII-only strings with zero allocation.
     */
    fun toSimplified(text: String): String {
        var out: StringBuilder? = null
        for (i in text.indices) {
            val ch = text[i]
            val mapped = if (ch.code >= 0x3400) TRAD_TO_SIMP[ch] else null
            if (mapped != null && out == null) {
                out = StringBuilder(text.length).append(text, 0, i)
            }
            out?.append(mapped ?: ch)
        }
        return out?.toString() ?: text
    }

    /**
     * Simplified -> Traditional is NOT bijective (发/髮, 后/後, 里/裡 ...). This reverse table
     * picks one preferred Traditional form per Simplified character; [SIMP_TO_TRAD_PHRASES]
     * corrects frequent ambiguous compounds. The result is always only one rewrite candidate.
     */
    private val SIMP_TO_TRAD: Map<Char, Char> = run {
        val mutable = HashMap<Char, Char>(TRAD_TO_SIMP.size * 2)
        for ((trad, simp) in TRAD_TO_SIMP) {
            if (trad != simp && !mutable.containsKey(simp)) mutable[simp] = trad
        }
        mutable
    }

    // "simp=trad" pairs, separated by spaces; compounds whose Simplified char maps to several forms.
    private val PHRASE_PAIRS = (
        "头发=頭髮 长发=長髮 短发=短髮 白发=白髮 金发=金髮 黑发=黑髮 红发=紅髮 发色=髮色 发型=髮型 " +
            "后宫=後宮 以后=以後 之后=之後 后面=後面 后来=後來 后悔=後悔 后方=後方 " +
            "里面=裡面 这里=這裡 那里=那裡 心里=心裡 家里=家裡 关系=關係 联系=聯繫 系带=繫帶 " +
            "复杂=複雜 重复=重複 复制=複製 复合=複合 恢复=恢復 回复=回復 " +
            "干净=乾淨 干脆=乾脆 干燥=乾燥 干渴=乾渴 饼干=餅乾 干活=幹活 干部=幹部 树干=樹幹 主干=主幹 " +
            "一只=一隻 两只=兩隻 台湾=臺灣 台风=颱風 面条=麵條 面包=麵包 面粉=麵粉 钟表=鐘錶 手表=手錶 " +
            "放松=放鬆 轻松=輕鬆 松开=鬆開 松树=松樹 " +
            "萝莉=蘿莉 丝袜=絲襪 触手=觸手 调教=調教 纯爱=純愛 无修正=無修正 汉化=漢化 " +
            "漫画=漫畫 动画=動畫 写真=寫真 恋物=戀物 束缚=束縛 兽耳=獸耳 兽人=獸人 女仆=女僕 " +
            "泳装=泳裝 内衣=內衣 内裤=內褲 护士=護士 医生=醫生 老师=老師 学生=學生 " +
            "妈妈=媽媽 魔法=魔法 战场=戰場 战士=戰士 战斗=戰鬥 战争=戰爭 恋爱=戀愛 爱恋=愛戀 爱情=愛情 可爱=可愛 " +
            "视频=視頻 电影=電影 图片=圖片 画廊=畫廊 图库=圖庫 游戏=遊戲 剧情=劇情 剧本=劇本 喜剧=喜劇 悲剧=悲劇 " +
            "读者=讀者 读书=讀書 阅读=閱讀 恶魔=惡魔 邪恶=邪惡 厌恶=厭惡 恶劣=惡劣"
        ).split(' ').map { pair ->
        val split = pair.indexOf('=')
        pair.substring(0, split) to pair.substring(split + 1)
    }

    /**
     * Converts Simplified Chinese characters in [text] to Traditional Chinese.
     * Best-effort: ambiguous compounds come from [PHRASE_PAIRS]; ASCII-only input allocates nothing.
     */
    fun toTraditional(text: String): String {
        if (text.none { it.code >= 0x3400 }) return text
        var result = text
        for ((simp, trad) in PHRASE_PAIRS) {
            if (result.contains(simp)) result = result.replace(simp, trad)
        }
        var out: StringBuilder? = null
        for (i in result.indices) {
            val ch = result[i]
            val mapped = if (ch.code >= 0x3400) SIMP_TO_TRAD[ch] else null
            if (mapped != null && out == null) {
                out = StringBuilder(result.length).append(result, 0, i)
            }
            out?.append(mapped ?: ch)
        }
        return out?.toString() ?: result
    }
}
