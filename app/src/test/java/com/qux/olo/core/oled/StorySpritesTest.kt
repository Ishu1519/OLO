package com.qux.olo.core.oled

import org.junit.Assert.assertEquals
import org.junit.Test

class StorySpritesTest {

    @Test
    fun tearyMoodFromMissCryAloneOrNotLines() {
        assertEquals(StorySprites.StoryMood.TEARY, StorySprites.moodFor("I miss you"))
        assertEquals(StorySprites.StoryMood.TEARY, StorySprites.moodFor("Oh cry tonight"))
        assertEquals(StorySprites.StoryMood.TEARY, StorySprites.moodFor("I am alone"))
        assertEquals(StorySprites.StoryMood.TEARY, StorySprites.moodFor("Don't not look"))
        // "Love me not" is the sad / breakup doodle -> teary.
        assertEquals(StorySprites.StoryMood.TEARY, StorySprites.moodFor("Love me not"))
    }

    @Test
    fun heartMoodFromLoveYouOrHeartLines() {
        assertEquals(StorySprites.StoryMood.HEART, StorySprites.moodFor("I love you baby"))
        assertEquals(StorySprites.StoryMood.HEART, StorySprites.moodFor("My heart beats"))
    }

    @Test
    fun defaultMoodIsSparkleForNeutralLines() {
        assertEquals(StorySprites.StoryMood.SPARKLE, StorySprites.moodFor("Shine bright tonight"))
        assertEquals(StorySprites.StoryMood.SPARKLE, StorySprites.moodFor(""))
    }
}
