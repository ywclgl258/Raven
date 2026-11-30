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
        '膚' to '肤', '腰' to '腰', '腿' to '腿', '醫' to '医', '院' to '院',
        '軍' to '军', '艦' to '舰', '娘' to '娘', '櫻' to '樱', '華' to '华',
        '對' to '对', '與' to '与', '從' to '从', '開' to '开', '關' to '关',
        '門' to '门', '間' to '间', '時' to '时', '電' to '电', '車' to '车',
        '書' to '书', '經' to '经', '驗' to '验', '優' to '优', '質' to '质',
        '顏' to '颜', '色' to '色', '發' to '发', '育' to '育', '經' to '经',
        '歷' to '历', '傳' to '传', '說' to '说', '記' to '记', '憶' to '忆',
        '夢' to '梦', '魘' to '魇', '覺' to '觉', '醒' to '醒', '淚' to '泪',
        '濕' to '湿', '潤' to '润', '滑' to '滑', '軟' to '软', '硬' to '硬',
        '緊' to '紧', '鬆' to '松', '擴' to '扩', '張' to '张', '開' to '开',
        '閉' to '闭', '監' to '监', '禁' to '禁', '拘' to '拘', '籠' to '笼',
        '鐵' to '铁', '銀' to '银', '金' to '金', '銅' to '铜', '寶' to '宝',
        '貝' to '贝', '財' to '财', '貴' to '贵', '賤' to '贱', '貧' to '贫',
        '窮' to '穷', '富' to '富', '豪' to '豪', '華' to '华', '麗' to '丽',
        '艷' to '艳', '豔' to '艳', '嫵' to '妩', '媚' to '媚', '騷' to '骚',
        '蕩' to '荡', '淫' to '淫', '慾' to '欲', '望' to '望', '癡' to '痴',
        '纏' to '缠', '綿' to '绵', '溫' to '温', '順' to '顺', '從' to '从',
        '歸' to '归', '屬' to '属', '專' to '专', '屬' to '属', '獨' to '独',
        '佔' to '占', '據' to '据', '奪' to '夺', '搶' to '抢', '竊' to '窃',
        '偷' to '偷', '窺' to '窥', '視' to '视', '攝' to '摄', '影' to '影',
        '錄' to '录', '像' to '像', '播' to '播', '放' to '放', '戲' to '戏',
        '劇' to '剧', '場' to '场', '景' to '景', '設' to '设', '定' to '定',
        '繪' to '绘', '師' to '师', '畫' to '画', '集' to '集', '雜' to '杂',
        '誌' to '志', '單' to '单', '行' to '行', '本' to '本', '短' to '短',
        '篇' to '篇', '長' to '长', '全' to '全', '彩' to '彩', '黑' to '黑',
        '線' to '线', '稿' to '稿', '塗' to '涂', '鴉' to '鸦', '無' to '无',
        '字' to '字', '對' to '对', '白' to '白', '台' to '台', '灣' to '湾',
        '港' to '港', '澳' to '澳', '日' to '日', '韓' to '韩', '歐' to '欧',
        '美' to '美', '亞' to '亚', '洲' to '洲', '語' to '语', '翻' to '翻',
        '譯' to '译', '校' to '校', '對' to '对', '嵌' to '嵌', '修' to '修',
    )

    /**
     * Converts common Traditional Chinese characters in [text] to Simplified Chinese.
     * Fast-paths ASCII-only strings with zero allocation.
     */
    fun toSimplified(text: String): String {
        if (text.isEmpty()) return text
        var changed = false
        var out: StringBuilder? = null
        for (i in text.indices) {
            val ch = text[i]
            val mapped = if (ch.code >= 0x3400) TRAD_TO_SIMP[ch] else null
            if (mapped != null && mapped != ch) {
                if (!changed) {
                    changed = true
                    out = StringBuilder(text.length).append(text, 0, i)
                }
                out!!.append(mapped)
            } else if (changed) {
                out!!.append(ch)
            }
        }
        return out?.toString() ?: text
    }
}
