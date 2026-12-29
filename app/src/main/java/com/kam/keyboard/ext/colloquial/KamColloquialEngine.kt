package com.kam.keyboard.ext.colloquial

import android.content.Context
import helium314.keyboard.latin.DictionaryFacilitator
import helium314.keyboard.latin.suggestions.SuggestedWordInfo
import java.util.Locale
import kotlin.math.abs

/**
 * Colloquial Persian (`fa`) & Conversational English (`en`) Intelligence Engine:
 *
 * 1. Seeds native C++ `liblatinime.so` (`UserBinaryDictionary`) with 1,000+ everyday spoken/chat
 *    Persian & English unigrams + conversational next-word bigrams (`دمت -> گرم`, `اینا -> رو`,
 *    `gonna -> be`, `lemme -> know`, etc.) for instant prefix, swipe, and next-word predictions.
 * 2. Protects intentional colloquial words (such as `اینا`, `بعضا`, `مینویسم`, `نذارم`, `گوشیمون`,
 *    `برگردون`, `اصلا`, `همونوری`, `idk`, `tbh`, `gonna`, `wanna`) from destructive Spacebar
 *    auto-correction into unrelated formal words (like `اینا` -> `ایرنا`!).
 */
object KamColloquialEngine {

    private const val ZWNJ = '\u200C'

    @Volatile
    private var faQuickSet: Set<String>? = null
    @Volatile
    private var enQuickSet: Set<String>? = null

    private val PERSIAN_COLLOQUIAL_SUFFIXES = listOf(
        "هامونو", "هاتونو", "هاشونو",
        "مونو", "تونو", "شونو",
        "هامو", "هاتو", "هاشو",
        "هامون", "هاتون", "هاشون",
        "مون", "تون", "شون",
        "مان", "تان", "شان",
        "هام", "هات", "هاش",
        "اشو", "امو", "اتو",
        "ها", "تر", "ترین",
        "اش", "ام", "ات",
        "شو", "مو", "تو", "رو", "یه",
        "ش", "م", "ت", "ه", "ا", "و", "س", "ست"
    )

    private val ENGLISH_PROTECTED_CHAT_TOKENS = hashSetOf(
        "gonna", "wanna", "gotta", "kinda", "sorta", "outta", "lemme", "gimme", "dunno",
        "gotcha", "ya", "yall", "cuz", "tho", "thru", "nah", "yeah", "yep", "yup", "nope",
        "ok", "okay", "kk", "oki", "alright", "alrighty", "idk", "ikr", "imo", "imho",
        "tbh", "ngl", "btw", "omg", "omw", "brb", "gtg", "afaik", "fyi", "asap", "lol",
        "lmao", "rofl", "smh", "nvm", "pls", "plz", "thx", "ty", "tysm", "np", "yw",
        "dm", "pm", "rn", "irl", "jk", "fr", "af", "lowkey", "highkey", "vibe", "vibes",
        "bro", "bruh", "sis", "dude", "mate", "fam", "legit", "dope", "lit", "apk",
        "kamsync", "kamkeyboard", "hotspot", "wifi", "vpn", "sync", "synced", "clipboard",
        "screenshot", "screenshots", "webhook", "repo", "github", "api", "json", "chatgpt",
        "gemini", "ai", "ui", "ux"
    )

    interface EntrySink {
        fun onUnigram(word: String, frequency: Int)
        fun onBigram(prevWord: String, nextWord: String, frequency: Int)
    }

    /**
     * Loads colloquial unigrams & bigrams from `assets/colloquial/<lang>_colloquial.txt`
     * into `UserBinaryDictionary` so native C++ prefix, gesture, and bigram prediction know them!
     */
    @JvmStatic
    fun seedColloquialDictionary(context: Context, locale: Locale, sink: EntrySink) {
        val assetPath = when (locale.language.lowercase(Locale.ROOT)) {
            "fa" -> "colloquial/fa_colloquial.txt"
            "en" -> "colloquial/en_colloquial.txt"
            else -> return
        }

        val quickWords = HashSet<String>(1024)
        val emittedUnigrams = HashSet<String>(1024)

        runCatching {
            context.assets.open(assetPath).bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { rawLine ->
                    val line = rawLine.trim()
                    if (line.isEmpty() || line.startsWith("#")) return@forEach

                    if (line.contains('>')) {
                        // Bigram line: word1 > word2 [freq]
                        val left = line.substringBefore('>').trim()
                        val rightRest = line.substringAfter('>').trim()
                        if (left.isEmpty() || rightRest.isEmpty()) return@forEach
                        val rightParts = rightRest.split(Regex("\\s+"))
                        val rightWord = rightParts.firstOrNull().orEmpty()
                        val freq = rightParts.getOrNull(1)?.toIntOrNull()?.coerceIn(140, 245) ?: 210
                        if (left.length >= 2 && rightWord.length >= 2) {
                            if (emittedUnigrams.add(left)) {
                                sink.onUnigram(left, 200)
                                quickWords.add(left.lowercase(locale))
                            }
                            if (emittedUnigrams.add(rightWord)) {
                                sink.onUnigram(rightWord, 200)
                                quickWords.add(rightWord.lowercase(locale))
                            }
                            sink.onBigram(left, rightWord, freq)
                        }
                    } else {
                        // Unigram line: word [freq]
                        val parts = line.split(Regex("\\s+"))
                        val word = parts.firstOrNull().orEmpty()
                        val freq = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(130, 240) ?: 195
                        if (word.length >= 2 && emittedUnigrams.add(word)) {
                            sink.onUnigram(word, freq)
                            quickWords.add(word.lowercase(locale))
                        }
                    }
                }
            }
        }

        if (locale.language.equals("fa", ignoreCase = true)) {
            faQuickSet = quickWords
        } else if (locale.language.equals("en", ignoreCase = true)) {
            enQuickSet = quickWords + ENGLISH_PROTECTED_CHAT_TOKENS
        }
    }

    private fun ensureQuickSetLoaded(context: Context?, lang: String): Set<String> {
        if (lang == "fa") {
            faQuickSet?.let { return it }
            if (context != null) {
                val set = HashSet<String>(1024)
                runCatching {
                    context.assets.open("colloquial/fa_colloquial.txt").bufferedReader(Charsets.UTF_8).useLines { lines ->
                        lines.forEach { raw ->
                            val l = raw.trim()
                            if (l.isNotEmpty() && !l.startsWith("#") && !l.contains('>')) {
                                val w = l.substringBefore(' ').trim()
                                if (w.isNotEmpty()) set.add(w)
                            }
                        }
                    }
                }
                if (set.isNotEmpty()) faQuickSet = set
                return set
            }
            return emptySet()
        }
        if (lang == "en") {
            enQuickSet?.let { return it }
            return ENGLISH_PROTECTED_CHAT_TOKENS
        }
        return emptySet()
    }

    /**
     * Returns `true` when [typedWord] is a valid colloquial word, morphological colloquial derivation,
     * or risky length-mangling replacement that MUST NOT be forcibly overwritten on Spacebar
     * (suggestions remain visible in the top strip for optional one-tap selection).
     */
    @JvmStatic
    fun shouldProtectFromAutoCorrect(
        context: Context?,
        typedWord: String,
        candidateSuggestion: SuggestedWordInfo?,
        facilitator: DictionaryFacilitator
    ): Boolean {
        if (typedWord.length <= 1 || candidateSuggestion == null) return false
        val lang = facilitator.mainLocale.language.lowercase(Locale.ROOT)
        val candidate = candidateSuggestion.word

        // 0. Prevent destructive length-mangling replacements on short colloquial tokens
        val isEnglishApostropheFix = lang == "en" &&
            candidate.replace("'", "").equals(typedWord, ignoreCase = true)

        if (!isEnglishApostropheFix && abs(candidate.length - typedWord.length) >= 2 && !candidate.contains(ZWNJ)) {
            return true
        }

        if (lang == "en") {
            val lower = typedWord.lowercase(Locale.US)
            if (lower in ensureQuickSetLoaded(context, "en")) return true
            return false
        }

        if (lang == "fa" || lang == "ckb") {
            val quickSet = ensureQuickSetLoaded(context, "fa")
            if (typedWord in quickSet) return true
            if (isProductiveColloquialPersianForm(typedWord, facilitator, quickSet)) return true
            // Never auto-expand short 2..4 letter Persian words ending in spoken vowels/clitics
            // into longer unrelated formal words (e.g. "اینا" -> "ایرنا", "منو" -> "منوی", "اگه" -> "آگهی")
            if (typedWord.length in 2..4 && candidate.length > typedWord.length && !candidate.contains(ZWNJ)) {
                val lastChar = typedWord.last()
                if (typedWord.length <= 3 || lastChar in "اوهشمتنی") {
                    return true
                }
            }
        }

        return false
    }

    /**
     * Recognizes tens of thousands of everyday spoken/chat Persian forms dynamically by mapping
     * productive colloquial morphology back to formal `main_fa.dict` or colloquial stems in O(1) checks!
     */
    private fun isProductiveColloquialPersianForm(
        word: String,
        facilitator: DictionaryFacilitator,
        quickSet: Set<String>
    ): Boolean {
        fun isKnownFormal(w: String): Boolean =
            w.length >= 2 && (w in quickSet || facilitator.isValidSuggestionWord(w))

        // 1. Tanwin-less adverbs: "اصلا" -> "اصلاً", "بعضا" -> "بعضاً", "دقیقا" -> "دقیقاً"
        if (word.length >= 3 && word.endsWith('ا')) {
            val withTanwin = word.dropLast(1) + "اً"
            if (isKnownFormal(withTanwin)) return true
        }

        // 2. Initial Alef without Maddah: "اپدیت" -> "آپدیت", "انلاین" -> "آنلاین", "اره" -> "آره"
        if (word.length >= 3 && word.startsWith('ا')) {
            val withMaddah = "آ" + word.substring(1)
            if (isKnownFormal(withMaddah)) return true
        }

        // 3. Omitted ZWNJ in continuous verbs: "مینویسم" -> "می‌نویسم", "نمیفهمم" -> "نمی‌فهمم",
        //    plus spoken 3rd-person singular "-ه" -> "-د" ("مینویسه" -> "می‌نویسد") & plural "-ن" -> "-ند" ("مینویسن" -> "می‌نویسند")
        if (word.startsWith("می") && word.length >= 4 && word[2] != ZWNJ) {
            val stem = word.substring(2)
            if (checkPersianVerbStemVariants("می$ZWNJ", stem, ::isKnownFormal)) return true
        }
        if (word.startsWith("نمی") && word.length >= 5 && word[3] != ZWNJ) {
            val stem = word.substring(3)
            if (checkPersianVerbStemVariants("نمی$ZWNJ", stem, ::isKnownFormal)) return true
        }

        // 4. Subjunctive / imperative spoken 3rd-person "-ه" -> "-د" ("بنویسه" -> "بنویسد", "نریزه" -> "نریزد")
        if ((word.startsWith('ب') || word.startsWith('ن')) && word.length >= 4 && word.endsWith('ه')) {
            val formalVerb = word.dropLast(1) + "د"
            if (isKnownFormal(formalVerb)) return true
        }
        if (word.length >= 4 && word.endsWith('ن')) {
            if (isKnownFormal(word + "د")) return true // "دارن" -> "دارند", "هستن" -> "هستند"
        }

        // 5. Spoken "-ون" <-> "-ان" and "-وم" <-> "-ام" alternation ("برگردون" -> "برگردان", "نشون" -> "نشان", "تموم" -> "تمام")
        if (word.contains("ون")) {
            val formalAn = word.replaceFirst("ون", "ان")
            if (isKnownFormal(formalAn)) return true
        }
        if (word.contains("وم")) {
            val formalAm = word.replaceFirst("وم", "ام")
            if (isKnownFormal(formalAm)) return true
        }

        // 6. Productive colloquial clitics, plurals & comparatives without ZWNJ:
        //    "گوشیمون" -> "گوشی", "کتابها" -> "کتاب‌ها", "سریعتر" -> "سریع‌تر", "کارشون" -> "کار", "خودمون" -> "خود"
        for (suffix in PERSIAN_COLLOQUIAL_SUFFIXES) {
            if (word.length >= suffix.length + 2 && word.endsWith(suffix)) {
                val stem = word.dropLast(suffix.length)
                if (isKnownFormal(stem)) return true
                if (isKnownFormal("$stem$ZWNJ$suffix")) return true
                // Handle stems ending in silent Heh where ZWNJ + ای/ام/اش or م/ت/ش attaches ("خونمون" -> "خانه")
                if (stem.contains("ون") && isKnownFormal(stem.replaceFirst("ون", "ان"))) return true
                if (isKnownFormal(stem + "ه")) return true
            }
        }

        return false
    }

    private fun checkPersianVerbStemVariants(
        prefixWithZwnj: String,
        stem: String,
        isKnownFormal: (String) -> Boolean
    ): Boolean {
        if (isKnownFormal(prefixWithZwnj + stem)) return true
        // 3rd person singular spoken "-ه" -> formal "-د" ("مینویسه" -> "می‌نویسد", "میفرسته" -> "می‌فرستد")
        if (stem.length >= 2 && stem.endsWith('ه')) {
            if (isKnownFormal(prefixWithZwnj + stem.dropLast(1) + "د")) return true
        }
        // 3rd person plural spoken "-ن" -> formal "-ند" ("مینویسن" -> "می‌نویسند")
        if (stem.length >= 2 && stem.endsWith('ن')) {
            if (isKnownFormal(prefixWithZwnj + stem + "د")) return true
        }
        // Spoken "-ون-" in causative verbs ("میخونم" -> "می‌خوانم", "میرسونم" -> "می‌رسانم")
        if (stem.contains("ون")) {
            val anStem = stem.replaceFirst("ون", "ان")
            if (isKnownFormal(prefixWithZwnj + anStem)) return true
            if (anStem.endsWith('ه') && isKnownFormal(prefixWithZwnj + anStem.dropLast(1) + "د")) return true
            val vanStem = stem.replaceFirst("ون", "وان")
            if (isKnownFormal(prefixWithZwnj + vanStem)) return true
            if (vanStem.endsWith('ه') && isKnownFormal(prefixWithZwnj + vanStem.dropLast(1) + "د")) return true
        }
        return false
    }
}
