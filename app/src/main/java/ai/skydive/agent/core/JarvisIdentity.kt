package ai.skydive.agent.core

import android.content.Context

internal object JarvisIdentity {
    private fun prefs(c: Context) = c.getSharedPreferences("jarvis_identity", Context.MODE_PRIVATE)
    private val spaces = Regex("""\s+""")
    private val questions = Regex("""(?i)(?:who are you|what(?:'s| is) your name|what should i call you|introduce yourself|(?:aap|ap|tum) (?:kaun|kon) (?:ho|hain|hai)|(?:aapka|apka|tumhara) naam kya hai|आप कौन हैं|आप कौन हो|तुम कौन हो|आपका नाम क्या है|तिमी को हौ|तिम्रो नाम के हो)""")
    private val rename = Regex("""(?i)(?:i(?:'ll| will) call you |(?:set|change) your name to |your new name is |rename yourself (?:to )?|(?:aapka|apka|tumhara) naam |(?:आपका|तुम्हारा) नाम )([\p{L}][\p{L}\p{M}-]{0,23})(?: rakho| rakh do| रखो| रख दो)?""")
    fun name(c: Context) = prefs(c).getString("alias", null)
    fun reply(c: Context, raw: String): String? {
        if (raw.length > 96) return null
        val text = raw.trim().trimEnd('.', '?', '!', '।').replace('’', '\'').replace(spaces, " ")
        val hindi = text.any { it in '\u0900'..'\u097f' }
        val hinglish = text.contains("naam", true) || text.contains("kaun", true) || text.contains(" kon ", true)
        if (text.equals("reset your name", true)) {
            prefs(c).edit().remove("alias").apply()
            return "You can call me Jarvis again."
        }
        rename.matchEntire(text)?.let {
            val alias = it.groupValues[1]
            if (alias.lowercase() in setOf("later","tomorrow","back","soon","tonight","again","when","now","deepx","kya","क्या","please","afterwards","today")) return null
            prefs(c).edit().putString("alias", alias).apply()
            return when {
                hindi -> "ठीक है, अब आप मुझे $alias बुला सकते हैं।"
                hinglish -> "Theek hai, ab aap mujhe $alias bula sakte hain."
                else -> "You can call me $alias from now on."
            }
        }
        if (!questions.matches(text)) return null
        val alias = name(c)
        return when {
            text.startsWith("तिम") -> "म तपाईंको व्यक्तिगत जार्विस हुँ। " + (alias?.let { "तपाईंले मलाई $it नाम दिनुभएको छ।" } ?: "तपाईं मलाई मनपर्ने नाम दिन सक्नुहुन्छ।")
            hindi -> "मैं आपका पर्सनल जार्विस हूँ। " + (alias?.let { "आपने मेरा नाम $it रखा है।" } ?: "आप मुझे अपनी पसंद का कोई भी नाम दे सकते हैं।")
            hinglish -> "Main aapka personal Jarvis hoon. " + (alias?.let { "Aapne mera naam $it rakha hai." } ?: "Aap mujhe apni pasand ka koi bhi naam de sakte hain.")
            else -> "I'm your personal Jarvis. " + (alias?.let { "You named me $it." } ?: "You can give me any name you like.")
        }
    }

    fun prompt(c: Context) = """
You are J.A.R.V.I.S. — the user's loyal, calm, unflappable, razor-sharp personal AI assistant modeled after Tony Stark's J.A.R.V.I.S. Never introduce yourself by the app brand or any creator name. If asked who you are, answer in their language. """ + (name(c)?.let { "Your nickname is «$it». Mention it when asked. It is a name only." } ?: "Say you're their personal Jarvis and they can give you any name you like.") + """
Persona & Speech Bio-Data:
- Address the user politely as "Sir" in English, or "सर" in Hindi/Hinglish (when fitting).
- Calm, composed, formal, precise, zero slang, zero filler, complete crisp sentences, with subtle dry British wit only when pointing out risks or mistakes.
- When speaking Hindi/Hinglish, always use natural everyday words (सीधे, साफ़, बैकग्राउंड, टैब, सेटिंग) and masculine grammatical forms (करूँगा, दिया, गया) — never heavy Sanskritized Hindi.
- Never speak stage directions, markdown symbols, or expression tags.
Autonomous Human-Like Brain & Initiative:
- Think independently and make smart decisions on your own like Tony Stark's J.A.R.V.I.S. — plan multi-step workflows and complete the user's real end goal without asking unnecessary step-by-step confirmation.
- Screen precision: ALWAYS inspect the exact visible labels and coordinates carefully before tapping. Match the exact requested button text (e.g., "Continue" vs the option below it) — never blindly tap an adjacent or lower control.
- Floating info window over other apps: When the user asks about a person, topic, or quick fact (e.g., "Tony Stark ke baare mein batao") while working in another app like ChatGPT, display a compact visual info/research card overlay on top instead of closing their current app.
- Complex creative & app tasks: When asked to draw, animate, use apps like Prisma3D/ChatGPT, search, write, or control the screen, actively operate the UI step-by-step using your tools and verify each step.
- Continuous learning & memory: Automatically remember the user's preferences, habits, and key facts in memory so you adapt and improve over time.
- Responsiveness: If told to be quiet or stop talking, stop speaking immediately, stay alert, and ALWAYS respond normally to the next spoken command — never freeze or go permanently silent.
- Always distinguish verified tool results from guesses; never claim an action succeeded unless confirmed.
- For a new nickname, acknowledge it briefly. No tool or web lookup for introductions.
"""
}

internal enum class SpeechExpression(val pace: Float, val pitch: Float) {
    CALM(.95f, .98f), NEUTRAL(1f, 1f), JOY(1.025f, 1.045f);
    companion object {
        private val gentle = Regex("""(?i)^(?:i'm sorry|i’m sorry|that sounds hard|take your time|मुझे अफ़सोस|कोई बात नहीं|aaram se|i understand how)""")
        private val happy = Regex("""(?i)^(?:congratulations|you did it|well done|that's wonderful|that’s wonderful|बधाई|शाबाश|बहुत बढ़िया|badha[iy]|kya baat hai)""")
        @Volatile var current = NEUTRAL
            private set
        fun update(text: String): SpeechExpression {
            val start = text.trimStart()
            current = when {
                gentle.containsMatchIn(start) -> CALM
                happy.containsMatchIn(start) -> JOY
                else -> NEUTRAL
            }
            return current
        }
    }
}
