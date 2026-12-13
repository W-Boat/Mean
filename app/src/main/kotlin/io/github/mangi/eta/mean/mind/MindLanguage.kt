package io.github.mangi.eta.mean.mind

import io.github.mangi.eta.mean.Paper
import kotlinx.serialization.Serializable

internal enum class MindAction { SILENT, CURSOR, SUGGEST, ANSWER }

@Serializable
internal enum class MindIntent {
    NOTE, DISCUSS, MIRROR, CHALLENGE, CONTINUE, RESEARCH, EXECUTE, COMPANION,
    QUESTION, FILE, SCHEDULE, CHAPTER, REMEMBER, FORGET, RECALL, EDIT,
}

@Serializable
internal enum class MindFeedback {
    LIKE, SAMPLE, DISLIKE, DELETE, MORE, VERIFY, REWRITE, REMEMBER, DISMISS,
    ACCEPT, OPEN, TOO_LONG, WRONG_STYLE, WRONG_INTENT, WRONG_FACT,
}

internal data class Wake(val start: Int, val end: Int, val symbol: String, val intent: MindIntent)

internal val gestures = mapOf(
    "@@" to MindIntent.MIRROR, "@!" to MindIntent.CHALLENGE, "@+" to MindIntent.CONTINUE,
    "@?" to MindIntent.RESEARCH, "@/" to MindIntent.EXECUTE, "@~" to MindIntent.COMPANION,
    "@" to MindIntent.DISCUSS,
)

/** Deliberately no prefix shared with Markdown, emoji sequences or feedback tokens. */
internal val wakeAliases = listOf("@", "§", "∴", "◇", "※")

// One independent BMP mark. Keep Markdown, control characters, letters,
// surrogate pairs, full-width operators and feedback punctuation literal.
internal fun validWakeAlias(value: String): Boolean {
    if (value in wakeAliases) return true
    val mark = value.singleOrNull() ?: return false
    return mark.code in 0x2190..0x22ff || mark.code in 0x25a0..0x25ff || mark.code in 0x27c0..0x27ef
}

/** Only the six suffixes can be reassigned. A bare prefix always opens the draft. */
internal fun MindState.wakeIntent(symbol: String): MindIntent? {
    val key = normalize(symbol).let { if (validWakeAlias(alias)) it.replace(alias, "@") else it }
    val default = gestures[key] ?: return null
    return if (key == "@") default else bindings[key]?.takeIf { it in gestures.values } ?: default
}

internal fun wakeAt(text: String, caret: Int, policy: MindState): Wake? {
    val found = wakeAt(text, caret, policy.alias) ?: return null
    return found.copy(intent = policy.wakeIntent(found.symbol) ?: return null)
}

internal fun feedbackSymbol(symbol: String): MindFeedback? = when (symbol) {
    "++" -> MindFeedback.LIKE
    "+++" -> MindFeedback.SAMPLE
    "--" -> MindFeedback.DISLIKE
    "---" -> MindFeedback.DELETE
    "??", "？？" -> MindFeedback.MORE
    "!!", "！！" -> MindFeedback.VERIFY
    "~~" -> MindFeedback.REWRITE
    "^^" -> MindFeedback.REMEMBER
    else -> null
}

private fun normalize(symbol: String) = symbol.replace('＠', '@').replace('？', '?')
    .replace('！', '!').replace('＋', '+').replace('／', '/').replace('～', '~')

private const val sentenceStops = "。！？!?…；;"
private const val quoteEnds = "”’」』\""

/** Recognize only a committed keyboard suffix. IME composition, paste and programmatic
 * changes must be filtered at the input connection, before calling this function. */
internal fun wakeAt(text: String, caret: Int, alias: String = "@"): Wake? {
    if (caret !in 1..text.length) return null
    val suffix = normalize(text.substring((caret - 2).coerceAtLeast(0), caret))
    val two = if (validWakeAlias(alias)) suffix.replace(alias, "@") else suffix
    val symbol = two.takeIf { it in gestures } ?: two.takeLast(1)
    val intent = gestures[symbol] ?: return null
    val start = caret - symbol.length
    val before = text.getOrNull(start - 1)
    if (before != null && !before.isWhitespace() && before !in sentenceStops && before !in quoteEnds && before != '.') return null
    // A literal @ before an existing word can be a mention. Never consume URLs or mail.
    if (text.getOrNull(caret)?.isLetterOrDigit() == true) return null
    val token = text.substring((start - 512).coerceAtLeast(0), start).takeLastWhile { !it.isWhitespace() }
    if (token.contains("://") || token.contains("www.", true) || token.contains('@') || token.contains("](")) return null
    if (before == '.' && token.any { it.isLetter() } && '.' in token.dropLast(1)) return null
    val lineStart = text.lastIndexOf('\n', start - 1) + 1
    if (protectedAt(text, start) || followsSpeech(text, lineStart)) return null
    return Wake(start, caret, symbol, intent)
}

/** Avoid executing quoted prose or code. Fences are read from the real beginning,
 * even when a very long block starts outside the context window. */
internal fun protectedAt(text: String, end: Int): Boolean {
    if (end <= 0) return false
    val lineStart = text.lastIndexOf('\n', end - 1) + 1
    val first = text.substring(lineStart, end)
    if (first.trimStart().startsWith('>') || first.startsWith("    ") || first.startsWith('\t')) return true
    if ('`' in text || '~' in text) {
        var fence = ' '
        var length = 0
        var p = 0
        while (p < end) {
            val lf = text.indexOf('\n', p).let { if (it < 0 || it > end) end else it }
            var i = p
            while (i < minOf(lf, p + 3) && text[i] == ' ') i++
            if (i < lf && (text[i] == '`' || text[i] == '~')) {
                val c = text[i]
                var j = i + 1
                while (j < lf && text[j] == c) j++
                if (j - i >= 3 && (length == 0 || c == fence && j - i >= length && text.substring(j, lf).isBlank())) {
                    if (length == 0) { fence = c; length = j - i } else length = 0
                    if (p == lineStart) return true
                }
            }
            p = lf + 1
        }
        if (length != 0) return true
    }
    var ticks = 0
    var escaped = false
    var quote: Char? = null
    var index = 0
    while (index < first.length) {
        val c = first[index++]
        when {
            escaped -> escaped = false
            c == '\\' -> escaped = true
            c == '`' -> {
                var run = 1
                while (index < first.length && first[index] == c) { index++; run++ }
                if (ticks == 0) ticks = run else if (ticks == run) ticks = 0
            }
            ticks != 0 -> Unit
            c == quote -> quote = null
            quote == null -> quote = when (c) {
                '“' -> '”'
                '‘' -> '’'
                '「' -> '」'
                '『' -> '』'
                '"' -> '"'
                else -> null
            }
        }
    }
    return ticks != 0 || quote != null || escaped
}

private val timeWords = Regex("明天|后天|今晚|今早|今天|下周|下个|周[一二三四五六日天末]|星期|每天|每周|每月|每隔|每日|每年|每个|定时|分钟后|小时后|天后|天之[后内]|[零一二三四五六七八九十两0-9]+(?:点|时|[:：][0-9]{2}|月|号|日)")
private val scheduleAction = Regex("提醒我|帮我|替我|通知我|叫我|推送|汇报|发给我|问问我|再问我|定时任务|设(?:置)?(?:个|一个)?(?:提醒|闹钟)|把这篇|检查一下|来问我|给我看看")
// Match complete time units. Treating 小 and 明 as independent time characters also accepted names.
private val timePrefix = Regex("^(?:小时|星期|分钟|秒钟|时钟|今天|明天|后天|明早|明晚|今晚|今早|今晨|凌晨|早上|上午|中午|下午|晚上|清晨|每隔|每个|[0-9零〇一二三四五六七八九十百两点时分秒钟半刻年月日号天周个每隔下本后早晚末内起从在到再来之前过以及和的：:，,、\\s-])+$")
private val scheduledCondition = Regex("^(?:如果我|当我|要是我).{1,80}(?:天|小时|周|个月).{0,40}(?:提醒|问问|通知)我")
private val scheduleNegation = Regex("不要|不用|不必|别再|别提醒|不会|没让|是否|取消|例如|比如|要是|假设|能不能|我会提醒|他会提醒|她会提醒|原来|说过|答应")
private val scheduleStart = Regex("^(?:如果我|当我|明天|后天|今晚|今早|今天|下周|下个|本周|周[一二三四五六日天末]|星期|每天|每周|每月|每隔|每日|每年|每个|定时|早上|上午|中午|下午|晚上|凌晨|[零一二三四五六七八九十两0-9]|提醒我|叫我|通知我|设(?:置)?(?:个|一个)?(?:定时任务|提醒|闹钟))")
private val instructionPrefix = Regex("^(?:请你|请|麻烦你|麻烦)?(?:帮我|替我|给我|为我)?\\s*")
private val qualifiedChapter = Regex("^(?:新建|开|另开|创建|添加|写|进入|开始)(?:一[篇个])?(?:新章(?:节)?|下一章|下章)|^下一章(?:从这里开始|请给|，?给我|，?帮我)")
private val recall = Regex("^(?:你(?:还)?记得|(?:列出|查看|回顾)(?:我|记忆)|你对我的|我(?:上个?月|上周|以前|曾经|之前)写过|你为什么(?:认为|觉得)我|告诉我你.*(?:偏好|文风|记忆)|我的(?:文风|写作偏好|记忆)(?:是|有)|(?:找到|找找|查找|搜一下|检索|搜索).{0,32}(?:写过|文稿|日记|笔记))")
private val research = Regex("^(?:查一下|查一查|查查|查找|查证|核实|核查|搜一下|搜一搜|搜搜|搜索|联网|检索|调研|全面调查|深入研究|研究一下|调查一下|找一下|找找|对比一下)")
private val action = Regex("^(?:打开|启动|发送|转发|写入日历|创建日程|设置闹钟|运行脚本|执行命令|关闭蓝牙|打开蓝牙|调高音量|调低音量|安排一下)")
private val commandStart = Regex("^(?:请你|请|麻烦你|麻烦|帮我|替我|给我|为我)")
private val quoted = Regex("^[“‘「『\"']|[”’」』\"'](?:她|他|我|.*(?:问道|说道|低声|喃喃))|^(?:摘录|引文|对白|台词|旁白|例如|比如|示例|原文)[：:]|(?:说|问|道)[：:]")
private val rhetorical = Regex("难道|岂|何尝|何必|谁又|谁能|怎么可能|还用问|庸人自扰|不是吗|[?？]{2,}$|[?？][!！]$")
private val questionLead = Regex("为什么|怎么|如何|为何|因何|什么|哪[个些里儿]|是否|有没有|能否|可否|几[个次点天]|多少|[吗么呢]$|^(?:what|who|where|when|why|how|is |are |do |can )", RegexOption.IGNORE_CASE)
private val concern = Regex("难过|好累|很累|好烦|孤独|有点想念|很想念|睡不着|很失落|很焦虑|好开心|有些害怕")
// These signals can invite a *local* second caret. Never promote a personal
// statement into a manual request, even if it sounds addressed to the partner.
private val personalFeeling = Regex(
    "(?:^|[，。！？、,!?\\s])我(?:今天|这几天|突然|忽然|有点|有些|好像|真的|还是|特别|很|好|有点儿|刚才|又|也|真|好想|一直|就|现在|只){0,5}" +
        "(?:想哭|想念|想家|想[他她你]了|撑不住|累|舍不得|不知所措|委屈|松了(?:一口)?气|紧张|开心|高兴|害怕|心里.{0,4}堵|说不出来|想找人(?:说说话|聊聊)|难过|失落|睡不着|孤独|焦虑|想说说话)"
)
private val invite = Regex("^(?:能不能|可不可以|可以|想找你|想和你)?(?:陪我聊聊|陪我说说话|陪我聊一会儿?|听我说说|聊聊天)[吗么呢吧？?！!。\\s]*$")
private val recollection = Regex(
    "^(?:小时候|那时候|那年|那会儿|多年以后|很多年后|直到今天|直到现在)[，,\\s]*我" +
        "|^我(?:忽然|突然|至今|一直|到现在|又|偶尔)?(?:还记得|忘不了|记得那|想起了|想起当年)"
)
private val listenOnly = Regex(
    "^(?:请|麻烦)?(?:你)?(?:现在|今天|这会儿|这次)?(?:就|先|暂时)?(?:别|不用|不必|不要)(?:再|急着)?(?:回答|回复|说话|出声|回应|打断我)" +
        "|^(?:请|麻烦)?(?:你)?(?:只|就|先)?(?:听我说(?:完)?|陪我(?:坐|待|呆)一会儿?)(?:就好|就行|吧)?[。！!…，,\\s]*$" +
        "|^(?:我)?只想(?:让你|请你)听我(?:说|讲)(?:完|一会儿?)?[。！!…\\s]*$"
)
private val reportedSpeech = Regex("(?:说|问|答|喊|道|写|念|叫|嘀咕|低语)[，,:：\\s]*[“‘「『\"]|[?？!！。][”’」』\"]$")
private val introducesSpeech = Regex("(?:说|问|道|写|答|喊|台词|引文|旁白|示例|原文)[：:]$")

internal fun asksForListening(text: String): Boolean = listenOnly.containsMatchIn(text.trim())

/** Keep dialogue introduced on the previous line out of automatic timing.
 * Do not copy the preceding text into the decision or remote context. */
internal fun followsSpeech(text: String, start: Int): Boolean {
    if (start == 0) return false
    val previous = text.substring((start - 1025).coerceAtLeast(0), start - 1).trimEnd()
    if (introducesSpeech.containsMatchIn(previous.substringAfterLast('\n'))) return true
    return previous.lastIndexOf('“') > previous.lastIndexOf('”') ||
        previous.lastIndexOf('「') > previous.lastIndexOf('」') ||
        previous.lastIndexOf('『') > previous.lastIndexOf('』')
}
private val reflection = Regex("我(?:在想|想知道|一直|觉得|认为|怀疑|不认同|很好奇|意识到)|也许|或许|会不会|究竟|到底|意味着|有没有可能|我不同意")
private val falseDirective = Regex("^(?:不要|别|不必|不用|假如|假设|要是|也许|可能|例如|比如|他说|她说|我说|我想象|想象一下)|(?:会怎样|可以吗|是什么意思|应该怎么|该怎么|怎么做)[?？]?$")

internal fun commandOf(raw: String, manual: Boolean = false): MindIntent? {
    val line = raw.trim().removePrefix("@").trimStart()
    if (line.isBlank() || quoted.containsMatchIn(line) || reportedSpeech.containsMatchIn(line)) return null
    if (scheduledCondition.containsMatchIn(line) && !line.contains("不要")) return MindIntent.SCHEDULE
    if (falseDirective.containsMatchIn(line)) return null
    val core = instructionPrefix.replaceFirst(line, "")
    val addressed = manual || commandStart.containsMatchIn(line)
    val timeOnly = scheduleAction.find(core)?.let { match ->
        val preceding = core.take(match.range.first).trim()
        preceding.isBlank() || timePrefix.matches(preceding)
    } == true
    return when {
        (scheduleStart.containsMatchIn(core) || commandStart.containsMatchIn(line)) && !scheduleNegation.containsMatchIn(line) &&
            (timeOnly || core.startsWith("创建定时任务") || commandStart.containsMatchIn(line) && scheduleStart.containsMatchIn(core)) &&
            (scheduleAction.containsMatchIn(line) && timeWords.containsMatchIn(line) || core.startsWith("提醒我") || core.startsWith("创建定时任务")) -> MindIntent.SCHEDULE
        qualifiedChapter.containsMatchIn(core) -> MindIntent.CHAPTER
        core.startsWith("记住") && !core.startsWith("记住了") || core.startsWith("记下我的偏好") -> MindIntent.REMEMBER
        core.startsWith("忘记") && !core.startsWith("忘记了") || core.startsWith("忘掉") || core.startsWith("这段不要记") || core.startsWith("这段话不要记") -> MindIntent.FORGET
        recall.containsMatchIn(core) -> MindIntent.RECALL
        research.containsMatchIn(core) -> MindIntent.RESEARCH
        core.startsWith("反驳我") || core.startsWith("反驳这") || core.startsWith("找出漏洞") || core.startsWith("提出反对意见") -> MindIntent.CHALLENGE
        core.startsWith("模仿我的") || core.startsWith("照我的文风") || core.startsWith("按我的文风") -> MindIntent.MIRROR
        core.startsWith("续写") || core.startsWith("接着写") || core.startsWith("继续写") || core.startsWith("接一句") -> MindIntent.CONTINUE
        editing.containsMatchIn(core) -> MindIntent.EDIT
        addressed && (core.startsWith("聊聊") || core.startsWith("陪我") || core.startsWith("听我说")) -> MindIntent.COMPANION
        addressed && action.containsMatchIn(core) -> MindIntent.EXECUTE
        else -> null
    }
}

private val editing = Regex("^(润色|改写|扩写|缩写|精简|翻译|译成|译为|校对|纠错|改错|修正错别字|压缩成)")
internal val guardedIntents = setOf(MindIntent.SCHEDULE, MindIntent.EXECUTE, MindIntent.CHAPTER,
    MindIntent.REMEMBER, MindIntent.RECALL, MindIntent.FORGET, MindIntent.RESEARCH)

@Serializable
internal enum class Scene(val label: String) {
    NOTE("记录"), QUESTION("独立提问"), THOUGHT("观点与思考"), PROSE("创作"),
    FILE("附件讨论"), FEELING("心情"), OPEN("未完句"), PROTECTED("对白、代码或引用"),
}

internal data class Reading(
    val line: String,
    val instruction: String,
    val scene: Scene,
    val intent: MindIntent,
    val explicit: Boolean,
    val question: Boolean,
    val onlyCursor: Boolean,
    val midSentence: Boolean,
    val authored: Boolean,
    val listening: Boolean = false,
    val commandLike: Boolean = false,
)

internal fun readContext(paper: Paper, instruction: String, symbol: String, hasFiles: Boolean, manual: Boolean,
                         allowCommands: Boolean = false, submitted: Boolean = false,
                         binding: MindIntent? = gestures[normalize(symbol)]): Reading {
    val text = paper.text
    val end = paper.selection.coerceIn(0, text.length)
    val lineStart = text.lastIndexOf('\n', end - 1) + 1
    val start = maxOf(end - 1024, lineStart)
    val authored = paper.origins.none { it.start < end && it.end > start }
    val line = text.substring(start, end).trim()
    val requested = instruction.trim().take(2048)
    val hand = manual || binding != null
    val nextLine = text.indexOf('\n', end).let { if (it < 0) text.length else it }
    val middle = end < nextLine && (end until nextLine).any { !text[it].isWhitespace() }
    val blocked = !authored || middle || start != lineStart || followsSpeech(text, lineStart) ||
        quoted.containsMatchIn(line) || reportedSpeech.containsMatchIn(line) || protectedAt(text, end) ||
        line.startsWith("#") || line.contains("://") || rhetorical.containsMatchIn(line)
    val question = line.length > 1 && line.last() in "?？"
    val complete = line.lastOrNull()?.let { it in sentenceStops || it == '.' || it in quoteEnds } == true
    val scene = when {
        blocked -> Scene.PROTECTED
        hasFiles -> Scene.FILE
        question -> Scene.QUESTION
        paper.book.isBlank() && (personalFeeling.containsMatchIn(line) || concern.containsMatchIn(line) ||
            invite.matches(line) || recollection.containsMatchIn(line)) -> Scene.FEELING
        reflection.containsMatchIn(line) -> Scene.THOUGHT
        paper.book.isNotBlank() -> Scene.PROSE
        !complete && line.length >= 6 -> Scene.OPEN
        else -> Scene.NOTE
    }
    val control = binding?.takeUnless { it == MindIntent.DISCUSS }
    val target = if (hand) requested else line
    val listening = control == MindIntent.COMPANION || control == null &&
        (hand && requested.isNotEmpty() || !hand && !blocked && paper.book.isBlank()) && asksForListening(target)
    // Even a perfect classification of the manuscript confers no authority. Never
    // fall back from an empty submitted instruction to the current line.
    val direct = if (hand && submitted && requested.isNotEmpty()) commandOf(requested, manual = true)
        ?.takeIf { allowCommands || it !in guardedIntents } else null
    val commandLike = !hand && !listening && !blocked && commandOf(line, manual = true) != null
    val intent = if (listening) MindIntent.COMPANION else control ?: direct ?: when {
        hand && !hasFiles && (requested != line || !blocked && paper.book.isBlank()) &&
            (invite.matches(requested) || personalFeeling.find(requested)?.range?.first == 0) -> MindIntent.COMPANION
        hand && requested.isNotEmpty() && requested != line && !hasFiles -> MindIntent.DISCUSS
        hasFiles && (hand || question) -> MindIntent.FILE
        question -> MindIntent.QUESTION
        scene == Scene.FEELING -> MindIntent.COMPANION
        hand || scene == Scene.THOUGHT -> MindIntent.DISCUSS
        scene == Scene.OPEN || scene == Scene.PROSE -> MindIntent.CONTINUE
        else -> MindIntent.NOTE
    }
    val onlyCursor = target.isEmpty() || question && (paper.book.isNotEmpty() || !questionLead.containsMatchIn(line.dropLast(1)))
    return Reading(line, requested, scene, intent, hand && submitted, question, onlyCursor, middle, authored, listening, commandLike)
}
