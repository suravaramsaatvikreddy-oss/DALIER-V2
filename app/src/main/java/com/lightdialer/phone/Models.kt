package com.lightdialer.phone

/** One visible line in the contacts / recents list. */
class Row(
    val title: String,
    val subtitle: String,
    val number: String,
    val initial: String,
    val missed: Boolean = false
)

fun initialOf(s: String): String =
    s.trim().firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "#"

/** Phone-keypad letter mapping so "5" + "6" finds "Jo..." etc. */
object T9 {
    private const val GROUPS = "22233344455566677778889999" // a..z

    fun encode(name: String): String {
        val sb = StringBuilder(name.length)
        for (ch in name.lowercase()) {
            when {
                ch in 'a'..'z' -> sb.append(GROUPS[ch - 'a'])
                ch in '0'..'9' -> sb.append(ch)
                else -> sb.append(' ')
            }
        }
        return sb.toString()
    }
}

class Contact(
    val name: String,
    val number: String,
    val digits: String,
    private val t9: String,
    starred: Boolean
) {
    val row = Row(name, (if (starred) "★  " else "") + number, number, initialOf(name))

    /** Matches by number digits anywhere, or by name keypad-letters at the start of any word. */
    fun matches(q: String): Boolean =
        digits.contains(q) || t9.startsWith(q) || t9.contains(" $q")
}
