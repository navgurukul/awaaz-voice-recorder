package org.navgurukul.awaaz

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.navgurukul.awaaz.data.KeyLines
import org.navgurukul.awaaz.data.Segment

class KeyLinesTest {
    private fun segs(vararg lines: String) = lines.mapIndexed { i, t -> Segment(i * 5000L, i * 5000L + 4000, t) }

    private val lesson = segs(
        "Good morning everyone, please sit down.",
        "Today we will study the water cycle and how rain is formed.",
        "Can everyone hear me at the back?",
        "Water from rivers and seas turns into vapour when the sun heats it, this is evaporation.",
        "Yes, okay.",
        "The water vapour rises, cools high in the sky and forms clouds, this is condensation.",
        "Please close the window, it is cold.",
        "When the clouds become heavy the water falls back as rain, this is precipitation.",
        "Evaporation, condensation and precipitation together make the water cycle.",
        "Who has finished the homework from yesterday?",
        "The rain water flows back into rivers and seas, and the water cycle starts again.",
        "Remember to bring your notebooks tomorrow.",
    )

    @Test fun picksTheLinesAboutTheMainTopicInTimeOrder() {
        val picked = KeyLines.pick(lesson)
        assertEquals(3, picked.size)
        assertEquals(picked.sorted(), picked)
        picked.forEach { assertTrue(lesson[it].text, lesson[it].text.contains("water", ignoreCase = true)) }
    }

    @Test fun neverPicksChatterOrShortLines() {
        val picked = KeyLines.pick(lesson, max = 6).toSet()
        listOf(0, 2, 4, 6, 9, 11).forEach { assertFalse(lesson[it].text, it in picked) }
    }

    @Test fun skipsARepeatOfALineAlreadyPicked() {
        val s = segs(
            "The new budget for the school library is fifty thousand rupees.",
            "The new budget for the school library is fifty thousand rupees.",
            "The library budget will buy books for every class in the school.",
            "Teachers will choose the library books for their class this month.",
            "Lunch is at one o'clock today.",
            "The school library will open longer hours after the new budget.",
        )
        val picked = KeyLines.pick(s)
        assertFalse(0 in picked && 1 in picked)
    }

    @Test fun worksForHindi() {
        val s = segs(
            "नमस्ते सब लोग बैठ जाइए।",
            "आज हम पानी के चक्र के बारे में पढ़ेंगे और बारिश कैसे बनती है।",
            "सूरज की गर्मी से नदी और समुद्र का पानी भाप बनकर ऊपर उठता है।",
            "क्या पीछे सबको आवाज़ आ रही है?",
            "भाप ऊपर ठंडी होकर बादल बनाती है और बादल से बारिश का पानी गिरता है।",
            "खिड़की बंद कर दो, ठंड है।",
            "बारिश का पानी फिर नदी और समुद्र में जाता है और पानी का चक्र चलता रहता है।",
            "कल अपनी कॉपी लेकर आना।",
        )
        val picked = KeyLines.pick(s)
        assertEquals(3, picked.size)
        picked.forEach { assertTrue(s[it].text, s[it].text.contains("पानी") || s[it].text.contains("बारिश")) }
    }

    @Test fun tooLittleTextGivesNothing() {
        assertEquals(emptyList<Int>(), KeyLines.pick(segs("Hello there.", "Yes.", "We will meet on Monday at the office.")))
        assertEquals(emptyList<Int>(), KeyLines.pick(emptyList()))
    }

    @Test fun howManyGrowsWithLength() {
        assertEquals(3, KeyLines.howMany(8)); assertEquals(5, KeyLines.howMany(55)); assertEquals(7, KeyLines.howMany(400))
    }
}
